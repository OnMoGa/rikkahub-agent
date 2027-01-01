package me.rerere.rikkahub.assist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-rule guards for the screen-context handoff: formatting must stay prompt-sized,
 * must degrade to nothing when the system provides no screen data, and must never alter
 * the transcript when there is no context.
 */
class AssistScreenContextTest {

    @Test
    fun `format returns null without usable content`() {
        assertNull(AssistScreenContext.format(null))
        assertNull(AssistScreenContext.format(AssistScreenContext.Extracted(null, null, "")))
        assertNull(AssistScreenContext.format(AssistScreenContext.Extracted("  ", "  ", "  \n ")))
    }

    @Test
    fun `format includes app and page only when present`() {
        val full = AssistScreenContext.format(
            AssistScreenContext.Extracted("com.example.app", "Checkout", "Cart total: 42"),
        )
        assertEquals("[Screen context] app=com.example.app page=Checkout\nCart total: 42", full)

        val textOnly = AssistScreenContext.format(
            AssistScreenContext.Extracted(null, null, "Hello world"),
        )
        assertEquals("[Screen context]\nHello world", textOnly)

        val titleOnly = AssistScreenContext.format(
            AssistScreenContext.Extracted(null, "Home", ""),
        )
        assertEquals("[Screen context] page=Home", titleOnly)
    }

    @Test
    fun `format caps the screen text`() {
        val longText = "a".repeat(AssistScreenContext.MAX_CONTEXT_CHARS + 500)
        val formatted = AssistScreenContext.format(
            AssistScreenContext.Extracted(null, null, longText),
        )
        assertEquals(
            "[Screen context]\n" + "a".repeat(AssistScreenContext.MAX_CONTEXT_CHARS),
            formatted,
        )
    }

    @Test
    fun `compose leaves transcript untouched without context`() {
        assertEquals("what is this?", AssistScreenContext.composeHandoffMessage("what is this?", null))
        assertEquals("what is this?", AssistScreenContext.composeHandoffMessage("what is this?", "  "))
    }

    @Test
    fun `compose appends context after the transcript`() {
        val message = AssistScreenContext.composeHandoffMessage(
            "what is this?",
            "[Screen context] app=com.example\nSome screen text",
        )
        assertEquals("what is this?\n\n[Screen context] app=com.example\nSome screen text", message)
        assertTrue(message.startsWith("what is this?"))
    }
}