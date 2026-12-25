package com.dunodoge.flowpage.feature.transfer

import com.dunodoge.flowpage.core.contracts.ImportMergePolicy
import com.dunodoge.flowpage.core.contracts.ImportPreview
import com.dunodoge.flowpage.core.contracts.TransferFileFormat
import com.dunodoge.flowpage.core.model.PreviewId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** T07 预览计数文案去误导单测：默认显示真实合并 0，勾选任一合并开关后不显示固定「合并 0」。 */
class ImportPresentationTest {

    private fun samplePreview(): ImportPreview = ImportPreview(
        previewId = PreviewId("p-preview"),
        sourceFingerprint = "fp",
        format = TransferFileFormat.HTML,
        fileVersion = 0,
        totalCount = 10,
        validCount = 9,
        newCount = 4,
        mergedCount = 0,
        existingCount = 4,
        skippedCount = 1,
        invalidCount = 1,
        failedCount = 0,
        folderCount = 3,
        tagCount = 2,
        ignoredSemanticMarkerCount = 0,
        folderReferenceIssues = emptyList(),
        supportedMerge = ImportMergePolicy(),
    )

    @Test
    fun defaultOptionsShowRealMergedZeroCount() {
        val text = importPreviewCountsText(samplePreview(), ImportMergeOptions())

        assertTrue(text.contains("新增 4 · 合并 0 · 已存在 4 · 跳过 1"))
        assertTrue(text.contains("格式 HTML · 版本 0"))
        assertTrue(text.contains("总数 10 · 有效 9 · 无效 1"))
        assertTrue(text.contains("文件夹 3 · 标签 2"))
    }

    @Test
    fun folderMergeOptionReplacesMisleadingZeroWithConfirmTimeRuleText() {
        val text = importPreviewCountsText(
            samplePreview(),
            ImportMergeOptions(mergeFolderAssignment = true),
        )

        assertTrue(text.contains("确认时按所选规则计算"))
        assertFalse("勾选合并归属后不得显示误导性固定合并 0", text.contains("合并 0"))
    }

    @Test
    fun metadataMergeOptionsAlsoAvoidFixedZeroAndKeepOtherCountsIntact() {
        val preview = samplePreview()
        val defaultText = importPreviewCountsText(preview, ImportMergeOptions())
        val optionVariants = listOf(
            ImportMergeOptions(title = true),
            ImportMergeOptions(note = true),
            ImportMergeOptions(mergeFolderAssignment = true, title = true, note = true),
        )
        val defaultLines = defaultText.lines()

        for (options in optionVariants) {
            val text = importPreviewCountsText(preview, options)
            assertTrue(text.contains("确认时按所选规则计算"))
            assertFalse(text.contains("合并 0"))
            // 其余计数行（格式、总数、文件夹/标签）与未勾选合并时保持一致。
            val lines = text.lines()
            assertEquals(defaultLines[0], lines[0])
            assertEquals(defaultLines[1], lines[1])
            assertEquals(defaultLines[3], lines[3])
            assertEquals("新增 4 · 合并项确认时按所选规则计算 · 已存在 4 · 跳过 1", lines[2])
        }
    }
}
