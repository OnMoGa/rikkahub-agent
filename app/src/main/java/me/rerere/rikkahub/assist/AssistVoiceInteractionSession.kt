package me.rerere.rikkahub.assist

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.service.voice.VoiceInteractionSession
import android.util.Log
import me.rerere.rikkahub.utils.base64Encode

/**
 * One assistant trigger. Rather than rendering a second UI, the session forwards the
 * trigger to [AssistActivity], which owns the listening overlay and the handoff into
 * the chat. The session still earns its keep through system-level integration: it can
 * launch above other apps and from the keyguard, and it receives the foreground app's
 * assist structure (screen context) which it forwards to the activity.
 */
class AssistVoiceInteractionSession(context: Context) : VoiceInteractionSession(context) {

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        Log.d(TAG, "VoiceInteractionSession onShow, flags: $showFlags")

        val intent = Intent(context, AssistActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)

        // Post finish() so it runs after the framework's doShow() completes: calling it
        // synchronously inside onShow() invalidates the window token before doShow() can
        // display the session window, causing BadTokenException.
        Handler(Looper.getMainLooper()).post { finish() }
    }

    override fun onHandleAssist(state: AssistState) {
        super.onHandleAssist(state)
        Log.d(TAG, "onHandleAssist called")
        // The system collects the foreground app's assist structure asynchronously and
        // may deliver it after onShow already launched the activity (singleTask), so the
        // context travels as a follow-up intent that the activity absorbs without
        // restarting the listening session. Gated platform-side by the user's
        // "Use screen and app data" toggle; when gated the structure is empty and
        // nothing is delivered.
        val extracted = runCatching { AssistContextExtractor.extract(state, null) }.getOrNull()
            ?: return
        val intent = Intent(context, AssistActivity::class.java).apply {
            action = AssistScreenContext.ACTION_ASSIST_CONTEXT
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            extracted.pageTitle?.let { putExtra(AssistScreenContext.EXTRA_PAGE_TITLE, it) }
            putExtra(AssistScreenContext.EXTRA_SCREEN_TEXT, extracted.text.base64Encode())
        }
        context.startActivity(intent)
    }

    override fun onAssistStructureFailure(error: Throwable) {
        super.onAssistStructureFailure(error)
        // Non-fatal: the handoff simply proceeds without screen context.
        Log.w(TAG, "Assist structure collection failed", error)
    }

    companion object {
        private const val TAG = "AssistVoiceInteractionSession"
    }
}