package com.dunodoge.flowpage.core.transfer

import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.ImportFolderReferenceIssue
import com.dunodoge.flowpage.core.contracts.ImportMergePolicy
import com.dunodoge.flowpage.core.contracts.ImportMetadataField
import com.dunodoge.flowpage.core.contracts.ImportPreview
import com.dunodoge.flowpage.core.contracts.TransferFileFormat
import com.dunodoge.flowpage.core.model.NameKey
import com.dunodoge.flowpage.core.model.PreviewId
import com.dunodoge.flowpage.core.text.LinkNormalizer

/**
 * Intermediate import model shared by the HTML and JSON parsers, before any local identity is assigned.
 * External ids are only meaningful WITHIN one file; the commit layer maps them to fresh local ids.
 */

data class ParsedFolder(
    val externalId: String,
    val parentExternalId: String?,
    val name: String,
)

data class ParsedTag(
    val externalId: String,
    val name: String,
)

/** One bookmark entry. [itemKey] is stable within one prepared import and seeds the per-item operationId. */
data class ParsedBookmark(
    val itemKey: String,
    val rawUrl: String,
    val title: String,
    val folderExternalId: String?,
    val tagNames: List<String>,
    val createdAt: Long,
    val note: String? = null,
    val starred: Boolean = false,
    val archived: Boolean = false,
    val read: Boolean = false,
)

/** Everything a parser produced for one file, ready to be classified against current facts. */
data class ParsedImport(
    val format: TransferFileFormat,
    val fileVersion: Int,
    val folders: List<ParsedFolder>,
    val tags: List<ParsedTag>,
    val bookmarks: List<ParsedBookmark>,
    val ignoredSemanticMarkerCount: Int,
)

/**
 * Assembles an [ImportPreview] from a [ParsedImport], classifying each bookmark against current facts.
 *
 * Default-safe (D18/D19): a NON-null folder reference that is absent from the file's own folder set is
 * dangling. A dangling NEW entry is counted SKIPPED (never root-relocated, never written). A dangling
 * entry that already exists keeps its current position and is counted EXISTING, while the invalid file
 * folder reference is still disclosed via [ImportPreview.folderReferenceIssues]. Counts always conserve
 * the total (new + existing + skipped + invalid == total; merged/failed are 0 at preview time because
 * merge is decided at confirm and storage failures only occur at confirm).
 */
class ImportPreviewBuilder {

    suspend fun build(
        previewId: PreviewId,
        sourceFingerprint: String,
        parsed: ParsedImport,
        existingUrl: suspend (String) -> Boolean,
    ): ImportPreview {
        val folderIds = parsed.folders.mapTo(HashSet()) { it.externalId }
        val issues = ArrayList<ImportFolderReferenceIssue>()
        var newCount = 0
        var existingCount = 0
        var skippedCount = 0
        var invalidCount = 0

        for (bookmark in parsed.bookmarks) {
            val normalized = when (val result = LinkNormalizer.normalize(bookmark.rawUrl)) {
                is AppResult.Success -> result.value.value
                is AppResult.Failure -> null
            }
            if (normalized == null) {
                invalidCount++
                continue
            }
            val dangling = bookmark.folderExternalId != null && bookmark.folderExternalId !in folderIds
            if (dangling) {
                issues += ImportFolderReferenceIssue(bookmark.itemKey, bookmark.folderExternalId!!)
            }
            when {
                existingUrl(normalized) -> existingCount++
                dangling -> skippedCount++
                else -> newCount++
            }
        }

        val tagNameKeys = buildSet {
            parsed.tags.forEach { add(NameKey.of(it.name)) }
            parsed.bookmarks.forEach { bookmark -> bookmark.tagNames.forEach { add(NameKey.of(it)) } }
        }.filter { it.isNotEmpty() }
        val total = parsed.bookmarks.size

        return ImportPreview(
            previewId = previewId,
            sourceFingerprint = sourceFingerprint,
            format = parsed.format,
            fileVersion = parsed.fileVersion,
            totalCount = total,
            validCount = total - invalidCount,
            newCount = newCount,
            mergedCount = 0,
            existingCount = existingCount,
            skippedCount = skippedCount,
            invalidCount = invalidCount,
            failedCount = 0,
            folderCount = parsed.folders.size,
            tagCount = tagNameKeys.size,
            ignoredSemanticMarkerCount = parsed.ignoredSemanticMarkerCount,
            folderReferenceIssues = issues,
            supportedMerge = SUPPORTED_MERGE,
        )
    }

    companion object {
        val SUPPORTED_MERGE = ImportMergePolicy(
            mergeFolderAssignment = true,
            metadataFields = setOf(ImportMetadataField.TITLE, ImportMetadataField.NOTE),
            preserveFileCreatedAt = true,
        )
    }
}
