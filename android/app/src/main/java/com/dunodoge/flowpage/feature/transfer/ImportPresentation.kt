package com.dunodoge.flowpage.feature.transfer

import com.dunodoge.flowpage.core.contracts.ImportPreview

/**
 * 导入预览计数文案（T07/T30 只显示真实动作）。
 * 预览阶段尚未按用户勾选重算合并数：未勾选任何合并开关时如实显示真实 `mergedCount`（默认策略下为 0）；
 * 一旦勾选任一合并开关，改为说明「确认时按所选规则计算」，不再显示误导性的固定「合并 0」。
 */
internal fun importPreviewCountsText(preview: ImportPreview, options: ImportMergeOptions): String {
    val hasMergeSelection = options.mergeFolderAssignment || options.title || options.note
    val mergedSegment = if (hasMergeSelection) {
        "合并项确认时按所选规则计算"
    } else {
        "合并 ${preview.mergedCount}"
    }
    return buildString {
        append("格式 ${preview.format.name} · 版本 ${preview.fileVersion}\n")
        append("总数 ${preview.totalCount} · 有效 ${preview.validCount} · 无效 ${preview.invalidCount}\n")
        append("新增 ${preview.newCount} · $mergedSegment · 已存在 ${preview.existingCount} · 跳过 ${preview.skippedCount}\n")
        append("文件夹 ${preview.folderCount} · 标签 ${preview.tagCount}")
    }
}
