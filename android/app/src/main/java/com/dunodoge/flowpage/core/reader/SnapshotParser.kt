package com.dunodoge.flowpage.core.reader

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.OperationKind
import com.dunodoge.flowpage.core.contracts.SnapshotHandle
import com.dunodoge.flowpage.core.contracts.SnapshotParser
import com.dunodoge.flowpage.core.files.sha256Hex
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.ArticleBlock
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.ImageContent
import com.dunodoge.flowpage.core.model.ImageId
import com.dunodoge.flowpage.core.model.SnapshotDocument
import com.dunodoge.flowpage.core.model.SnapshotId
import com.dunodoge.flowpage.core.model.TextContent
import com.dunodoge.flowpage.core.model.TextLink
import com.dunodoge.flowpage.core.model.VideoContent
import com.dunodoge.flowpage.core.model.VideoId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

import kotlinx.serialization.json.intOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException

/**
 * Bounded limits applied while reading and parsing a single snapshot (design D13).
 *
 * Every limit exists so a hostile or corrupted file can never force an unbounded read or allocation:
 * a document whose byte size, block count, per-block text size or per-block link count exceeds these
 * caps is rejected as [AppErrorCode.SNAPSHOT_CORRUPT] instead of being materialised.
 */
data class SnapshotLimits(
    val maxBytes: Long = DEFAULT_MAX_BYTES,
    val maxBlocks: Int = DEFAULT_MAX_BLOCKS,
    val maxBlockChars: Int = DEFAULT_MAX_BLOCK_CHARS,
    val maxLinksPerBlock: Int = DEFAULT_MAX_LINKS_PER_BLOCK,
) {
    init {
        require(maxBytes > 0) { "maxBytes must be > 0: $maxBytes" }
        require(maxBlocks > 0) { "maxBlocks must be > 0: $maxBlocks" }
        require(maxBlockChars > 0) { "maxBlockChars must be > 0: $maxBlockChars" }
        require(maxLinksPerBlock > 0) { "maxLinksPerBlock must be > 0: $maxLinksPerBlock" }
    }

    companion object {
        /** 8 MiB covers long articles while staying far below any OOM risk on a reader device. */
        const val DEFAULT_MAX_BYTES: Long = 8L * 1024 * 1024
        const val DEFAULT_MAX_BLOCKS: Int = 5_000
        const val DEFAULT_MAX_BLOCK_CHARS: Int = 200_000
        const val DEFAULT_MAX_LINKS_PER_BLOCK: Int = 2_000

        val DEFAULT: SnapshotLimits = SnapshotLimits()
    }
}

/**
 * File-backed [SnapshotParser] (design D13 / R01-R03-R17).
 *
 * Reads the snapshot body referenced by [SnapshotHandle.relativePath] under [rootDir] with a hard byte
 * cap (never reads more than [SnapshotLimits.maxBytes]) and hands the bytes to [SnapshotCodec], which
 * verifies integrity, structure and supported major version before returning a COMPLETE
 * [SnapshotDocument]. Truncated, corrupt or unknown-major content fails as a whole; a parsed prefix is
 * never returned as if it were the full article.
 *
 * The body must be the structured [SnapshotCodec] wire (see its KDoc for the format); a legacy
 * plain-text capture body has no header/blocks and is rejected as corrupt rather than shown as text.
 *
 * Uses only `java.io` (no Android APIs) so the parser is exercised by plain JVM unit tests.
 */
class FileSnapshotParser(
    private val rootDir: File,
    private val limits: SnapshotLimits = SnapshotLimits.DEFAULT,
) : SnapshotParser {

    override suspend fun parse(handle: SnapshotHandle): AppResult<SnapshotDocument> =
        withContext(Dispatchers.IO) {
            val file = File(rootDir, handle.relativePath)
            if (!file.isFile) {
                return@withContext snapshotFailure(AppErrorCode.SNAPSHOT_MISSING)
            }
            if (file.length() > limits.maxBytes) {
                return@withContext snapshotFailure(AppErrorCode.SNAPSHOT_CORRUPT)
            }
            val bytes = readBounded(file, limits.maxBytes)
                ?: return@withContext snapshotFailure(AppErrorCode.SNAPSHOT_CORRUPT)
            SnapshotCodec.parse(handle, bytes, limits)
        }

    private fun readBounded(file: File, maxBytes: Long): ByteArray? =
        try {
            FileInputStream(file).use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(READ_BUFFER_BYTES)
                var total = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > maxBytes) return null
                    output.write(buffer, 0, read)
                }
                output.toByteArray()
            }
        } catch (cause: IOException) {
            null
        }

    private companion object {
        const val READ_BUFFER_BYTES = 8 * 1024
    }
}

