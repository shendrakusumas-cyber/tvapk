package com.example

import com.example.data.M3uParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class M3uParserTest {

    @Test
    fun parsesValidChannelsSkipsGeoBlockedAndDeduplicates() {
        val sample = """
            #EXTM3U
            #EXTINF:-1 tvg-logo="https://example.com/tvri.png" group-title="General",TVRI Nasional (1080p)
            https://stream.example.com/tvri.m3u8
            #EXTINF:-1 tvg-logo="https://example.com/geo.png" group-title="Sports",Blocked TV [Geo-blocked]
            https://stream.example.com/blocked.m3u8
            #EXTINF:-1 tvg-logo="" group-title="News",Berita Satu (720p)
            http://stream.example.com/berita.m3u8
            #EXTINF:-1 tvg-logo="https://example.com/dup.png",TVRI Duplicate
            https://stream.example.com/tvri.m3u8
        """.trimIndent()

        val result = M3uParser.parse(sample, fallbackCategory = "Indonesia", maxItems = 100)
        assertEquals(2, result.size)

        assertEquals("TVRI Nasional", result[0].name)
        assertEquals("FHD", result[0].quality)
        assertEquals("https://example.com/tvri.png", result[0].logoUrl)
        assertEquals("Indonesia", result[0].category)

        assertEquals("Berita Satu", result[1].name)
        assertEquals("HD", result[1].quality)
        assertNull(result[1].logoUrl)
    }

    @Test
    fun normalizesCustomCategories() {
        val sample = """
            #EXTM3U
            #EXTINF:-1 group-title="Sports",Channel Bola
            https://stream.example.com/bola.m3u8
            #EXTINF:-1 group-title="Kids;Family",Kartun Pagi
            https://stream.example.com/kartun.m3u8
        """.trimIndent()

        val result = M3uParser.parse(sample, fallbackCategory = "Custom", maxItems = 100)
        assertEquals(2, result.size)
        assertEquals("Olahraga", result[0].category)
        assertEquals("Anak", result[1].category)
    }
}
