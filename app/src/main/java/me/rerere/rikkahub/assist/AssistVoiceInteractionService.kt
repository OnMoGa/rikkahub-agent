package me.rerere.rikkahub.assist

import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.util.Log

/**
 * Always-on assistant service that the system keeps alive while this app holds the
 * exclusive ASSISTANT role.
 *
 * It qualifies the app through the role's VoiceInteractionService path (see
 * roles.xml: BIND_VOICE_INTERACTION permission + android.voice_interaction metadata
 * + supportsAssist flag) and covers assistant launches from the keyguard, which the
 * plain ASSIST activity filter cannot reach.
 *
 * Wake-word detection is deliberately NOT implemented here - the battery/privacy
 * tradeoff is tracked in issue #9. Every trigger is forwarded to
 * [AssistVoiceInteractionSession], which reuses [AssistActivity] and its ASR stack.
 */
class AssistVoiceInteractionService : VoiceInteractionService() {

    private var isServiceReady = false

    /** One-way latch: the system can deliver onReady even while it is winding the service down. */
    private var isTornDown = false

    override fun onReady() {
        super.onReady()
        if (isTornDown) {
            // The system can deliver onReady after onShutdown/onDestroy while it is
            // tearing the service down, so ignore this spurious signal.
            Log.w(TAG, "Ignoring onReady delivered after shutdown")
            return
        }
        isServiceReady = true
        Log.d(TAG, "VoiceInteractionService is ready")
    }

    override fun onShutdown() {
        super.onShutdown()
        Log.d(TAG, "VoiceInteractionService is shutting down")
        tearDown()
    }

    override fun onDestroy() {
        // onShutdown is not guaranteed to run before onDestroy, so tear down here too
        // to keep a late onReady or trigger from reaching an already-destroyed instance.
        tearDown()
        super.onDestroy()
    }

    private fun tearDown() {
        isTornDown = true
        isServiceReady = false
    }

    override fun onLaunchVoiceAssistFromKeyguard() {
        Log.d(TAG, "Launching assist from keyguard")
        launchAssist()
    }

    private fun launchAssist() {
        if (!isServiceReady) {
            Log.w(TAG, "Cannot launch assist: VoiceInteractionService is not ready yet")
            return
        }
        // Request assist data so the session can forward screen context to the overlay;
        // the platform gates delivery by the user's "Use screen and app data" toggle
        // (and on Android 17+ an install-time permission - see issue #7). The flag
        // constants are compile-time inlined, so older frameworks simply ignore the bits.
        showSession(
            Bundle(),
            VoiceInteractionSession.SHOW_WITH_ASSIST or
                VoiceInteractionSession.SHOW_WITH_ASSIST_STRUCTURE_SCREEN_CONTENT,
        )
    }

    companion object {
        private const val TAG = "AssistVoiceInteractionService"
    }
}