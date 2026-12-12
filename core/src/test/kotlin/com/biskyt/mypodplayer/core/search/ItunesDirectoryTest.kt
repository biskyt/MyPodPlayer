package com.biskyt.mypodplayer.core.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ItunesDirectoryTest {
    @Test
    fun readsSearchResultsWithAFeed() {
        val body = """
            {"resultCount":2,"results":[
              {"collectionName":"History Show","artistName":"Greg","feedUrl":"https://f.example/rss",
               "artworkUrl600":"https://a.example/600.jpg","primaryGenreName":"History","trackCount":300,"extra":1},
              {"collectionName":"No feed"}
            ]}
        """.trimIndent()
        val shows = ItunesDirectory.parseSearch(body)
        assertEquals(1, shows.size)
        assertEquals(FoundShow("History Show", "Greg", "https://f.example/rss", "https://a.example/600.jpg", "History", 300), shows[0])
    }

    @Test
    fun encodesTheTerm() {
        assertTrue(ItunesDirectory.searchUrl(" rest & history ", "GB").endsWith("&country=gb&term=rest+%26+history"))
    }

    @Test
    fun readsChartIds() {
        val body = """{"feed":{"title":"Top","results":[{"id":"1","name":"a"},{"id":"22"}]}}"""
        assertEquals(listOf("1", "22"), ItunesDirectory.parseChartIds(body))
    }
}
