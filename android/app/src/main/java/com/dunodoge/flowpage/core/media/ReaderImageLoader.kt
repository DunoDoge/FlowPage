package com.dunodoge.flowpage.core.media

import com.dunodoge.flowpage.core.contracts.MediaErrorKind

/** Outcome of loading one image through the local image pipeline. */
sealed interface ImageLoadResult {

    /** The image is cached locally and decodable; [model] is the displayable local file path. */
    data class Loaded(val model: String) : ImageLoadResult

    /** The image could not be produced; [kind] is the closed failure category the UI maps to copy. */
    data class Failed(val kind: MediaErrorKind) : ImageLoadResult
}

/**
 * Narrow image-pipeline port (design D16 / R12-R14).
 *
 * The production adapter downloads over the credential-free page transport, stores bytes in a
 * rebuildable cache directory and decodes through Coil; a test double can script every outcome. Callers
 * only invoke it for images that are actually visible and only while the reading image switch is on, so
 * this port never triggers a whole-article preload by itself.
 */
fun interface ReaderImageLoader {
    suspend fun load(url: String): ImageLoadResult
}