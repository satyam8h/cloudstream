package com.lagradost.cloudstream3.ui.player

import android.os.SystemClock
import android.util.Log
import com.lagradost.cloudstream3.APIHolder.getApiFromNameNull
import com.lagradost.cloudstream3.USER_AGENT
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkPlayList
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Smart links: tests a link in the background before it is shown, so dead links never
 * reach the player.
 *
 * It asks for the same thing the player would: the playlist, then the first few bytes of the
 * first video segment, with the same headers, user agent and provider interceptor. A link is
 * only marked [ProbeStatus.DEAD] on a clear failure (an error code, an HTML page instead of
 * video, a host that does not exist). Anything unclear is [ProbeStatus.UNKNOWN] and stays
 * visible, so a working link is never hidden by mistake.
 */
object LinkProbe {
    private const val TAG = "LinkProbe"

    enum class ProbeStatus { OK, DEAD, UNKNOWN }

    data class ProbeResult(
        val status: ProbeStatus,
        /** Time to get the first bytes of video, used to rank working links. */
        val latencyMs: Long,
        val reason: String,
    )

    /** Longest time one request may take. */
    private const val REQUEST_TIMEOUT_SECONDS = 8L

    /** Longest time a whole check may take, a slow link after this is UNKNOWN, not DEAD. */
    private const val PROBE_TIMEOUT_MS = 15_000L

    /** How many links are tested at the same time. */
    private val parallel = Semaphore(6)

    private const val OK_CACHE_MS = 5 * 60_000L
    private const val DEAD_CACHE_MS = 10 * 60_000L

    private data class Cached(val result: ProbeResult, val time: Long)

    private val cache = ConcurrentHashMap<String, Cached>()

    private const val MAX_PLAYLIST_BYTES = 512L * 1024L
    private const val SNIFF_BYTES = 1024L

    /** Types the checker knows how to test. Torrents and magnets are left alone. */
    fun canProbe(link: ExtractorLink): Boolean {
        if (link is ExtractorLinkPlayList) return false
        if (!link.url.startsWith("http", ignoreCase = true)) return false
        return when (link.type) {
            ExtractorLinkType.VIDEO, ExtractorLinkType.M3U8, ExtractorLinkType.DASH -> true
            else -> false
        }
    }

    suspend fun probe(link: ExtractorLink): ProbeResult {
        if (!canProbe(link)) return ProbeResult(ProbeStatus.UNKNOWN, Long.MAX_VALUE, "not testable")

        cache[link.url]?.let { cached ->
            val maxAge = if (cached.result.status == ProbeStatus.DEAD) DEAD_CACHE_MS else OK_CACHE_MS
            if (SystemClock.elapsedRealtime() - cached.time < maxAge) return cached.result
        }

        val result = parallel.withPermit {
            val start = SystemClock.elapsedRealtime()
            val status = withTimeoutOrNull(PROBE_TIMEOUT_MS) {
                try {
                    probeInner(link)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    classifyError(e)
                }
            } ?: (ProbeStatus.UNKNOWN to "timed out")
            ProbeResult(status.first, SystemClock.elapsedRealtime() - start, status.second)
        }

        Log.d(TAG, "${result.status} in ${result.latencyMs}ms (${result.reason}): ${link.name} ${link.url}")
        // Do not remember UNKNOWN, it may just have been a slow moment.
        if (result.status != ProbeStatus.UNKNOWN) {
            cache[link.url] = Cached(result, SystemClock.elapsedRealtime())
        }
        return result
    }

    private fun classifyError(e: Throwable): Pair<ProbeStatus, String> = when (e) {
        is UnknownHostException -> ProbeStatus.DEAD to "unknown host"
        is ConnectException -> ProbeStatus.DEAD to "connection refused"
        is SSLException -> ProbeStatus.UNKNOWN to "ssl: ${e.message}"
        // Includes SocketTimeoutException: slow, not proven dead
        is InterruptedIOException -> ProbeStatus.UNKNOWN to "slow"
        is IOException -> ProbeStatus.DEAD to "io: ${e.message}"
        else -> ProbeStatus.UNKNOWN to "error: ${e.message}"
    }

