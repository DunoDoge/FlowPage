package com.dunodoge.flowpage.core.network

import com.dunodoge.flowpage.core.model.AppErrorCode
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlin.coroutines.resume

/**
 * Default [HttpTransport] over OkHttp (design D11). Guarantees: bounded connect/read timeouts,
 * streamed reading with a hard response-size cap, and a closed [HttpOutcome] in which no exception
 * message, URL or unbounded body ever escapes.
 */
class OkHttpTransport(
    private val client: OkHttpClient,
    private val maxResponseBytes: Long = 16L * 1024L * 1024L,
) : HttpTransport {

    override suspend fun execute(request: HttpRequest): HttpOutcome {
        val url = request.url.toHttpUrlOrNull()
            ?: return HttpOutcome.Failure(AppErrorCode.REMOTE_PROTOCOL_ERROR)
        val builder = Request.Builder().url(url)
        for ((name, value) in request.headers) {
            builder.header(name, value)
        }
        val body = request.body
        if (body != null) {
            builder.method(request.method, body.toRequestBody(request.contentType?.toMediaTypeOrNull()))
        } else {
            builder.method(request.method, null)
        }
        val httpRequest = builder.build()
        return suspendCancellableCoroutine { continuation ->
            val call = client.newCall(httpRequest)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) {
                        continuation.resume(HttpOutcome.Failure(mapIOException(e)))
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { resp ->
                        val result = readBounded(resp)
                        if (continuation.isActive) {
                            continuation.resume(result)
                        }
                    }
                }
            })
        }
    }

    private fun readBounded(response: Response): HttpOutcome {
        val declared = response.body?.contentLength() ?: -1L
        if (declared > maxResponseBytes) {
            return HttpOutcome.Failure(AppErrorCode.REMOTE_PROTOCOL_ERROR)
        }
        val headers = buildMap {
            for (name in response.headers.names()) {
                put(name.lowercase(), response.header(name).orEmpty())
            }
        }
        val body = response.body
            ?: return HttpOutcome.Response(HttpResponse(response.code, headers, ByteArray(0)))
        val bytes = try {
            body.byteStream().use { readLimited(it) }
        } catch (e: ResponseTooLargeException) {
            return HttpOutcome.Failure(AppErrorCode.REMOTE_PROTOCOL_ERROR)
        } catch (e: IOException) {
            return HttpOutcome.Failure(mapIOException(e))
        }
        return HttpOutcome.Response(HttpResponse(response.code, headers, bytes))
    }

    private fun readLimited(source: InputStream): ByteArray {
        val buffer = ByteArray(DEFAULT_BUFFER)
        val out = ByteArrayOutputStream()
        var total = 0L
        while (true) {
            val read = source.read(buffer)
            if (read < 0) break
            total += read
            if (total > maxResponseBytes) throw ResponseTooLargeException()
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private fun mapIOException(e: IOException): AppErrorCode = when (e) {
        is SocketTimeoutException -> AppErrorCode.TIMEOUT
        is InterruptedIOException -> AppErrorCode.TIMEOUT
        is UnknownHostException -> AppErrorCode.OFFLINE
        is ConnectException -> AppErrorCode.OFFLINE
        else -> AppErrorCode.NETWORK_INTERRUPTED
    }

    private class ResponseTooLargeException : IOException()

    companion object {
        private const val DEFAULT_BUFFER = 8 * 1024

        fun create(
            config: HttpTransportConfig,
            trustedOrigin: HttpUrl,
            logger: HttpLogger = HttpLogger.NONE,
        ): OkHttpTransport = OkHttpTransport(
            client = OkHttpClientFactory.create(config, trustedOrigin, logger),
            maxResponseBytes = config.maxResponseBytes,
        )

        /** Credential-free transport for public page fetches (redirects followed, response size capped). */
        fun createForPageFetch(
            config: HttpTransportConfig,
            logger: HttpLogger = HttpLogger.NONE,
        ): OkHttpTransport = OkHttpTransport(
            client = OkHttpClientFactory.createForPageFetch(config, logger),
            maxResponseBytes = config.maxResponseBytes,
        )
    }
}