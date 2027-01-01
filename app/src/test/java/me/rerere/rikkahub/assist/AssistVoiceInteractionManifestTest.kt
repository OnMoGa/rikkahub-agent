package me.rerere.rikkahub.assist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Manifest/resource shape guards for the default-assistant VoiceInteractionService stack.
 * The framework's role qualification (roles.xml) and the voice-interaction metadata parser
 * have hard requirements - permission, filter actions, metadata resource names and the
 * supportsAssist flag - that are easy to break with a careless manifest edit and impossible
 * to catch on a dev machine without a device holding the ASSISTANT role.
 */
class AssistVoiceInteractionManifestTest {

    private val manifest = DocumentBuilderFactory.newInstance()
        .newDocumentBuilder()
        .parse(File("src/main/AndroidManifest.xml"))

    @Test
    fun voiceInteractionServiceQualifiesForTheAssistantRole() {
        val service = manifest.service(".assist.AssistVoiceInteractionService")
        assertNotNull("AssistVoiceInteractionService must be declared", service)
        service!!
        assertEquals("true", service.getAttribute("android:exported"))
        assertEquals(
            "BIND_VOICE_INTERACTION is required by the role definition",
            "android.permission.BIND_VOICE_INTERACTION",
            service.getAttribute("android:permission"),
        )
        assertTrue(
            "The service must declare the android.service.voice.VoiceInteractionService action",
            service.intentFilters().any { it.hasAction("android.service.voice.VoiceInteractionService") },
        )
        val metadata = service.metaData("android.voice_interaction")
        assertNotNull("android.voice_interaction metadata is required by the role definition", metadata)
        assertEquals(
            "@xml/voice_interaction_service",
            metadata!!.getAttribute("android:resource"),
        )
    }

    @Test
    fun sessionServiceIsExportedAndProtected() {
        val service = manifest.service(".assist.AssistVoiceInteractionSessionService")
        assertNotNull("AssistVoiceInteractionSessionService must be declared", service)
        service!!
        assertEquals("true", service.getAttribute("android:exported"))
        assertEquals(
            "android.permission.BIND_VOICE_INTERACTION",
            service.getAttribute("android:permission"),
        )
    }

    @Test
    fun recognitionServiceIsDeclaredWithSpeechMetadata() {
        val service = manifest.service(".assist.AssistRecognitionService")
        assertNotNull("AssistRecognitionService must be declared", service)
        service!!
        assertEquals("true", service.getAttribute("android:exported"))
        assertEquals(
            "android.permission.BIND_VOICE_INTERACTION",
            service.getAttribute("android:permission"),
        )
        assertTrue(
            "The service must declare the android.speech.RecognitionService + DEFAULT filter",
            service.intentFilters().any { filter ->
                filter.hasAction("android.speech.RecognitionService") &&
                    filter.hasCategory("android.intent.category.DEFAULT")
            },
        )
        val metadata = service.metaData("android.speech")
        assertNotNull("The metadata parser expects android.speech metadata on the recognizer", metadata)
        assertEquals("@xml/recognition_service", metadata!!.getAttribute("android:resource"))
    }

    @Test
    fun voiceInteractionMetadataPointsToDeclaredComponents() {
        val metadata = DocumentBuilderFactory.newInstance()
            .newDocumentBuilder()
            .parse(File("src/main/res/xml/voice_interaction_service.xml"))
            .documentElement
        assertEquals("voice-interaction-service", metadata.tagName)
        assertEquals(
            "supportsAssist is required by the role definition",
            "true",
            metadata.getAttribute("android:supportsAssist"),
        )
        assertEquals(
            "me.rerere.rikkahub.assist.AssistVoiceInteractionSessionService",
            metadata.getAttribute("android:sessionService"),
        )
        assertEquals(
            "me.rerere.rikkahub.assist.AssistRecognitionService",
            metadata.getAttribute("android:recognitionService"),
        )
        assertTrue(
            "supportsLaunchVoiceAssistFromKeyguard requires onLaunchVoiceAssistFromKeyguard in the service",
            "true" == metadata.getAttribute("android:supportsLaunchVoiceAssistFromKeyguard"),
        )
        assertTrue(
            "settingsActivity must be a declared, exported component",
            metadata.getAttribute("android:settingsActivity").isNotBlank(),
        )
        // The metadata's class references must resolve to services declared in the manifest.
        assertNotNull(
            manifest.service(".assist.AssistVoiceInteractionSessionService"),
        )
        assertNotNull(manifest.service(".assist.AssistRecognitionService"))
    }

    @Test
    fun recognitionMetadataIsParseable() {
        val metadata = DocumentBuilderFactory.newInstance()
            .newDocumentBuilder()
            .parse(File("src/main/res/xml/recognition_service.xml"))
            .documentElement
        assertEquals("recognition-service", metadata.tagName)
        assertTrue(
            "settingsActivity must be set for the system recognizer settings screen",
            metadata.getAttribute("android:settingsActivity").isNotBlank(),
        )
    }

    private fun org.w3c.dom.Document.service(name: String): Element? =
        getElementsByTagName("service").asElements()
            .firstOrNull { it.getAttribute("android:name") == name }

    private fun Element.intentFilters(): List<Element> =
        getElementsByTagName("intent-filter").asElements()

    private fun Element.hasAction(name: String): Boolean =
        getElementsByTagName("action").asElements().any { it.getAttribute("android:name") == name }

    private fun Element.hasCategory(name: String): Boolean =
        getElementsByTagName("category").asElements().any { it.getAttribute("android:name") == name }

    private fun Element.metaData(name: String): Element? =
        getElementsByTagName("meta-data").asElements()
            .firstOrNull { it.getAttribute("android:name") == name }

    private fun org.w3c.dom.NodeList.asElements(): List<Element> =
        (0 until length).mapNotNull { item(it) as? Element }
}