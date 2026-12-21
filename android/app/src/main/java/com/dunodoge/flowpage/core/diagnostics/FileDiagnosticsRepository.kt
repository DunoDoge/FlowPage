package com.dunodoge.flowpage.core.diagnostics

import android.content.Context
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.DiagnosticsRepository
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.SyncDiagnostic
import com.dunodoge.flowpage.core.model.SyncResultKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Bounded, local-only [DiagnosticsRepository] (design D20). Persists ONLY the four
 * [SyncDiagnostic] fields as newline-delimited JSON in a private file; oldest entries are evicted
 * beyond [capacity]. There is intentionally no upload/network path; reading and clearing work offline.
 */
class FileDiagnosticsRepository(
    private val file: File,
    private val capacity: Int = DEFAULT_CAPACITY,
) : DiagnosticsRepository {

    init {
        require(capacity > 0) { "capacity must be > 0: $capacity" }
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()
    private val state = MutableStateFlow(loadFromDisk())

    override suspend fun record(entry: SyncDiagnostic): AppResult<Unit> = withContext(Dispatchers.IO) {
        mutex.withLock {
            val updated = (listOf(entry) + state.value).take(capacity)
            persist(updated)
            state.value = updated
        }
        AppResult.Success(Unit)
    }

    override fun observe(): Flow<List<SyncDiagnostic>> = state.asStateFlow()

    override suspend fun clear(): AppResult<Unit> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching { if (file.exists()) file.delete() }
            state.value = emptyList()
        }
        AppResult.Success(Unit)
    }

    private fun loadFromDisk(): List<SyncDiagnostic> {
        if (!file.exists()) return emptyList()
        return runCatching {
            file.readLines()
                .filter { it.isNotBlank() }
                .mapNotNull { line -> runCatching { json.decodeFromString(RecordDto.serializer(), line) }.getOrNull() }
                .map { it.toModel() }
                .take(capacity)
        }.getOrDefault(emptyList())
    }

    private fun persist(entries: List<SyncDiagnostic>) {
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(entries.joinToString("\n") { json.encodeToString(RecordDto.serializer(), it.toDto()) })
        }
    }

    @Serializable
    private data class RecordDto(
        val result: String,
        val durationMillis: Long,
        val errorCategory: String?,
        val requestCount: Int,
    )

    private fun SyncDiagnostic.toDto(): RecordDto = RecordDto(
        result = result.name,
        durationMillis = durationMillis,
        errorCategory = errorCategory?.name,
        requestCount = requestCount,
    )

    private fun RecordDto.toModel(): SyncDiagnostic = SyncDiagnostic(
        result = runCatching { SyncResultKind.valueOf(result) }.getOrDefault(SyncResultKind.FAILED),
        durationMillis = durationMillis,
        errorCategory = errorCategory?.let { runCatching { AppErrorCode.valueOf(it) }.getOrNull() },
        requestCount = requestCount,
    )

    companion object {
        const val DEFAULT_CAPACITY: Int = 50
        const val FILE_NAME: String = "diagnostics.jsonl"

        fun create(context: Context): FileDiagnosticsRepository =
            FileDiagnosticsRepository(File(context.applicationContext.filesDir, FILE_NAME))
    }
}