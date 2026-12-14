package com.lagradost.cloudstream3.ui.player

import android.util.Log
import com.lagradost.cloudstream3.APIHolder.getApiFromNameNull
import com.lagradost.cloudstream3.AnimeLoadResponse
import com.lagradost.cloudstream3.AnimeSearchResponse
import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.LiveStreamLoadResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MovieLoadResponse
import com.lagradost.cloudstream3.MovieSearchResponse
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TvSeriesLoadResponse
import com.lagradost.cloudstream3.TvSeriesSearchResponse
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.isMovieType
import com.lagradost.cloudstream3.mvvm.Resource
import com.lagradost.cloudstream3.mvvm.logError
import com.lagradost.cloudstream3.ui.APIRepository
import com.lagradost.cloudstream3.ui.result.ResultEpisode
import com.lagradost.cloudstream3.utils.ExtractorLink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Smart links: finds the same movie or episode in the user's other extensions and loads their
 * links too, so the user does not have to switch extensions by hand.
 *
 * Matching is strict on purpose (same name after cleanup, same kind of title, year within one,
 * same season and episode), because a wrong match would play the wrong video.
 */
object OtherSourceFinder {
    private const val TAG = "OtherSources"

    /** Extensions the user allows, set by the player from their language and media settings.
     * Empty means the feature is off. */
    @Volatile
    var enabledApis: List<String> = emptyList()

    /** Most extensions asked at once, to keep it light on data and battery */
    private const val MAX_PROVIDERS = 10

    /** Longest time for one extension to search, load the title and find links */
    private const val PER_PROVIDER_TIMEOUT_MS = 45_000L

    private val nonWord = Regex("[^\\p{L}\\p{N}]+")
    private val trailingYear = Regex("\\s(19|20)\\d\\d$")

    private fun normalize(name: String): String =
        name.lowercase().replace("&", " and ").replace(nonWord, " ").trim()
            .replace(trailingYear, "").trim()

    private fun SearchResponse.yearOrNull(): Int? = when (this) {
        is MovieSearchResponse -> year
        is TvSeriesSearchResponse -> year
        is AnimeSearchResponse -> year
        else -> null
    }

    private fun sameKind(a: TvType?, b: TvType): Boolean =
        a == null || a.isMovieType() == b.isMovieType()

    private fun canSearch(api: MainAPI, type: TvType): Boolean =
        api.supportedTypes.any { it.isMovieType() == type.isMovieType() && it != TvType.Live }

    private fun isMatch(result: SearchResponse, page: LoadResponse, type: TvType): Boolean {
        if (normalize(result.name) != normalize(page.name)) return false
        if (!sameKind(result.type, type)) return false
        val a = result.yearOrNull()
        val b = page.year
        return a == null || b == null || kotlin.math.abs(a - b) <= 1
    }

    private fun sameSeason(wanted: Int?, found: Int?): Boolean {
        val w = wanted ?: 1
        val f = found ?: 1
        return w == f
    }

    private fun findEpisode(episodes: List<Episode>, target: ResultEpisode): Episode? =
        episodes.firstOrNull { it.episode == target.episode && sameSeason(target.season, it.season) }

    /** Gets the link data for the wanted movie or episode from another extension's page */
    private fun dataFor(response: LoadResponse, target: ResultEpisode): String? {
        val isMovie = target.tvType.isMovieType()
        return when (response) {
            is MovieLoadResponse -> if (isMovie) response.dataUrl else null
            is LiveStreamLoadResponse -> null
            is TvSeriesLoadResponse -> if (isMovie) null else findEpisode(response.episodes, target)?.data
            is AnimeLoadResponse -> {
                // Prefer the dub/sub the user has active
                val active = APIRepository.dubStatusActive
                val lists = response.episodes.entries
                    .sortedBy { (status, _) -> if (active.contains(status)) 0 else 1 }
                    .map { it.value }
                if (isMovie) {
                    lists.firstOrNull { it.isNotEmpty() }?.firstOrNull()?.data
                } else {
                    lists.firstNotNullOfOrNull { findEpisode(it, target) }?.data
                }
            }

            else -> null
        }
    }

    private suspend fun loadFrom(
        api: MainAPI,
        page: LoadResponse,
        target: ResultEpisode,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit,
    ) {
        val repo = APIRepository(api)
        val search = repo.search(page.name, 1) as? Resource.Success ?: return
        val match = search.value.items.firstOrNull { isMatch(it, page, target.tvType) } ?: return
        val loaded = repo.load(match.url) as? Resource.Success ?: return
        val data = dataFor(loaded.value, target) ?: return
        Log.d(TAG, "Found ${page.name} on ${api.name}")
        repo.loadLinks(data, isCasting, subtitleCallback, callback)
    }

    /** Loads links for [target] from the user's other extensions, in parallel */
    suspend fun loadOtherLinks(
        page: LoadResponse,
        target: ResultEpisode,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit,
    ) {
        val names = enabledApis
        if (names.isEmpty()) return
        // Live TV cannot be matched safely
        if (target.tvType == TvType.Live || target.tvType == TvType.NSFW) return

        val providers = names.asSequence()
            .filter { it != target.apiName }
            .mapNotNull { getApiFromNameNull(it) }
            .filter { canSearch(it, target.tvType) }
            .take(MAX_PROVIDERS)
            .toList()
        if (providers.isEmpty()) return

        coroutineScope {
            providers.map { api ->
                launch {
                    try {
                        withTimeoutOrNull(PER_PROVIDER_TIMEOUT_MS) {
                            loadFrom(api, page, target, isCasting, subtitleCallback, callback)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (t: Throwable) {
                        logError(t)
                    }
                }
            }.joinAll()
        }
    }
}
