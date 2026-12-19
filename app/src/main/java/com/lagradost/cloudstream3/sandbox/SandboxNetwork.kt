package com.lagradost.cloudstream3.sandbox

import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.util.Log
import com.lagradost.cloudstream3.app
import okhttp3.CookieJar
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

/**
 * App side. The sandbox's only way to the internet.
 *
 * Rules:
 * - Only http and https.
 * - Nothing on your home network or this phone (router, other devices, local servers), checked
 *   for the first request, every redirect and every DNS answer.
 * - No shared cookies or cache, so an extension can't ride on the user's logins.
 * - The extension never sees the connection itself, only the response.
 */
class SandboxNetwork : INetwork.Stub() {
    companion object {
        private const val TAG = "SandboxNet"

        private val methodsWithBody = setOf("POST", "PUT", "PATCH", "PROPPATCH", "REPORT")

        /** At most this many requests wait for an answer at once, so the app keeps message threads free */
        private const val MAX_PARALLEL = 8

        /** One request, body included, may take at most this long */
        private const val CALL_TIMEOUT_SECONDS = 90L

        fun isLocalNetwork(address: InetAddress): Boolean = LocalNetworkGuard.isLocalNetwork(address)
        fun isBlockedHost(host: String): Boolean = LocalNetworkGuard.isBlockedHost(host)
    }

    private val slots = Semaphore(MAX_PARALLEL)
    private val bodyCopier = Executors.newFixedThreadPool(32)
    private val watchdog = Executors.newSingleThreadScheduledExecutor()

    private val client: OkHttpClient by lazy {
        val base = app.baseClient
        val baseDns = base.dns
        base.newBuilder()
            // No shared cookies or cached pages: an extension only sees what it asked for itself
            .cookieJar(CookieJar.NO_COOKIES)
            .cache(null)
            // A phone or Wi-Fi proxy would look names up itself, past the home-network check
            .proxy(Proxy.NO_PROXY)
            .callTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            // DNS answers that point into the local network are dropped
            .dns(LocalNetworkGuard.dns(baseDns))
            // Every hop, redirects included, is checked again before any data is sent
            .addNetworkInterceptor(LocalNetworkGuard.networkInterceptor)
            .build()
    }

    private fun fail(meta: Bundle, message: String, kind: String = "io"): ParcelFileDescriptor? {
        SandboxDiagnostics.add("net", "Request failed ($kind): $message")
        meta.putString(SandboxProtocol.NET_ERROR, message)
        meta.putString(SandboxProtocol.NET_ERROR_KIND, kind)
        return null
    }

    override fun execute(request: Bundle, meta: Bundle): ParcelFileDescriptor? {
        // Too many requests at once: refuse instead of tying up the app
        if (!slots.tryAcquire(2, TimeUnit.SECONDS)) return fail(meta, "Too many requests at once", "timeout")
        return try {
            doExecute(request, meta)
        } catch (e: SocketTimeoutException) {
            fail(meta, e.message ?: "timeout", "timeout")
        } catch (e: UnknownHostException) {
            fail(meta, e.message ?: "unknown host", "host")
        } catch (t: Throwable) {
            fail(meta, "${t.javaClass.simpleName}: ${t.message}")
        } finally {
            slots.release()
        }
    }

    private fun doExecute(request: Bundle, meta: Bundle): ParcelFileDescriptor? {
        val url = request.getString(SandboxProtocol.NET_URL)?.toHttpUrlOrNull()
            ?: return fail(meta, "Only http and https are allowed")
        if (isBlockedHost(url.host)) {
            Log.w(TAG, "Blocked an extension request to ${url.host}")
            return fail(meta, "Blocked local address ${url.host}")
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

        val response = client.newCall(builder.build()).execute()
        try {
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
        } catch (t: Throwable) {
            response.close()
            throw t
        }

        val (read, write) = ParcelFileDescriptor.createPipe()
        // If the sandbox stops reading, the pipe is closed after the time limit so nothing hangs
        val stop = watchdog.schedule({
            try {
                write.close()
            } catch (_: Throwable) {
            }
            response.close()
        }, CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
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
        return read
    }
}
