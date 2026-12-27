package com.example.feature.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ChatInteractionModeTest {

    @Test
    fun `chat ui state defaults to work in project mode`() {
        val state = ChatUiState()
        assertEquals(ChatInteractionMode.PROJECT, state.interactionMode)
        assertFalse(state.forceNewBuild)
        assertFalse(state.continuousEngineMode)
    }

    @Test
    fun `interaction modes expose distinct user-facing labels and hints`() {
        assertEquals("Work in Project", ChatInteractionMode.PROJECT.label)
        assertEquals("Just Chat", ChatInteractionMode.CHAT_ONLY.label)
        assert(ChatInteractionMode.PROJECT.shortHint.isNotBlank())
        assert(ChatInteractionMode.CHAT_ONLY.shortHint.isNotBlank())
    }
}
