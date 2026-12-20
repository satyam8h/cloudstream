package com.lagradost.cloudstream3.sandbox

import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.util.Log
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.insecureApp
import okhttp3.Call
import okhttp3.Callback
import okhttp3.CookieJar
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.io.InterruptedIOException
import java.net.InetAddress
import java.net.Proxy
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * App side. The sandbox's only way to the internet.
 *
 * Rules:
 * - Only http and https.
 * - Nothing on your home network or this phone (router, other devices, local servers), checked
 *   for the first request, every redirect and every DNS answer.
 * - No shared cookies or cache, so an extension can't ride on the user's logins.
 * - The extension never sees the connection itself, only the response.
 *
 * Inside those rules a request is made the way the extension asked for it, as it would be
 * without the sandbox: redirects followed or not, its own time limits, and certificate checks
 * off when the extension turned them off for a site.
 *
 * Requests run on the app's normal web queue, like every other request in the app. No app
 * thread waits for a site to answer; the answer goes back to the sandbox through a callback.
 */
class SandboxNetwork : INetwork.Stub() {
    companion object {
        private const val TAG = "SandboxNet"

        private val methodsWithBody = setOf("POST", "PUT", "PATCH", "PROPPATCH", "REPORT")

        /** Requests from the sandbox that may be open at once; more is a runaway extension */
        private const val MAX_OPEN_REQUESTS = 128

        /** One request, body included, may take at most this long */
        const val CALL_TIMEOUT_MS = 90_000L

        /** Shortest time limit an extension may set for one step of a request */
        private const val MIN_TIMEOUT_MS = 1_000L

        fun isLocalNetwork(address: InetAddress): Boolean = LocalNetworkGuard.isLocalNetwork(address)
        fun isBlockedHost(host: String): Boolean = LocalNetworkGuard.isBlockedHost(host)

        /** The extension's time limit for one step, kept between 1 and 90 seconds. 0 means none, so 90. */
        fun stepTimeout(ms: Long): Long =
            if (ms <= 0L) CALL_TIMEOUT_MS else ms.coerceIn(MIN_TIMEOUT_MS, CALL_TIMEOUT_MS)
    }

    private val open = ConcurrentHashMap<String, Call>()
    private val openCount = AtomicInteger(0)
    private val bodyCopier = Executors.newCachedThreadPool()
    private val watchdog = Executors.newSingleThreadScheduledExecutor()

    /** The sandbox's version of one of the app's clients. Rebuilt when the app replaces it (DNS setting). */
    private class Guarded(val source: OkHttpClient, val client: OkHttpClient)

    @Volatile
    private var secure: Guarded? = null

    @Volatile
    private var insecure: Guarded? = null

    private fun guard(source: OkHttpClient): OkHttpClient {
        val baseDns = source.dns
        return source.newBuilder()
            // No shared cookies or cached pages: an extension only sees what it asked for itself
            .cookieJar(CookieJar.NO_COOKIES)
            .cache(null)
            // A phone or Wi-Fi proxy would look names up itself, past the home-network check
            .proxy(Proxy.NO_PROXY)
            // DNS answers that point into the local network are dropped
            .dns(LocalNetworkGuard.dns(baseDns))
            // Every hop, redirects included, is checked again before any data is sent
            .addNetworkInterceptor(LocalNetworkGuard.networkInterceptor)
            .build()
    }

    private fun clientFor(ignoreSsl: Boolean): OkHttpClient {
        val source = if (ignoreSsl) insecureApp.baseClient else app.baseClient
        val current = if (ignoreSsl) insecure else secure
        if (current != null && current.source === source) return current.client
        val fresh = Guarded(source, guard(source))
        if (ignoreSsl) insecure = fresh else secure = fresh
        return fresh.client
    }

    private fun answer(callback: INetworkCallback, meta: Bundle, body: ParcelFileDescriptor?) {
        try {
            callback.onResponse(meta, body)
        } catch (t: Throwable) {
            // The sandbox stopped; nothing is waiting any more
        } finally {
            // The sandbox got its own copy of the pipe end
            try {
                body?.close()
            } catch (_: Throwable) {
            }
        }
    }

    private fun fail(callback: INetworkCallback, message: String, kind: String = "io") {
        SandboxDiagnostics.add("net", "Request failed ($kind): $message")
        val meta = Bundle()
        meta.putString(SandboxProtocol.NET_ERROR, message)
        meta.putString(SandboxProtocol.NET_ERROR_KIND, kind)
        answer(callback, meta, null)
    }

    override fun cancel(requestId: String?) {
        if (requestId == null) return
        open.remove(requestId)?.cancel()
    }

    override fun execute(requestId: String?, request: Bundle?, callback: INetworkCallback?) {
        if (callback == null) return
        if (requestId == null || request == null) return fail(callback, "Empty request")
        if (openCount.incrementAndGet() > MAX_OPEN_REQUESTS) {
            openCount.decrementAndGet()
            return fail(callback, "Too many requests at once", "timeout")
        }
        val call = try {
            buildCall(request)
        } catch (t: Throwable) {
            openCount.decrementAndGet()
            return fail(callback, t.message ?: t.javaClass.simpleName)
        }
        open[requestId] = call
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                open.remove(requestId)
                openCount.decrementAndGet()
                when (e) {
                    is SocketTimeoutException -> fail(callback, e.message ?: "timeout", "timeout")
                    is UnknownHostException -> fail(callback, e.message ?: "unknown host", "host")
                    is InterruptedIOException -> fail(callback, e.message ?: "timeout", "timeout")
                    else -> fail(callback, "${e.javaClass.simpleName}: ${e.message}")
                }
            }

