package me.rerere.rikkahub.assist

import android.content.Intent
import android.os.Build
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import android.util.Log

/**
 * Minimal RecognitionService required by the voice interaction metadata: the framework's
 * metadata parser demands a recognitionService entry, but RikkaHub does its own
 * transcription through the configured ASR provider. This recognizer exists only to
 * satisfy the platform contract and rejects external SpeechRecognizer requests instead
 * of shadowing the app's own pipeline.
 */
class AssistRecognitionService : RecognitionService() {

    override fun onStartListening(recognizerIntent: Intent, listener: Callback) {
        Log.d(TAG, "Ignoring RecognitionService start listening request: ${recognizerIntent.action}")
        listener.error(SpeechRecognizer.ERROR_CLIENT)
    }

    override fun onCheckRecognitionSupport(recognizerIntent: Intent, supportCallback: SupportCallback) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            supportCallback.onError(SpeechRecognizer.ERROR_CLIENT)
        }
    }

    override fun onCancel(listener: Callback) {
        Log.d(TAG, "RecognitionService canceled")
    }

    override fun onStopListening(listener: Callback) {
        Log.d(TAG, "RecognitionService stop requested")
    }

    companion object {
        private const val TAG = "AssistRecognitionService"
    }
}