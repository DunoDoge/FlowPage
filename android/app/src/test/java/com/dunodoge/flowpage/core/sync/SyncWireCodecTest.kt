package com.dunodoge.flowpage.core.sync

import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.RecordType
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [SyncWireCodec] against the shared JSON golden fixtures: normal decode, tolerant unknown optional
 * fields, future-major isolation and strict rejection of missing/wrong/empty/invalid core fields.
 */
class SyncWireCodecTest {

    private fun envelopeText(id: String): String {
        val bytes = javaClass.classLoader!!.getResourceAsStream("fixtures/json/$id.json")!!.readBytes()
        val root = SyncWireCodec.json.parseToJsonElement(bytes.toString(Charsets.UTF_8)).jsonObject
        return root.getValue("envelope").toString()
    }

    @Test
    fun normalBookmarkDecodes() {
        val outcome = SyncWireCodec.decodeEnvelope(envelopeText("bookmark_v1")) as WireDecodeOutcome.Decoded
        val record = outcome.record as WireRecord.Bookmark

        assertEquals("bm-0001", record.entityId)
        assertEquals(RecordType.BOOKMARK, record.typed.recordType)
        assertEquals(3L, record.typed.rev)
        assertEquals(listOf("tag-01", "tag-02"), record.typed.payload.tagIds)
    }

    @Test
    fun folderAndTagDecode() {
        assertTrue(SyncWireCodec.decodeEnvelope(envelopeText("folder_v1")) is WireDecodeOutcome.Decoded)
        assertTrue(SyncWireCodec.decodeEnvelope(envelopeText("tag_v1")) is WireDecodeOutcome.Decoded)
    }

    @Test
    fun unknownOptionalFieldsAreIgnored() {
        assertTrue(SyncWireCodec.decodeEnvelope(envelopeText("unknown_optional_v1")) is WireDecodeOutcome.Decoded)
    }

    @Test
    fun futureMajorVersionIsIsolated() {
        val outcome = SyncWireCodec.decodeEnvelope(envelopeText("future_major_v2"))

        assertTrue(outcome is WireDecodeOutcome.Isolated)
        assertEquals(AppErrorCode.UNSUPPORTED_SCHEMA, (outcome as WireDecodeOutcome.Isolated).code)
    }

    @Test
    fun missingRequiredIsRejected() {
        assertTrue(SyncWireCodec.decodeEnvelope(envelopeText("missing_required_v1")) is WireDecodeOutcome.Rejected)
    }

    @Test
    fun wrongTypeIsRejected() {
        assertTrue(SyncWireCodec.decodeEnvelope(envelopeText("wrong_type_v1")) is WireDecodeOutcome.Rejected)
    }

    @Test
    fun emptyEntityIdIsRejected() {
        assertTrue(SyncWireCodec.decodeEnvelope(envelopeText("empty_entity_id_v1")) is WireDecodeOutcome.Rejected)
    }

    @Test
    fun negativeRevIsRejected() {
        assertTrue(SyncWireCodec.decodeEnvelope(envelopeText("invalid_rev_v1")) is WireDecodeOutcome.Rejected)
    }
}