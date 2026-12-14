package com.lagradost.cloudstream3.sandbox

import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import okhttp3.Headers
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.buffer
import okio.source
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * Sandbox side. Instead of opening a connection (the sandbox has no internet permission),
 * hands every request to the app and turns the app's answer back into a normal response.
 */
class SandboxNetInterceptor(private val network: () -> INetwork?) : Interceptor {
    private val queue = java.util.concurrent.Semaphore(6, true)

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val net = network() ?: throw IOException("Sandbox has no network")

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
        }

        val meta = Bundle()
        // The app answers at most 8 requests at a time; wait our turn here instead of failing
        queue.acquire()
        val pipe: ParcelFileDescriptor? = try {
            net.execute(bundle, meta)
        } catch (e: RemoteException) {
            throw IOException("App network bridge failed", e)
        } finally {
            queue.release()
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
}
