package com.dunodoge.flowpage.core.transfer

import com.dunodoge.flowpage.core.model.NameKey
import org.jsoup.Jsoup
import org.jsoup.nodes.Element

/**
 * Result of parsing a browser-bookmark HTML file. [Parsed] carries the reconstructed tree; [Empty] is a
 * blank file or a bookmark file with no bookmark entries; [StructureInvalid] is html that is not a
 * bookmark structure at all (e.g. an ordinary web page). Both non-[Parsed] outcomes map to a distinct
 * empty-state rejection and never create folders or bookmarks.
 */
sealed interface HtmlParseOutcome {

    data class Parsed(
        val folders: List<ParsedFolder>,
        val bookmarks: List<ParsedBookmark>,
        val ignoredSemanticMarkerCount: Int,
    ) : HtmlParseOutcome

    data object Empty : HtmlParseOutcome

    data object StructureInvalid : HtmlParseOutcome
}

/**
 * Jsoup-based browser-bookmark HTML parser (design D18). It restores the DL/DT/H3/A hierarchy:
 * - a bookmark (an `<A>` inside a `<DT>`) is filed under the DEEPEST enclosing folder (or root);
 * - folders merge when they share the same parent and (case-folded) name;
 * - a valid `ADD_DATE` is preserved (seconds or milliseconds), an invalid one is ignored;
 * - the path never derives tags (HTML contributes no tags);
 * - toolbar/unfiled H3 markers (and any unknown H3 attributes) are ONLY ignored as attributes: the
 *   folder keeps its ordinary name/hierarchy/members, and marker-only semantics are counted.
 */
object HtmlBookmarkParser {

    fun parse(html: String): HtmlParseOutcome {
        if (html.isBlank()) return HtmlParseOutcome.Empty
        val document = Jsoup.parse(html, "")
        val allLists = document.select("dl")
        if (allLists.isEmpty()) return HtmlParseOutcome.StructureInvalid
        val outermost = allLists.filter { list -> list.parents().none { it.tagName().equals("dl", true) } }
        val context = WalkContext()
        for (list in outermost) {
            context.walk(list, parentExternalId = null)
        }
        if (context.bookmarks.isEmpty()) return HtmlParseOutcome.Empty
        return HtmlParseOutcome.Parsed(
            folders = context.folders.toList(),
            bookmarks = context.bookmarks.toList(),
            ignoredSemanticMarkerCount = context.ignoredMarkers,
        )
    }

    private class WalkContext {
        val folders = ArrayList<ParsedFolder>()
        val bookmarks = ArrayList<ParsedBookmark>()
        var ignoredMarkers = 0
        private val folderIdByMergeKey = HashMap<String, String>()
        private var folderSeq = 0
        private var bookmarkSeq = 0

        fun walk(list: Element, parentExternalId: String?) {
            var pendingFolderId: String? = null
            for (child in list.children()) {
                when (child.tagName().lowercase()) {
                    "dt" -> {
                        val heading = child.children().firstOrNull { it.tagName().equals("h3", true) }
                        val anchor = child.children().firstOrNull { it.tagName().equals("a", true) }
                        val nestedList = child.children().firstOrNull { it.tagName().equals("dl", true) }
                        when {
                            heading != null -> {
                                val folderId = folderFor(parentExternalId, heading.text())
                                // D18: only a TOP-LEVEL toolbar/unfiled H3 is an ignored SEMANTIC marker.
                                // A deeper marker is downgraded to "attribute ignored only" and is not
                                // counted, while the folder still keeps its ordinary name/tree/members.
                                if (parentExternalId == null && isSemanticMarker(heading)) ignoredMarkers++
                                pendingFolderId = folderId
                                if (nestedList != null) {
                                    walk(nestedList, folderId)
                                    pendingFolderId = null
                                }
                            }
                            anchor != null -> {
                                addBookmark(anchor, parentExternalId)
                                pendingFolderId = null
                            }
                            nestedList != null -> walk(nestedList, parentExternalId)
                        }
                    }
                    "dl" -> {
                        walk(child, pendingFolderId ?: parentExternalId)
                        pendingFolderId = null
                    }
                }
            }
        }

        private fun folderFor(parentExternalId: String?, name: String): String {
            val mergeKey = (parentExternalId ?: ROOT) + "\u0000" + NameKey.of(name)
            folderIdByMergeKey[mergeKey]?.let { return it }
            val externalId = "folder-${folderSeq++}"
            folders += ParsedFolder(externalId, parentExternalId, name)
            folderIdByMergeKey[mergeKey] = externalId
            return externalId
        }

        private fun addBookmark(anchor: Element, parentExternalId: String?) {
            val href = anchor.attr("href")
            if (href.isBlank()) return
            bookmarks += ParsedBookmark(
                itemKey = "bookmark-${bookmarkSeq++}",
                rawUrl = href,
                title = anchor.text(),
                folderExternalId = parentExternalId,
                tagNames = emptyList(),
                createdAt = parseAddDate(anchor.attr("add_date")),
            )
        }

        private fun isSemanticMarker(heading: Element): Boolean {
            val toolbar = heading.attr("personal_toolbar_folder")
            val unfiled = heading.attr("unfiled_bookmarks_folder")
            return toolbar.equals("true", ignoreCase = true) || unfiled.equals("true", ignoreCase = true)
        }

        private fun parseAddDate(raw: String): Long {
            val value = raw.trim().toLongOrNull() ?: return 0L
            if (value <= 0L) return 0L
            // Browsers store ADD_DATE in seconds; tolerate a millisecond value defensively.
            return if (value < 100_000_000_000L) value * 1000L else value
        }

        private companion object {
            const val ROOT = ""
        }
    }
}
