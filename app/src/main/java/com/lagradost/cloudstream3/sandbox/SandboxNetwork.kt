package com.lagradost.cloudstream3.sandbox

import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.util.Log
import com.lagradost.cloudstream3.app
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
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

        private val ipv4Literal = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")

        fun isLocalNetwork(address: InetAddress): Boolean {
            if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
                address.isSiteLocalAddress || address.isMulticastAddress
            ) return true
            val b = address.address
            if (b.size == 4) {
                val first = b[0].toInt() and 0xff
                val second = b[1].toInt() and 0xff
                if (first == 0) return true
                if (first == 100 && second in 64..127) return true // carrier-grade NAT
                if (first == 169 && second == 254) return true
                if (first == 198 && (second == 18 || second == 19)) return true // benchmarking
                if (first >= 224) return true
            } else if (b.size == 16) {
                val first = b[0].toInt() and 0xff
                if ((first and 0xfe) == 0xfc) return true // unique local
                val mapped = (0 until 10).all { b[it] == 0.toByte() } &&
                        b[10] == 0xff.toByte() && b[11] == 0xff.toByte()
                if (mapped) return isLocalNetwork(InetAddress.getByAddress(b.copyOfRange(12, 16)))
            }
            return false
        }

        fun isBlockedHost(host: String): Boolean {
            val lower = host.lowercase().trimEnd('.')
            if (lower == "localhost" || lower.endsWith(".localhost") || lower.endsWith(".local")) return true
            // IP written directly in the address: check it without any lookup
            if (ipv4Literal.matches(lower) || lower.contains(':')) {
                return try {
                    isLocalNetwork(InetAddress.getByName(lower))
                } catch (e: Exception) {
                    true
                }
            }
            return false
        }
    }

    private val bodyCopier = Executors.newCachedThreadPool()

    private val client: OkHttpClient by lazy {
        val base = app.baseClient
        val baseDns = base.dns
        base.newBuilder()
            // No shared cookies or cached pages: an extension only sees what it asked for itself
            .cookieJar(CookieJar.NO_COOKIES)
            .cache(null)
            // DNS answers that point into the local network are dropped
            .dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    val all = baseDns.lookup(hostname)
                    val safe = all.filterNot { isLocalNetwork(it) }
                    if (safe.isEmpty()) throw UnknownHostException("$hostname is on the local network")
                    return safe
                }
            })
            // Every hop, redirects included, is checked again before any data is sent
            .addNetworkInterceptor(Interceptor { chain ->
                val url = chain.request().url
                if (isBlockedHost(url.host)) throw IOException("Blocked local address ${url.host}")
                val route = chain.connection()?.route()
                val address = route?.socketAddress?.address
                if (route?.proxy?.type() == Proxy.Type.DIRECT && address != null && isLocalNetwork(address)) {
                    throw IOException("Blocked local address ${url.host}")
                }
                chain.proceed(chain.request())
            })
            .build()
    }

    private fun fail(meta: Bundle, message: String, kind: String = "io"): ParcelFileDescriptor? {
        meta.putString(SandboxProtocol.NET_ERROR, message)
        meta.putString(SandboxProtocol.NET_ERROR_KIND, kind)
        return null
    }

    override fun execute(request: Bundle, meta: Bundle): ParcelFileDescriptor? {
        return try {
            doExecute(request, meta)
        } catch (e: SocketTimeoutException) {
            fail(meta, e.message ?: "timeout", "timeout")
        } catch (e: UnknownHostException) {
            fail(meta, e.message ?: "unknown host", "host")
        } catch (t: Throwable) {
            fail(meta, "${t.javaClass.simpleName}: ${t.message}")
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
        bodyCopier.execute {
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(write).use { out ->
                    response.body.byteStream().use { input -> input.copyTo(out) }
                }
            } catch (e: IOException) {
                // The sandbox stopped reading, that is fine
            } finally {
                response.close()
            }
        }
        return read
    }
}
