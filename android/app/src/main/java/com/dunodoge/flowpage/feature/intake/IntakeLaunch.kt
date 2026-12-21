package com.dunodoge.flowpage.feature.intake

import com.dunodoge.flowpage.core.contracts.IntakeSource

/**
 * A transient request captured from an Android system entry (ACTION_SEND text/link or ACTION_VIEW
 * http(s) delivery) that seeds the shared intake draft (tasks 4.8 / design D03).
 *
 * It is never a collection fact: it only asks [IntakeViewModel] to run the same prepare -> preview
 * pipeline a manual input uses, so an external source cannot bypass validation, normalization or
 * de-duplication. [token] is monotonic so a repeated delivery of the same text still re-triggers the
 * preview after the first one was cancelled or completed.
 */
data class IntakeLaunch(
    val source: IntakeSource,
    val rawText: String,
    val token: Long,
)

/**
 * Pure parsing for system intake intents (tasks 4.8 / matrix I07, I09). Kept free of Android
 * framework types so the accept/reject rules are unit-tested on the JVM; the actual `Intent` field
 * extraction lives in the activity and feeds the primitives here.
 */
object IntakeLaunchParser {

    // Literal action strings (equal to Intent.ACTION_SEND / Intent.ACTION_VIEW) so this stays a pure,
    // JVM-testable object without touching android.jar stubs.
    const val ACTION_SEND = "android.intent.action.SEND"
    const val ACTION_VIEW = "android.intent.action.VIEW"

    /** Maps an intent action to the closed intake source, or null for any action we do not accept. */
    fun sourceForAction(action: String?): IntakeSource? = when (action) {
        ACTION_SEND -> IntakeSource.SHARE
        ACTION_VIEW -> IntakeSource.EXTERNAL
        else -> null
    }

    /**
     * An ACTION_VIEW delivery is accepted only when it is an explicit http(s) URL with a non-blank
     * host. Anything else (other schemes, opaque URIs, blanks) is rejected before it can reach intake.
     */
    fun isDeliverableHttpUrl(value: String): Boolean {
        val trimmed = value.trim()
        val lower = trimmed.lowercase()
        val scheme = when {
            lower.startsWith("https://") -> "https://"
            lower.startsWith("http://") -> "http://"
            else -> return false
        }
        val authority = trimmed.substring(scheme.length)
            .substringBefore('/')
            .substringBefore('?')
            .substringBefore('#')
        return authority.isNotBlank()
    }

    /**
     * Builds the launch for a text share intent, or null when the shared text is blank. The whole
     * text (which may contain one or several links) is handed to intake unchanged so the shared batch
     * is parsed by the single pipeline — never pre-saved.
     */
    fun fromSharedText(text: String?, token: Long): IntakeLaunch? {
        val trimmed = text?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        return IntakeLaunch(IntakeSource.SHARE, trimmed, token)
    }

    /** Builds the launch for an external http(s) link, or null when the value is not deliverable. */
    fun fromExternalUrl(url: String?, token: Long): IntakeLaunch? {
        val trimmed = url?.trim().orEmpty()
        if (!isDeliverableHttpUrl(trimmed)) return null
        return IntakeLaunch(IntakeSource.EXTERNAL, trimmed, token)
    }
}