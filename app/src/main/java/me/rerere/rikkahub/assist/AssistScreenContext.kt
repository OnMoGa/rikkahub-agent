package me.rerere.rikkahub.assist

/**
 * Pure rules for turning scraped screen content into the chat handoff.
 *
 * The session scrapes the foreground app's assist structure (see [AssistContextExtractor])
 * and delivers the parts to [AssistActivity] via [ACTION_ASSIST_CONTEXT]; the activity
 * combines them with the launch intent's `Intent.EXTRA_ASSIST_PACKAGE` and folds the
 * result into the outgoing message via [composeHandoffMessage]. Everything here is plain
 * string logic so it stays unit-testable without a device.
 */
object AssistScreenContext {

    /** Action of the intent the session uses to deliver scraped screen context. */
    const val ACTION_ASSIST_CONTEXT = "me.rerere.rikkahub.action.ASSIST_CONTEXT"

    /** Base64-encoded collected screen text on [ACTION_ASSIST_CONTEXT] intents. */
    const val EXTRA_SCREEN_TEXT = "assist_screen_text"

    /** Window title (or web URI) on [ACTION_ASSIST_CONTEXT] intents. */
    const val EXTRA_PAGE_TITLE = "assist_page_title"

    /** Hard cap on the screen-text portion so the handoff message stays prompt-sized. */
    const val MAX_CONTEXT_CHARS = 2000

    /**
     * @param packageName foreground app from the launch intent (best effort)
     * @param pageTitle window title or web URI, if the system provided one
     * @param text collected visible text, already line-cleaned by the extractor
     */
    data class Extracted(
        val packageName: String?,
        val pageTitle: String?,
        val text: String,
    )

    /**
     * Formats scraped context as a compact block for the handoff message, or null when
     * there is nothing usable (the user declined screen data, the app blocks assist, ...).
     */
    fun format(context: Extracted?): String? {
        val text = context?.text?.trim().orEmpty()
        val title = context?.pageTitle?.trim()?.takeIf { it.isNotEmpty() }
        val pkg = context?.packageName?.trim()?.takeIf { it.isNotEmpty() }
        if (text.isEmpty() && title == null) return null
        return buildString {
            append("[Screen context]")
            if (pkg != null) append(" app=").append(pkg)
            if (title != null) append(" page=").append(title)
            if (text.isNotEmpty()) append('\n').append(text.take(MAX_CONTEXT_CHARS))
        }
    }

    /** Folds the formatted context (if any) into the final handoff message. */
    fun composeHandoffMessage(transcript: String, screenContext: String?): String =
        if (screenContext.isNullOrBlank()) transcript else "$transcript\n\n$screenContext"
}