/**
 * Pure, platform-neutral snapshot decoding (design D13). No file or Android access, so JVM tests drive
 * it directly with raw bytes.
 *
 * ## Authoritative structured snapshot wire (the single source of truth)
 *
 * This codec is the ONLY authoritative reader of the structured snapshot wire. A valid document is a
 * UTF-8 JSON object with:
 * - mandatory `format` == [FORMAT_MARKER] (`"FLOWPAGE-SNAPSHOT"`) and `schemaVersion` (must equal
 *   `SnapshotDocument.CURRENT_SCHEMA_VERSION`; a greater major fails as [AppErrorCode.UNSUPPORTED_SCHEMA]);
 * - `snapshotId` and `bookmarkId` (must equal [SnapshotHandle.bookmarkId]);
 * - optional `title`;
 * - an ordered `blocks` array; each block carries `type` + a stable `blockKey` plus per-type fields
 *   (`text`/`links` for text blocks, `items` for lists, and media fields for image/video).
 *
 * ## Current capture reality (7.2 prerequisite)
 *
 * Production capture (`DefaultCaptureUseCase.captureArticle`) currently writes the raw
 * `article.plainText` bytes as the snapshot body — no `format` header and no blocks. Such a legacy
 * plain-text body is NOT a valid wire document and this parser rejects it as
 * [AppErrorCode.SNAPSHOT_CORRUPT]; a reader must never surface it as a complete article. Teaching the
 * capture path to emit this structured wire is a prerequisite for structured snapshot writing (7.2);
 * that writer must target [FORMAT_MARKER] + this codec.
 *
 * Media block fields are decoded into [ImageContent]/[VideoContent] only — they never become text
 * semantics. An unknown block type degrades to its [ArticleBlock.Unknown.fallbackText] only when that
 * text is verifiable; otherwise the block is skipped without disturbing the order of the remaining blocks.
 */
internal object SnapshotCodec {

