package com.dunodoge.flowpage.feature.intake

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.dunodoge.flowpage.app.FlowPageApplication
import com.dunodoge.flowpage.app.MainActivity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Device (UI Automator + ActivityScenario) tests for the real system intake entries (tasks 4.8 / 4.9):
 * ACTION_SEND cancel writes nothing, ACTION_VIEW confirm writes exactly one, paste without a link shows
 * the fixable hint and writes nothing, and a non-link external drop yields no links / no entry.
 *
 * The real [FlowPageApplication] composition root and Room database are exercised so this proves the
 * entry is truly wired (not a placeholder). Run on a Pixel_Tablet (API 36) emulator.
 */
@RunWith(AndroidJUnit4::class)
class SystemIntakeEntryInstrumentedTest {

    private lateinit var device: UiDevice

    private fun targetContext(): Context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun bookmarkCount(): Int = runBlocking {
        val app = targetContext().applicationContext as FlowPageApplication
        app.container.libraryRepository.observeCounts().first().bookmarkCount
    }

    private fun setClipboard(text: String) {
        val manager = targetContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            manager.setPrimaryClip(ClipData.newPlainText("e2e", text))
        }
    }

    @Before
    fun setUp() {
        device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    }

    @Test
    fun actionSendShowsPreviewThenCancelWritesNothing() {
        val before = bookmarkCount()
        val link = "https://example.com/e2e-share-cancel-001"
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "看看这个 $link")
            setClass(targetContext(), MainActivity::class.java)
        }

        ActivityScenario.launch<MainActivity>(intent).use {
            assertTrue(
                "shared link should open the intake preview",
                device.wait(Until.hasObject(By.textContains(link)), 15_000),
            )
            val cancel = device.wait(Until.findObject(By.text("取消")), 5_000)
            assertNotNull("cancel action should be present on the preview", cancel)
            cancel!!.click()
            device.waitForIdle()
        }

        assertEquals("cancelling the shared preview must not write a bookmark", before, bookmarkCount())
    }

    @Test
    fun actionViewConfirmWritesExactlyOneBookmark() {
        val url = "https://example.com/e2e-view-${System.currentTimeMillis()}"
        val before = bookmarkCount()
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            setClass(targetContext(), MainActivity::class.java)
        }

        ActivityScenario.launch<MainActivity>(intent).use {
            assertTrue(
                "external http link should open the intake preview",
                device.wait(Until.hasObject(By.textContains(url)), 15_000),
            )
            val confirm = device.wait(Until.findObject(By.textContains("确认收下")), 5_000)
            assertNotNull("confirm action should be present", confirm)
            confirm!!.click()
            assertTrue(
                "confirmation should report a real result",
                device.wait(Until.hasObject(By.textContains("收下完成")), 15_000),
            )
        }

        assertEquals("confirming an external link writes exactly one bookmark", before + 1, bookmarkCount())
    }

    @Test
    fun pasteWithoutLinkShowsIssueAndWritesNothing() {
        val before = bookmarkCount()
        setClipboard("只是一段普通文字，没有链接")

        ActivityScenario.launch(MainActivity::class.java).use {
            val openIntake = device.wait(Until.findObject(By.text("收下链接")), 15_000)
            assertNotNull("intake entry should be available from the stream", openIntake)
            openIntake!!.click()

            val paste = device.wait(Until.findObject(By.text("从剪贴板粘贴")), 5_000)
            assertNotNull("paste action should be present in the intake editor", paste)
            paste!!.click()

            assertTrue(
                "pasting non-link text reports a fixable hint",
                device.wait(Until.hasObject(By.textContains("未识别到 http(s) 链接")), 5_000),
            )
        }

        assertEquals("pasting without a link must not write anything", before, bookmarkCount())
    }

    @Test
    fun nonLinkDropYieldsNoLinksAndNoEntry() {
        assertTrue(
            "a non-link drop payload must extract no links",
            DragDropPayloadParser.extractLinks(listOf("不是链接的普通内容")).isEmpty(),
        )
        val production = IntakeDragDropCapability()
        WindowFormFactor.values().forEach { form ->
            assertFalse("no window is approved before B-01, so no drag entry for $form", production.isSupported(form))
        }
        assertTrue(
            production.evaluate(WindowFormFactor.TABLET_FREEFORM, listOf("不是链接")) is
                DropDecision.IgnoreUnsupportedWindow,
        )
        val approved = IntakeDragDropCapability(setOf(WindowFormFactor.TABLET_FREEFORM))
        assertTrue(
            approved.evaluate(WindowFormFactor.TABLET_FREEFORM, listOf("不是链接")) is DropDecision.IgnoreNoLink,
        )
    }
}