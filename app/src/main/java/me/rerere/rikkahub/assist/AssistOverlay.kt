package me.rerere.rikkahub.assist

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import me.rerere.ai.provider.BuiltInTools
import me.rerere.ai.ui.UIMessagePart
import me.rerere.asr.ASRState
import me.rerere.asr.ASRStatus
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.getCurrentAssistant
import me.rerere.rikkahub.data.datastore.getCurrentChatModel
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.service.RikkaAccessibilityService
import me.rerere.rikkahub.ui.components.ai.ChatInput
import me.rerere.rikkahub.ui.components.ai.ImagePickButton
import me.rerere.rikkahub.ui.components.ai.SearchMode
import me.rerere.rikkahub.ui.components.ai.ScreenshotButton
import me.rerere.rikkahub.ui.components.ai.TakePicButton
import me.rerere.rikkahub.ui.components.ai.rememberChatAttachmentPickerActions
import me.rerere.rikkahub.ui.components.ui.permission.PermissionManager
import me.rerere.rikkahub.ui.components.ui.permission.PermissionRecordAudio
import me.rerere.rikkahub.ui.components.ui.permission.rememberPermissionState
import me.rerere.rikkahub.ui.context.LocalASRState
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.context.Navigator
import me.rerere.rikkahub.ui.hooks.ChatInputState
import me.rerere.rikkahub.ui.hooks.CustomAsrState
import me.rerere.rikkahub.ui.hooks.rememberCustomAsrState
import me.rerere.rikkahub.ui.pages.chat.VoicePhase
import me.rerere.rikkahub.ui.pages.chat.VoiceSessionState
import me.rerere.rikkahub.ui.theme.LocalDarkMode
import org.koin.compose.koinInject
import com.dokar.sonner.Toaster
import com.dokar.sonner.ToastType
import com.dokar.sonner.rememberToasterState
import dev.chrisbanes.haze.rememberHazeState
import java.io.ByteArrayOutputStream

private enum class AssistPhase { Connecting, Listening, Transcribing, Error }

/**
 * Listening surface for the digital assistant gesture: a dim scrim over the app the gesture
 * fired in, with the main chat window's [ChatInput] as the bottom bar — the overlay is the
 * same composer as the chat, so the spoken words type straight into its text field. One
 * utterance per invocation; the single-shot flow mirrors
 * [me.rerere.rikkahub.ui.pages.chat.VoiceSessionController]'s `listen`, minus the
 * continuous-session machinery (no chat queue, no TTS turn-taking). The phase mapping onto
 * [VoiceSessionState] lets [ChatInput]'s voice row carry status / retry / end without a
 * ChatVM.
 *
 * Attachments: the "+" button opens the chat's capture choices — camera, screenshot and
 * gallery. Starting a capture stands the auto-listen down (`manualMode`): the user finishes
 * composing and sends by hand, and the handoff carries the captured images alongside the
 * transcript. The screenshot is an accessibility capture of the display, so the overlay
 * hides itself while the grab runs — the shot shows the app underneath, not the overlay.
 *
 * Listening reuses [rememberCustomAsrState] (audio focus, provider wiring, cleanup) and the
 * existing RECORD_AUDIO permission components. Timeouts are gesture-tuned: a hung assistant
 * should give up faster than chat voice mode's 120 s utterance cap.
 */
