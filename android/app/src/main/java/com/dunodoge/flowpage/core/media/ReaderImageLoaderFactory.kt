package com.dunodoge.flowpage.core.media

import android.content.Context
import coil3.ImageLoader

/**
 * Builds the single Coil [ImageLoader] used by the reader image pipeline (task 8.1).
 *
 * The disk cache is deliberately NOT Coil's own cache: image bytes are stored by [ReaderImageCache] in a
 * rebuildable directory under the app cache dir, so this loader only needs decoding plus an in-memory
 * cache. Keeping one loader instance shares the memory cache across all image blocks.
 */
fun createReaderImageLoader(context: Context): ImageLoader = ImageLoader.Builder(context).build()