    private fun buildClient(link: ExtractorLink): OkHttpClient {
        val interceptor: Interceptor? = try {
            getApiFromNameNull(link.source)?.getVideoInterceptor(link)
        } catch (t: Throwable) {
            null
        }
        val builder = app.baseClient.newBuilder()
            .callTimeout(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .connectTimeout(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        if (interceptor != null) builder.addInterceptor(interceptor)
        return builder.build()
    }

    /** Same headers the player sends, see CS3IPlayer.createVideoSource */
    private fun requestFor(link: ExtractorLink, url: String, range: Boolean): Request {
        val userAgent = link.headers.entries.find {
            it.key.equals("User-Agent", ignoreCase = true)
        }?.value ?: USER_AGENT
        val builder = Request.Builder().url(url).header("User-Agent", userAgent)
        if (link.referer.isNotBlank()) builder.header("referer", link.referer)
        link.headers.forEach { (key, value) -> builder.header(key, value) }
        if (range) builder.header("Range", "bytes=0-${SNIFF_BYTES - 1}")
        return builder.build()
    }

    private suspend fun OkHttpClient.await(request: Request): Response =
        suspendCancellableCoroutine { cont ->
            val call = newCall(request)
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    if (cont.isActive) cont.resume(response) else response.close()
                }
            })
        }

    private fun looksLikeHtml(bytes: ByteArray): Boolean {
        val head = String(bytes, 0, minOf(bytes.size, 512), Charsets.ISO_8859_1)
            .trimStart('﻿', ' ', '\n', '\r', '\t').lowercase()
        return head.startsWith("<!doctype html") || head.startsWith("<html") ||
                (head.startsWith("<") && head.contains("<body"))
    }

    private fun statusFromCode(code: Int): Pair<ProbeStatus, String>? = when {
        code in 200..299 -> null
        code == 416 -> ProbeStatus.UNKNOWN to "range not supported"
        code == 429 -> ProbeStatus.UNKNOWN to "rate limited"
        code in 400..599 -> ProbeStatus.DEAD to "http $code"
        else -> ProbeStatus.UNKNOWN to "http $code"
    }

    private suspend fun probeInner(link: ExtractorLink): Pair<ProbeStatus, String> {
        val client = buildClient(link)
        return when (link.type) {
            ExtractorLinkType.M3U8 -> probeHls(client, link, link.url, depth = 0)
            ExtractorLinkType.DASH -> probeText(client, link, link.url) { text ->
                if (text.contains("<MPD", ignoreCase = true)) ProbeStatus.OK to "mpd"
                else ProbeStatus.UNKNOWN to "no MPD tag"
            }

            else -> probeBytes(client, link, link.url, what = "video")
        }
    }

    /** Fetches the first bytes of a file, used for direct video and HLS segments. */
    private suspend fun probeBytes(
        client: OkHttpClient,
        link: ExtractorLink,
        url: String,
        what: String,
    ): Pair<ProbeStatus, String> {
        client.await(requestFor(link, url, range = true)).use { response ->
            statusFromCode(response.code)?.let { return it }
            val bytes = response.peekBody(SNIFF_BYTES).bytes()
            if (bytes.isEmpty()) return ProbeStatus.DEAD to "empty $what"
            if (looksLikeHtml(bytes)) return ProbeStatus.DEAD to "html instead of $what"
            return ProbeStatus.OK to what
        }
    }

    private suspend fun probeText(
        client: OkHttpClient,
        link: ExtractorLink,
        url: String,
        check: (String) -> Pair<ProbeStatus, String>,
    ): Pair<ProbeStatus, String> {
        client.await(requestFor(link, url, range = false)).use { response ->
            statusFromCode(response.code)?.let { return it }
            val bytes = response.peekBody(MAX_PLAYLIST_BYTES).bytes()
            if (bytes.isEmpty()) return ProbeStatus.DEAD to "empty response"
            if (looksLikeHtml(bytes)) return ProbeStatus.DEAD to "html page"
            return check(String(bytes, Charsets.UTF_8))
        }
    }

    private fun resolve(base: String, ref: String): String? {
        val trimmed = ref.trim()
        if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) return trimmed
        return base.toHttpUrlOrNull()?.resolve(trimmed)?.toString()
    }

    private suspend fun probeHls(
        client: OkHttpClient,
        link: ExtractorLink,
        url: String,
        depth: Int,
    ): Pair<ProbeStatus, String> {
        var finalUrl = url
        val text: String
        client.await(requestFor(link, url, range = false)).use { response ->
            statusFromCode(response.code)?.let { return it }
            finalUrl = response.request.url.toString() // after redirects
            val bytes = response.peekBody(MAX_PLAYLIST_BYTES).bytes()
            if (bytes.isEmpty()) return ProbeStatus.DEAD to "empty playlist"
            if (looksLikeHtml(bytes)) return ProbeStatus.DEAD to "html instead of playlist"
            text = String(bytes, Charsets.UTF_8)
        }

        // Some providers serve playlists in their own format, those are not ours to judge
        if (!text.trimStart('﻿', ' ', '\n', '\r').startsWith("#EXTM3U")) {
            return ProbeStatus.UNKNOWN to "not a standard playlist"
        }

        val lines = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()

        // Master playlist: follow the first variant
        if (lines.any { it.startsWith("#EXT-X-STREAM-INF") }) {
            if (depth >= 2) return ProbeStatus.UNKNOWN to "nested playlists"
            val index = lines.indexOfFirst { it.startsWith("#EXT-X-STREAM-INF") }
            val variant = lines.drop(index + 1).firstOrNull { !it.startsWith("#") }
                ?: return ProbeStatus.DEAD to "master playlist without variants"
            val variantUrl = resolve(finalUrl, variant)
                ?: return ProbeStatus.UNKNOWN to "bad variant url"
            return probeHls(client, link, variantUrl, depth + 1)
        }

        val segment = lines.firstOrNull { !it.startsWith("#") }
        if (segment == null) {
            // Live streams may have no segments yet
            return if (lines.any { it.startsWith("#EXT-X-ENDLIST") }) {
                ProbeStatus.DEAD to "playlist has no segments"
            } else {
                ProbeStatus.UNKNOWN to "no segments yet"
            }
        }
        val segmentUrl = resolve(finalUrl, segment) ?: return ProbeStatus.UNKNOWN to "bad segment url"
        // Segments are often disguised as images, so only error codes and html count as dead
        return probeBytes(client, link, segmentUrl, what = "segment")
    }
}
