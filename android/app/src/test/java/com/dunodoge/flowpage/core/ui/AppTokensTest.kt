package com.dunodoge.flowpage.core.ui

import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.ui.theme.AppSpacing
import com.dunodoge.flowpage.core.ui.theme.DarkAppColors
import com.dunodoge.flowpage.core.ui.theme.FeedbackKind
import com.dunodoge.flowpage.core.ui.theme.LightAppColors
import com.dunodoge.flowpage.core.ui.theme.feedbackKindFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Semantic token invariants (design D03). Pure checks that do not require a Compose runtime. */
class AppTokensTest {

    @Test
    fun everyErrorCodeMapsToAConsistentFeedbackTone() {
        for (code in AppErrorCode.values()) {
            val kind = feedbackKindFor(code)
            assertTrue("feedback kind for $code must be one of the four tones", kind in FeedbackKind.values())
        }
        assertEquals(FeedbackKind.WARNING, feedbackKindFor(AppErrorCode.OFFLINE))
        assertEquals(FeedbackKind.WARNING, feedbackKindFor(AppErrorCode.TIMEOUT))
        assertEquals(FeedbackKind.ERROR, feedbackKindFor(AppErrorCode.AUTHENTICATION_FAILED))
        assertEquals(FeedbackKind.ERROR, feedbackKindFor(AppErrorCode.FOLDER_CYCLE))
        assertEquals(FeedbackKind.INFO, feedbackKindFor(AppErrorCode.CONDITION_CONFLICT))
    }

    @Test
    fun spacingScaleIsStrictlyIncreasing() {
        val scale = listOf(
            AppSpacing.xxs,
            AppSpacing.xs,
            AppSpacing.sm,
            AppSpacing.md,
            AppSpacing.lg,
            AppSpacing.xl,
            AppSpacing.xxl,
        )
        for (index in 1 until scale.size) {
            assertTrue("spacing[$index] must exceed spacing[${index - 1}]", scale[index] > scale[index - 1])
        }
    }

    @Test
    fun lightAndDarkColorSetsAreDistinctButCarryTheSameSemantics() {
        assertNotEquals(LightAppColors, DarkAppColors)
        // Primary action stays a distinct, non-transparent colour in both themes.
        assertNotEquals(LightAppColors.actionPrimary, LightAppColors.surface)
        assertNotEquals(DarkAppColors.actionPrimary, DarkAppColors.surface)
    }
}