package me.rerere.rikkahub.assist

/**
 * Pure decision rules for the digital assistant gesture flow (Android's
 * `android.intent.action.ASSIST` entry point). Deliberately free of Android dependencies so
 * every branch can be unit tested without a device — the activity surface stays a thin
 * adapter over these rules.
 *
 * Role background: the ASSISTANT role (`android.app.role.ASSISTANT`) is exclusive and not
 * requestable; an app qualifies by declaring an activity with an ASSIST + DEFAULT intent
 * filter (see [me.rerere.rikkahub.assist.AssistActivity] in the manifest). The system passes
 * the foreground app as `Intent.EXTRA_ASSIST_PACKAGE`; there is no pre-recorded audio extra,
 * so the app listens on its own and hands the transcript back through [ACTION_ASSIST_CHAT].
 */
object AssistRoute {
    /** Action [me.rerere.rikkahub.RouteActivity] handles to deliver an assistant transcript into a chat. */
    const val ACTION_ASSIST_CHAT = "me.rerere.rikkahub.action.ASSIST_CHAT"

    /** Plain-string extra carrying the final transcript. */
    const val EXTRA_TRANSCRIPT = "assist_transcript"

    /**
     * String-array-list extra carrying captured attachments (camera / screenshot / gallery)
     * as file URI strings, consumed by [RouteActivity] into `Screen.Chat.files`.
     */
    const val EXTRA_IMAGES = "assist_images"

    /** Whether the transcript is sent immediately instead of only prefilled. */
    const val EXTRA_AUTO_SEND = "assist_auto_send"

    /**
     * Package the user was in when the gesture fired (mirrors `Intent.EXTRA_ASSIST_PACKAGE`).
     * Reserved for the screen-context work; the handoff plumbing carries it but does not use it yet.
     */
    const val EXTRA_ASSIST_PACKAGE = "assist_package"

    /** Where the gesture goes when the app can't listen yet. */
    sealed interface LaunchGate {
        /** An ASR provider is configured — show the listening overlay. */
        data object Ready : LaunchGate

        /** No ASR provider — guide to speech settings, mirroring voice mode's convention. */
        data object NeedAsrSetup : LaunchGate
    }

    /** What to do with a finished utterance. */
    sealed interface Handoff {
        /** A chat model is configured — send the transcript immediately. */
        data class Send(val transcript: String) : Handoff

        /** No chat model — prefill only, so the user can pick a model and send manually. */
        data class Prefill(val transcript: String) : Handoff
    }

    fun launchGate(hasAsrProvider: Boolean): LaunchGate =
        if (hasAsrProvider) LaunchGate.Ready else LaunchGate.NeedAsrSetup

    /**
     * Decide how a finished gesture is delivered. Nothing to hand off (blank transcript and
     * no attachments — cancel / no speech) produces null: the gesture ends without opening a
     * chat. [transcript] is trimmed before it is carried; attachments travel alongside it via
     * [EXTRA_IMAGES] and don't affect the Send/Prefill decision.
     */
    fun handoff(transcript: String?, hasChatModel: Boolean, hasImages: Boolean = false): Handoff? {
        val text = transcript?.trim().orEmpty()
        if (text.isEmpty() && !hasImages) return null
        return if (hasChatModel) Handoff.Send(text) else Handoff.Prefill(text)
    }
}