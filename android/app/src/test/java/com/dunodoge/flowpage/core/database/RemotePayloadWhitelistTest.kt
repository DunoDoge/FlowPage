package com.dunodoge.flowpage.core.database

import com.dunodoge.flowpage.core.model.BookmarkPayload
import com.dunodoge.flowpage.core.model.FolderPayload
import com.dunodoge.flowpage.core.model.TagPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Enforces B-04 "未批准字段不进入新远端 payload" at the type level (task 3.1 / 3.2 acceptance). The
 * collection business columns must exist ONLY on the local Room entity and never leak into the frozen
 * remote wire DTOs. This is a JVM reflection test — no Android runtime involved.
 */
class RemotePayloadWhitelistTest {

    private fun fieldNames(clazz: Class<*>): Set<String> = clazz.declaredFields
        .filter { !java.lang.reflect.Modifier.isStatic(it.modifiers) && !it.isSynthetic && !it.name.startsWith("$") }
        .map { it.name }
        .toSet()

    @Test
    fun bookmarkPayloadIsExactlyTheFrozenB04Whitelist() {
        assertEquals(
            setOf("url", "title", "folderId", "deletedAt", "tagIds"),
            fieldNames(BookmarkPayload::class.java),
        )
    }

    @Test
    fun collectionOnlyFieldsNeverAppearOnTheWireDto() {
        val forbidden = setOf(
            "summary", "note", "readState", "starred", "archived",
            "titleInitial", "titleSortKey", "domainSortKey", "createdAt",
            "deletionGroupId", "deletedDirectly",
        )
        val payloadFields = fieldNames(BookmarkPayload::class.java)
        forbidden.forEach { field ->
            assertFalse("'$field' is a local-only field and must not be on BookmarkPayload", field in payloadFields)
        }
    }

    @Test
    fun folderAndTagPayloadsStayUnchanged() {
        assertEquals(setOf("name", "parentId", "deletedAt"), fieldNames(FolderPayload::class.java))
        assertEquals(setOf("name"), fieldNames(TagPayload::class.java))
    }

    @Test
    fun bookmarkEntityCarriesTheBusinessIncrementOnlyLocally() {
        val entityFields = fieldNames(BookmarkEntity::class.java)
        listOf(
            "summary", "note", "readState", "starred", "archived",
            "titleInitial", "titleSortKey", "domainSortKey", "createdAt",
            "deletionGroupId", "deletedDirectly",
        ).forEach { field ->
            assertTrue("BookmarkEntity must declare local column '$field'", field in entityFields)
        }
    }

    @Test
    fun sortPreferenceAndSortKeysNeverLeakToAnyWireDto() {
        val sortFields = fieldNames(com.dunodoge.flowpage.core.model.SortSettings::class.java)
        val wireFields = fieldNames(BookmarkPayload::class.java) +
            fieldNames(FolderPayload::class.java) + fieldNames(TagPayload::class.java)
        sortFields.forEach { field ->
            assertFalse("sort preference field '$field' must not appear on any wire DTO", field in wireFields)
        }
        listOf("titleSortKey", "titleInitial", "domainSortKey", "createdAt").forEach { field ->
            assertFalse("derived sort key '$field' must not appear on any wire DTO", field in wireFields)
        }
    }

    @Test
    fun readerAndWipeEntitiesAreNotPartOfTheRemoteWhitelist() {
        assertTrue(
            fieldNames(ReadingPositionEntity::class.java).containsAll(
                setOf("snapshotHash", "blockKey", "blockOrdinal", "textOffset"),
            ),
        )
        assertEquals(
            setOf("bookmarkId", "bodyText", "searchText", "snapshotHash", "indexState"),
            fieldNames(BookmarkBodyIndexEntity::class.java),
        )
        assertEquals(
            setOf("wipeId", "phase", "remainingScopes", "lastError", "startedAt", "completedAt"),
            fieldNames(WipeJournalEntity::class.java),
        )
    }
}