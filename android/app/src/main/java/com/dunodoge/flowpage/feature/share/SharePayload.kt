package com.dunodoge.flowpage.feature.share

/** The exact content sent through the system sharesheet: only a subject and the chosen link/text. */
data class SharePayload(
    val subject: String,
    val text: String,
)

/** A parsed intake draft: an optional URL plus a title/leftover text. */
data class TextDraft(
    val url: String,
    val title: String,
)

private val URL_PATTERN = Regex("https?://\\S+")

/**
 * Parses shared text into an intake draft. The first absolute http(s) URL becomes the link; any
 * remaining text becomes the draft title. When no URL is present the whole text is kept as the title
 * so the user can still confirm or edit it — nothing is dropped before confirmation.
 */
fun parseSharedText(text: String): TextDraft {
    val trimmed = text.trim()
    val match = URL_PATTERN.find(trimmed)
    if (match == null) {
        return TextDraft(url = "", title = trimmed)
    }
    val url = match.value.trimEnd('.', ',', ';', '，', '。', '；', ')', '）')
    val title = (trimmed.substring(0, match.range.first) + trimmed.substring(match.range.last + 1)).trim()
    return TextDraft(url = url, title = title)
}

/**
 * Builds the outgoing share payload from a bookmark's link and (optional) title. It deliberately has
 * no access to credentials, snapshots or diagnostics, so those can never leak into a share.
 */
object SharePayloadFactory {
    fun forBookmark(url: String, title: String): SharePayload =
        SharePayload(subject = title.trim(), text = url.trim())
}