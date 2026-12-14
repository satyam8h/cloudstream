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

    @Test
    fun blocksNumberTricksAndOddRanges() {
        assertTrue(LocalNetworkGuard.isBlockedHost("2130706433"))
        assertTrue(LocalNetworkGuard.isBlockedHost("0x7f.1"))
        assertTrue(LocalNetworkGuard.isBlockedHost("0177.0.0.1"))
        assertTrue(LocalNetworkGuard.isBlockedHost("router.lan"))
        assertTrue(LocalNetworkGuard.isBlockedHost("[::ffff:192.168.0.1]"))
        assertTrue(LocalNetworkGuard.isBlockedHost("fe80::1"))
        assertTrue(LocalNetworkGuard.isBlockedHost("172.20.0.1"))
        assertTrue(LocalNetworkGuard.isBlockedHost("100.64.0.1"))
        assertTrue(!LocalNetworkGuard.isBlockedHost("cdn1.example.com"))
        assertTrue(!LocalNetworkGuard.isBlockedHost("1.1.1.1"))
    }

    @Test
    fun unsafeAddressesAreRecognised() {
        assertTrue(LocalNetworkGuard.isUnsafeUrl("http://192.168.1.1/reboot"))
        assertTrue(LocalNetworkGuard.isUnsafeUrl("HTTPS://localhost:8080/x"))
        assertTrue(LocalNetworkGuard.isUnsafeUrl("file:///data/data/com.lagradost.cloudstream3/shared_prefs/x.xml"))
        assertTrue(LocalNetworkGuard.isUnsafeUrl("content://com.android.contacts/contacts"))
        assertTrue(LocalNetworkGuard.isUnsafeUrl("intent://scan/#Intent;scheme=zxing;end"))
        assertTrue(LocalNetworkGuard.isUnsafeUrl("javascript:alert(1)"))
        assertTrue(LocalNetworkGuard.isUnsafeUrl("http:\\\\127.0.0.1\\x"))
        assertTrue(LocalNetworkGuard.isUnsafeUrl("ws://10.0.0.2/socket"))
        assertTrue(!LocalNetworkGuard.isUnsafeUrl("https://cdn.example.com/v.m3u8"))
        assertTrue(!LocalNetworkGuard.isUnsafeUrl("magnet:?xt=urn:btih:abc"))
        assertTrue(!LocalNetworkGuard.isUnsafeUrl("data:image/png;base64,AAAA"))
        assertTrue(!LocalNetworkGuard.isUnsafeUrl("Episode 1: The start"))
        assertTrue(!LocalNetworkGuard.isUnsafeUrl("{\"id\":5,\"url\":\"/watch/5\"}"))
    }

    @Test
    fun unsafeLinksAreWiped() = runBlocking {
        val link = newExtractorLink("Source", "Server 1", "http://192.168.0.1/admin", ExtractorLinkType.VIDEO) {
            referer = "https://example.com/"
        }
        val json = SandboxProtocol.write(SandboxProtocol.LinkMessage(link))
        val back = SandboxProtocol.readUntrusted<SandboxProtocol.LinkMessage>(json).link
        assertEquals("", back.url)
        assertEquals("https://example.com/", back.referer)

        val sub = SandboxProtocol.write(SandboxProtocol.SubtitleMessage("en", "file:///sdcard/x.srt", null))
        assertEquals("", SandboxProtocol.readUntrusted<SandboxProtocol.SubtitleMessage>(sub).url)
    }

    @Test
    fun unsafePostersAreWipedButResultsKept() {
        val result = SandboxProtocol.CallResult(searchList = listOf(
            api.newMovieSearchResponse("Film", "https://example.com/film", TvType.Movie) {
                posterUrl = "http://localhost/poster.jpg"
            }
        ))
        val back = SandboxProtocol.readUntrusted<SandboxProtocol.CallResult>(SandboxProtocol.write(result))
        val item = back.searchList!!.single()
        assertEquals("Film", item.name)
        assertEquals("https://example.com/film", item.url)
        assertTrue(item.posterUrl.isNullOrEmpty())
    }

    @Test
    fun appInternalTypesAreRefused() {
        // Real app types, but not ones an extension may create
        val names = listOf(
            "com.lagradost.cloudstream3.utils.DataStoreHelper\$ResumeWatchingResult",
            "com.lagradost.cloudstream3.syncproviders.SyncAPI\$LibraryItem",
        )
        for (name in names) {
            val evil = """{"searchList":[{"@sbx":"$name","name":"x","url":"y","apiName":"z"}]}"""
            val failed = try {
                SandboxProtocol.readUntrusted<SandboxProtocol.CallResult>(evil)
                false
            } catch (e: Exception) {
                true
            }
            assertTrue(name, failed)
        }
    }

    @Test
    fun resultsCantClaimAnotherProvider() {
        val result = SandboxProtocol.CallResult(searchList = listOf(
            api.newMovieSearchResponse("Film", "https://example.com/film", TvType.Movie)
        ))
        val json = SandboxProtocol.write(result).replace("TestProvider", "SomeOtherProvider")
        val back = SandboxProtocol.readUntrusted<SandboxProtocol.CallResult>(json, ownerApi = "TestProvider")
        assertEquals("TestProvider", back.searchList!!.single().apiName)
    }

    @Test
    fun wrappedIpv4AddressesAreChecked() {
        assertTrue(LocalNetworkGuard.isBlockedHost("2002:c0a8:0101::1")) // 6to4 of 192.168.1.1
        assertTrue(LocalNetworkGuard.isBlockedHost("64:ff9b::c0a8:101")) // NAT64 of 192.168.1.1
        assertTrue(LocalNetworkGuard.isBlockedHost("::127.0.0.1"))
        assertTrue(!LocalNetworkGuard.isBlockedHost("2606:4700:4700::1111"))
    }
}
