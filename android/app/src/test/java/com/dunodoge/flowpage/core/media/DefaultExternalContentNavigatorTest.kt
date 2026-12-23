package com.dunodoge.flowpage.core.media

import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.ExternalContentTarget
import com.dunodoge.flowpage.core.contracts.ExternalOpenMode
import com.dunodoge.flowpage.core.contracts.ExternalOpenOutcome
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.NormalizedUrl
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [DefaultExternalContentNavigator] strategy (task 8.2 / R22 / R23 / R24 / R27): typed delivery with
 * Custom Tabs first, system web fallback, an honest failure when nothing can open the link, Cancelled for
 * unconfirmed custom schemes, Unsupported for unverified targets, and no external start for Embedded.
 */
class DefaultExternalContentNavigatorTest {

    private class FakeLauncher(
        var customTabAvailable: Boolean = false,
        var systemWebAvailable: Boolean = true,
    ) : ExternalLauncher {
        val customTabCalls = ArrayList<String>()
        val systemWebCalls = ArrayList<String>()

        override fun launchCustomTab(url: String): Boolean {
            customTabCalls.add(url)
            return customTabAvailable
        }

        override fun launchSystemWeb(url: String): Boolean {
            systemWebCalls.add(url)
            return systemWebAvailable
        }
    }

    private fun url(value: String) = NormalizedUrl.requireValid(value)

    private fun outcome(result: AppResult<ExternalOpenOutcome>): ExternalOpenOutcome =
        (result as AppResult.Success).value

    @Test
    fun unverifiedTargetIsUnsupportedWithoutLaunching() = runTest {
        val launcher = FakeLauncher()
        val result = DefaultExternalContentNavigator(launcher).open(
            ExternalContentTarget.NoVerifiedAction(url = null, platform = "unknown"),
        )

        assertEquals(ExternalOpenOutcome.Unsupported, outcome(result))
        assertTrue(launcher.customTabCalls.isEmpty() && launcher.systemWebCalls.isEmpty())
    }

    @Test
    fun embeddedTargetReportsPolicyOnlyAndStartsNothing() = runTest {
        val launcher = FakeLauncher(customTabAvailable = true)
        val result = DefaultExternalContentNavigator(launcher).open(
            ExternalContentTarget.Embedded(url("https://www.bilibili.com/video/BV1xx"), "bilibili"),
        )

        assertEquals(ExternalOpenOutcome.Opened(ExternalOpenMode.EMBEDDED_PLAYER), outcome(result))
        assertTrue(launcher.customTabCalls.isEmpty() && launcher.systemWebCalls.isEmpty())
    }

    @Test
    fun customSchemeIsCancelledAndNeverLaunchedWithoutConfirmation() = runTest {
        val launcher = FakeLauncher()
        val result = DefaultExternalContentNavigator(launcher).open(
            ExternalContentTarget.CustomScheme("bilibili://video/1"),
        )

        assertEquals(ExternalOpenOutcome.Cancelled, outcome(result))
        assertTrue(launcher.customTabCalls.isEmpty() && launcher.systemWebCalls.isEmpty())
    }

    @Test
    fun httpPrefersCustomTabs() = runTest {
        val launcher = FakeLauncher(customTabAvailable = true, systemWebAvailable = true)
        val result = DefaultExternalContentNavigator(launcher).open(
            ExternalContentTarget.HttpLink(url("https://example.com/a")),
        )

        assertEquals(ExternalOpenOutcome.Opened(ExternalOpenMode.CUSTOM_TABS), outcome(result))
        assertEquals(listOf("https://example.com/a"), launcher.customTabCalls)
        assertTrue("custom tab success must not also hit the system browser", launcher.systemWebCalls.isEmpty())
    }

    @Test
    fun httpFallsBackToSystemWebWhenCustomTabsUnavailable() = runTest {
        val launcher = FakeLauncher(customTabAvailable = false, systemWebAvailable = true)
        val result = DefaultExternalContentNavigator(launcher).open(
            ExternalContentTarget.OriginalPage(url("https://example.com/original")),
        )

        assertEquals(ExternalOpenOutcome.Opened(ExternalOpenMode.SYSTEM_WEB), outcome(result))
        assertEquals(listOf("https://example.com/original"), launcher.systemWebCalls)
    }

    @Test
    fun playPageUsesTheSameHttpDelivery() = runTest {
        val launcher = FakeLauncher(customTabAvailable = false, systemWebAvailable = true)
        val result = DefaultExternalContentNavigator(launcher).open(
            ExternalContentTarget.PlayPage(url("https://example.com/watch")),
        )

        assertEquals(ExternalOpenOutcome.Opened(ExternalOpenMode.SYSTEM_WEB), outcome(result))
    }

    @Test
    fun noHandlerFailsWithStableError() = runTest {
        val launcher = FakeLauncher(customTabAvailable = false, systemWebAvailable = false)
        val result = DefaultExternalContentNavigator(launcher).open(
            ExternalContentTarget.HttpLink(url("https://example.com/a")),
        )

        val failed = outcome(result)
        assertTrue("expected Failed, was $failed", failed is ExternalOpenOutcome.Failed)
        assertEquals(AppErrorCode.EXTERNAL_APP_MISSING, (failed as ExternalOpenOutcome.Failed).error.code)
    }
}