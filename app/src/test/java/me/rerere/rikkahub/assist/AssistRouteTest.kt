package me.rerere.rikkahub.assist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AssistRouteTest {

    @Test
    fun `launch gate is ready when an ASR provider is configured`() {
        assertEquals(AssistRoute.LaunchGate.Ready, AssistRoute.launchGate(hasAsrProvider = true))
    }

    @Test
    fun `launch gate requires ASR setup when no provider is configured`() {
        assertEquals(AssistRoute.LaunchGate.NeedAsrSetup, AssistRoute.launchGate(hasAsrProvider = false))
    }

    @Test
    fun `blank transcript hands off nothing`() {
        assertNull(AssistRoute.handoff(null, hasChatModel = true))
        assertNull(AssistRoute.handoff("", hasChatModel = true))
        assertNull(AssistRoute.handoff("   ", hasChatModel = false))
    }

    @Test
    fun `images alone hand off even without a transcript`() {
        assertEquals(
            AssistRoute.Handoff.Send(""),
            AssistRoute.handoff(null, hasChatModel = true, hasImages = true),
        )
        assertEquals(
            AssistRoute.Handoff.Prefill(""),
            AssistRoute.handoff("  ", hasChatModel = false, hasImages = true),
        )
    }

    @Test
    fun `configured chat model sends the transcript immediately`() {
        assertEquals(
            AssistRoute.Handoff.Send("turn on the lights"),
            AssistRoute.handoff("turn on the lights", hasChatModel = true),
        )
    }

    @Test
    fun `missing chat model prefills only and trims the transcript`() {
        assertEquals(
            AssistRoute.Handoff.Prefill("hello"),
            AssistRoute.handoff("  hello  ", hasChatModel = false),
        )
    }
}