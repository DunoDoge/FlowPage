package com.dunodoge.flowpage.core.files

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.OperationKind
import com.dunodoge.flowpage.core.contracts.SnapshotError
import com.dunodoge.flowpage.core.contracts.SnapshotHandle
import com.dunodoge.flowpage.core.contracts.SnapshotStore
import com.dunodoge.flowpage.core.contracts.SnapshotWrite
import com.dunodoge.flowpage.core.database.ArticleSnapshotMetaDao
import com.dunodoge.flowpage.core.database.ArticleSnapshotMetaEntity
import com.dunodoge.flowpage.core.database.toModel
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.ArticleSnapshotMeta
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.SnapshotStatus
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID

/**
 * Private-file [SnapshotStore] (design D09 / task 8.1).
 *
 * Write order: same-directory temp file -> flush+fsync -> re-read verify (length + SHA-256) -> atomic
 * rename over the target -> commit the `article_snapshot_meta` row. A snapshot failure never touches
 * bookmark metadata (the write path only touches the snapshot table + files). [open] re-verifies the
 * file against the stored hash/byte count and downgrades to MISSING/CORRUPT without deleting data.
 *
 * File layout: `<filesDir>/snapshots/<bookmarkId>.txt`, temp: `<filesDir>/snapshots/<id>.tmp-<uuid>`.
 */
class RoomSnapshotStore internal constructor(
    private val dao: ArticleSnapshotMetaDao,
    private val filesDir: File,
    private val clock: () -> Long,
) : SnapshotStore {

    private fun snapshotsDir(): File = File(filesDir, SNAPSHOTS_DIR)

    private fun fileFor(relativePath: String): File = File(filesDir, relativePath)

    private fun relativePathFor(bookmarkId: BookmarkId): String = "$SNAPSHOTS_DIR/${bookmarkId.value}.txt"

    override suspend fun open(bookmarkId: BookmarkId): AppResult<SnapshotHandle> {
        val meta = dao.findById(bookmarkId.value)
            ?: return fail(AppErrorCode.SNAPSHOT_MISSING)
        return when (meta.status) {
            SnapshotStatus.MISSING -> fail(AppErrorCode.SNAPSHOT_MISSING)
            SnapshotStatus.CORRUPT -> fail(AppErrorCode.SNAPSHOT_CORRUPT)
            SnapshotStatus.AVAILABLE -> {
                val file = fileFor(meta.relativePath)
                if (!file.exists()) {
                    markUnreadableRow(meta, AppErrorCode.SNAPSHOT_MISSING)
                    return fail(AppErrorCode.SNAPSHOT_MISSING)
                }
                val bytes = runCatching { file.readBytes() }.getOrNull()
                if (bytes == null) {
                    markUnreadableRow(meta, AppErrorCode.SNAPSHOT_MISSING)
                    return fail(AppErrorCode.SNAPSHOT_MISSING)
                }
                if (bytes.size.toLong() != meta.byteCount || sha256Hex(bytes) != meta.contentHash) {
                    markUnreadableRow(meta, AppErrorCode.SNAPSHOT_CORRUPT)
                    return fail(AppErrorCode.SNAPSHOT_CORRUPT)
                }
                AppResult.Success(
                    SnapshotHandle(
                        bookmarkId = bookmarkId,
                        relativePath = meta.relativePath,
                        formatVersion = meta.formatVersion,
                        contentHash = meta.contentHash,
                        byteCount = meta.byteCount,
                    ),
                )
            }
        }
    }

    override suspend fun write(snapshot: SnapshotWrite): AppResult<ArticleSnapshotMeta> {
        val dir = snapshotsDir()
        if (!dir.exists() && !dir.mkdirs()) return fail(AppErrorCode.LOCAL_WRITE_FAILED)

        val relativePath = relativePathFor(snapshot.bookmarkId)
        val target = fileFor(relativePath)
        val temp = File(dir, "${snapshot.bookmarkId.value}.tmp-${UUID.randomUUID()}")
        return try {
            writeVerified(temp, snapshot.content)

            val readBack = temp.readBytes()
            if (!readBack.contentEquals(snapshot.content)) {
                temp.delete()
                return fail(AppErrorCode.LOCAL_WRITE_FAILED)
            }
            if (target.exists() && !target.delete()) {
                temp.delete()
                return fail(AppErrorCode.LOCAL_WRITE_FAILED)
            }
            if (!temp.renameTo(target)) {
                temp.delete()
                return fail(AppErrorCode.LOCAL_WRITE_FAILED)
            }

            val meta = ArticleSnapshotMetaEntity(
                bookmarkId = snapshot.bookmarkId.value,
                relativePath = relativePath,
                formatVersion = snapshot.formatVersion,
                contentHash = sha256Hex(readBack),
                byteCount = readBack.size.toLong(),
                localUpdatedAt = clock(),
                status = SnapshotStatus.AVAILABLE,
                lastError = null,
            )
            dao.upsert(meta)
            AppResult.Success(meta.toModel())
        } catch (cause: IOException) {
            temp.delete()
            fail(AppErrorCode.LOCAL_WRITE_FAILED)
        } catch (cause: SecurityException) {
            temp.delete()
            fail(AppErrorCode.LOCAL_WRITE_FAILED)
        }
    }

    override suspend fun markUnreadable(bookmarkId: BookmarkId, error: SnapshotError): AppResult<Unit> {
        val meta = dao.findById(bookmarkId.value) ?: return fail(AppErrorCode.SNAPSHOT_MISSING)
        val code = if (error == SnapshotError.CORRUPT) AppErrorCode.SNAPSHOT_CORRUPT else AppErrorCode.SNAPSHOT_MISSING
        markUnreadableRow(meta, code)
        return AppResult.Success(Unit)
    }

    override suspend fun remove(bookmarkId: BookmarkId): AppResult<Unit> {
        return try {
            dao.deleteById(bookmarkId.value)
            fileFor(relativePathFor(bookmarkId)).delete()
            // Clean up any leftover temp files for this bookmark.
            snapshotsDir().listFiles()?.forEach { file ->
                if (file.name.startsWith("${bookmarkId.value}.tmp-")) file.delete()
            }
            AppResult.Success(Unit)
        } catch (cause: SecurityException) {
            fail(AppErrorCode.LOCAL_WRITE_FAILED)
        }
    }

    override suspend fun reconcileOrphans(): AppResult<Unit> {
        removeOrphanFiles()
        return AppResult.Success(Unit)
    }

    /**
     * Deletes ALL committed snapshot metadata rows and body files under [snapshotsDir] (full-wipe
     * SNAPSHOTS scope, task 11.4). Unlike cache cleanup this intentionally removes committed bodies.
     */
    suspend fun clearAll(): AppResult<Unit> = try {
        dao.clearAll()
        val dir = snapshotsDir()
        // deleteRecursively 失败时只返回 false 不抛异常；目录存在但 listFiles() 为 null（不可读）也绝不视为成功。
        if (dir.exists()) {
            val children = dir.listFiles() ?: throw IOException("snapshot directory not listable")
            children.forEach { child ->
                if (!child.deleteRecursively()) {
                    throw IOException("snapshot entry not fully removed: ${child.name}")
                }
            }
            val remainingFiles = if (dir.exists()) dir.listFiles() else emptyArray<File>()
            if (remainingFiles == null || remainingFiles.isNotEmpty()) {
                throw IOException("snapshot directory not empty or listable after clearAll")
            }
        }
        AppResult.Success(Unit)
    } catch (cause: SecurityException) {
        fail(AppErrorCode.LOCAL_WRITE_FAILED)
    } catch (cause: IOException) {
        fail(AppErrorCode.LOCAL_WRITE_FAILED)
    }

    /** Deletes snapshot files that have no committed metadata row (and stale temp files); returns count. */
    suspend fun removeOrphanFiles(): Int {
        val dir = snapshotsDir()
        val files = dir.listFiles() ?: return 0
        val referenced = dao.all().map { it.relativePath }.toHashSet()
        var deleted = 0
        for (file in files) {
            if (!file.isFile) continue
            val isTemp = file.name.contains(".tmp-")
            val path = "$SNAPSHOTS_DIR/${file.name}"
            if (isTemp || path !in referenced) {
                if (file.delete()) deleted++
            }
        }
        return deleted
    }

    /**
     * Deletes leftover intermediate temp files in the snapshots dir (names containing `.tmp-` or ending in
     * `.tmp`). A committed `<id>.txt` body is NEVER matched, so cache cleanup can safely reclaim temp
     * residue without touching any snapshot body.
     */
    suspend fun removeTempFiles(): Int {
        val files = snapshotsDir().listFiles() ?: return 0
        var deleted = 0
        for (file in files) {
            val isTemp = file.isFile && (file.name.contains(".tmp-") || file.name.endsWith(".tmp"))
            if (isTemp && file.delete()) deleted++
        }
        return deleted
    }

    private fun writeVerified(target: File, content: ByteArray) {
        FileOutputStream(target).use { output ->
            output.write(content)
            output.flush()
            output.fd.sync()
        }
    }

    private suspend fun markUnreadableRow(meta: ArticleSnapshotMetaEntity, code: AppErrorCode) {
        val status = if (code == AppErrorCode.SNAPSHOT_CORRUPT) SnapshotStatus.CORRUPT else SnapshotStatus.MISSING
        dao.upsert(meta.copy(status = status, lastError = code, localUpdatedAt = clock()))
    }

    private fun <T> fail(code: AppErrorCode): AppResult<T> = AppResult.Failure(AppError(code, OperationKind.SNAPSHOT))

    private companion object {
        const val SNAPSHOTS_DIR = "snapshots"
    }
}

/** Stable, opaque content hash (SHA-256 hex) used for snapshot integrity + sync dedup. */
internal fun sha256Hex(bytes: ByteArray): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
    val builder = StringBuilder(digest.size * 2)
    for (byte in digest) {
        val value = byte.toInt() and 0xFF
        builder.append(HEX[value ushr 4]).append(HEX[value and 0x0F])
    }
    return builder.toString()
}

private const val HEX = "0123456789abcdef"