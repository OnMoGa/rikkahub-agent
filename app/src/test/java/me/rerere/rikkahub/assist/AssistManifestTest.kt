package me.rerere.rikkahub.assist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Manifest-level guards for the digital assistant entry point, mirroring
 * [me.rerere.rikkahub.service.MediaPlaybackManifestTest]'s DOM-parse pattern: the ASSIST +
 * DEFAULT filter is what makes the app a candidate for the exclusive ASSISTANT role, and the
 * VOICE_COMMAND alias is the headset-button coverage. Both must survive manifest edits.
 */
class AssistManifestTest {

    private val manifest = DocumentBuilderFactory.newInstance()
        .newDocumentBuilder()
        .parse(File("src/main/AndroidManifest.xml"))

    @Test
    fun assistActivityIsExportedAndHandlesAssistWithDefaultCategory() {
        val activity = manifest.getElementsByTagName("activity").asElements()
            .first { it.androidName == ".assist.AssistActivity" }
        assertEquals("true", activity.getAttribute("android:exported"))
        assertTrue(
            "AssistActivity must carry the ASSIST + DEFAULT filter to qualify for the ASSISTANT role",
            activity.intentFilters().any { filter ->
                filter.hasAction("android.intent.action.ASSIST") && filter.hasCategory("android.intent.category.DEFAULT")
            },
        )
    }

    @Test
    fun assistActivityIsTranslucentAndDoesNotLinger() {
        val activity = manifest.getElementsByTagName("activity").asElements()
            .first { it.androidName == ".assist.AssistActivity" }
        assertEquals(
            "@android:style/Theme.Translucent.NoTitleBar",
            activity.getAttribute("android:theme"),
        )
        assertEquals("true", activity.getAttribute("android:noHistory"))
        assertEquals("true", activity.getAttribute("android:excludeFromRecents"))
    }

    @Test
    fun voiceCommandAliasTargetsAssistActivity() {
        val alias = manifest.getElementsByTagName("activity-alias").asElements()
            .first { it.androidName == ".assist.VoiceCommandIntentActivity" }
        assertEquals(".assist.AssistActivity", alias.getAttribute("android:targetActivity"))
        assertEquals("true", alias.getAttribute("android:exported"))
        assertTrue(
            "Voice command alias must handle VOICE_COMMAND + DEFAULT",
            alias.intentFilters().any { filter ->
                filter.hasAction("android.intent.action.VOICE_COMMAND") && filter.hasCategory("android.intent.category.DEFAULT")
            },
        )
    }

    private fun Element.intentFilters(): List<Element> =
        getElementsByTagName("intent-filter").asElements()

    private fun Element.hasAction(name: String): Boolean =
        getElementsByTagName("action").asElements().any { it.androidName == name }

    private fun Element.hasCategory(name: String): Boolean =
        getElementsByTagName("category").asElements().any { it.androidName == name }

    private val Element.androidName: String?
        get() = getAttribute("android:name").takeIf { it.isNotBlank() }

    private fun org.w3c.dom.NodeList.asElements(): List<Element> =
        (0 until length).mapNotNull { item(it) as? Element }
}