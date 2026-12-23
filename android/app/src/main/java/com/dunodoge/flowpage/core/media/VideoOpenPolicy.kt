package com.dunodoge.flowpage.core.media

import com.dunodoge.flowpage.core.contracts.ExternalContentTarget
import com.dunodoge.flowpage.core.model.NormalizedUrl
import com.dunodoge.flowpage.core.model.VideoContent

/**
 * Pure video open policy (task 8.2 / design D17 / R18 / R19 / R27).
 *
 * Maps a snapshot [VideoContent] to a strongly typed target without side effects:
 * - empty / non-http(s) play page → [ExternalContentTarget.NoVerifiedAction] (no action at all);
 * - a verified embedded platform on its own host → [ExternalContentTarget.Embedded];
 * - any other valid http(s) play page → [ExternalContentTarget.PlayPage];
 * - an unverified/unknown source is NEVER turned into an embedded player (no fake player, R27).
 */
object VideoOpenPolicy {

    fun resolve(video: VideoContent): ExternalContentTarget {
        val raw = video.playPageUrl?.trim()
        if (raw.isNullOrEmpty() || !isHttp(raw)) {
            return ExternalContentTarget.NoVerifiedAction(url = null, platform = video.platform)
        }
        val url = runCatching { NormalizedUrl.requireValid(raw) }.getOrNull()
            ?: return ExternalContentTarget.NoVerifiedAction(url = null, platform = video.platform)

        if (ExternalTargetWhitelist.isEmbeddable(video.platform, url)) {
            val platform = ExternalTargetWhitelist.canonicalEmbeddablePlatform(video.platform)
            if (platform != null) return ExternalContentTarget.Embedded(url, platform)
        }
        return ExternalContentTarget.PlayPage(url)
    }

    private fun isHttp(raw: String): Boolean =
        raw.startsWith("http://", ignoreCase = true) || raw.startsWith("https://", ignoreCase = true)
}