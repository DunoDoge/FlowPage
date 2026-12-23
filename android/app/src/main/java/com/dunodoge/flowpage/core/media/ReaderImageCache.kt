package com.dunodoge.flowpage.core.media

import java.io.File
import java.security.MessageDigest

/**
 * Rebuildable on-disk cache for reader images (design D16 / R13): one file per image URL under a dedicated
 * cache directory, keyed by the URL's SHA-256 so lookups are stable and collision-free. Losing the
 * directory only costs a re-download — it never holds anything that cannot be rebuilt.
 */
class ReaderImageCache(private val directory: File) {

    /** Absolute path of a non-empty cached file for [url], or null when it is not cached yet. */
    fun cachedPathOrNull(url: String): String? {
        val file = fileFor(url)
        return if (file.isFile && file.length() > 0L) file.absolutePath else null
    }

    /** Writes [bytes] for [url] atomically (temp file + rename) and returns the stored file. */
    fun store(url: String, bytes: ByteArray): File {
        directory.mkdirs()
        val target = fileFor(url)
        val temp = File(directory, "${target.name}.tmp")
        temp.writeBytes(bytes)
        if (!temp.renameTo(target)) {
            target.writeBytes(bytes)
            temp.delete()
        }
        return target
    }

    fun delete(url: String) {
        fileFor(url).delete()
    }

    fun fileFor(url: String): File = File(directory, sha256(url) + ".img")

    companion object {
        fun sha256(value: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }
    }
}