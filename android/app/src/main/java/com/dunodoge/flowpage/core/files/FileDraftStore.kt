package com.dunodoge.flowpage.core.files

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.DraftStore
import com.dunodoge.flowpage.core.contracts.IntakeDraft
import com.dunodoge.flowpage.core.contracts.IntakeDraftStatus
import com.dunodoge.flowpage.core.contracts.IntakeItem
import com.dunodoge.flowpage.core.contracts.IntakeSource
import com.dunodoge.flowpage.core.contracts.IntakeValidation
import com.dunodoge.flowpage.core.contracts.OperationKind
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.DraftId
import com.dunodoge.flowpage.core.model.IntakeItemId
import com.dunodoge.flowpage.core.model.NormalizedUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Private-file [DraftStore] (design D03 / task 4.1).
 *
 * A draft is NOT a collection fact: this store only ever touches its own private draft directory and
 * never writes a Bookmark, an outbox entry, an export or a diagnostic line. Every draft (including its
 * full raw text + ordered preview items) is serialized as one bounded JSON file under
 * `<filesDir>/intake_drafts/<draftId>.json`, so large "thousand-line" inputs live in private storage
 * while a caller only has to remember the `draftId` (design D22: SavedStateHandle keeps only the id).
 *
 * Boundedness: retention is capped by three independent guards enforced on every [save] —
 * - at most [maxDrafts] drafts are kept (oldest by last-write time are evicted);
 * - any draft older than [maxAgeMillis] is removed;
 * - a single encoded draft larger than [maxDraftBytes] is rejected with [AppErrorCode.LOCAL_WRITE_FAILED]
 *   instead of being written unboundedly.
 *
 * Writes are atomic (same-directory temp file -> fsync -> rename) so a crash mid-write never leaves a
 * half draft; [delete] removes the draft file plus any leftover temp files so cancelling a draft leaves
 * nothing behind.
 */
