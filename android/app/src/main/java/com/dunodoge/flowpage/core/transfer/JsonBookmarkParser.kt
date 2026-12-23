package com.dunodoge.flowpage.core.transfer

import android.util.JsonReader
import android.util.JsonToken
import com.dunodoge.flowpage.core.contracts.ImportRejection
import com.dunodoge.flowpage.core.contracts.TransferFileFormatVersion
import java.io.BufferedReader
import java.io.Reader

/**
 * Result of streaming-parsing a versioned JSON import file. [Rejected] carries a distinct gate reason
 * (future version / empty / malformed structure / too large) so the whole file is rejected with zero
 * writes; [Parsed] holds the entities ready for preview classification.
 */
sealed interface JsonParseOutcome {

    data class Parsed(
        val fileVersion: Int,
        val folders: List<ParsedFolder>,
        val tags: List<ParsedTag>,
        val bookmarks: List<ParsedBookmark>,
    ) : JsonParseOutcome

    data class Rejected(val rejection: ImportRejection) : JsonParseOutcome
}

/**
 * Streaming JSON import parser built on Android [JsonReader] in STRICT mode (`setLenient(false)`).
 *
 * [JsonReader] reads token-by-token from the [Reader], so a near-limit file is never materialised as one
 * unbounded string or object graph; only the bounded entity lists are accumulated. Strict mode rejects
 * lenient garbage (unquoted names, single quotes, NaN/Infinity, trailing commas) so a malformed structure
 * maps to [ImportRejection.STRUCTURE_INVALID] with zero writes.
 *
 * Envelope shape (version 1):
 * `{ "version": 1, "folders": [ {id,name,parentId?} ], "tags": [ {id,name} ],
 *    "bookmarks": [ {url,title?,folderId?,tagIds?,createdAt?,note?,starred?,archived?,readState?} ] }`.
 *
 * Validation gates, in order: top-level object -> version present & not future -> `bookmarks` array present
 * -> at least one bookmark (else EMPTY) -> entity count bound (else TOO_LARGE). Unknown fields are skipped,
 * entries are never silently truncated.
 */
object JsonBookmarkParser {

    fun parse(reader: Reader, maxItems: Int = ImportLimits.MAX_IMPORT_ITEMS): JsonParseOutcome {
        // Strip a leading UTF-8 BOM before JsonReader starts: strict mode treats U+FEFF as a stray char.
        val buffered = if (reader is BufferedReader) reader else BufferedReader(reader)
        buffered.mark(1)
        if (buffered.read() != 0xFEFF) buffered.reset()
        val json = JsonReader(buffered)
        json.isLenient = false
        return try {
            if (json.peek() != JsonToken.BEGIN_OBJECT) {
                return JsonParseOutcome.Rejected(ImportRejection.STRUCTURE_INVALID)
            }
            json.beginObject()
            var version: Int? = null
            var sawBookmarks = false
            val folders = ArrayList<ParsedFolder>()
            val tags = ArrayList<ParsedTag>()
            val rawBookmarks = ArrayList<RawBookmark>()

            while (json.hasNext()) {
                when (json.nextName()) {
                    "version" -> version = json.nextInt()
                    "folders" -> readEntityArray(json) {
                        folders += parseFolder(json)
                        guard(maxItems, folders, tags, rawBookmarks)
                    }
                    "tags" -> readEntityArray(json) {
                        tags += parseTag(json)
                        guard(maxItems, folders, tags, rawBookmarks)
                    }
                    "bookmarks" -> {
                        sawBookmarks = true
                        readEntityArray(json) {
                            rawBookmarks += parseBookmark(json)
                            guard(maxItems, folders, tags, rawBookmarks)
                        }
                    }
                    else -> json.skipValue()
                }
            }
            json.endObject()
            if (json.peek() != JsonToken.END_DOCUMENT) {
                return JsonParseOutcome.Rejected(ImportRejection.STRUCTURE_INVALID)
            }

            val resolvedVersion = version
                ?: return JsonParseOutcome.Rejected(ImportRejection.STRUCTURE_INVALID)
            if (resolvedVersion > TransferFileFormatVersion.CURRENT_JSON_VERSION) {
                return JsonParseOutcome.Rejected(ImportRejection.FUTURE_VERSION)
            }
            if (resolvedVersion < 1) {
                return JsonParseOutcome.Rejected(ImportRejection.STRUCTURE_INVALID)
            }
            if (!sawBookmarks) {
                return JsonParseOutcome.Rejected(ImportRejection.STRUCTURE_INVALID)
            }
            if (rawBookmarks.isEmpty()) {
                return JsonParseOutcome.Rejected(ImportRejection.EMPTY)
            }

            val tagNameById = tags.associate { it.externalId to it.name }
            val bookmarks = rawBookmarks.mapIndexed { index, raw ->
                ParsedBookmark(
                    itemKey = "bookmark-$index",
                    rawUrl = raw.url,
                    title = raw.title,
                    folderExternalId = raw.folderId?.takeIf { it.isNotBlank() },
                    tagNames = raw.tagIds.mapNotNull { tagNameById[it] }.distinct(),
                    createdAt = raw.createdAt,
                    note = raw.note,
                    starred = raw.starred,
                    archived = raw.archived,
                    read = raw.read,
                )
            }
            JsonParseOutcome.Parsed(resolvedVersion, folders, tags, bookmarks)
        } catch (tooLarge: TooLargeException) {
            JsonParseOutcome.Rejected(ImportRejection.TOO_LARGE)
        } catch (failure: Exception) {
            JsonParseOutcome.Rejected(ImportRejection.STRUCTURE_INVALID)
        }
    }

