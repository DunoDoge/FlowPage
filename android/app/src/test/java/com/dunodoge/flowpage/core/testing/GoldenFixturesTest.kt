package com.dunodoge.flowpage.core.testing

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.dunodoge.flowpage.core.model.NameKey
import java.net.URI

/** Structure, outcome and white-list validation of the versioned golden fixtures (B-05/B-06). */
class GoldenFixturesTest {

    private val entries = Fixtures.manifest()

    @Test
    fun everyEntryDeclaresVersionAndResourceExists() {
        assertTrue(entries.size >= 18)
        for (entry in entries) {
            assertTrue("blank version: ${entry.id}", entry.version.isNotBlank())
            assertTrue("blank description: ${entry.id}", entry.description.isNotBlank())
            assertTrue("blank expected: ${entry.id}", entry.expected.isNotBlank())
            assertNotNull("missing fixture: ${entry.id}", Fixtures.readBytes(entry.file))
        }
    }

    @Test
    fun fixturesContainNoSensitiveData() {
        val forbidden = listOf(
            "password", "secret", "apikey", "api_key", "authorization",
            "bearer ", "private_key", "192.168.", "@gmail", "@qq.com", "jianguoyun", "smtp.",
        )
        for (entry in entries) {
            val text = Fixtures.readText(entry.file).lowercase()
            for (token in forbidden) {
                assertFalse("sensitive token '$token' in ${entry.id}", text.contains(token))
            }
        }
    }

    @Test
    fun applyEnvelopesHaveRequiredShape() {
        val applyIds = entries.filter { it.expected == "APPLY" }.map { it.id }
        assertEquals(setOf("bookmark_v1", "folder_v1", "tag_v1"), applyIds.toSet())
        for (id in applyIds) {
            val entry = entries.first { it.id == id }
            val envelope = envelopeOf(entry)
            assertTrue("schemaVersion==1 for $id", envelope.getValue("schemaVersion").jsonPrimitive.int == 1)
            for (key in listOf("recordType", "entityId", "rev", "modifiedAt", "writerId", "payload")) {
                assertTrue("missing $key in $id", envelope.containsKey(key))
            }
            assertTrue(envelope.getValue("entityId").jsonPrimitive.content.isNotBlank())
        }
    }

    @Test
    fun unknownOptionalFieldsArePresentButRequiredIntact() {
        val entry = entries.first { it.id == "unknown_optional_v1" }
        val envelope = envelopeOf(entry)
        assertTrue("unknown optional field present", envelope.containsKey("colorHint"))
        assertTrue(envelope.getValue("entityId").jsonPrimitive.content.isNotBlank())
        assertTrue(envelope.getValue("payload").jsonObject.getValue("url").jsonPrimitive.content.startsWith("https://example.com/"))
    }

    @Test
    fun futureMajorVersionIsIsolated() {
        val entry = entries.first { it.id == "future_major_v2" }
        val envelope = envelopeOf(entry)
        assertTrue(envelope.getValue("schemaVersion").jsonPrimitive.int > 1)
    }

    @Test
    fun rejectCasesExposeTheDefect() {
        val missing = envelopeOf(entries.first { it.id == "missing_required_v1" })
        assertFalse("entityId must be missing", missing.containsKey("entityId"))
        assertFalse("payload.title must be missing", missing.getValue("payload").jsonObject.containsKey("title"))

        val wrongType = envelopeOf(entries.first { it.id == "wrong_type_v1" })
        assertTrue("rev must be a string", wrongType.getValue("rev").jsonPrimitive.isString)

        val emptyId = envelopeOf(entries.first { it.id == "empty_entity_id_v1" })
        assertEquals("", emptyId.getValue("entityId").jsonPrimitive.content)

        val invalidRev = envelopeOf(entries.first { it.id == "invalid_rev_v1" })
        assertTrue("rev must be negative", invalidRev.getValue("rev").jsonPrimitive.int < 0)
    }