    const val FORMAT_MARKER: String = "FLOWPAGE-SNAPSHOT"

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = false
    }

    fun parse(
        handle: SnapshotHandle,
        bytes: ByteArray,
        limits: SnapshotLimits = SnapshotLimits.DEFAULT,
    ): AppResult<SnapshotDocument> {
        if (bytes.isEmpty()) return snapshotFailure(AppErrorCode.SNAPSHOT_MISSING)
        if (bytes.size.toLong() > limits.maxBytes) return snapshotFailure(AppErrorCode.SNAPSHOT_CORRUPT)
        if (handle.byteCount > 0 && handle.byteCount != bytes.size.toLong()) {
            return snapshotFailure(AppErrorCode.SNAPSHOT_CORRUPT)
        }
        if (handle.contentHash.isBlank()) return snapshotFailure(AppErrorCode.SNAPSHOT_CORRUPT)
        val actualHash = sha256Hex(bytes)
        if (!hashMatches(handle.contentHash, actualHash)) return snapshotFailure(AppErrorCode.SNAPSHOT_CORRUPT)

        val root = try {
            json.parseToJsonElement(bytes.toString(Charsets.UTF_8))
        } catch (cause: Exception) {
            // Never swallow coroutine cancellation; every other failure means the body is unreadable.
            if (cause is kotlinx.coroutines.CancellationException) throw cause
            return snapshotFailure(AppErrorCode.SNAPSHOT_CORRUPT)
        }
        val document = root as? JsonObject ?: return snapshotFailure(AppErrorCode.SNAPSHOT_CORRUPT)

        if (document.str("format") != FORMAT_MARKER) return snapshotFailure(AppErrorCode.SNAPSHOT_CORRUPT)
        val schemaVersion = document.int("schemaVersion") ?: return snapshotFailure(AppErrorCode.SNAPSHOT_CORRUPT)
        if (schemaVersion > SnapshotDocument.CURRENT_SCHEMA_VERSION) {
            return snapshotFailure(AppErrorCode.UNSUPPORTED_SCHEMA)
        }
        if (schemaVersion <= 0) return snapshotFailure(AppErrorCode.SNAPSHOT_CORRUPT)

        val snapshotId = document.str("snapshotId")?.takeIf { it.isNotBlank() }
            ?: return snapshotFailure(AppErrorCode.SNAPSHOT_CORRUPT)
        val bookmarkId = document.str("bookmarkId")?.takeIf { it.isNotBlank() }
            ?: return snapshotFailure(AppErrorCode.SNAPSHOT_CORRUPT)
        if (bookmarkId != handle.bookmarkId.value) return snapshotFailure(AppErrorCode.SNAPSHOT_CORRUPT)

        val title = document.str("title")?.takeIf { it.isNotEmpty() }
        val blocksArray = document["blocks"] as? JsonArray ?: return snapshotFailure(AppErrorCode.SNAPSHOT_CORRUPT)
        if (blocksArray.size > limits.maxBlocks) return snapshotFailure(AppErrorCode.SNAPSHOT_CORRUPT)

        val blocks = try {
            parseBlocks(blocksArray, limits)
        } catch (cause: CorruptSnapshotException) {
            return snapshotFailure(AppErrorCode.SNAPSHOT_CORRUPT)
        }

        return AppResult.Success(
            SnapshotDocument(
                schemaVersion = schemaVersion,
                snapshotId = SnapshotId(snapshotId),
                bookmarkId = BookmarkId(bookmarkId),
                contentHash = actualHash,
                title = title,
                blocks = blocks,
            ),
        )
    }

    private fun parseBlocks(array: JsonArray, limits: SnapshotLimits): List<ArticleBlock> {
        val blocks = ArrayList<ArticleBlock>(array.size)
        val seenKeys = HashSet<String>(array.size)
        for (element in array) {
            val block = element as? JsonObject ?: throw CorruptSnapshotException()
            val blockKey = block.str("blockKey")?.takeIf { it.isNotBlank() }
                ?: throw CorruptSnapshotException()
            if (!seenKeys.add(blockKey)) throw CorruptSnapshotException()
            val type = block.str("type") ?: throw CorruptSnapshotException()
            val parsed = when (type) {
                "heading" -> {
                    val level = block.int("level") ?: throw CorruptSnapshotException()
                    if (level <= 0) throw CorruptSnapshotException()
                    ArticleBlock.Heading(blockKey, level, parseText(block, limits))
                }
                "paragraph" -> ArticleBlock.Paragraph(blockKey, parseText(block, limits))
                "quote" -> ArticleBlock.Quote(blockKey, parseText(block, limits))
                "list" -> parseListBlock(blockKey, block, limits)
                "image" -> parseImageBlock(blockKey, block)
                "video" -> parseVideoBlock(blockKey, block)
                else -> parseUnknownBlock(blockKey, block, limits)
            }
            if (parsed != null) blocks += parsed
        }
        return blocks
    }

    private fun parseText(block: JsonObject, limits: SnapshotLimits): TextContent {
        val text = block.str("text") ?: throw CorruptSnapshotException()
        if (text.length > limits.maxBlockChars) throw CorruptSnapshotException()
        return TextContent(text, parseLinks(block, text, limits))
    }

    private fun parseListBlock(blockKey: String, block: JsonObject, limits: SnapshotLimits): ArticleBlock {
        val itemsArray = block["items"] as? JsonArray ?: throw CorruptSnapshotException()
        var totalChars = 0
        val items = itemsArray.map { element ->
            val text = (element as? JsonPrimitive)?.takeIf { it.isString }?.content
                ?: throw CorruptSnapshotException()
            totalChars += text.length
            if (totalChars > limits.maxBlockChars) throw CorruptSnapshotException()
            TextContent(text)
        }
        val ordered = if (block.containsKey("ordered")) {
            block.boolean("ordered") ?: throw CorruptSnapshotException()
        } else {
            false
        }
        return ArticleBlock.ListBlock(blockKey, ordered, items)
    }

    private fun parseImageBlock(blockKey: String, block: JsonObject): ArticleBlock {
        val imageId = block.str("imageId")?.takeIf { it.isNotBlank() } ?: throw CorruptSnapshotException()
        val url = block.str("url")?.takeIf { it.isNotBlank() } ?: throw CorruptSnapshotException()
        return ArticleBlock.Image(
            blockKey,
            ImageContent(
                imageId = ImageId(imageId),
                url = url,
                altText = block.str("altText"),
                width = block.int("width"),
                height = block.int("height"),
            ),
        )
    }

    private fun parseVideoBlock(blockKey: String, block: JsonObject): ArticleBlock {
        val videoId = block.str("videoId")?.takeIf { it.isNotBlank() } ?: throw CorruptSnapshotException()
        return ArticleBlock.Video(
            blockKey,
            VideoContent(
                videoId = VideoId(videoId),
                playPageUrl = block.str("playPageUrl"),
                platform = block.str("platform"),
                coverUrl = block.str("coverUrl"),
                title = block.str("title"),
                durationText = block.str("durationText"),
                description = block.str("description"),
            ),
        )
    }

    /** Unknown block types degrade only on verifiable fallback text; otherwise the block is skipped. */
    private fun parseUnknownBlock(blockKey: String, block: JsonObject, limits: SnapshotLimits): ArticleBlock? {
        val fallback = block.str("fallbackText")
        return if (fallback != null && isVerifiableText(fallback, limits.maxBlockChars)) {
            ArticleBlock.Unknown(blockKey, fallback)
        } else {
            null
        }
    }

    private fun parseLinks(block: JsonObject, text: String, limits: SnapshotLimits): List<TextLink> {
        val array = block["links"] as? JsonArray ?: return emptyList()
        if (array.size > limits.maxLinksPerBlock) throw CorruptSnapshotException()
        val links = ArrayList<TextLink>(array.size)
        for (element in array) {
            val link = element as? JsonObject ?: continue
            val start = link.int("start") ?: continue
            val endExclusive = link.int("endExclusive") ?: continue
            val target = link.str("target")?.takeIf { it.isNotBlank() } ?: continue
            // Ranges that are out of bounds, empty, or that split a codepoint/grapheme sequence are
            // dropped; the surrounding text is always preserved. Overlapping ranges are NOT specially
            // handled: every range that passes the per-range legality check is kept (overlaps allowed).
            if (isValidLinkRange(text, start, endExclusive)) {
                links += TextLink(start, endExclusive, target)
            }
        }
        return links
    }

    private fun isValidLinkRange(text: String, start: Int, endExclusive: Int): Boolean {
        if (start < 0 || endExclusive <= start || endExclusive > text.length) return false
        return isCodePointBoundary(text, start) && isCodePointBoundary(text, endExclusive)
    }

    /**
     * A boundary never splits a surrogate pair, an emoji ZWJ ligature, a regional-indicator flag pair,
     * or separates a base character from its combining marks / variation selectors.
     */
    private fun isCodePointBoundary(text: String, index: Int): Boolean {
        if (index <= 0 || index >= text.length) return true
        if (Character.isHighSurrogate(text[index - 1]) && Character.isLowSurrogate(text[index])) return false
        val before = Character.codePointBefore(text, index)
        val after = Character.codePointAt(text, index)
        if (before == ZERO_WIDTH_JOINER || after == ZERO_WIDTH_JOINER) return false
        if (isRegionalIndicator(before) && isRegionalIndicator(after)) return false
        return !isCombiningCodePoint(after)
    }

    private fun isRegionalIndicator(codePoint: Int): Boolean =
        codePoint in REGIONAL_INDICATOR_FIRST..REGIONAL_INDICATOR_LAST

    private fun isCombiningCodePoint(codePoint: Int): Boolean {
        val type = Character.getType(codePoint)
        return type == Character.NON_SPACING_MARK.toInt() ||
            type == Character.COMBINING_SPACING_MARK.toInt() ||
            type == Character.ENCLOSING_MARK.toInt()
    }

    private fun isVerifiableText(text: String, maxChars: Int): Boolean {
        if (text.isBlank() || text.length > maxChars) return false
        return text.none { it.isISOControl() && it != '\n' && it != '\t' && it != '\r' }
    }

    private fun hashMatches(declared: String, actualHex: String): Boolean =
        normalizeHash(declared) == normalizeHash(actualHex)

    private fun normalizeHash(hash: String): String =
        hash.removePrefix("sha256:").trim().lowercase()

}

private fun snapshotFailure(code: AppErrorCode): AppResult.Failure =
    AppResult.Failure(AppError(code, OperationKind.SNAPSHOT))

/** Internal signal that the snapshot body is structurally invalid; always mapped to SNAPSHOT_CORRUPT. */
private class CorruptSnapshotException : Exception()

private const val ZERO_WIDTH_JOINER = 0x200D
private const val REGIONAL_INDICATOR_FIRST = 0x1F1E6
private const val REGIONAL_INDICATOR_LAST = 0x1F1FF

/** Reads a JSON string field strictly: numbers/booleans/null are never coerced to text. */
private fun JsonObject.str(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

/** Reads a numeric field strictly: a JSON string (e.g. "3") is a type error, matching wrong_type rules. */
private fun JsonObject.int(key: String): Int? =
    (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull

/** Reads a boolean field strictly: a JSON string (e.g. "false") is a type error. */
private fun JsonObject.boolean(key: String): Boolean? =
    (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull