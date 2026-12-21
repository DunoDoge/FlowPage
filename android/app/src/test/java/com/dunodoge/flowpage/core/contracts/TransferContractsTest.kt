package com.dunodoge.flowpage.core.contracts

import com.dunodoge.flowpage.core.contracts.fake.FakeLocalDataWiper
import com.dunodoge.flowpage.core.contracts.fake.FakeSafTarget
import com.dunodoge.flowpage.core.contracts.fake.FakeTransferUseCases
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.ManifestId
import com.dunodoge.flowpage.core.model.NormalizedUrl
import com.dunodoge.flowpage.core.model.PreviewId
import com.dunodoge.flowpage.core.model.SyncDiagnostic
import com.dunodoge.flowpage.core.model.VersionStamp
import com.dunodoge.flowpage.core.model.WriterId
import com.dunodoge.flowpage.core.testing.Fixtures
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@Suppress("UNCHECKED_CAST")
private fun <T> AppResult<T>.requireSuccess(): T = (this as AppResult.Success<T>).value

private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

private fun JsonObject.int(key: String): Int = getValue(key).jsonPrimitive.int

/**
 * Contract tests for the transfer contracts (task 3.6): file DTOs are separate from the remote wire
 * DTOs; import-preview counts conserve with dangling references handled safely; export manifests
 * disclose root fallback and carry expected versions; share aggregation; SAF write-on-complete; the
 * diagnostic whitelist; and WipeJournal incomplete semantics.
 */
class TransferContractsTest {

    @Test
    @Suppress("USELESS_IS_CHECK")
    fun everyTransferFakeIsSubstitutableForItsContract() {
        assertTrue(FakeTransferUseCases() is TransferUseCases)
        assertTrue(FakeLocalDataWiper() is LocalDataWiper)
        assertTrue(FakeSafTarget() is SafTarget)
    }

    @Test
    fun fileDtosAreSeparateFromRemoteWireDtos() {
        val forbidden = listOf("SyncEnvelope", "BookmarkPayload", "FolderPayload", "TagPayload", "RecordType")
        val classes = listOf(
            ImportPreview::class.java,
            ExportManifest::class.java,
            DiagnosticReport::class.java,
            ImportItemResult::class.java,
            SharePreview.Single::class.java,
            SharePreview.Batch::class.java,
        )
        classes.forEach { cls ->
            cls.declaredFields.forEach { field ->
                forbidden.forEach { token ->
                    assertFalse("${cls.simpleName}.${field.name} must not be wire DTO '$token'", field.type.name.endsWith(token))
                }
            }
        }
    }

    @Test
    fun diagnosticReportKeepsOnlyWhitelistedFields() {
        val diagnosticFields = SyncDiagnostic::class.java.declaredFields
            .map { it.name }
            .filterNot { it.startsWith("$") }
            .toSet()
        assertEquals(setOf("result", "durationMillis", "errorCategory", "requestCount"), diagnosticFields)

        val reportFields = DiagnosticReport::class.java.declaredFields.map { it.name }.filterNot { it.startsWith("$") }
        val sensitive = listOf("url", "body", "token", "credential", "password", "query")
        reportFields.forEach { name ->
            sensitive.forEach { token ->
                assertFalse("DiagnosticReport must not expose '$token'", name.contains(token, ignoreCase = true))
            }
        }
    }

    @Test
    fun importPreviewFixturesConserveWithSafeDanglingHandling() {
        val json = Fixtures.parseJsonObject("json/import_preview_v1.json")
        json.getValue("cases").jsonArray.forEach { element ->
            val case = element.jsonObject
            val counts = case.getValue("counts").jsonObject
            val issues = case.int("folderReferenceIssues")
            val preview = ImportPreview(
                previewId = PreviewId("preview-${case.str("id")}"),
                sourceFingerprint = "fp",
                format = TransferFileFormat.valueOf(case.str("format")!!),
                fileVersion = case.int("fileVersion"),
                totalCount = counts.int("total"),
                validCount = counts.int("valid"),
                newCount = counts.int("new"),
                mergedCount = counts.int("merged"),
                existingCount = counts.int("existing"),
                skippedCount = counts.int("skipped"),
                invalidCount = counts.int("invalid"),
                failedCount = counts.int("failed"),
                folderCount = 0,
                tagCount = 0,
                ignoredSemanticMarkerCount = case.int("ignoredSemanticMarkerCount"),
                folderReferenceIssues = List(issues) { i ->
                    ImportFolderReferenceIssue("item-$i", "ext-folder-$i")
                },
                supportedMerge = ImportMergePolicy(mergeFolderAssignment = true),
            )
            val expected = case.getValue("expected").jsonObject
            assertEquals("conserves ${case.str("id")}", expected.getValue("conserves").jsonPrimitive.content.toBoolean(), ImportPreviewInvariants.conserves(preview))
            expected.str("ignoredMarkers")?.let { assertEquals(it.toInt(), preview.ignoredSemanticMarkerCount) }
            // Default-safe: a dangling reference is disclosed and never silently relocated -> skipped >= 1.
            if (issues > 0) {
                assertTrue("dangling must be skipped, not root-relocated", preview.skippedCount >= 1)
            }
        }
    }

    @Test
    fun exportManifestFixturesDiscloseRootFallback() {
        val json = Fixtures.parseJsonObject("json/export_manifest_v1.json")
        json.getValue("cases").jsonArray.forEach { element ->
            val case = element.jsonObject
            val versions = (1..case.int("expectedVersionsCount")).associate { index ->
                BookmarkId("b$index") to VersionStamp(index.toLong(), 1L, WriterId("w"))
            }
            val manifest = ExportManifest(
                manifestId = ManifestId("manifest-${case.str("id")}"),
                format = TransferFileFormat.valueOf(case.str("format")!!),
                fileVersion = case.int("fileVersion"),
                includeTrash = false,
                bookmarkCount = case.int("bookmarkCount"),
                folderCount = case.int("folderCount"),
                tagCount = case.int("tagCount"),
                rootFallbackCount = case.int("rootFallbackCount"),
                expectedVersions = versions,
                rangeGeneration = 1,
                defaultFileName = "flowpage-export",
            )
            assertEquals("conserves ${case.str("id")}", case.getValue("expected").jsonObject.getValue("conserves").jsonPrimitive.content.toBoolean(), ExportManifestInvariants.conserves(manifest))
            assertEquals(case.int("rootFallbackCount"), manifest.rootFallbackCount)
            assertEquals(case.int("expectedVersionsCount"), manifest.expectedVersions.size)
        }
    }

    @Test
    fun shareFixturesAggregateAndFallback() {
        val json = Fixtures.parseJsonObject("json/share_lines_v1.json")
        val single = json.getValue("single").jsonObject
        val singleUrl = NormalizedUrl.requireValid(single.str("url")!!)
        assertEquals(single.str("expectedTitle"), ShareText.singleTitle(single.str("title")!!, singleUrl))

        val batch = json.getValue("batch").jsonObject
        val links = batch.getValue("links").jsonArray.map { NormalizedUrl.requireValid(it.jsonPrimitive.content) }
        assertEquals(batch.str("expected"), ShareText.compose(links))
        assertFalse(ShareText.compose(links).contains("\n"))
    }

    @Test
    fun writeExportOnlyReportsSuccessAfterTargetWrite() = runTest {
        val transfer = FakeTransferUseCases()
        val manifest = ExportManifest(
            manifestId = ManifestId("m1"),
            format = TransferFileFormat.JSON,
            fileVersion = 1,
            includeTrash = false,
            bookmarkCount = 2,
            folderCount = 1,
            tagCount = 0,
            rootFallbackCount = 0,
            expectedVersions = emptyMap(),
            rangeGeneration = 1,
            defaultFileName = "out.json",
        )
        val target = FakeSafTarget()
        val written = transfer.writeExport(manifest, target).requireSuccess()
        assertTrue(written is ExportOutcome.Written)
        assertTrue(target.isWritten())

        val failing = FakeSafTarget().apply { failNext = AppError(AppErrorCode.LOCAL_WRITE_FAILED) }
        assertTrue(transfer.writeExport(manifest, failing).requireSuccess() is ExportOutcome.Failed)
        assertFalse(failing.isWritten())
    }

    @Test
    fun localDataWiperCompletesOrReportsResidue() = runTest {
        val wiper = FakeLocalDataWiper()
        assertTrue(wiper.preview().requireSuccess().irrecoverable)

        val completed = wiper.execute(DataWipeConfirmation("token")).requireSuccess()
        assertTrue(completed is DataWipeOutcome.Completed)
        assertEquals(WipeScope.values().toSet(), (completed as DataWipeOutcome.Completed).clearedScopes)

        wiper.failScopes = setOf(WipeScope.SNAPSHOTS, WipeScope.MEDIA)
        val incomplete = wiper.resumeIncomplete().requireSuccess()
        assertTrue(incomplete is DataWipeOutcome.Incomplete)
        assertEquals(
            setOf(WipeScope.SNAPSHOTS, WipeScope.MEDIA),
            (incomplete as DataWipeOutcome.Incomplete).remainingScopes,
        )
    }
}