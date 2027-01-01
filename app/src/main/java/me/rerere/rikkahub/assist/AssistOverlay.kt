package me.rerere.rikkahub.assist

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeout
import me.rerere.asr.ASRState
import me.rerere.asr.ASRStatus
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Alert01
import me.rerere.hugeicons.stroke.Mic01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.ui.components.ui.permission.PermissionManager
import me.rerere.rikkahub.ui.components.ui.permission.PermissionRecordAudio
import me.rerere.rikkahub.ui.components.ui.permission.rememberPermissionState
import me.rerere.rikkahub.ui.hooks.CustomAsrState
import me.rerere.rikkahub.ui.hooks.rememberCustomAsrState

private enum class AssistPhase { Connecting, Listening, Transcribing, Error }

/**
 * Listening surface for the digital assistant gesture: a dim scrim over the app the gesture
 * fired in, with a bottom card showing status + live transcript. One utterance per invocation
 * — the single-shot flow mirrors [me.rerere.rikkahub.ui.pages.chat.VoiceSessionController]'s
 * `listen`, minus the continuous-session machinery (no chat queue, no TTS turn-taking).
 *
 * Listening reuses [rememberCustomAsrState] (audio focus, provider wiring, cleanup) and the
 * existing RECORD_AUDIO permission components. Timeouts are gesture-tuned: a hung assistant
 * should give up faster than chat voice mode's 120 s utterance cap.
 */
@Composable
fun AssistOverlay(
    onTranscript: (String) -> Unit,
    onCancel: () -> Unit,
) {
    val context = LocalContext.current
    val asr = rememberCustomAsrState()
    val permission = rememberPermissionState(PermissionRecordAudio)
    val granted = permission.allRequiredPermissionsGranted

    var phase by remember { mutableStateOf(AssistPhase.Connecting) }
    var transcript by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }

    // Keep the screen on while the assistant is up (voice-mode convention).
    val view = LocalView.current
    DisposableEffect(view) {
        val previous = view.keepScreenOn
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = previous }
    }

    LaunchedEffect(granted, attempt, asr) {
        if (!granted) return@LaunchedEffect
        error = null
        transcript = ""
        phase = AssistPhase.Connecting
        try {
            val final = listenOnce(asr) { state ->
                transcript = state.transcript
                phase = if (state.voiceTurn.speechEnded) {
                    AssistPhase.Transcribing
                } else {
                    AssistPhase.Listening
                }
            }
            onTranscript(final)
        } catch (e: Exception) {
            // Rethrow only when the whole session was cancelled (activity gone); a timeout
            // or ASR failure is a user-visible error state with retry.
            if (e is CancellationException && !currentCoroutineContext().isActive) throw e
            error = when (e) {
                is TimeoutCancellationException -> context.getString(R.string.assist_overlay_timeout)
                else -> e.message ?: context.getString(R.string.chat_page_voice_failed)
            }
            phase = AssistPhase.Error
        }
    }

    PermissionManager(permission) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.45f))
        ) {
            Card(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(16.dp),
                shape = MaterialTheme.shapes.extraLarge,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        when {
                            !granted -> Icon(
                                HugeIcons.Mic01,
                                null,
                                tint = MaterialTheme.colorScheme.error,
                            )
                            phase == AssistPhase.Error -> Icon(
                                HugeIcons.Alert01,
                                null,
                                tint = MaterialTheme.colorScheme.error,
                            )
                            phase == AssistPhase.Listening -> Icon(
                                HugeIcons.Mic01,
                                null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            else -> CircularProgressIndicator(
                                modifier = Modifier.size(24.dp),
                                strokeWidth = 2.dp,
                            )
                        }
                        Text(
                            text = when {
                                !granted -> stringResource(R.string.assist_overlay_permission_required)
                                phase == AssistPhase.Error -> error.orEmpty()
                                phase == AssistPhase.Transcribing -> stringResource(R.string.chat_page_voice_transcribing)
                                phase == AssistPhase.Connecting -> stringResource(R.string.assist_overlay_connecting)
                                else -> stringResource(R.string.chat_page_voice_listening)
                            },
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (phase == AssistPhase.Error && granted) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )
                    }
                    if (transcript.isNotBlank()) {
                        Text(
                            text = transcript,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (!granted) {
                            Button(onClick = { permission.requestPermissions() }) {
                                Text(stringResource(R.string.assist_overlay_grant))
                            }
                        }
                        if (phase == AssistPhase.Error && granted) {
                            TextButton(onClick = { attempt++ }) {
                                Text(stringResource(R.string.chat_page_voice_retry))
                            }
                        }
                        TextButton(
                            onClick = {
                                asr.stop()
                                onCancel()
                            }
                        ) {
                            Text(stringResource(R.string.cancel))
                        }
                    }
                }
            }
        }
    }
}

/**
 * Capture exactly one utterance: connect → live transcript until server VAD ends the turn →
 * wait for the final transcript. Throws on timeout / ASR failure; the caller maps that to the
 * error state. Mirrors VoiceSessionController.listen's checks so error messages stay consistent.
 */
private suspend fun listenOnce(
    asr: CustomAsrState,
    onState: (ASRState) -> Unit,
): String {
    asr.start {}
    withTimeout(CONNECT_TIMEOUT_MS) {
        asr.state.first {
            check(it.errorMessage == null) { it.errorMessage.orEmpty() }
            it.status != ASRStatus.Connecting
        }.also {
            check(it.status == ASRStatus.Listening || it.voiceTurn.isComplete) {
                "Unable to start speech recognition"
            }
        }
    }
    val ended = withTimeout(UTTERANCE_TIMEOUT_MS) {
        asr.state.onEach {
            check(it.errorMessage == null) { it.errorMessage.orEmpty() }
            check(it.status == ASRStatus.Listening || it.voiceTurn.isComplete) {
                "Speech recognition disconnected"
            }
            onState(it)
        }.first { it.voiceTurn.speechEnded }
    }
    asr.pauseCapture()
    onState(ended)
    return withTimeout(FINALIZE_TIMEOUT_MS) {
        asr.state.first {
            check(it.errorMessage == null) { it.errorMessage.orEmpty() }
            check(it.voiceTurn.isComplete || it.status == ASRStatus.Listening) {
                "Speech recognition disconnected before the final transcript was received"
            }
            it.voiceTurn.isComplete
        }.voiceTurn.finalText.orEmpty()
    }
}

// Gesture-tuned: shorter than voice mode's 120 s utterance cap — a hung assistant should
// surface its error, not hold the microphone for two minutes.
private const val CONNECT_TIMEOUT_MS = 15_000L
private const val UTTERANCE_TIMEOUT_MS = 60_000L
private const val FINALIZE_TIMEOUT_MS = 15_000L