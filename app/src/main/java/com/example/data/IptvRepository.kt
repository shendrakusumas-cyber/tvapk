package com.example.data

import android.content.Context
import com.example.data.local.ChannelEntity
import com.example.data.local.PlaylistSourceEntity
import com.example.data.local.TvDao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

data class SyncResult(
    val totalLoaded: Int,
    val failedSources: Int,
    val errorMessage: String? = null
)

class IptvRepository(
    context: Context,
    private val dao: TvDao
) {
    private val prefs = context.getSharedPreferences("tv_kita_prefs", Context.MODE_PRIVATE)

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    val allChannels: Flow<List<ChannelEntity>> = dao.observeAllChannels()
    val favoriteChannels: Flow<List<ChannelEntity>> = dao.observeFavoriteChannels()
    val recentChannels: Flow<List<ChannelEntity>> = dao.observeRecentChannels()
    val categories: Flow<List<String>> = dao.observeCategories()
    val playlistSources: Flow<List<PlaylistSourceEntity>> = dao.observePlaylistSources()

    fun isFullMode(): Boolean = prefs.getBoolean(KEY_FULL_MODE, false)

    fun setFullMode(full: Boolean) {
        prefs.edit().putBoolean(KEY_FULL_MODE, full).apply()
    }

    suspend fun ensureDefaultSources() = withContext(Dispatchers.IO) {
        if (dao.getPlaylistSourceCount() == 0) {
            dao.insertPlaylistSources(DEFAULT_SOURCES)
        }
    }

    suspend fun hasCachedChannels(): Boolean = withContext(Dispatchers.IO) {
        dao.getChannelCount() > 0
    }

    suspend fun refreshEnabledSources(): SyncResult = withContext(Dispatchers.IO) {
        ensureDefaultSources()
        val sources = dao.getEnabledPlaylistSources()
        if (sources.isEmpty()) {
            dao.deleteAllChannels()
            return@withContext SyncResult(0, 0)
        }

        val favoriteUrls = dao.getFavoriteUrls().toHashSet()
        val watchedMap = dao.getWatchedHistory().associate { it.streamUrl to it.lastWatchedAt }
        val perSourceCap = if (isFullMode()) 350 else 100

        var failed = 0
        val fetchedPerSource = coroutineScope {
            sources.map { source ->
                async(Dispatchers.IO) {
                    runCatching {
                        val cap = if (source.categoryLabel == "Indonesia") 250 else if (!source.isBuiltIn) 400 else perSourceCap
                        val body = downloadText(source.url)
                        val parsed = M3uParser.parse(body, source.categoryLabel, cap)
                        source to parsed
                    }.getOrNull()
                }
            }.awaitAll()
        }

        val now = System.currentTimeMillis()
        var runningNumber = 1
        var totalInserted = 0
        val seenAcrossSources = HashSet<String>()

        // Preserve deterministic ordering: Indonesia first, then other built-ins, then custom
        for (pair in fetchedPerSource) {
            if (pair == null) {
                failed++
                continue
            }
            val (source, parsedList) = pair
            val entities = ArrayList<ChannelEntity>(parsedList.size)
            for (item in parsedList) {
                if (!seenAcrossSources.add(item.streamUrl)) continue
                entities.add(
                    ChannelEntity(
                        streamUrl = item.streamUrl,
                        name = item.name,
                        logoUrl = item.logoUrl,
                        category = item.category,
                        sourceId = source.id,
                        quality = item.quality,
                        channelNumber = runningNumber++,
                        isFavorite = favoriteUrls.contains(item.streamUrl),
                        lastWatchedAt = watchedMap[item.streamUrl] ?: 0L
                    )
                )
            }
            dao.replaceChannelsForSource(source.id, entities)
            dao.updateSourceStats(source.id, now, entities.size)
            totalInserted += entities.size
        }

        // Clean up channels belonging to disabled sources
        val enabledIds = sources.map { it.id }.toSet()
        val allSources = dao.getAllPlaylistSources()
        for (s in allSources) {
            if (s.id !in enabledIds) {
                dao.deleteChannelsBySource(s.id)
                dao.updateSourceStats(s.id, s.lastUpdatedAt, 0)
            }
        }

        val err = if (totalInserted == 0 && failed > 0) {
            "Gagal memuat daftar channel. Periksa koneksi internet Anda."
        } else {
            null
        }
        SyncResult(totalLoaded = totalInserted, failedSources = failed, errorMessage = err)
    }

    suspend fun toggleFavorite(streamUrl: String, currentFavorite: Boolean) {
        withContext(Dispatchers.IO) {
            dao.updateFavorite(streamUrl, !currentFavorite)
        }
    }

    suspend fun markWatched(streamUrl: String) {
        withContext(Dispatchers.IO) {
            dao.updateLastWatched(streamUrl, System.currentTimeMillis())
        }
    }

    suspend fun toggleSourceEnabled(source: PlaylistSourceEntity) {
        withContext(Dispatchers.IO) {
            dao.updateSourceEnabled(source.id, !source.isEnabled)
            if (source.isEnabled) {
                dao.deleteChannelsBySource(source.id)
                dao.updateSourceStats(source.id, source.lastUpdatedAt, 0)
            }
        }
    }

    suspend fun addCustomSource(title: String, url: String): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanUrl = url.trim()
            require(cleanUrl.startsWith("http://", true) || cleanUrl.startsWith("https://", true)) {
                "URL tidak valid"
            }
            val body = downloadText(cleanUrl)
            val parsed = M3uParser.parse(body, "Custom", maxItems = 400)
            require(parsed.isNotEmpty()) {
                "Tidak ada channel valid ditemukan di playlist ini"
            }
            val sourceId = dao.insertPlaylistSource(
                PlaylistSourceEntity(
                    title = title.trim().ifBlank { "Playlist Kustom" },
                    url = cleanUrl,
                    categoryLabel = "Custom",
                    isBuiltIn = false,
                    isEnabled = true,
                    lastUpdatedAt = System.currentTimeMillis(),
                    channelCount = parsed.size
                )
            )
            val favoriteUrls = dao.getFavoriteUrls().toHashSet()
            val watchedMap = dao.getWatchedHistory().associate { it.streamUrl to it.lastWatchedAt }
            var num = dao.getChannelCount() + 1
            val entities = parsed.map { item ->
                ChannelEntity(
                    streamUrl = item.streamUrl,
                    name = item.name,
                    logoUrl = item.logoUrl,
                    category = item.category,
                    sourceId = sourceId,
                    quality = item.quality,
                    channelNumber = num++,
                    isFavorite = favoriteUrls.contains(item.streamUrl),
                    lastWatchedAt = watchedMap[item.streamUrl] ?: 0L
                )
            }
            dao.insertChannels(entities)
            entities.size
        }
    }

    suspend fun deleteCustomSource(id: Long) = withContext(Dispatchers.IO) {
        dao.deleteChannelsBySource(id)
        dao.deleteCustomSource(id)
    }

    private fun downloadText(url: String): String {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "TVKita/1.0 (Android TV)")
            .build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IllegalStateException("HTTP ${response.code}")
            }
            val text = response.body?.string() ?: ""
            if (text.isBlank()) throw IllegalStateException("Playlist kosong")
            return text
        }
    }

    companion object {
        private const val KEY_FULL_MODE = "full_channel_mode"

        val DEFAULT_SOURCES = listOf(
            PlaylistSourceEntity(
                title = "TV Indonesia",
                url = "https://iptv-org.github.io/iptv/countries/id.m3u",
                categoryLabel = "Indonesia",
                isBuiltIn = true,
                isEnabled = true
            ),
            PlaylistSourceEntity(
                title = "Berita Dunia",
                url = "https://iptv-org.github.io/iptv/categories/news.m3u",
                categoryLabel = "Berita",
                isBuiltIn = true,
                isEnabled = true
            ),
            PlaylistSourceEntity(
                title = "Hiburan",
                url = "https://iptv-org.github.io/iptv/categories/entertainment.m3u",
                categoryLabel = "Hiburan",
                isBuiltIn = true,
                isEnabled = true
            ),
            PlaylistSourceEntity(
                title = "Film",
                url = "https://iptv-org.github.io/iptv/categories/movies.m3u",
                categoryLabel = "Film",
                isBuiltIn = true,
                isEnabled = true
            ),
            PlaylistSourceEntity(
                title = "Olahraga",
                url = "https://iptv-org.github.io/iptv/categories/sports.m3u",
                categoryLabel = "Olahraga",
                isBuiltIn = true,
                isEnabled = true
            ),
            PlaylistSourceEntity(
                title = "Musik",
                url = "https://iptv-org.github.io/iptv/categories/music.m3u",
                categoryLabel = "Musik",
                isBuiltIn = true,
                isEnabled = true
            ),
            PlaylistSourceEntity(
                title = "Anak & Keluarga",
                url = "https://iptv-org.github.io/iptv/categories/kids.m3u",
                categoryLabel = "Anak",
                isBuiltIn = true,
                isEnabled = true
            ),
            PlaylistSourceEntity(
                title = "Dokumenter",
                url = "https://iptv-org.github.io/iptv/categories/documentary.m3u",
                categoryLabel = "Dokumenter",
                isBuiltIn = true,
                isEnabled = true
            )
        )
    }
}
