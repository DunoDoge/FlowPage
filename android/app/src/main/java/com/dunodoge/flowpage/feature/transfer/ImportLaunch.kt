package com.dunodoge.flowpage.feature.transfer

/**
 * A transient request from a system entry (ACTION_VIEW file / ACTION_SEND file stream) that opens the
 * import preview for one delivered file URI (task 9.5). It is never a fact: the ViewModel prepares on
 * the same pipeline a manual SAF pick uses; nothing is written until the user confirms. [token] is
 * monotonic so a repeated delivery of the same file still re-triggers the preview.
 */
data class ImportLaunch(
    val uriString: String,
    val token: Long,
)