    @Test
    fun tombstonePreventsResurrectionFromOlderOrEqual() {
        val root = Fixtures.parseJsonObject(entries.first { it.id == "tombstone_v1" }.file)
        val version = root.getValue("tombstone").jsonObject.getValue("version").jsonObject
        assertTrue(version.containsKey("modifiedAt") && version.containsKey("rev") && version.containsKey("writerId"))
        assertFalse(root.getValue("expected").jsonObject.getValue("resurrectableByOlderOrEqual").jsonPrimitive.boolean)
    }

    @Test
    fun conflictWinnerMatchesWholeRecordLww() {
        val root = Fixtures.parseJsonObject(entries.first { it.id == "conflict_412_v1" }.file)
        val local = root.getValue("local").jsonObject
        val remote = root.getValue("remote").jsonObject
        val localStamp = Triple(
            local.getValue("modifiedAt").jsonPrimitive.content.toLong(),
            local.getValue("rev").jsonPrimitive.content.toLong(),
            local.getValue("writerId").jsonPrimitive.content,
        )
        val remoteStamp = Triple(
            remote.getValue("modifiedAt").jsonPrimitive.content.toLong(),
            remote.getValue("rev").jsonPrimitive.content.toLong(),
            remote.getValue("writerId").jsonPrimitive.content,
        )
        val winner = if (compareStamps(remoteStamp, localStamp) > 0) "REMOTE" else "LOCAL"
        assertEquals(root.getValue("expected").jsonObject.getValue("winner").jsonPrimitive.content, winner)
    }

    @Test
    fun snapshotContentHashIsStable() {
        val root = Fixtures.parseJsonObject(entries.first { it.id == "snapshot_hash_v1" }.file)
        val cases = root.getValue("cases").jsonArray.map { it.jsonObject }
        val byId = cases.associateBy { it.getValue("id").jsonPrimitive.content }

        val short = byId.getValue("short")
        val shortDup = byId.getValue("short-dup")
        assertEquals(
            "equal content must yield equal hash",
            short.getValue("contentHash").jsonPrimitive.content,
            shortDup.getValue("contentHash").jsonPrimitive.content,
        )
        assertNotEquals(
            "distinct content must yield distinct hash",
            byId.getValue("empty").getValue("contentHash").jsonPrimitive.content,
            short.getValue("contentHash").jsonPrimitive.content,
        )
        assertTrue(byId.getValue("empty").getValue("contentHash").jsonPrimitive.content.isNotBlank())
    }

    @Test
    fun urlCasesNormalizeByRules() {
        val root = Fixtures.parseJsonObject(entries.first { it.id == "urls_v1" }.file)
        val tracking = root.getValue("trackingParams").jsonArray.map { it.jsonPrimitive.content }.toSet()
        for (case in root.getValue("cases").jsonArray.map { it.jsonObject }) {
            val expected = case.getValue("expected").jsonObject
            val value = expected.getValue("value").jsonPrimitive.content
            val uri = URI(value)
            assertFalse("no fragment: $value", value.contains('#'))
            assertEquals("host must be lowercase: $value", uri.host, uri.host.lowercase())
            assertEquals(expected.getValue("host").jsonPrimitive.content, uri.host)
            uri.rawQuery?.let { query ->
                val keys = query.split('&').map { it.substringBefore('=') }
                assertEquals("query keys sorted: $value", keys.sorted(), keys)
                assertTrue("no tracking params: $value", keys.none { it in tracking })
            }
        }
    }

    @Test
    fun nameKeyCasesCollapseAndFold() {
        val root = Fixtures.parseJsonObject(entries.first { it.id == "namekeys_v1" }.file)
        for (case in root.getValue("cases").jsonArray.map { it.jsonObject }) {
            val raw = case.getValue("raw").jsonPrimitive.content
            val expected = case.getValue("expectedNameKey").jsonPrimitive.content
            val reference = NameKey.of(raw)
            assertEquals("nameKey for '$raw'", expected, reference)
        }
    }

    private fun envelopeOf(entry: FixtureEntry): JsonObject = Fixtures.parseJsonObject(entry.file).getValue("envelope").jsonObject

    private fun compareStamps(a: Triple<Long, Long, String>, b: Triple<Long, Long, String>): Int {
        if (a.first != b.first) return a.first.compareTo(b.first)
        if (a.second != b.second) return a.second.compareTo(b.second)
        return a.third.compareTo(b.third)
    }
}