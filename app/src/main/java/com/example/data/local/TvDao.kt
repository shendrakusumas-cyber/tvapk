package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface TvDao {

    @Query(
        """
        SELECT * FROM channels
        ORDER BY 
            CASE WHEN category = 'Indonesia' THEN 0 ELSE 1 END,
            channelNumber ASC,
            name COLLATE NOCASE ASC
        """
    )
    fun observeAllChannels(): Flow<List<ChannelEntity>>

    @Query(
        """
        SELECT * FROM channels
        WHERE isFavorite = 1
        ORDER BY name COLLATE NOCASE ASC
        """
    )
    fun observeFavoriteChannels(): Flow<List<ChannelEntity>>

    @Query(
        """
        SELECT * FROM channels
        WHERE lastWatchedAt > 0
        ORDER BY lastWatchedAt DESC
        LIMIT 12
        """
    )
    fun observeRecentChannels(): Flow<List<ChannelEntity>>

    @Query("SELECT DISTINCT category FROM channels ORDER BY CASE WHEN category = 'Indonesia' THEN 0 ELSE 1 END, category ASC")
    fun observeCategories(): Flow<List<String>>

    @Query("SELECT COUNT(*) FROM channels")
    suspend fun getChannelCount(): Int

    @Query("SELECT streamUrl FROM channels WHERE isFavorite = 1")
    suspend fun getFavoriteUrls(): List<String>

    @Query("SELECT streamUrl, lastWatchedAt FROM channels WHERE lastWatchedAt > 0")
    suspend fun getWatchedHistory(): List<WatchedHistoryRow>

    @Query("UPDATE channels SET isFavorite = :isFavorite WHERE streamUrl = :streamUrl")
    suspend fun updateFavorite(streamUrl: String, isFavorite: Boolean)

    @Query("UPDATE channels SET lastWatchedAt = :timestamp WHERE streamUrl = :streamUrl")
    suspend fun updateLastWatched(streamUrl: String, timestamp: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertChannels(channels: List<ChannelEntity>)

    @Query("DELETE FROM channels WHERE sourceId = :sourceId")
    suspend fun deleteChannelsBySource(sourceId: Long)

    @Query("DELETE FROM channels")
    suspend fun deleteAllChannels()

    @Transaction
    suspend fun replaceChannelsForSource(sourceId: Long, channels: List<ChannelEntity>) {
        deleteChannelsBySource(sourceId)
        if (channels.isNotEmpty()) {
            insertChannels(channels)
        }
    }

    // Playlist Sources
    @Query("SELECT * FROM playlist_sources ORDER BY isBuiltIn DESC, id ASC")
    fun observePlaylistSources(): Flow<List<PlaylistSourceEntity>>

    @Query("SELECT * FROM playlist_sources ORDER BY isBuiltIn DESC, id ASC")
    suspend fun getAllPlaylistSources(): List<PlaylistSourceEntity>

    @Query("SELECT * FROM playlist_sources WHERE isEnabled = 1 ORDER BY isBuiltIn DESC, id ASC")
    suspend fun getEnabledPlaylistSources(): List<PlaylistSourceEntity>

    @Query("SELECT COUNT(*) FROM playlist_sources")
    suspend fun getPlaylistSourceCount(): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertPlaylistSources(sources: List<PlaylistSourceEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlaylistSource(source: PlaylistSourceEntity): Long

    @Query("UPDATE playlist_sources SET isEnabled = :enabled WHERE id = :id")
    suspend fun updateSourceEnabled(id: Long, enabled: Boolean)

    @Query("UPDATE playlist_sources SET lastUpdatedAt = :updatedAt, channelCount = :count WHERE id = :id")
    suspend fun updateSourceStats(id: Long, updatedAt: Long, count: Int)

    @Query("DELETE FROM playlist_sources WHERE id = :id AND isBuiltIn = 0")
    suspend fun deleteCustomSource(id: Long)
}

data class WatchedHistoryRow(
    val streamUrl: String,
    val lastWatchedAt: Long
)
