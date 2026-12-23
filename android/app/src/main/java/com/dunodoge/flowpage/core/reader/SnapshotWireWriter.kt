package com.dunodoge.flowpage.core.reader

import com.dunodoge.flowpage.core.files.sha256Hex
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.SnapshotDocument
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Emits the authoritative `FLOWPAGE-SNAPSHOT` structured wire (task 7.2, prerequisite for structured
 * snapshots). The bytes it returns are readable by [SnapshotCodec]/[FileSnapshotParser] and preserve
 * paragraph order.
 *
 * Segmentation: the plain body is split on blank lines (`\n\s*\n`), each segment is trimmed and empty
 * segments are dropped; every non-empty segment becomes one `paragraph` block with a deterministic key
 * (`p1`..`pN`). The snapshot id is content-derived (`snap:` + SHA-256 of the plain-text bytes), so equal
 * bodies produce equal ids and the same document identity.
 */
object SnapshotWireWriter {

    private val PARAGRAPH_BREAK = Regex("\\n\\s*\\n")

    fun write(bookmarkId: BookmarkId, title: String?, plainText: String): ByteArray {
        val plainBytes = plainText.toByteArray(Charsets.UTF_8)
        val paragraphs = plainText
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .split(PARAGRAPH_BREAK)
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        val blocks = JsonArray(
            paragraphs.mapIndexed { index, text ->
                JsonObject(
                    linkedMapOf(
                        "type" to JsonPrimitive("paragraph"),
                        "blockKey" to JsonPrimitive("p${index + 1}"),
                        "text" to JsonPrimitive(text),
                    ),
                )
            },
        )
        val document = JsonObject(
            linkedMapOf(
                // SnapshotCodec.FORMAT_MARKER is the single wire authority; reuse it to stay in sync.
                "format" to JsonPrimitive(SnapshotCodec.FORMAT_MARKER),
                "schemaVersion" to JsonPrimitive(SnapshotDocument.CURRENT_SCHEMA_VERSION),
                "snapshotId" to JsonPrimitive("snap:" + sha256Hex(plainBytes)),
                "bookmarkId" to JsonPrimitive(bookmarkId.value),
                "title" to (title?.takeIf { it.isNotEmpty() }?.let { JsonPrimitive(it) } ?: JsonNull),
                "blocks" to blocks,
            ),
        )
        return document.toString().toByteArray(Charsets.UTF_8)
    }
}