            override fun onResponse(call: Call, response: Response) {
                open.remove(requestId)
                openCount.decrementAndGet()
                try {
                    deliver(response, callback)
                } catch (t: Throwable) {
                    response.close()
                    fail(callback, "${t.javaClass.simpleName}: ${t.message}")
                }
            }
        })
    }

    private fun buildCall(request: Bundle): Call {
        val url = request.getString(SandboxProtocol.NET_URL)?.toHttpUrlOrNull()
            ?: throw IOException("Only http and https are allowed")
        if (isBlockedHost(url.host)) {
            Log.w(TAG, "Blocked an extension request to ${url.host}")
            throw IOException("Blocked local address ${url.host}")
        }

        val method = request.getString(SandboxProtocol.NET_METHOD) ?: "GET"
        val bodyBytes = request.getByteArray(SandboxProtocol.NET_BODY)
        val contentType = request.getString(SandboxProtocol.NET_CONTENT_TYPE)?.toMediaTypeOrNull()
        val body = when {
            bodyBytes != null -> bodyBytes.toRequestBody(contentType)
            method.uppercase() in methodsWithBody -> ByteArray(0).toRequestBody(contentType)
            else -> null
        }

        val builder = Request.Builder().url(url).method(method, body)
        val names = request.getStringArrayList(SandboxProtocol.NET_HEADER_NAMES).orEmpty()
        val values = request.getStringArrayList(SandboxProtocol.NET_HEADER_VALUES).orEmpty()
        names.zip(values).forEach { (name, value) ->
            try {
                builder.addHeader(name, value)
            } catch (e: IllegalArgumentException) {
                // skip headers OkHttp would reject anyway
            }
        }

        // The extension's own settings for this request. When one is missing, redirects are
        // followed and the app's normal limits apply.
        val ignoreSsl = request.getBoolean(SandboxProtocol.NET_IGNORE_SSL, false)
        val client = clientFor(ignoreSsl).newBuilder()
            .followRedirects(request.getBoolean(SandboxProtocol.NET_FOLLOW_REDIRECTS, true))
            .followSslRedirects(request.getBoolean(SandboxProtocol.NET_FOLLOW_SSL_REDIRECTS, true))
            .apply {
                if (request.containsKey(SandboxProtocol.NET_CONNECT_TIMEOUT_MS)) {
                    connectTimeout(stepTimeout(request.getLong(SandboxProtocol.NET_CONNECT_TIMEOUT_MS)), TimeUnit.MILLISECONDS)
                }
                if (request.containsKey(SandboxProtocol.NET_READ_TIMEOUT_MS)) {
                    readTimeout(stepTimeout(request.getLong(SandboxProtocol.NET_READ_TIMEOUT_MS)), TimeUnit.MILLISECONDS)
                }
                if (request.containsKey(SandboxProtocol.NET_WRITE_TIMEOUT_MS)) {
                    writeTimeout(stepTimeout(request.getLong(SandboxProtocol.NET_WRITE_TIMEOUT_MS)), TimeUnit.MILLISECONDS)
                }
            }
            .callTimeout(stepTimeout(request.getLong(SandboxProtocol.NET_CALL_TIMEOUT_MS, 0L)), TimeUnit.MILLISECONDS)
            .build()
        return client.newCall(builder.build())
    }

    private fun deliver(response: Response, callback: INetworkCallback) {
        val meta = Bundle()
        val headerNames = ArrayList<String>(response.headers.size)
        val headerValues = ArrayList<String>(response.headers.size)
        for (i in 0 until response.headers.size) {
            headerNames.add(response.headers.name(i))
            headerValues.add(response.headers.value(i))
        }
        meta.putInt(SandboxProtocol.NET_CODE, response.code)
        meta.putString(SandboxProtocol.NET_MESSAGE, response.message)
        meta.putString(SandboxProtocol.NET_PROTOCOL, response.protocol.toString())
        meta.putString(SandboxProtocol.NET_FINAL_URL, response.request.url.toString())
        meta.putStringArrayList(SandboxProtocol.NET_HEADER_NAMES, headerNames)
        meta.putStringArrayList(SandboxProtocol.NET_HEADER_VALUES, headerValues)
        response.body.contentType()?.let { meta.putString(SandboxProtocol.NET_CONTENT_TYPE, it.toString()) }
        meta.putLong(SandboxProtocol.NET_CONTENT_LENGTH, response.body.contentLength())

        val (read, write) = ParcelFileDescriptor.createPipe()
        // If the sandbox stops reading, the pipe is closed after the time limit so nothing hangs
        val stop = watchdog.schedule({
            try {
                write.close()
            } catch (_: Throwable) {
            }
            response.close()
        }, CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        bodyCopier.execute {
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(write).use { out ->
                    response.body.byteStream().use { input -> input.copyTo(out) }
                }
            } catch (e: IOException) {
                // The sandbox stopped reading, that is fine
            } finally {
                stop.cancel(false)
                response.close()
            }
        }
        answer(callback, meta, read)
    }
}
