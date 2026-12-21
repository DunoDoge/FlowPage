package com.dunodoge.flowpage.feature.intake

/**
 * Window form factors that could host inter-app drag-and-drop. Used only by the drag capability gate;
 * not every value is approved for delivery.
 */
enum class WindowFormFactor {
    PHONE,
    TABLET_FREEFORM,
    DESKTOP_FREEFORM,
    UNKNOWN,
}

/** Outcome of evaluating a potentially external drop against the window capability and link parser. */
sealed interface DropDecision {
    /** The window form is supported and the payload carried at least one explicit http(s) link. */
    data class AcceptLinks(val links: List<String>) : DropDecision

    /** The window is supported but the payload held no recognizable link — ignored, zero writes. */
    data object IgnoreNoLink : DropDecision

    /** The current window form is not approved for external drag — no entry is offered, zero writes. */
    data object IgnoreUnsupportedWindow : DropDecision
}

/**
 * Window capability gate for external drag-and-drop (task 4.9 / matrix I10, level C).
 *
 * External drag is only offered on a window form factor that B-01 has explicitly approved. No form
 * factor is approved yet, so the production instance approves none: the drag entry stays level N (not
 * rendered) until B-01 signs a form. Enabling one is a data change to [supportedFormFactors], never a
 * new placeholder entry.
 */
class IntakeDragDropCapability(
    val supportedFormFactors: Set<WindowFormFactor> = emptySet(),
) {

    fun isSupported(formFactor: WindowFormFactor): Boolean = formFactor in supportedFormFactors

    /**
     * Decides what to do with a drop. An unsupported window is ignored before any parsing; a supported
     * window with no explicit http(s) link is ignored without writing; only real links are accepted and
     * then reuse the unified intake pipeline.
     */
    fun evaluate(formFactor: WindowFormFactor, droppedTexts: List<String>): DropDecision {
        if (!isSupported(formFactor)) return DropDecision.IgnoreUnsupportedWindow
        val links = DragDropPayloadParser.extractLinks(droppedTexts)
        return if (links.isEmpty()) DropDecision.IgnoreNoLink else DropDecision.AcceptLinks(links)
    }
}

/**
 * Extracts explicit http(s) links from raw dropped text. Non-link payloads yield an empty list so the
 * caller can ignore them without polluting the stream or any in-app reorder gesture (task 4.9).
 */
object DragDropPayloadParser {

    private val HTTP_URL = Regex("(?i)https?://[^\\s]+")

    fun extractLinks(droppedTexts: List<String>): List<String> =
        droppedTexts
            .flatMap { text ->
                HTTP_URL.findAll(text).map { it.value.trimEnd('.', ',', ';', '。', '，', ')', '）') }.toList()
            }
            .filter { it.isNotBlank() }
            .distinct()
}