class FileDraftStore(
    private val filesDir: File,
    private val maxDrafts: Int = DEFAULT_MAX_DRAFTS,
    private val maxDraftBytes: Long = DEFAULT_MAX_DRAFT_BYTES,
    private val maxAgeMillis: Long = DEFAULT_MAX_AGE_MILLIS,
) : DraftStore {

    init {
        require(maxDrafts > 0) { "maxDrafts must be > 0: $maxDrafts" }
        require(maxDraftBytes > 0) { "maxDraftBytes must be > 0: $maxDraftBytes" }
        require(maxAgeMillis > 0) { "maxAgeMillis must be > 0: $maxAgeMillis" }
    }

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val mutex = Mutex()

    override suspend fun save(draft: IntakeDraft): AppResult<Unit> = withContext(Dispatchers.IO) {
        mutex.withLock {
            try {
                val dir = draftsDir()
                if (!dir.exists() && !dir.mkdirs()) return@withLock failed()
                val bytes = json
                    .encodeToString(DraftFileDto.serializer(), draft.toDto())
                    .toByteArray(Charsets.UTF_8)
                if (bytes.size.toLong() > maxDraftBytes) return@withLock failed()

                val target = File(dir, fileNameFor(draft.draftId))
                val temp = File(dir, "${target.name}$TEMP_INFIX${System.nanoTime()}")
                writeVerified(temp, bytes)

                val readBack = temp.readBytes()
                if (!readBack.contentEquals(bytes)) {
                    temp.delete()
                    return@withLock failed()
                }
                if (target.exists() && !target.delete()) {
                    temp.delete()
                    return@withLock failed()
                }
                if (!temp.renameTo(target)) {
                    temp.delete()
                    return@withLock failed()
                }
                prune(dir, keep = target)
                AppResult.Success(Unit)
            } catch (cause: IOException) {
                failed()
            } catch (cause: SecurityException) {
                failed()
            }
        }
    }

    override suspend fun load(draftId: DraftId): AppResult<IntakeDraft?> = withContext(Dispatchers.IO) {
        mutex.withLock {
            val file = fileFor(draftId)
            if (!file.exists()) return@withLock AppResult.Success(null)
            try {
                val dto = json.decodeFromString(DraftFileDto.serializer(), file.readText(Charsets.UTF_8))
                AppResult.Success(dto.toModel())
            } catch (cause: Exception) {
                // Never swallow coroutine cancellation; only treat genuine read/parse failures as an
                // absent draft. A draft is not a committed fact, so a corrupt file is cleaned up
                // rather than permanently blocking the intake pipeline.
                if (cause is kotlinx.coroutines.CancellationException) throw cause
                runCatching { file.delete() }
                AppResult.Success(null)
            }
        }
    }

    override suspend fun delete(draftId: DraftId): AppResult<Unit> = withContext(Dispatchers.IO) {
        mutex.withLock {
            try {
                val file = fileFor(draftId)
                if (file.exists()) file.delete()
                val name = fileNameFor(draftId)
                draftsDir().listFiles()?.forEach { leftover ->
                    if (leftover.name.startsWith("$name$TEMP_INFIX")) leftover.delete()
                }
                AppResult.Success(Unit)
            } catch (cause: SecurityException) {
                failed()
            }
        }
    }

    /** Evicts stale / over-capacity drafts (never the just-written [keep] file). */
    private fun prune(dir: File, keep: File) {
        val now = System.currentTimeMillis()
        val files = dir.listFiles { file -> file.isFile && file.name.endsWith(DRAFT_SUFFIX) }
            ?.toMutableList()
            ?: return
        files.removeAll { file ->
            val stale = file != keep && (now - file.lastModified()) > maxAgeMillis
            if (stale) file.delete()
            stale
        }
        files.sortByDescending { it.lastModified() }
        files.drop(maxDrafts).forEach { file -> if (file != keep) file.delete() }
    }

    private fun fileFor(draftId: DraftId): File = File(draftsDir(), fileNameFor(draftId))

    private fun draftsDir(): File = File(filesDir, DRAFTS_DIR)

    private fun writeVerified(target: File, content: ByteArray) {
        FileOutputStream(target).use { output ->
            output.write(content)
            output.flush()
            output.fd.sync()
        }
    }

    private fun <T> failed(): AppResult<T> =
        AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.UNKNOWN))

    // ---- serialization boundary ----------------------------------------------------------------
    // The frozen contracts are intentionally not annotated; these private DTOs are the on-disk
    // representation and map to/from the domain models with safe enum fallbacks.

    @Serializable
    private data class DraftFileDto(
        val schemaVersion: Int,
        val draftId: String,
        val source: String,
        val privatePath: String?,
        val createdAt: Long,
        val status: String,
        val items: List<ItemDto>,
    ) {
        @Serializable
        data class ItemDto(
            val itemId: String,
            val rawText: String,
            val candidateUrl: String?,
            val normalizedUrl: String?,
            val selected: Boolean,
            val validation: String,
            val existingBookmarkId: String? = null,
            val resultError: String? = null,
        )
    }

    private fun IntakeDraft.toDto(): DraftFileDto = DraftFileDto(
        schemaVersion = SCHEMA_VERSION,
        draftId = draftId.value,
        source = source.name,
        privatePath = privatePath,
        createdAt = createdAt,
        status = status.name,
        items = items.map { it.toDto() },
    )

    private fun IntakeItem.toDto(): DraftFileDto.ItemDto = DraftFileDto.ItemDto(
        itemId = itemId.value,
        rawText = rawText,
        candidateUrl = candidateUrl,
        normalizedUrl = normalizedUrl?.value,
        selected = selected,
        validation = validation.name,
        existingBookmarkId = existingBookmarkId?.value,
        resultError = resultError?.name,
    )

    private fun DraftFileDto.toModel(): IntakeDraft = IntakeDraft(
        draftId = DraftId(draftId),
        source = enumOrDefault(source, IntakeSource.MANUAL),
        privatePath = privatePath,
        items = items.map { it.toModel() },
        createdAt = createdAt,
        status = enumOrDefault(status, IntakeDraftStatus.READY),
    )

    private fun DraftFileDto.ItemDto.toModel(): IntakeItem = IntakeItem(
        itemId = IntakeItemId(itemId),
        rawText = rawText,
        candidateUrl = candidateUrl,
        normalizedUrl = normalizedUrl?.let { runCatching { NormalizedUrl.requireValid(it) }.getOrNull() },
        selected = selected,
        validation = enumOrDefault(validation, IntakeValidation.NO_SAFE_URL),
        existingBookmarkId = existingBookmarkId?.let { BookmarkId(it) },
        resultError = resultError?.let { enumOrDefault(it, AppErrorCode.LOCAL_WRITE_FAILED) },
    )

    private inline fun <reified T : Enum<T>> enumOrDefault(name: String, default: T): T =
        runCatching { enumValueOf<T>(name) }.getOrDefault(default)

    companion object {
        const val DRAFTS_DIR: String = "intake_drafts"
        private const val DRAFT_SUFFIX = ".json"
        private const val TEMP_INFIX = ".tmp-"
        private const val SCHEMA_VERSION = 1

        /** Default bound: a handful of in-flight drafts, each kept below the batch-input ceiling. */
        const val DEFAULT_MAX_DRAFTS: Int = 20
        const val DEFAULT_MAX_DRAFT_BYTES: Long = 8L * 1024L * 1024L
        const val DEFAULT_MAX_AGE_MILLIS: Long = 7L * 24L * 60L * 60L * 1000L

        /**
         * Relative path of a draft's private file within the files directory. `PrepareIntakeUseCase`
         * records this on [IntakeDraft.privatePath] so the draft object truthfully names its backing
         * file; it is also the single source of the naming convention used by this store.
         */
        fun relativePathFor(draftId: DraftId): String = "$DRAFTS_DIR/${fileNameFor(draftId)}"

        internal fun fileNameFor(draftId: DraftId): String {
            val raw = draftId.value
            val safe = raw.replace(UNSAFE_FILE_CHARS, "_")
            // Keep the id verbatim when it is already filesystem-safe (the normal UUID case); otherwise
            // disambiguate the sanitized form with a hash so distinct ids never collide on one file.
            return if (safe == raw) "$raw$DRAFT_SUFFIX" else "$safe-${raw.hashCode()}$DRAFT_SUFFIX"
        }

        private val UNSAFE_FILE_CHARS = Regex("[^A-Za-z0-9._-]")
    }
}