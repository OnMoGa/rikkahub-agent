package me.rerere.asr.providers

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.rerere.asr.ASRController
import me.rerere.asr.ASRProviderSetting
import me.rerere.asr.ASRState
import me.rerere.asr.ASRStatus
import me.rerere.asr.ASRVoiceTurn
import me.rerere.asr.appendAmplitude
import kotlin.uuid.Uuid

private const val TAG = "SystemASR"

/**
 * Android built-in speech recognition (`SpeechRecognizer`) controller.
 *
 * No API key and no third-party account: the on-device recognizer is used when
 * [ASRProviderSetting.SystemAsr.useOnDevice] is set and the device supports it (API 31+),
 * otherwise the system default recognition service handles the request — devices without
 * on-device support fall back gracefully.
 *
 * The recognizer owns mic capture and endpointing, so this adapter only maps its callbacks
 * onto the shared [ASRState] contract: partial results stream the live transcript, and
 * endpointing (final result, or silence / no-match) completes the turn under a synthetic
 * item id — so [ASRVoiceTurn] consumers (voice mode's TTS mic-pause logic, the assistant
 * overlay) see the utterance as active. [pauseCapture] stays a safe no-op: by the time the
 * final result lands, the recognizer session is already over.
 */
class SystemAsrController(
    private val context: Context,
    private val provider: ASRProviderSetting.SystemAsr,
) : ASRController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow(ASRState(isAvailable = true))
    override val state: StateFlow<ASRState> = _state.asStateFlow()

    private var recognizer: SpeechRecognizer? = null
    private var onTranscriptChange: ((String) -> Unit)? = null
    private val mapper = SystemAsrTurnMapper()

    // Set by stop(): the final result (or an error) still to come ends the session.
    private var stopRequested = false

    // True while the live session runs on the on-device recognizer. Language errors
    // then get one automatic retry on the default recognition service, which accepts
    // a wider language set than the provisioned on-device packs do.
    private var startedOnDevice = false
    private var languageFallbackUsed = false

    override fun start(onTranscriptChange: (String) -> Unit) {
        if (state.value.isRecording) return
        if (ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            setError("Microphone permission is required")
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            setError("No speech recognition service is available on this device")
            return
        }

        this.onTranscriptChange = onTranscriptChange
        languageFallbackUsed = false
        _state.update {
            it.copy(status = ASRStatus.Listening, transcript = "", errorMessage = null)
        }
        // SpeechRecognizer must be created and driven from a thread with a Looper; the
        // scope is Main.immediate, which also covers background callers.
        scope.launch {
            runCatching {
                val rec = createRecognizer()
                recognizer = rec
                rec.setRecognitionListener(listener)
                rec.startListening(buildIntent())
            }.onFailure {
                Log.e(TAG, "Failed to start system speech recognition", it)
                setError(it.message ?: "Failed to start speech recognition")
            }
        }
    }

    override fun stop() {
        if (!state.value.isRecording) return
        if (mapper.turn.speechEnded) {
            // The recognizer session already ended with the final result: nothing to flush.
            goIdle()
            return
        }
        // House stop semantics (cf. MiMoASRController): request the final transcript,
        // let it land through the transcript callback, then go idle.
        stopRequested = true
        _state.update { it.copy(status = ASRStatus.Stopping) }
        runCatching { recognizer?.stopListening() }
    }

    override fun dispose() {
        runCatching { recognizer?.cancel() }
        runCatching { recognizer?.destroy() }
        recognizer = null
        onTranscriptChange = null
        scope.cancel()
    }

    private fun createRecognizer(): SpeechRecognizer {
        val onDeviceSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            provider.useOnDevice &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        startedOnDevice = onDeviceSupported
        if (!onDeviceSupported) return SpeechRecognizer.createSpeechRecognizer(context)
        return runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(context) }
            .getOrElse {
                startedOnDevice = false
                // On-device support vanished between check and create: fall back gracefully.
                Log.w(TAG, "On-device recognizer unavailable, using default service", it)
                SpeechRecognizer.createSpeechRecognizer(context)
            }
    }

    private fun buildIntent(): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        if (provider.language.isNotBlank()) {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, provider.language)
        }
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {}

        override fun onBeginningOfSpeech() {
            mapper.onSpeechOnset()
            _state.update { it.copy(voiceTurn = mapper.turn) }
        }

        override fun onRmsChanged(rmsdB: Float) {
            // Best-effort waveform level on the shared -60..0 dB amplitude curve.
            val amplitude = ((rmsdB + 60f) / 60f).coerceIn(0f, 1f)
            _state.update { it.copy(amplitudes = it.amplitudes.appendAmplitude(amplitude)) }
        }

        override fun onBufferReceived(buffer: ByteArray?) {}

        override fun onEndOfSpeech() {}

        override fun onPartialResults(partialResults: Bundle?) {
            val text = partialResults.firstRecognition() ?: return
            mapper.onPartial(text)
            _state.update { it.copy(transcript = text, voiceTurn = mapper.turn) }
            publishTranscript(text)
        }

        override fun onEvent(eventType: Int, params: Bundle?) {}

        override fun onResults(results: Bundle?) {
            val text = results.firstRecognition().orEmpty()
            mapper.onComplete(text)
            _state.update {
                it.copy(
                    transcript = text,
                    voiceTurn = mapper.turn,
                    // A user-initiated stop ends the session once the final result lands.
                    status = if (stopRequested) ASRStatus.Idle else it.status,
                )
            }
            publishTranscript(text)
        }

        override fun onError(error: Int) {
            when (error) {
                // On-device language packs reject hints the default recognition service
                // accepts (bare codes like "en", locale variants): retry once on the
                // default service before surfacing the error to the user.
                SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> {
                    when {
                        stopRequested -> goIdle()
                        startedOnDevice && !languageFallbackUsed -> {
                            languageFallbackUsed = true
                            Log.w(
                                TAG,
                                "On-device recognizer rejected the language hint; " +
                                    "retrying on the default recognition service",
                            )
                            restartOnDefaultService()
                        }
                        else -> setError(error.userMessage())
                    }
                }
                // Silence / no-match endpointing: complete the turn with the last partial
                // (empty text completes too — voice mode restarts capture, the assistant
                // overlay simply ends the gesture).
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
                SpeechRecognizer.ERROR_NO_MATCH -> {
                    mapper.onComplete(mapper.lastPartial)
                    _state.update {
                        it.copy(
                            voiceTurn = mapper.turn,
                            status = if (stopRequested) ASRStatus.Idle else it.status,
                        )
                    }
                }
                else -> {
                    if (stopRequested) {
                        // User-initiated stop: anything after it is not user-facing.
                        goIdle()
                    } else {
                        setError(error.userMessage())
                    }
                }
            }
        }
    }

    private fun restartOnDefaultService() {
        val previous = recognizer
        recognizer = null
        runCatching { previous?.cancel() }
        runCatching { previous?.destroy() }
        scope.launch {
            runCatching {
                val rec = SpeechRecognizer.createSpeechRecognizer(context)
                recognizer = rec
                startedOnDevice = false
                rec.setRecognitionListener(listener)
                rec.startListening(buildIntent())
            }.onFailure {
                Log.e(TAG, "Failed to restart speech recognition on the default service", it)
                setError(it.message ?: "Failed to start speech recognition")
            }
        }
    }

    private fun publishTranscript(text: String) {
        scope.launch { onTranscriptChange?.invoke(text) }
    }

    private fun goIdle() {
        _state.update { it.copy(status = ASRStatus.Idle) }
    }

    private fun setError(message: String) {
        _state.update {
            it.copy(
                status = ASRStatus.Error,
                errorMessage = message
            )
        }
    }

    private fun Bundle?.firstRecognition(): String? = this
        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
        ?.firstOrNull()
}

