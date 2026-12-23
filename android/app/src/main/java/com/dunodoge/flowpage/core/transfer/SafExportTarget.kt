package com.dunodoge.flowpage.core.transfer

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.SafTarget
import com.dunodoge.flowpage.core.model.AppErrorCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Android [SafTarget] over a user-granted `content://` write URI (ACTION_CREATE_DOCUMENT, task 10.3).
 * The content is written through ContentResolver.openOutputStream and only reported successful after the
 * stream is fully flushed AND closed. A null stream (user cancelled / provider refused) maps to
 * [AppErrorCode.CANCELLED]; a permission failure maps to PERMISSION_DENIED; anything else to
 * LOCAL_WRITE_FAILED. No full-storage permission is ever required.
 */
class SafExportTarget(
    private val context: Context,
    private val uri: Uri,
) : SafTarget {

    override val displayName: String?
        get() = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()

    override suspend fun write(content: ByteArray): AppResult<Unit> = withContext(Dispatchers.IO) {
        try {
            val stream = context.contentResolver.openOutputStream(uri, "w")
                ?: return@withContext AppResult.Failure(AppError(AppErrorCode.CANCELLED))
            // use{} flushes on close; a thrown close/half-write surfaces as a failure below (never success).
            stream.use { output ->
                output.write(content)
                output.flush()
            }
            AppResult.Success(Unit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (permission: SecurityException) {
            AppResult.Failure(AppError(AppErrorCode.PERMISSION_DENIED))
        } catch (failure: Exception) {
            AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED))
        }
    }
}
