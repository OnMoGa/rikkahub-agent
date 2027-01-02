package me.rerere.asr.providers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Turn mapping for the system recognizer: endpointing events must produce the same
 * [me.rerere.asr.ASRVoiceTurn] lifecycle the cloud adapters emit, under a synthetic item id.
 */
class SystemAsrTurnMapperTest {
    @Test
    fun `onset starts a turn under the synthetic item id`() {
        val mapper = SystemAsrTurnMapper()

        mapper.onSpeechOnset()

        assertEquals(mapper.itemId, mapper.turn.itemId)
        assertFalse(mapper.turn.speechEnded)
        assertFalse(mapper.turn.isComplete)
    }

    @Test
    fun `partials stream the transcript and start the turn if onset was missed`() {
        val mapper = SystemAsrTurnMapper()

        mapper.onPartial("hello")
        mapper.onPartial("hello world")

        assertEquals("hello world", mapper.lastPartial)
        assertEquals(mapper.itemId, mapper.turn.itemId)
        assertFalse(mapper.turn.speechEnded)
    }

    @Test
    fun `final result ends and completes the turn`() {
        val mapper = SystemAsrTurnMapper()
        mapper.onSpeechOnset()
        mapper.onPartial("hello")

        mapper.onComplete(" hello world ")

        assertTrue(mapper.turn.speechEnded)
        assertEquals("hello world", mapper.turn.finalText)
        assertTrue(mapper.turn.isComplete)
    }

    @Test
    fun `silence completes the turn with the last partial, empty included`() {
        val spoke = SystemAsrTurnMapper()
        spoke.onPartial("hello")
        spoke.onComplete(spoke.lastPartial)
        assertEquals("hello", spoke.turn.finalText)
        assertTrue(spoke.turn.isComplete)

        // No speech at all: the turn still completes (empty), so voice mode restarts
        // capture instead of hanging on a never-ending utterance.
        val silent = SystemAsrTurnMapper()
        silent.onComplete(silent.lastPartial)
        assertEquals("", silent.turn.finalText)
        assertTrue(silent.turn.isComplete)
    }

    @Test
    fun `final result without onset still completes`() {
        val mapper = SystemAsrTurnMapper()

        mapper.onComplete("hello")

        assertEquals(mapper.itemId, mapper.turn.itemId)
        assertTrue(mapper.turn.isComplete)
    }

    @Test
    fun `each mapper owns a distinct synthetic item id`() {
        assertNotEquals(SystemAsrTurnMapper().itemId, SystemAsrTurnMapper().itemId)
    }
}