@Composable
fun AssistOverlay(
    onHandoff: (String, List<Uri>) -> Unit,
    onCancel: () -> Unit,
) {
    val context = LocalContext.current
    val asr = rememberCustomAsrState()
    val permission = rememberPermissionState(PermissionRecordAudio)
    val granted = permission.allRequiredPermissionsGranted
    val settingsStore = koinInject<SettingsStore>()
    val filesManager: FilesManager = koinInject()
    val settings by settingsStore.settingsFlow.collectAsStateWithLifecycle()
    // Haze can't sample the other app's window under a translucent activity, so the shared
    // input surface always renders opaque here.
    val surfaceSettings = remember(settings) {
        settings.copy(displaySetting = settings.displaySetting.copy(enableBlurEffect = false))
    }
    val inputState = remember { ChatInputState() }
    val scope = rememberCoroutineScope()
    val toaster = rememberToasterState()

    var phase by remember { mutableStateOf(AssistPhase.Connecting) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var captureMenu by remember { mutableStateOf(false) }
    // Set once a capture starts: the gesture's auto-listen stands down and the user sends
    // manually with the attachment in the composer.
    var manualMode by remember { mutableStateOf(false) }
    // True while the display is being grabbed for a screenshot: the overlay draws nothing so
    // the capture shows the app underneath instead of the overlay itself.
    var capturing by remember { mutableStateOf(false) }

    // Keep the screen on while the assistant is up (voice-mode convention).
    val view = LocalView.current
    DisposableEffect(view) {
        val previous = view.keepScreenOn
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = previous }
    }

    LaunchedEffect(granted, attempt, asr, manualMode) {
        if (!granted || manualMode) return@LaunchedEffect
        error = null
        phase = AssistPhase.Connecting
        try {
            val final = listenOnce(asr) { state ->
                // Type the words into the shared composer as they arrive.
                inputState.setMessageText(state.transcript)
                phase = if (state.voiceTurn.speechEnded) {
                    AssistPhase.Transcribing
                } else {
                    AssistPhase.Listening
                }
            }
            onHandoff(final, inputState.capturedImages())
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

    val voiceState = if (granted && !manualMode) {
        VoiceSessionState(
            phase = when (phase) {
                AssistPhase.Connecting -> VoicePhase.Connecting
                AssistPhase.Listening -> VoicePhase.Listening
                AssistPhase.Transcribing -> VoicePhase.Transcribing
                AssistPhase.Error -> VoicePhase.Error
            },
            // The transcript lives in the composer's text field; keep the voice row from
            // duplicating it.
            error = error,
        )
    } else {
        VoiceSessionState()
    }

    PermissionManager(permission) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (capturing) Modifier
                    else Modifier.background(Color.Black.copy(alpha = 0.45f))
                )
        ) {
            if (!capturing) {
                // The gesture surface has no navigation host: model-sheet / search-picker
                // navigation attempts become harmless no-ops instead of crashing on the
                // missing Navigator.
                CompositionLocalProvider(
                    LocalNavController provides Navigator(mutableListOf()),
                    LocalASRState provides asr,
                    LocalSettings provides surfaceSettings,
                    LocalToaster provides toaster,
                ) {
                    // Sonner renders inside a Popup, so this floats above the scrim without
                    // taking layout space; it shows ChatInput / capture toasts.
                    Toaster(
                        state = toaster,
                        darkTheme = LocalDarkMode.current,
                        richColors = true,
                        alignment = Alignment.TopCenter,
                        showCloseButton = true,
                    )
                    val attachmentActions = rememberChatAttachmentPickerActions(
                        inputState = inputState,
                        setting = surfaceSettings,
                        onAttachmentAdded = { captureMenu = false },
                    )

                    // Pause the gesture's auto-listen before a capture leaves the overlay:
                    // the camera / picker activities would interrupt the mic session anyway.
                    fun pauseForCapture() {
                        captureMenu = false
                        manualMode = true
                        asr.stop()
                    }

                    fun handoffComposer() {
                        val text = inputState.textContent.text.toString()
                        val images = inputState.capturedImages()
                        if (text.isNotBlank() || images.isNotEmpty()) {
                            onHandoff(text, images)
                        }
                    }

                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth(),
                    ) {
                        if (!granted) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.assist_overlay_permission_required),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f),
                                )
                                Button(onClick = { permission.requestPermissions() }) {
                                    Text(stringResource(R.string.assist_overlay_grant))
                                }
                                TextButton(onClick = onCancel) {
                                    Text(stringResource(R.string.cancel))
                                }
                            }
                        }
                        ChatInput(
                            state = inputState,
                            loading = false,
                            settings = surfaceSettings,
                            hazeState = rememberHazeState(),
                            enableSearch = surfaceSettings.getCurrentAssistant().enableWebSearch,
                            onUpdateSearchMode = { mode ->
                                scope.launch {
                                    settingsStore.update { s ->
                                        val current = s.getCurrentAssistant()
                                        val model = s.getCurrentChatModel()
                                        s.copy(
                                            assistants = s.assistants.map { assistant ->
                                                if (assistant.id == current.id) {
                                                    assistant.copy(enableWebSearch = mode == SearchMode.LOCAL)
                                                } else {
                                                    assistant
                                                }
                                            },
                                            providers = if (model == null) {
                                                s.providers
                                            } else {
                                                s.providers.map { provider ->
                                                    provider.editModel(
                                                        model.copy(
                                                            tools = if (mode == SearchMode.BUILT_IN) {
                                                                model.tools + BuiltInTools.Search
                                                            } else {
                                                                model.tools - BuiltInTools.Search
                                                            },
                                                        )
                                                    )
                                                }
                                            },
                                        )
                                    }
                                }
                            },
                            onUpdateChatModel = { model ->
                                scope.launch {
                                    settingsStore.updateAssistantModel(
                                        surfaceSettings.getCurrentAssistant().id,
                                        model.id,
                                    )
                                }
                            },
                            onUpdateAssistant = { assistant ->
                                scope.launch {
                                    settingsStore.update { s ->
                                        s.copy(
                                            assistants = s.assistants.map {
                                                if (it.id == assistant.id) assistant else it
                                            }
                                        )
                                    }
                                }
                            },
                            onUpdateSearchService = { index ->
                                scope.launch {
                                    settingsStore.update { it.copy(searchServiceSelected = index) }
                                }
                            },
                            onMoreClick = { captureMenu = true },
                            onCancelClick = onCancel,
                            onSendClick = { handoffComposer() },
                            onLongSendClick = { handoffComposer() },
                            onStartVoiceMode = { attempt++ },
                            voiceState = voiceState,
                            onStopVoiceMode = {
                                asr.stop()
                                onCancel()
                            },
                        )
                    }
                    if (captureMenu) {
                        val sheetState = rememberBottomSheetState(
                            initialValue = SheetValue.Hidden,
                            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
                        )
                        ModalBottomSheet(
                            sheetState = sheetState,
                            onDismissRequest = { captureMenu = false },
                        ) {
                            FlowRow(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.Start),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                TakePicButton(onLaunchCamera = {
                                    pauseForCapture()
                                    attachmentActions.onTakePicture()
                                })
                                ScreenshotButton(onClick = {
                                    val service = RikkaAccessibilityService.instance
                                    if (service == null) {
                                        captureMenu = false
                                        toaster.show(
                                            context.getString(R.string.assist_overlay_screenshot_unavailable),
                                            type = ToastType.Error,
                                        )
                                    } else {
                                        pauseForCapture()
                                        scope.launch {
                                            capturing = true
                                            // Let the hidden state render before the display
                                            // is grabbed, or the shot would include the
                                            // overlay itself.
                                            withFrameNanos { }
                                            delay(SCREENSHOT_HIDE_SETTLE_MS)
                                            val outcome = service.captureScreenshot(0)
                                            capturing = false
                                            when (outcome) {
                                                is RikkaAccessibilityService.ScreenshotOutcome.Success -> {
                                                    val bytes = ByteArrayOutputStream().also {
                                                        outcome.bitmap.compress(
                                                            Bitmap.CompressFormat.PNG, 100, it
                                                        )
                                                    }.toByteArray()
                                                    outcome.bitmap.recycle()
                                                    inputState.addImages(
                                                        filesManager.createChatFilesByByteArrays(listOf(bytes))
                                                    )
                                                }
                                                is RikkaAccessibilityService.ScreenshotOutcome.Failure -> {
                                                    toaster.show(
                                                        context.getString(
                                                            R.string.assist_overlay_screenshot_failed,
                                                            outcome.reason,
                                                        ),
                                                        type = ToastType.Error,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                })
                                ImagePickButton(onClick = {
                                    pauseForCapture()
                                    attachmentActions.onPickImage()
                                })
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The composer's captured attachments as URIs, ready for the gesture handoff. */
private fun ChatInputState.capturedImages(): List<Uri> =
    messageContent.filterIsInstance<UIMessagePart.Image>().map { it.url.toUri() }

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

// heuristic: one frame plus a short settle so the overlay's hidden state is presented
// before the accessibility service grabs the display.
private const val SCREENSHOT_HIDE_SETTLE_MS = 150L