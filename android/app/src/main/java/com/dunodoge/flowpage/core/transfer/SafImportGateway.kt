package com.dunodoge.flowpage.core.transfer

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.ImportRequest
import com.dunodoge.flowpage.core.contracts.TransferFileFormat
import com.dunodoge.flowpage.core.model.AppErrorCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.UUID

/**
 * Centralised, disclosed import limits (design D18). These constants are the single source of truth
 * for the file-size and entity-count gate; the preview/too-large copy submits the same numbers.
 */
object ImportLimits {
    /** Maximum accepted import file size in bytes. */
    const val MAX_IMPORT_BYTES: Long = 10L * 1024L * 1024L

    /** Maximum accepted total entities (folders + tags + bookmarks) in one file. */
    const val MAX_IMPORT_ITEMS: Int = 20_000

    /** Bytes read from the head of a file for content sniffing. */
    const val SNIFF_BYTES: Int = 8 * 1024
}

/** A delivered import file copied into private storage plus its content-sniffed real format. */
data class ImportInput(
    val privatePath: String,
    val sizeBytes: Long,
    val displayName: String?,
    val format: TransferFileFormat,
    val sourceFingerprint: String,
)

/**
 * SAF input gateway (design D18). It reads ONLY the user-delivered URI within its grant window and
 * copies the content into a bounded private temp file, so a later cross-process preview never has to
 * re-read the (possibly expiring) URI. No full-storage permission is ever requested. [receive] rejects
 * an over-limit declared size before any copy and an over-limit stream before any parse.
 */
interface SafImportGateway {
    suspend fun receive(request: ImportRequest): AppResult<ImportInput>
}

/** Content-based format recognition: JSON by leading `{`/`[`, HTML by leading `<`. Never MIME/extension. */
object ImportFormatSniffer {

    fun sniff(head: ByteArray): TransferFileFormat? {
        val text = String(head, Charsets.UTF_8).removePrefix("\uFEFF").trimStart()
        if (text.isEmpty()) return null
        return when (text.first()) {
            '{', '[' -> TransferFileFormat.JSON
            '<' -> TransferFileFormat.HTML
            else -> null
        }
    }
}

/**
 * Android SAF implementation backed by [Context.contentResolver]. The delivered URI is provided lazily
 * by [uriProvider] so intent plumbing stays in the UI layer (task 9.5) and this gateway stays focused on
 * the bounded read + sniff.
 */
class AndroidSafImportGateway(
    context: Context,
    private val uriProvider: () -> Uri?,
) : SafImportGateway {

    private val resolver = context.applicationContext.contentResolver
    private val stagingDir = File(context.applicationContext.filesDir, "import-staging")

    override suspend fun receive(request: ImportRequest): AppResult<ImportInput> {
        if (request.sizeBytes > ImportLimits.MAX_IMPORT_BYTES) {
            return AppResult.Failure(AppError(AppErrorCode.IMPORT_TOO_LARGE))
        }
        // ContentResolver reading + temp-file copy + head sniff are blocking IO: run them off the caller
        // thread so a large delivered file can never block the UI thread (ANR).
        return withContext(Dispatchers.IO) { receiveBlocking(request) }
    }

    private fun receiveBlocking(request: ImportRequest): AppResult<ImportInput> {
        val uri = uriProvider() ?: return AppResult.Failure(AppError(AppErrorCode.IMPORT_UNSUPPORTED))
        if (!stagingDir.exists() && !stagingDir.mkdirs()) {
            return AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED))
        }
        // Bound staging growth: remove copies left over from previous imports before writing the new one,
        // so a cancelled/completed import never accumulates temp files (keeps at most the current copy).
        stagingDir.listFiles()?.forEach { stale -> runCatching { stale.delete() } }
        val displayName = queryDisplayName(uri)
        val target = File(stagingDir, "import-${UUID.randomUUID()}.tmp")
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        try {
            val input = resolver.openInputStream(uri)
                ?: return AppResult.Failure(AppError(AppErrorCode.IMPORT_UNSUPPORTED))
            input.use { source ->
                target.outputStream().use { sink ->
                    total = copyBounded(source, sink, digest)
                }
            }
        } catch (permission: SecurityException) {
            target.delete()
            return AppResult.Failure(AppError(AppErrorCode.PERMISSION_DENIED))
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            target.delete()
            throw cancel
        } catch (failure: Exception) {
            target.delete()
            return AppResult.Failure(AppError(AppErrorCode.IMPORT_UNSUPPORTED))
        }
        if (total > ImportLimits.MAX_IMPORT_BYTES) {
            target.delete()
            return AppResult.Failure(AppError(AppErrorCode.IMPORT_TOO_LARGE))
        }
        val format = ImportFormatSniffer.sniff(readHead(target, ImportLimits.SNIFF_BYTES))
        if (format == null) {
            target.delete()
            return AppResult.Failure(AppError(AppErrorCode.IMPORT_UNSUPPORTED))
        }
        val fingerprint = digest.digest().joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
        return AppResult.Success(ImportInput(target.absolutePath, total, displayName, format, fingerprint))
    }

    /** Copies up to one byte past the limit; a value past the limit tells the caller to reject. */
    private fun copyBounded(source: InputStream, sink: OutputStream, digest: MessageDigest): Long {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val read = source.read(buffer)
            if (read < 0) break
            total += read
            if (total > ImportLimits.MAX_IMPORT_BYTES) {
                return total
            }
            sink.write(buffer, 0, read)
            digest.update(buffer, 0, read)
        }
        return total
    }

    private fun readHead(file: File, maxBytes: Int): ByteArray = file.inputStream().use { input ->
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        var remaining = maxBytes
        while (remaining > 0) {
            val read = input.read(buffer, 0, minOf(buffer.size, remaining))
            if (read < 0) break
            out.write(buffer, 0, read)
            remaining -= read
        }
        out.toByteArray()
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment
}
