package me.rerere.rikkahub.assist

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.service.voice.VoiceInteractionSession
import android.util.Log

/**
 * One assistant trigger. Rather than rendering a second UI, the session forwards the
 * trigger to [AssistActivity], which owns the listening overlay and the handoff into
 * the chat. The session still earns its keep through system-level integration: it can
 * launch above other apps and from the keyguard.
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
        // Hook for screen/app context (issue #7): AssistState carries the foreground
        // app's AssistStructure/AssistContent when the system provides them.
        Log.d(TAG, "onHandleAssist called")
    }

    companion object {
        private const val TAG = "AssistVoiceInteractionSession"
    }
}