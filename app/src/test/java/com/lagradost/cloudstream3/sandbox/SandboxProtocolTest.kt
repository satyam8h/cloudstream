package com.lagradost.cloudstream3.sandbox

import com.lagradost.cloudstream3.AnimeLoadResponse
import com.lagradost.cloudstream3.DubStatus
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MovieLoadResponse
import com.lagradost.cloudstream3.Score
import com.lagradost.cloudstream3.TvSeriesLoadResponse
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.addEpisodes
import com.lagradost.cloudstream3.newAnimeLoadResponse
import com.lagradost.cloudstream3.newAnimeSearchResponse
import com.lagradost.cloudstream3.newEpisode
import com.lagradost.cloudstream3.newHomePageResponse
import com.lagradost.cloudstream3.newMovieLoadResponse
import com.lagradost.cloudstream3.newMovieSearchResponse
import com.lagradost.cloudstream3.newTvSeriesLoadResponse
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.Qualities
import com.lagradost.cloudstream3.utils.newExtractorLink
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Everything an extension returns must survive the trip from the sandbox to the app unchanged. */
class SandboxProtocolTest {
    private val api = object : MainAPI() {
        override var name = "TestProvider"
        override var mainUrl = "https://example.com"
    }

    private fun <T> roundTrip(value: SandboxProtocol.CallResult, pick: (SandboxProtocol.CallResult) -> T): T {
        val json = SandboxProtocol.write(value)
        val back = SandboxProtocol.read<SandboxProtocol.CallResult>(json)
        return pick(back)
    }

    private val movieResult
        get() = api.newMovieSearchResponse("Dune", "https://example.com/dune") {
            year = 2021
            posterUrl = "https://example.com/p.jpg"
            score = Score.from10(8)
        }

    @Test
    fun searchResults() {
        val items = listOf(
            movieResult,
            api.newAnimeSearchResponse("Frieren", "https://example.com/frieren") { year = 2023 },
        )
        val back = roundTrip(
            SandboxProtocol.CallResult(search = SandboxProtocol.SearchResult(items, true))
        ) { it.search }
        assertNotNull(back)
        assertEquals(items, back!!.items)
        assertTrue(back.hasNext)
    }

    @Test
    fun homePage() {
        val home = newHomePageResponse("Trending", listOf(movieResult), true)
        val back = roundTrip(SandboxProtocol.CallResult(home = home)) { it.home }
        assertEquals(home, back)
    }

    @Test
    fun movieLoad() = runBlocking {
        val load = api.newMovieLoadResponse("Dune", "https://example.com/dune", TvType.Movie, "data-1") {
            year = 2021
            plot = "Sand"
            tags = listOf("Sci-fi")
            score = Score.from10(8)
            recommendations = listOf(movieResult)
        }
        val back = roundTrip(SandboxProtocol.CallResult(load = load)) { it.load }
        assertTrue(back is MovieLoadResponse)
        assertEquals(load, back)
    }

    @Test
    fun seriesLoad() = runBlocking {
        val episodes = listOf(
            api.newEpisode("ep-1", { season = 1; episode = 1; name = "One" }),
            api.newEpisode("ep-2", { season = 1; episode = 2 }),
        )
        val load = api.newTvSeriesLoadResponse("Show", "https://example.com/show", TvType.TvSeries, episodes) {
            year = 2020
        }
        val back = roundTrip(SandboxProtocol.CallResult(load = load)) { it.load }
        assertTrue(back is TvSeriesLoadResponse)
        assertEquals(load, back)
    }

    @Test
    fun animeLoad() = runBlocking {
        val load = api.newAnimeLoadResponse("Frieren", "https://example.com/frieren", TvType.Anime) {
            addEpisodes(DubStatus.Subbed, listOf(api.newEpisode("sub-1", { episode = 1 })))
            addEpisodes(DubStatus.Dubbed, listOf(api.newEpisode("dub-1", { episode = 1 })))
        }
        val back = roundTrip(SandboxProtocol.CallResult(load = load)) { it.load }
        assertTrue(back is AnimeLoadResponse)
        assertEquals(load, back)
    }

    @Test
    fun link() = runBlocking {
        val link = newExtractorLink("Source", "Server 1", "https://cdn.example.com/v.m3u8", ExtractorLinkType.M3U8) {
            referer = "https://example.com/"
            quality = Qualities.P1080.value
            headers = mapOf("Origin" to "https://example.com")
        }
        val json = SandboxProtocol.write(SandboxProtocol.LinkMessage(link))
        val back = SandboxProtocol.read<SandboxProtocol.LinkMessage>(json).link
        assertEquals(link.url, back.url)
        assertEquals(link.name, back.name)
        assertEquals(link.source, back.source)
        assertEquals(link.referer, back.referer)
        assertEquals(link.quality, back.quality)
        assertEquals(link.headers, back.headers)
        assertEquals(link.type, back.type)
    }

    @Test
    fun unknownClassesAreRefused() {
        // A type name outside the app must never be created from sandbox data
        val evil = """{"load":{"@sbx":"java.net.URL","value":"http://x"}}"""
        val failed = try {
            SandboxProtocol.read<SandboxProtocol.CallResult>(evil)
            false
        } catch (e: Exception) {
            true
        }
        assertTrue(failed)
    }

    @Test
    fun blocksLocalNetwork() {
        assertTrue(SandboxNetwork.isBlockedHost("localhost"))
        assertTrue(SandboxNetwork.isBlockedHost("127.0.0.1"))
        assertTrue(SandboxNetwork.isBlockedHost("192.168.1.1"))
        assertTrue(SandboxNetwork.isBlockedHost("10.0.0.5"))
        assertTrue(SandboxNetwork.isBlockedHost("::1"))
        assertTrue(!SandboxNetwork.isBlockedHost("example.com"))
        assertTrue(!SandboxNetwork.isBlockedHost("8.8.8.8"))
    }
}
