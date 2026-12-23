package com.dunodoge.flowpage.core.contracts

/**
 * Stable, user-safe error value (design 2.4 / D19).
 *
 * [code] is the closed [com.dunodoge.flowpage.core.model.AppErrorCode] category. This type NEVER
 * carries a raw exception message, HTTP response body, URL or credential: any human-readable text is
 * derived only from [code] via [userMessage]. UI must render [userMessage] (or its own mapping of
 * [code]) and must not surface transport/library exception text.
 *
 * [retryable] reflects the retry policy table in design 2.4 and is derived deterministically from
 * [code]; it is not a transport-library retry flag.
 */
data class AppError(
    val code: com.dunodoge.flowpage.core.model.AppErrorCode,
    val operation: OperationKind = OperationKind.UNKNOWN,
    val retryable: Boolean = retryableFor(code),
) {
    /** Stable, code-derived message. Never contains server/exception/URL/credential content. */
    val userMessage: String get() = stableMessageFor(code)

    companion object {
        fun of(code: com.dunodoge.flowpage.core.model.AppErrorCode, operation: OperationKind): AppError =
            AppError(code = code, operation = operation, retryable = retryableFor(code))
    }
}

/** Operations that can produce an [AppError]. Closed set tied to repository and sync entry points. */
enum class OperationKind {
    SAVE_BOOKMARK,
    UPDATE_BOOKMARK,
    MOVE_BOOKMARK,
    REPLACE_TAGS,
    SOFT_DELETE_BOOKMARK,
    RESTORE_BOOKMARK,
    PURGE_BOOKMARK,
    CREATE_FOLDER,
    RENAME_FOLDER,
    MOVE_FOLDER,
    SOFT_DELETE_FOLDER,
    RESTORE_FOLDER,
    CREATE_TAG,
    RENAME_TAG,
    MERGE_TAG,
    DELETE_TAG,
    SYNC,
    SNAPSHOT,
    CREDENTIAL,
    SETTINGS,
    UNKNOWN,
}

private fun retryableFor(code: com.dunodoge.flowpage.core.model.AppErrorCode): Boolean =
    when (code) {
        com.dunodoge.flowpage.core.model.AppErrorCode.OFFLINE,
        com.dunodoge.flowpage.core.model.AppErrorCode.NETWORK_INTERRUPTED,
        com.dunodoge.flowpage.core.model.AppErrorCode.TIMEOUT,
        com.dunodoge.flowpage.core.model.AppErrorCode.RATE_LIMITED,
        com.dunodoge.flowpage.core.model.AppErrorCode.SERVICE_UNAVAILABLE,
        -> true
        else -> false
    }

private fun stableMessageFor(code: com.dunodoge.flowpage.core.model.AppErrorCode): String =
    when (code) {
        com.dunodoge.flowpage.core.model.AppErrorCode.OFFLINE -> "当前离线，已显示本地内容。"
        com.dunodoge.flowpage.core.model.AppErrorCode.NETWORK_INTERRUPTED -> "网络中断，请稍后重试。"
        com.dunodoge.flowpage.core.model.AppErrorCode.TIMEOUT -> "请求超时，请稍后重试。"
        com.dunodoge.flowpage.core.model.AppErrorCode.AUTHENTICATION_FAILED -> "认证失败，请检查服务地址与账号。"
        com.dunodoge.flowpage.core.model.AppErrorCode.PERMISSION_DENIED -> "没有访问权限。"
        com.dunodoge.flowpage.core.model.AppErrorCode.CONDITION_CONFLICT -> "远端内容已变化，已按最新版本合并。"
        com.dunodoge.flowpage.core.model.AppErrorCode.RATE_LIMITED -> "请求过于频繁，已降低同步速度。"
        com.dunodoge.flowpage.core.model.AppErrorCode.SERVICE_UNAVAILABLE -> "服务暂时不可用，请稍后重试。"
        com.dunodoge.flowpage.core.model.AppErrorCode.REMOTE_PROTOCOL_ERROR -> "远端返回了无法识别的数据。"
        com.dunodoge.flowpage.core.model.AppErrorCode.UNSUPPORTED_SCHEMA -> "数据版本不受支持，已保留本地内容。"
        com.dunodoge.flowpage.core.model.AppErrorCode.FOLDER_NAME_CONFLICT -> "同一层级已存在同名文件夹。"
        com.dunodoge.flowpage.core.model.AppErrorCode.FOLDER_CYCLE -> "不能把文件夹移动到自身或其子文件夹内。"
        com.dunodoge.flowpage.core.model.AppErrorCode.TAG_NAME_CONFLICT -> "已存在同名标签。"
        com.dunodoge.flowpage.core.model.AppErrorCode.LOCAL_WRITE_FAILED -> "本地保存失败，请重试。"
        com.dunodoge.flowpage.core.model.AppErrorCode.SNAPSHOT_MISSING -> "正文快照缺失，可重新抓取。"
        com.dunodoge.flowpage.core.model.AppErrorCode.SNAPSHOT_CORRUPT -> "正文快照已损坏，可重新抓取。"
        com.dunodoge.flowpage.core.model.AppErrorCode.CREDENTIAL_UNAVAILABLE -> "凭据不可用，请重新连接。"
        com.dunodoge.flowpage.core.model.AppErrorCode.CANCELLED -> "操作已取消。"
        com.dunodoge.flowpage.core.model.AppErrorCode.OPERATION_ID_CONFLICT -> "重复的操作标识与请求不一致。"
        com.dunodoge.flowpage.core.model.AppErrorCode.EXTERNAL_APP_MISSING -> "未找到可打开该链接的应用。"
        com.dunodoge.flowpage.core.model.AppErrorCode.IMPORT_UNSUPPORTED -> "无法识别该文件格式，未导入任何内容。"
        com.dunodoge.flowpage.core.model.AppErrorCode.IMPORT_TOO_LARGE -> "文件超出导入上限，未导入任何内容。"
        com.dunodoge.flowpage.core.model.AppErrorCode.IMPORT_EMPTY -> "文件中没有可导入的书签。"
        com.dunodoge.flowpage.core.model.AppErrorCode.IMPORT_STRUCTURE_INVALID -> "文件结构无效，无法导入。"
        com.dunodoge.flowpage.core.model.AppErrorCode.IMPORT_ITEM_INVALID -> "条目关系无效，已跳过。"
    }