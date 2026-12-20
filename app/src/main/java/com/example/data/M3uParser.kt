package com.example.data

data class ParsedChannel(
    val name: String,
    val streamUrl: String,
    val logoUrl: String?,
    val category: String,
    val quality: String?
)

object M3uParser {

    private val logoRegex = Regex("""tvg-logo="([^"]*)"""", RegexOption.IGNORE_CASE)
    private val groupRegex = Regex("""group-title="([^"]*)"""", RegexOption.IGNORE_CASE)
    private val qualityRegex = Regex("""\b(4K|UHD|1080p|720p|576p|480p|360p|FHD|HD|SD)\b""", RegexOption.IGNORE_CASE)
    private val bracketNoiseRegex = Regex("""\s*[\[(](?:\d{3,4}p|4K|UHD|FHD|HD|SD|Geo-blocked|Not 24/7)[^\])]*(?:\)|\])""", RegexOption.IGNORE_CASE)

    fun parse(content: String, fallbackCategory: String, maxItems: Int): List<ParsedChannel> {
        val result = ArrayList<ParsedChannel>(minOf(maxItems, 256))
        val seenUrls = HashSet<String>()

        var pendingName: String? = null
        var pendingLogo: String? = null
        var pendingCategory: String = fallbackCategory
        var pendingQuality: String? = null

        val lines = content.lineSequence()
        for (rawLine in lines) {
            if (result.size >= maxItems) break
            val line = rawLine.trim()
            if (line.isEmpty()) continue

            if (line.startsWith("#EXTINF:", ignoreCase = true)) {
                pendingLogo = logoRegex.find(line)?.groupValues?.getOrNull(1)?.takeIf {
                    it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
                }

                val rawGroup = groupRegex.find(line)?.groupValues?.getOrNull(1)
                    ?.split(";")?.firstOrNull()?.trim()
                pendingCategory = if (fallbackCategory == "Indonesia" || fallbackCategory.isNotBlank()) {
                    if (fallbackCategory == "Custom" && !rawGroup.isNullOrBlank()) {
                        localizeCategory(rawGroup)
                    } else {
                        fallbackCategory
                    }
                } else {
                    localizeCategory(rawGroup)
                }

                val commaIdx = line.lastIndexOf(',')
                val rawName = if (commaIdx in 0 until line.length - 1) {
                    line.substring(commaIdx + 1).trim()
                } else {
                    "Channel"
                }

                // Skip geo-blocked tags that rarely play for general audiences
                val isGeoBlocked = rawName.contains("Geo-blocked", ignoreCase = true)
                if (isGeoBlocked) {
                    pendingName = null
                    continue
                }

                pendingQuality = qualityRegex.find(rawName)?.groupValues?.getOrNull(1)?.uppercase()
                    ?.let { if (it == "1080P" || it == "FHD") "FHD" else if (it == "720P") "HD" else it }

                val cleanName = rawName.replace(bracketNoiseRegex, "").trim()
                pendingName = cleanName.ifBlank { rawName }
            } else if (!line.startsWith("#")) {
                val url = line
                val validScheme = url.startsWith("https://", ignoreCase = true) ||
                    url.startsWith("http://", ignoreCase = true)
                val name = pendingName
                if (validScheme && !name.isNullOrBlank() && seenUrls.add(url)) {
                    result.add(
                        ParsedChannel(
                            name = name,
                            streamUrl = url,
                            logoUrl = pendingLogo,
                            category = pendingCategory,
                            quality = pendingQuality
                        )
                    )
                }
                pendingName = null
                pendingLogo = null
                pendingQuality = null
                pendingCategory = fallbackCategory
            }
        }
        return result
    }

    private fun localizeCategory(raw: String?): String {
        val value = raw?.trim()?.lowercase() ?: return "Lainnya"
        return when {
            value.contains("news") || value.contains("berita") -> "Berita"
            value.contains("sport") || value.contains("olahraga") -> "Olahraga"
            value.contains("movie") || value.contains("cinema") || value.contains("film") -> "Film"
            value.contains("music") || value.contains("musik") -> "Musik"
            value.contains("kid") || value.contains("anak") || value.contains("anim") -> "Anak"
            value.contains("doc") || value.contains("science") || value.contains("edu") -> "Dokumenter"
            value.contains("entertain") || value.contains("general") || value.contains("hibur") -> "Hiburan"
            value.contains("religion") || value.contains("islamic") || value.contains("religi") -> "Religi"
            value.contains("indo") -> "Indonesia"
            else -> raw.replaceFirstChar { it.uppercaseChar() }.take(18)
        }
    }
}
