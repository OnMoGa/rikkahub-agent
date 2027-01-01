package me.rerere.rikkahub.assist

import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.util.Log

/**
 * Creates [AssistVoiceInteractionSession] instances when the assistant is triggered.
 * The system binds this service by class name (referenced from the voice interaction
 * metadata XML); BIND_VOICE_INTERACTION guards the binding.
 */
class AssistVoiceInteractionSessionService : VoiceInteractionSessionService() {

    override fun onNewSession(args: Bundle?): VoiceInteractionSession {
        Log.d(TAG, "Creating new VoiceInteractionSession")
        return AssistVoiceInteractionSession(applicationContext)
    }

    companion object {
        private const val TAG = "AssistVoiceInteractionSessionService"
    }
}