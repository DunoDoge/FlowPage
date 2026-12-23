package com.dunodoge.flowpage.core.media

import android.content.Context
import coil3.ImageLoader
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import com.dunodoge.flowpage.core.contracts.MediaErrorKind
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.network.HttpOutcome
import com.dunodoge.flowpage.core.network.HttpRequest
import com.dunodoge.flowpage.core.network.HttpTransport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Production [ReaderImageLoader] (design D16 / R12-R14): downloads over the credential-free page
 * transport, stores bytes in the rebuildable [ReaderImageCache] and decodes through the single Coil
 * [ImageLoader]. A cached, decodable file is returned without any network request, so re-opening an
 * article or scrolling back never re-downloads. Only the visible-image gate in the UI decides whether
 * this is ever called.
 */
class CoilReaderImageLoader(
    private val context: Context,
    private val imageLoader: ImageLoader,
    private val transport: HttpTransport,
    private val cache: ReaderImageCache = ReaderImageCache(File(context.cacheDir, CACHE_DIR)),
) : ReaderImageLoader {

    override suspend fun load(url: String): ImageLoadResult {
        cache.cachedPathOrNull(url)?.let { return decode(File(it)) }
        return withContext(Dispatchers.IO) {
            when (val outcome = transport.execute(HttpRequest(method = "GET", url = url, headers = IMAGE_HEADERS))) {
                is HttpOutcome.Failure -> ImageLoadResult.Failed(mapFailure(outcome.code))
                is HttpOutcome.Response -> handleResponse(url, outcome)
            }
        }
    }

    private suspend fun handleResponse(url: String, outcome: HttpOutcome.Response): ImageLoadResult {
        val response = outcome.response
        if (response.status !in 200..299) return ImageLoadResult.Failed(mapStatus(response.status))
        if (response.body.isEmpty()) return ImageLoadResult.Failed(MediaErrorKind.NOT_FOUND)
        val decoded = decode(cache.store(url, response.body))
        // A file that cannot be decoded must not stay in the cache or it would poison every retry.
        if (decoded is ImageLoadResult.Failed) cache.delete(url)
        return decoded
    }

    private suspend fun decode(file: File): ImageLoadResult = try {
        when (imageLoader.execute(ImageRequest.Builder(context).data(file).build())) {
            is SuccessResult -> ImageLoadResult.Loaded(file.absolutePath)
            is ErrorResult -> ImageLoadResult.Failed(MediaErrorKind.DECODE_FAILED)
            else -> ImageLoadResult.Failed(MediaErrorKind.DECODE_FAILED)
        }
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        ImageLoadResult.Failed(MediaErrorKind.DECODE_FAILED)
    }

    private fun mapFailure(code: AppErrorCode): MediaErrorKind = when (code) {
        AppErrorCode.OFFLINE,
        AppErrorCode.NETWORK_INTERRUPTED,
        AppErrorCode.TIMEOUT,
        AppErrorCode.SERVICE_UNAVAILABLE,
        -> MediaErrorKind.OFFLINE

        else -> MediaErrorKind.DECODE_FAILED
    }

    private fun mapStatus(status: Int): MediaErrorKind = when {
        status == 404 || status == 410 -> MediaErrorKind.NOT_FOUND
        status in 400..499 -> MediaErrorKind.NOT_FOUND
        else -> MediaErrorKind.OFFLINE
    }

    private companion object {
        const val CACHE_DIR = "reader_images"
        val IMAGE_HEADERS = mapOf(
            "Accept" to "image/*",
            "User-Agent" to "Mozilla/5.0 (Linux; Android 14) FlowPageReader/1.0",
        )
    }
}