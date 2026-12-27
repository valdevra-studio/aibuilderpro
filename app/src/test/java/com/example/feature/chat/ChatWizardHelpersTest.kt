package com.example.feature.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatWizardHelpersTest {

    @Test
    fun `detects missing api key and unloaded offline model errors`() {
        assertTrue(ChatSetupWizardHelper.isMissingAiSetupError("OpenAI API key missing. Add it in Settings → Cloud AI."))
        assertTrue(ChatSetupWizardHelper.isMissingAiSetupError("LiteRT-LM offline model is not loaded yet."))
        assertTrue(ChatSetupWizardHelper.isMissingAiSetupError("Device is offline. Load a LiteRT-LM model in Settings → Offline AI."))
        assertTrue(ChatSetupWizardHelper.isMissingAiSetupError("Firebase AI Logic is not configured yet."))
        assertTrue(ChatSetupWizardHelper.isMissingAiSetupError("HTTP 401 Unauthorized: invalid api key"))
        assertFalse(ChatSetupWizardHelper.isMissingAiSetupError("Gradle compilation failed at MainActivity.kt:42"))
        assertFalse(ChatSetupWizardHelper.isMissingAiSetupError(null))
    }

    @Test
    fun `suggests right wizard step based on error and connectivity`() {
        assertEquals(
            ChatWizardStep.OFFLINE_MODEL,
            ChatSetupWizardHelper.suggestedStepForError("Device is offline.", isOnline = false)
        )
        assertEquals(
            ChatWizardStep.CLOUD_API,
            ChatSetupWizardHelper.suggestedStepForError("OpenAI API key missing.", isOnline = true)
        )
        assertEquals(
            ChatWizardStep.OVERVIEW,
            ChatSetupWizardHelper.suggestedStepForError("No offline model loaded yet.", isOnline = true)
        )
    }

    @Test
    fun `extracts clean app name from user prompts`() {
        assertEquals(
            "Habit Pulse",
            ChatSetupWizardHelper.extractSuggestedAppName("Build an Android app named Habit Pulse with streaks")
        )
        assertEquals(
            "Expense Tracker",
            ChatSetupWizardHelper.extractSuggestedAppName("Create an expense tracker android app in Kotlin Compose")
        )
        assertEquals(
            "My Android App",
            ChatSetupWizardHelper.extractSuggestedAppName("")
        )
    }

    @Test
    fun `enriched plan prompt includes wizard selections`() {
        val enriched = ChatSetupWizardHelper.buildEnrichedPlanPrompt(
            originalPrompt = "Build a budget tracker",
            plan = ProjectPlanAnswers(
                appName = "Pocket Budget",
                storage = "Room Database",
                navigation = "Bottom Tabs",
                themeStyle = "Material 3 Dark",
                extras = setOf("Unit Tests", "Offline-First")
            )
        )
        assertTrue("Pocket Budget" in enriched)
        assertTrue("Room Database" in enriched)
        assertTrue("Bottom Tabs" in enriched)
        assertTrue("Material 3 Dark" in enriched)
        assertTrue("Unit Tests" in enriched)
        assertTrue("Offline-First" in enriched)
    }

    @Test
    fun `wizard state starts hidden with blank api key`() {
        val state = ChatWizardState()
        assertFalse(state.isVisible)
        assertEquals("", state.apiKeyInput)
        assertEquals(ChatWizardStep.OVERVIEW, state.step)
    }
}