private fun Int.userMessage(): String = when (this) {
    SpeechRecognizer.ERROR_AUDIO -> "Audio recording error"
    SpeechRecognizer.ERROR_SERVER -> "Speech recognition service error"
    SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> "Speech recognition service disconnected"
    SpeechRecognizer.ERROR_NETWORK -> "Speech recognition needs a network connection"
    SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Speech recognition service timed out"
    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is required"
    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech recognizer is busy, try again"
    SpeechRecognizer.ERROR_TOO_MANY_REQUESTS -> "Too many recognition requests, try again later"
    SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> "Speech recognition language not supported"
    SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "Speech recognition language unavailable"
    SpeechRecognizer.ERROR_CLIENT -> "Speech recognition client error"
    else -> "Speech recognition failed (error $this)"
}

/**
 * Pure mapping of SpeechRecognizer endpointing events onto the [ASRVoiceTurn] lifecycle.
 * The system recognizer has no server item ids, so the mapper owns one synthetic id.
 * Kept free of Android dependencies so JVM unit tests can drive the turn semantics.
 */
internal class SystemAsrTurnMapper {
    val itemId: String = Uuid.random().toString()

    var turn: ASRVoiceTurn = ASRVoiceTurn()
        private set

    /** Latest partial transcript, used to complete the turn on silence / no-match. */
    var lastPartial: String = ""
        private set

    fun onSpeechOnset() {
        turn = turn.started(itemId)
    }

    fun onPartial(text: String) {
        lastPartial = text
        turn = turn.started(itemId)
    }

    /** Final result — or silence / no-match endpointing completing with the last partial. */
    fun onComplete(text: String) {
        turn = turn.stopped(itemId).completed(itemId, text)
    }
}