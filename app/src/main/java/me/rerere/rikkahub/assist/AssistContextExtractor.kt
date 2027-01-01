package me.rerere.rikkahub.assist

import android.app.assist.AssistStructure
import android.service.voice.VoiceInteractionSession

/**
 * Walks the [AssistStructure] the system delivers to [AssistVoiceInteractionSession] and
 * collects the visible text of the foreground app.
 *
 * Thin, mechanical traversal only - all policy (what to keep, how to format, caps) lives
 * in the pure [AssistScreenContext]. Whether any content arrives at all is gated platform-side
 * by the user's "Use screen and app data" toggle on the assistant settings page and, on
 * Android 17+, an install-time permission (name still to be verified on-device - see issue
 * #7); when gated, the structure is simply empty and [extract] returns null.
 */
object AssistContextExtractor {

    /** Guard against pathological view trees. */
    private const val MAX_NODES = 500

    fun extract(
        state: VoiceInteractionSession.AssistState,
        fallbackPackage: String?,
    ): AssistScreenContext.Extracted? {
        val structure = state.assistStructure ?: return null
        val lines = mutableListOf<String>()
        var title: String? = null
        var budget = MAX_NODES

        fun walk(node: AssistStructure.ViewNode) {
            if (budget-- <= 0) return
            if (node.isAssistBlocked) return
            node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { lines += it }
            node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { lines += it }
            for (i in 0 until node.childCount) {
                node.getChildAt(i)?.let(::walk)
            }
        }

        for (windowIndex in 0 until structure.windowNodeCount) {
            val window = structure.getWindowNodeAt(windowIndex) ?: continue
            if (title == null) {
                title = window.title?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            }
            window.rootViewNode?.let(::walk)
        }

        // Web views sometimes expose only a URI; use it as the page identity.
        if (title == null) {
            title = state.assistContent?.webUri?.toString()?.takeIf { it.isNotBlank() }
        }
        if (lines.isEmpty() && title == null) return null

        return AssistScreenContext.Extracted(
            packageName = fallbackPackage,
            pageTitle = title,
            text = lines.joinToString("\n"),
        )
    }
}