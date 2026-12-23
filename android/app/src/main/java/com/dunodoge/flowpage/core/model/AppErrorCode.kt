package com.dunodoge.flowpage.core.model

/**
 * Closed error category set shared by domain, snapshot and sync models (design 2.4 / D19).
 *
 * These are stable category codes only; the richer `AppResult` / `AppError` wrappers (retryable
 * flag, operation) live in the contracts layer, which reuses this enum. No raw exception message or
 * server response text may ever be represented here.
 */
enum class AppErrorCode {
    OFFLINE,
    NETWORK_INTERRUPTED,
    TIMEOUT,
    AUTHENTICATION_FAILED,
    PERMISSION_DENIED,
    CONDITION_CONFLICT,
    RATE_LIMITED,
    SERVICE_UNAVAILABLE,
    REMOTE_PROTOCOL_ERROR,
    UNSUPPORTED_SCHEMA,
    FOLDER_NAME_CONFLICT,
    FOLDER_CYCLE,
    TAG_NAME_CONFLICT,
    LOCAL_WRITE_FAILED,
    SNAPSHOT_MISSING,
    SNAPSHOT_CORRUPT,
    CREDENTIAL_UNAVAILABLE,
    CANCELLED,
    OPERATION_ID_CONFLICT,
    EXTERNAL_APP_MISSING,
    // ---- Import gate (design 4.5): typed, zero-write rejections surfaced from prepareImport ----
    // A future file version reuses [UNSUPPORTED_SCHEMA]; these cover the remaining distinct gates.
    IMPORT_UNSUPPORTED,
    IMPORT_TOO_LARGE,
    IMPORT_EMPTY,
    IMPORT_STRUCTURE_INVALID,
    IMPORT_ITEM_INVALID,
}