package com.example.feature.chat

import com.example.core.common.AiProviderType

enum class ChatWizardStep(val label: String) {
    OVERVIEW("Choose Setup"),
    CLOUD_API("Cloud API Key"),
    OFFLINE_MODEL("Offline Model"),
    PROJECT_PLAN("Plan App")
}

data class ProjectPlanAnswers(
    val appName: String = "",
    val storage: String = "Room Database",
    val navigation: String = "Bottom Tabs",
    val themeStyle: String = "Material 3 Dark",
    val extras: Set<String> = setOf("Unit Tests", "Search & Filter")
)

data class ChatWizardState(
    val isVisible: Boolean = false,
    val step: ChatWizardStep = ChatWizardStep.OVERVIEW,
    val pendingPrompt: String? = null,
    val friendlyNote: String? = null,
    val selectedProvider: AiProviderType = AiProviderType.GEMINI_API,
    val selectedModelId: String = AiProviderType.GEMINI_API.defaultModel,
    val apiKeyInput: String = "",
    val isTestingConnection: Boolean = false,
    val isSavingOrLoading: Boolean = false,
    val inlineStatus: String? = null,
    val inlineStatusIsPositive: Boolean = true,
    val isLoadingOfflineModelPath: String? = null,
    val planAnswers: ProjectPlanAnswers = ProjectPlanAnswers()
)

object ChatSetupWizardHelper {

    fun isMissingAiSetupError(message: String?): Boolean {
        val msg = message?.lowercase().orEmpty()
        if (msg.isBlank()) return false
        return listOf(
            "api key missing",
            "api key is missing",
            "not loaded yet",
            "no litert-lm model loaded",
            "no offline model loaded",
            "load a litert-lm model",
            "device is offline",
            "firebase ai logic is not configured",
            "firebaseapp",
            "not initialized",
            "add it in settings",
            "invalid api key",
            "incorrect api key",
            "unauthorized",
            "http 401",
            "status 401",
            "api_key_invalid",
            "permission_denied"
        ).any { it in msg }
    }

    fun suggestedStepForError(message: String?, isOnline: Boolean): ChatWizardStep {
        val msg = message?.lowercase().orEmpty()
        return when {
            !isOnline || "offline" in msg || "litert-lm" in msg || "no offline model" in msg ->
                if (!isOnline) ChatWizardStep.OFFLINE_MODEL else ChatWizardStep.OVERVIEW
            "api key" in msg || "401" in msg || "unauthorized" in msg || "api_key_invalid" in msg ->
                ChatWizardStep.CLOUD_API
            else -> ChatWizardStep.OVERVIEW
        }
    }

    fun extractSuggestedAppName(prompt: String): String {
        val cleaned = prompt.trim()
        if (cleaned.isBlank()) return "My Android App"
        val namedMatch = Regex(
            """(?:called|named)\s+["']?([A-Za-z0-9][A-Za-z0-9 _-]{1,26}?)(?=\s+(?:with|for|that|using|in|on|to)\b|["',.!?\n]|$)""",
            RegexOption.IGNORE_CASE
        ).find(cleaned)
        if (namedMatch != null) {
            return namedMatch.groupValues[1].trim().take(28)
        }
        val stripped = cleaned
            .replace(
                Regex("""^(?:build|create|make|generate|develop|design|scaffold)\s+(?:me\s+)?(?:(?:an|a|the)\s+)?""", RegexOption.IGNORE_CASE),
                ""
            )
            .replace(Regex("""\b(?:android|kotlin|compose|native|material\s*3|app|application)\b""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("""[^A-Za-z0-9 ]+"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        if (stripped.isBlank()) return "My Android App"
        val stopWords = setOf("in", "with", "for", "using", "that", "from", "and", "or", "to", "on", "of", "the", "a", "an")
        return stripped
            .split(" ")
            .takeWhile { it.lowercase() !in stopWords }
            .ifEmpty { stripped.split(" ") }
            .take(3)
            .joinToString(" ") { word -> word.replaceFirstChar { it.uppercaseChar() } }
            .take(28)
            .ifBlank { "My Android App" }
    }

    fun buildEnrichedPlanPrompt(originalPrompt: String, plan: ProjectPlanAnswers): String {
        val name = plan.appName.trim().ifBlank { extractSuggestedAppName(originalPrompt) }
        val baseGoal = originalPrompt.trim().ifBlank {
            "Build a complete native Android Kotlin + Jetpack Compose + Material 3 app called $name."
        }
        val extrasText = if (plan.extras.isEmpty()) "Clean M3 polish" else plan.extras.joinToString(", ")
        return buildString {
            append(baseGoal)
            append("\n\nProject Wizard Blueprint (Native Android Kotlin + Compose + Material 3):")
            append("\n- App Name: ").append(name)
            append("\n- Persistence: ").append(plan.storage)
            append("\n- Navigation: ").append(plan.navigation)
            append("\n- Theme & Look: ").append(plan.themeStyle)
            append("\n- Included Features: ").append(extrasText)
            append("\n- Platform: 100% Native Android (Kotlin, Jetpack Compose, Material 3, Coroutines/StateFlow)")
        }
    }
}
