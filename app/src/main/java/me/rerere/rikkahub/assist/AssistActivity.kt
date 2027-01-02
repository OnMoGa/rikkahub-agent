package me.rerere.rikkahub.assist

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import me.rerere.rikkahub.R
import me.rerere.rikkahub.RouteActivity
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.getCurrentChatModel
import me.rerere.rikkahub.data.datastore.getSelectedASRProvider
import me.rerere.rikkahub.ui.theme.RikkahubTheme
import me.rerere.rikkahub.utils.base64Decode
import me.rerere.rikkahub.utils.base64Encode
import org.koin.android.ext.android.inject

/**
 * Digital assistant gesture entry point — the activity behind the
 * `android.intent.action.ASSIST` (+ `DEFAULT`) manifest filter that makes this app a
 * candidate for the exclusive `android.app.role.ASSISTANT` role.
 *
 * Flow: gate on ASR configuration → show the [AssistOverlay] listening surface → hand the
 * finished transcript and any captured attachments to [RouteActivity] via
 * [AssistRoute.ACTION_ASSIST_CHAT], which opens a fresh chat and (when a chat model is
 * configured) sends them immediately. Cancel / empty gestures simply finish.
 *
 * The system passes the foreground app as `Intent.EXTRA_ASSIST_PACKAGE`; screen context
 * scraped by [AssistVoiceInteractionSession] arrives as a follow-up
 * [AssistScreenContext.ACTION_ASSIST_CONTEXT] intent and is folded into the handoff
 * message. There is no pre-recorded audio extra — the app listens on its own.
 *
 * Manifest shape (translucent + noHistory + own task affinity + singleTask) follows
 * Home Assistant's AssistActivity: the overlay appears over whatever app the gesture fired
 * in, and the gesture activity never lingers in recents or the back stack.
 */
class AssistActivity : ComponentActivity() {

    private val settingsStore: SettingsStore by inject()

    /** Foreground app identity from the launch intent (best effort). */
    private var assistPackage: String? = null

    /** Screen context stashed from [AssistScreenContext.ACTION_ASSIST_CONTEXT] intents. */
    private var screenContextTitle: String? = null
    private var screenContextText: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent?.getStringExtra(Intent.EXTRA_ASSIST_PACKAGE)?.let { pkg ->
            Log.i(TAG, "assistant gesture invoked over $pkg")
            assistPackage = pkg
        }
        // Defensive: if the session's context intent ever arrives first, absorb it and
        // still run the normal overlay flow.
        absorbScreenContext(intent)
        decideEntry()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == AssistScreenContext.ACTION_ASSIST_CONTEXT) {
            // Screen context for the running overlay arrived after launch (the system
            // collects it asynchronously). Stash it for the next handoff; do not restart
            // the listening session.
            absorbScreenContext(intent)
            return
        }
        // singleTask: the gesture can re-fire while the overlay is open. Restart the session.
        setIntent(intent)
        recreate()
    }

    private fun absorbScreenContext(intent: Intent?) {
        if (intent?.action != AssistScreenContext.ACTION_ASSIST_CONTEXT) return
        intent.getStringExtra(AssistScreenContext.EXTRA_PAGE_TITLE)?.let { screenContextTitle = it }
        intent.getStringExtra(AssistScreenContext.EXTRA_SCREEN_TEXT)?.let {
            screenContextText = it.base64Decode()
        }
    }

    private fun decideEntry() {
        lifecycleScope.launch {
            val settings = settingsStore.settingsFlow.first()
            when (AssistRoute.launchGate(settings.getSelectedASRProvider() != null)) {
                AssistRoute.LaunchGate.NeedAsrSetup -> {
                    // Voice-mode convention: point the user at speech settings instead of
                    // showing a dead overlay.
                    Toast.makeText(
                        this@AssistActivity,
                        R.string.chat_page_voice_configure_asr,
                        Toast.LENGTH_SHORT,
                    ).show()
                    startActivity(
                        Intent(this@AssistActivity, RouteActivity::class.java).apply {
                            putExtra(RouteActivity.EXTRA_OPEN_SPEECH_SETTINGS, true)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                        }
                    )
                    finish()
                }

                AssistRoute.LaunchGate.Ready -> setContent {
                    RikkahubTheme {
                        AssistOverlay(
                            onCancel = { finish() },
                            onHandoff = ::deliverToChat,
                        )
                    }
                }
            }
        }
    }

    private fun deliverToChat(transcript: String, images: List<Uri>) {
        lifecycleScope.launch {
            // Re-check the chat model at delivery time — the user may have removed it while
            // the overlay was open. No model => prefill only, never auto-send.
            val settings = settingsStore.settingsFlow.first()
            val handoff = AssistRoute.handoff(
                transcript,
                hasChatModel = settings.getCurrentChatModel() != null,
                hasImages = images.isNotEmpty(),
            )
            if (handoff == null) {
                finish()
                return@launch
            }
            val screenContext = AssistScreenContext.format(
                AssistScreenContext.Extracted(
                    packageName = assistPackage,
                    pageTitle = screenContextTitle,
                    text = screenContextText.orEmpty(),
                ),
            )
            startActivity(
                Intent(this@AssistActivity, RouteActivity::class.java).apply {
                    action = AssistRoute.ACTION_ASSIST_CHAT
                    putExtra(
                        AssistRoute.EXTRA_TRANSCRIPT,
                        AssistScreenContext.composeHandoffMessage(transcript, screenContext),
                    )
                    putExtra(
                        AssistRoute.EXTRA_AUTO_SEND,
                        handoff is AssistRoute.Handoff.Send,
                    )
                    putStringArrayListExtra(
                        AssistRoute.EXTRA_IMAGES,
                        ArrayList(images.map { it.toString() }),
                    )
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
            )
            finish()
        }
    }

    private companion object {
        const val TAG = "AssistActivity"
    }
}