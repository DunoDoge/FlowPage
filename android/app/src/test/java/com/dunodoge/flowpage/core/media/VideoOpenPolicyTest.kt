package com.dunodoge.flowpage.core.media

import com.dunodoge.flowpage.core.contracts.ExternalContentTarget
import com.dunodoge.flowpage.core.model.VideoContent
import com.dunodoge.flowpage.core.model.VideoId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Video open policy (task 8.2 / R18 / R19 / R27): no usable play page → no action; a verified embedded
 * platform on its own host → Embedded; everything else valid → PlayPage; an unknown/unverified source is
 * never upgraded to an embedded player.
 */
class VideoOpenPolicyTest {

    private fun video(
        playPageUrl: String?,
        platform: String? = "bilibili",
    ) = VideoContent(
        videoId = VideoId("v1"),
        playPageUrl = playPageUrl,
        platform = platform,
        coverUrl = null,
        title = "示例视频",
        durationText = "03:21",
        description = null,
    )

    @Test
    fun blankPlayPageHasNoVerifiedAction() {
        val target = VideoOpenPolicy.resolve(video("   "))

        assertTrue(target is ExternalContentTarget.NoVerifiedAction)
        assertEquals(null, target.url)
        assertEquals("bilibili", (target as ExternalContentTarget.NoVerifiedAction).platform)
    }

    @Test
    fun nonHttpPlayPageHasNoVerifiedAction() {
        listOf("javascript:alert(1)", "ftp://example.com/v", "not a url").forEach { raw ->
            val target = VideoOpenPolicy.resolve(video(raw))
            assertTrue("$raw must not be actionable", target is ExternalContentTarget.NoVerifiedAction)
        }
    }

    @Test
    fun verifiedBilibiliOnItsHostIsEmbedded() {
        val target = VideoOpenPolicy.resolve(video("https://www.bilibili.com/video/BV1xx"))

        assertTrue(target is ExternalContentTarget.Embedded)
        assertEquals("bilibili", (target as ExternalContentTarget.Embedded).platform)
        assertEquals("https://www.bilibili.com/video/BV1xx", target.url.value)
    }

    @Test
    fun platformAliasForBilibiliStillEmbedsOnItsHost() {
        val target = VideoOpenPolicy.resolve(video("https://b23.bilibili.com/x", platform = "B站"))

        assertTrue(target is ExternalContentTarget.Embedded)
    }

    @Test
    fun bilibiliPlatformOnForeignHostIsOnlyAPlayPage() {
        val target = VideoOpenPolicy.resolve(video("https://example.com/watch?v=1", platform = "bilibili"))

        assertTrue("host not in the verified set must not embed (R19)", target is ExternalContentTarget.PlayPage)
    }

    @Test
    fun otherPlatformWithValidUrlIsAPlayPage() {
        val target = VideoOpenPolicy.resolve(video("https://example.com/watch?v=1", platform = "example"))

        assertTrue(target is ExternalContentTarget.PlayPage)
        assertEquals("https://example.com/watch?v=1", (target as ExternalContentTarget.PlayPage).url.value)
    }

    @Test
    fun unknownPlatformOnBilibiliUrlDoesNotEmbed() {
        val target = VideoOpenPolicy.resolve(video("https://www.bilibili.com/video/BV1xx", platform = null))

        assertTrue(
            "unverified platform must never show an embedded player (R27)",
            target is ExternalContentTarget.PlayPage,
        )
    }

    @Test
    fun whitelistCanonicalizesKnownAliasesAndRejectsUnknown() {
        assertEquals("bilibili", ExternalTargetWhitelist.canonicalEmbeddablePlatform("B站"))
        assertEquals("bilibili", ExternalTargetWhitelist.canonicalEmbeddablePlatform("哔哩哔哩"))
        assertEquals(null, ExternalTargetWhitelist.canonicalEmbeddablePlatform("youtube"))
    }
}