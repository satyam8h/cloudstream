package com.lagradost.cloudstream3.sandbox

import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import okhttp3.Call
import okhttp3.Connection
import okhttp3.Headers
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.internal.connection.RealCall
import okio.Buffer
import okio.buffer
import okio.source
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Sandbox side. Instead of opening a connection (the sandbox has no internet permission),
 * hands every request to the app and turns the app's answer back into a normal response.
 *
 * Extensions build their clients from this one and add their own interceptors after it
 * (nicehttp's `interceptor =`, header or token interceptors, Cloudflare and web-view helpers),
 * and set their own redirect, time-limit and certificate options. Without the sandbox those
 * all take effect, so here they must too: the extension's later interceptors run first, and
 * its options go to the app with the request.
 */
class SandboxNetInterceptor(private val network: () -> INetwork?) : Interceptor {
    private companion object {
        /** Longest the sandbox waits for the app to answer, a little over the app's own limit */
        val WAIT_LIMIT_MS = SandboxNetwork.CALL_TIMEOUT_MS + 10_000L
        const val POLL_MS = 250L
    }

    /** What a client looks like with certificate checks on */
    private val defaultVerifier by lazy { OkHttpClient.Builder().build().hostnameVerifier }

    /** The extension's own settings for a request, taken from the client it used */
    private class Options(
        val followRedirects: Boolean,
        val followSslRedirects: Boolean,
        val ignoreSsl: Boolean,
        val callTimeoutMs: Long,
    )

    override fun intercept(chain: Interceptor.Chain): Response {
        val client = (chain.call() as? RealCall)?.client
        val later = client?.interceptors?.let { all ->
            val ours = all.indexOfFirst { it === this }
            if (ours >= 0) all.subList(ours + 1, all.size).toList() else emptyList()
        }.orEmpty()
        val options = Options(
            followRedirects = client?.followRedirects ?: true,
            followSslRedirects = client?.followSslRedirects ?: true,
            ignoreSsl = client != null && client.hostnameVerifier !== defaultVerifier,
            callTimeoutMs = client?.callTimeoutMillis?.toLong() ?: 0L,
        )
        return Rest(
            outer = chain,
            later = later,
            index = 0,
            request = chain.request(),
            options = options,
            connectMs = chain.connectTimeoutMillis(),
            readMs = chain.readTimeoutMillis(),
            writeMs = chain.writeTimeoutMillis(),
        ).proceed(chain.request())
    }

    /** Runs the extension's own interceptors that come after this one, then asks the app */
    private inner class Rest(
        private val outer: Interceptor.Chain,
        private val later: List<Interceptor>,
        private val index: Int,
        private val request: Request,
        private val options: Options,
        private val connectMs: Int,
        private val readMs: Int,
        private val writeMs: Int,
    ) : Interceptor.Chain {
        private fun copy(
            index: Int = this.index,
            request: Request = this.request,
            connectMs: Int = this.connectMs,
            readMs: Int = this.readMs,
            writeMs: Int = this.writeMs,
        ) = Rest(outer, later, index, request, options, connectMs, readMs, writeMs)

        override fun request(): Request = request
        override fun connection(): Connection? = null
        override fun call(): Call = outer.call()
        override fun connectTimeoutMillis(): Int = connectMs
        override fun readTimeoutMillis(): Int = readMs
        override fun writeTimeoutMillis(): Int = writeMs
        override fun withConnectTimeout(timeout: Int, unit: TimeUnit): Interceptor.Chain =
            copy(connectMs = unit.toMillis(timeout.toLong()).toInt())

        override fun withReadTimeout(timeout: Int, unit: TimeUnit): Interceptor.Chain =
            copy(readMs = unit.toMillis(timeout.toLong()).toInt())

        override fun withWriteTimeout(timeout: Int, unit: TimeUnit): Interceptor.Chain =
            copy(writeMs = unit.toMillis(timeout.toLong()).toInt())

        override fun proceed(request: Request): Response {
            if (index < later.size) {
                return later[index].intercept(copy(index = index + 1, request = request))
            }
            return send(request, outer.call(), options, connectMs, readMs, writeMs)
        }
    }

    private fun send(
        request: Request,
        call: Call,
        options: Options,
        connectMs: Int,
        readMs: Int,
        writeMs: Int,
    ): Response {
        val net = network() ?: throw IOException("Sandbox has no network")
        if (call.isCanceled()) throw IOException("Canceled")

        val names = ArrayList<String>(request.headers.size)
        val values = ArrayList<String>(request.headers.size)
        for (i in 0 until request.headers.size) {
            names.add(request.headers.name(i))
            values.add(request.headers.value(i))
        }

        val bundle = Bundle().apply {
            putString(SandboxProtocol.NET_URL, request.url.toString())
            putString(SandboxProtocol.NET_METHOD, request.method)
            putStringArrayList(SandboxProtocol.NET_HEADER_NAMES, names)
            putStringArrayList(SandboxProtocol.NET_HEADER_VALUES, values)
            request.body?.let { body ->
                body.contentType()?.let { putString(SandboxProtocol.NET_CONTENT_TYPE, it.toString()) }
                val buffer = Buffer()
                body.writeTo(buffer)
                if (buffer.size > SandboxProtocol.MAX_REQUEST_BODY) {
                    throw IOException("Request body too large for the sandbox")
                }
                putByteArray(SandboxProtocol.NET_BODY, buffer.readByteArray())
            }
            putBoolean(SandboxProtocol.NET_FOLLOW_REDIRECTS, options.followRedirects)
            putBoolean(SandboxProtocol.NET_FOLLOW_SSL_REDIRECTS, options.followSslRedirects)
            putBoolean(SandboxProtocol.NET_IGNORE_SSL, options.ignoreSsl)
            putLong(SandboxProtocol.NET_CONNECT_TIMEOUT_MS, connectMs.toLong())
            putLong(SandboxProtocol.NET_READ_TIMEOUT_MS, readMs.toLong())
            putLong(SandboxProtocol.NET_WRITE_TIMEOUT_MS, writeMs.toLong())
            putLong(SandboxProtocol.NET_CALL_TIMEOUT_MS, options.callTimeoutMs)
        }

        val answer = CompletableFuture<Pair<Bundle, ParcelFileDescriptor?>>()
        val callback = object : INetworkCallback.Stub() {
            override fun onResponse(meta: Bundle?, body: ParcelFileDescriptor?) {
                // Too late (given up already): close the body so the app stops sending it
                if (!answer.complete((meta ?: Bundle()) to body)) {
                    try {
                        body?.close()
                    } catch (_: Throwable) {
                    }
                }
            }
        }

        val id = UUID.randomUUID().toString()
        try {
            net.execute(id, bundle, callback)
        } catch (e: RemoteException) {
            throw IOException("App network bridge failed", e)
        }

        // Wait for the app, but stop as soon as the extension gives up on the request
        val started = System.currentTimeMillis()
        val (meta, pipe) = try {
            var result: Pair<Bundle, ParcelFileDescriptor?>? = null
            while (result == null) {
                try {
                    result = answer.get(POLL_MS, TimeUnit.MILLISECONDS)
                } catch (e: TimeoutException) {
                    if (call.isCanceled()) throw IOException("Canceled")
                    if (System.currentTimeMillis() - started > WAIT_LIMIT_MS) {
                        throw SocketTimeoutException("No answer from the app")
                    }
                }
            }
            result!!
        } catch (e: InterruptedException) {
            giveUp(net, id, answer)
            throw InterruptedIOException("Interrupted")
        } catch (e: ExecutionException) {
            giveUp(net, id, answer)
            throw IOException(e.cause)
        } catch (e: IOException) {
            giveUp(net, id, answer)
            throw e
        }

        meta.getString(SandboxProtocol.NET_ERROR)?.let { message ->
            pipe?.close()
            throw when (meta.getString(SandboxProtocol.NET_ERROR_KIND)) {
                "timeout" -> SocketTimeoutException(message)
                "host" -> UnknownHostException(message)
                else -> IOException(message)
            }
        }
        if (pipe == null) throw IOException("No response body from the app")

        val headers = Headers.Builder().apply {
            val responseNames = meta.getStringArrayList(SandboxProtocol.NET_HEADER_NAMES).orEmpty()
            val responseValues = meta.getStringArrayList(SandboxProtocol.NET_HEADER_VALUES).orEmpty()
            responseNames.zip(responseValues).forEach { (name, value) -> addUnsafeNonAscii(name, value) }
        }.build()

        val finalUrl = meta.getString(SandboxProtocol.NET_FINAL_URL) ?: request.url.toString()
        val contentType = meta.getString(SandboxProtocol.NET_CONTENT_TYPE)?.toMediaTypeOrNull()
        val contentLength = meta.getLong(SandboxProtocol.NET_CONTENT_LENGTH, -1L)
        val protocol = try {
            Protocol.get(meta.getString(SandboxProtocol.NET_PROTOCOL) ?: "http/1.1")
        } catch (e: IOException) {
            Protocol.HTTP_1_1
        }

        val body = ParcelFileDescriptor.AutoCloseInputStream(pipe).source().buffer()
            .asResponseBody(contentType, contentLength)

        return Response.Builder()
            .request(request.newBuilder().url(finalUrl).build())
            .protocol(protocol)
            .code(meta.getInt(SandboxProtocol.NET_CODE, 200))
            .message(meta.getString(SandboxProtocol.NET_MESSAGE) ?: "")
            .headers(headers)
            .body(body)
            .build()
    }

    /** Tells the app to stop a request nobody waits for, and frees an answer that came anyway */
    private fun giveUp(
        net: INetwork,
        id: String,
        answer: CompletableFuture<Pair<Bundle, ParcelFileDescriptor?>>,
    ) {
        try {
            net.cancel(id)
        } catch (_: Throwable) {
        }
        if (!answer.complete(Bundle() to null)) {
            try {
                answer.getNow(null)?.second?.close()
            } catch (_: Throwable) {
            }
        }
    }
}