    private data class RawBookmark(
        val url: String,
        val title: String,
        val folderId: String?,
        val tagIds: List<String>,
        val createdAt: Long,
        val note: String?,
        val starred: Boolean,
        val archived: Boolean,
        val read: Boolean,
    )

    private fun guard(
        maxItems: Int,
        folders: List<ParsedFolder>,
        tags: List<ParsedTag>,
        bookmarks: List<RawBookmark>,
    ) {
        if (folders.size + tags.size + bookmarks.size > maxItems) throw TooLargeException()
    }

    private inline fun readEntityArray(json: JsonReader, element: () -> Unit) {
        json.beginArray()
        while (json.hasNext()) {
            element()
        }
        json.endArray()
    }

    private fun parseFolder(json: JsonReader): ParsedFolder {
        json.beginObject()
        var id: String? = null
        var name: String? = null
        var parentId: String? = null
        while (json.hasNext()) {
            when (json.nextName()) {
                "id" -> id = json.nextString()
                "name" -> name = json.nextString()
                "parentId" -> parentId = readNullableString(json)
                else -> json.skipValue()
            }
        }
        json.endObject()
        val folderId = id?.takeIf { it.isNotBlank() } ?: throw IllegalStateException("missing folder id")
        val folderName = name ?: throw IllegalStateException("missing folder name")
        return ParsedFolder(folderId, parentId?.takeIf { it.isNotBlank() }, folderName)
    }

    private fun parseTag(json: JsonReader): ParsedTag {
        json.beginObject()
        var id: String? = null
        var name: String? = null
        while (json.hasNext()) {
            when (json.nextName()) {
                "id" -> id = json.nextString()
                "name" -> name = json.nextString()
                else -> json.skipValue()
            }
        }
        json.endObject()
        val tagId = id?.takeIf { it.isNotBlank() } ?: throw IllegalStateException("missing tag id")
        val tagName = name ?: throw IllegalStateException("missing tag name")
        return ParsedTag(tagId, tagName)
    }

    private fun parseBookmark(json: JsonReader): RawBookmark {
        json.beginObject()
        var url: String? = null
        var title = ""
        var folderId: String? = null
        var tagIds = emptyList<String>()
        var createdAt = 0L
        var note: String? = null
        var starred = false
        var archived = false
        var read = false
        while (json.hasNext()) {
            when (json.nextName()) {
                "url" -> url = json.nextString()
                "title" -> title = json.nextString()
                "folderId" -> folderId = readNullableString(json)
                "tagIds" -> tagIds = readStringArray(json)
                "createdAt" -> createdAt = json.nextLong()
                "note" -> note = readNullableString(json)
                "starred" -> starred = json.nextBoolean()
                "archived" -> archived = json.nextBoolean()
                "readState" -> read = json.nextString().equals("READ", ignoreCase = true)
                else -> json.skipValue()
            }
        }
        json.endObject()
        val bookmarkUrl = url?.takeIf { it.isNotBlank() } ?: throw IllegalStateException("missing url")
        return RawBookmark(bookmarkUrl, title, folderId, tagIds, createdAt, note, starred, archived, read)
    }

    private fun readNullableString(json: JsonReader): String? = when (json.peek()) {
        JsonToken.NULL -> {
            json.nextNull()
            null
        }
        else -> json.nextString()
    }

    private fun readStringArray(json: JsonReader): List<String> {
        json.beginArray()
        val out = ArrayList<String>()
        while (json.hasNext()) {
            out += json.nextString()
        }
        json.endArray()
        return out
    }

    private class TooLargeException : Exception()
}
