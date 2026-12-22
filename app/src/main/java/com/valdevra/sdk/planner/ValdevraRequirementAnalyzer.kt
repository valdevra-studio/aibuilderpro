package com.valdevra.sdk.planner

import kotlinx.serialization.Serializable

/**
 * Extracts structured native Android requirements, complexity-scaled architecture,
 * permissions, and targeted clarifying questions from natural-language prompts.
 */
@Serializable
enum class ArchitectureTier(val label: String) {
    COMPACT_MVVM("Compact Compose + MVVM"),
    OFFLINE_FIRST_CLEAN("Clean Architecture + Room Offline-First"),
    MODULAR_MULTI_LAYER("Modular Clean Architecture + Data/Domain/UI")
}

@Serializable
data class RequirementAnalysis(
    val appPurpose: String,
    val architectureTier: ArchitectureTier,
    val screens: List<String>,
    val dataModels: List<String>,
    val permissions: List<String>,
    val integrations: List<String>,
    val securityRequirements: List<String>,
    val testingStrategy: List<String>,
    val clarifyingQuestions: List<String>,
    val userRoles: List<String> = listOf("Standard User"),
    val backgroundWork: List<String> = emptyList(),
    val offlineCapable: Boolean = false
) {
    fun formatMarkdown(): String = buildString {
        appendLine("## Architecture Plan")
        appendLine("- **Purpose:** $appPurpose")
        appendLine("- **Tier:** ${architectureTier.label}")
        appendLine("- **Offline-capable:** ${if (offlineCapable) "Yes" else "Optional"}")
        appendLine("- **User roles:** ${userRoles.joinToString(", ")}")
        appendLine("- **Screens (${screens.size}):** ${screens.joinToString(", ")}")
        appendLine("- **Models (${dataModels.size}):** ${dataModels.joinToString(", ")}")
        appendLine("- **Permissions:** ${permissions.joinToString(", ")}")
        appendLine("- **Integrations:** ${integrations.joinToString(", ")}")
        if (backgroundWork.isNotEmpty()) {
            appendLine("- **Background work:** ${backgroundWork.joinToString(", ")}")
        }
        if (clarifyingQuestions.isNotEmpty()) {
            appendLine("- **Clarifying questions:**")
            clarifyingQuestions.forEach { appendLine("  - $it") }
        }
    }.trim()
}

object ValdevraRequirementAnalyzer {

    fun analyze(prompt: String): RequirementAnalysis {
        val clean = prompt.trim()
        val lower = clean.lowercase()

        val hasAuth = listOf("login", "auth", "account", "sign in", "sign-in", "profile", "user").any { it in lower }
        val hasAdmin = listOf("admin", "moderator", "manager", "role", "teacher", "doctor", "staff").any { it in lower }
        val hasDb = listOf("save", "offline", "room", "note", "todo", "task", "habit", "expense", "budget", "journal", "database", "persist", "history").any { it in lower }
        val hasApi = listOf("api", "rest", "sync", "cloud", "server", "retrofit", "fetch", "weather", "news", "backend").any { it in lower }
        val hasCamera = listOf("camera", "photo", "scan", "qr", "barcode", "picture", "image").any { it in lower }
        val hasLocation = listOf("location", "gps", "map", "distance", "nearby").any { it in lower }
        val hasNotif = listOf("notify", "notification", "reminder", "alarm", "alert", "schedule").any { it in lower }
        val hasWorker = listOf("background", "periodic", "sync", "worker", "workmanager", "reminder").any { it in lower }
        val hasCharts = listOf("chart", "graph", "analytics", "dashboard", "stats", "report", "spending").any { it in lower }
        val isOfflineExplicit = "offline" in lower || "local" in lower || "on-device" in lower

        val complexitySignals = listOf(hasAuth, hasDb, hasApi, hasCamera, hasLocation, hasNotif, hasWorker, hasCharts).count { it }
        val tier = when {
            complexitySignals >= 4 -> ArchitectureTier.MODULAR_MULTI_LAYER
            complexitySignals >= 2 || hasDb || hasApi -> ArchitectureTier.OFFLINE_FIRST_CLEAN
            else -> ArchitectureTier.COMPACT_MVVM
        }

        val screens = buildList {
            add("Home / Overview Screen")
            if (hasAuth) add("Sign-In / Profile Screen")
            if (hasDb || hasApi) add("Detail & Edit Screen")
            if (hasCharts) add("Analytics Dashboard Screen")
            if (hasCamera) add("Capture / Picker Screen")
            if (hasLocation) add("Location / Map Screen")
            add("Settings Screen")
        }

        val models = buildList {
            add("UiState (sealed Loading / Success / Error)")
            if (hasAuth) add("UserProfile")
            if (hasDb) add("PrimaryRecordEntity + DAO")
            if (hasApi) add("RemoteDto + Repository Mapper")
            if (hasCharts) add("MetricPoint")
        }

        val userRoles = buildList {
            add(if (hasAuth) "Authenticated User" else "Standard User")
            if (hasAdmin) add("Admin / Manager")
            if (isOfflineExplicit) add("Offline User")
        }

        val backgroundWork = buildList {
            if (hasWorker && hasApi) add("Periodic WorkManager sync worker")
            if (hasNotif) add("Scheduled reminder / notification worker")
            if (hasDb && !hasWorker) add("Room backup / maintenance job (optional)")
        }

        val permissions = buildList {
            if (hasApi) add("android.permission.INTERNET (install-time)")
            if (hasCamera) add("android.permission.CAMERA (runtime) or zero-permission Photo Picker")
            if (hasLocation) add("android.permission.ACCESS_FINE_LOCATION (runtime)")
            if (hasNotif) add("android.permission.POST_NOTIFICATIONS (runtime on API 33+)")
        }.ifEmpty { listOf("No special Android permissions required") }

        val integrations = buildList {
            add("Jetpack Compose Material 3")
            add("Kotlin Coroutines & StateFlow")
            if (hasDb) add("Room + KSP")
            if (hasApi) add("Retrofit / OkHttp + Kotlin Serialization")
            if (hasWorker) add("AndroidX WorkManager")
            if (hasAuth) add("Jetpack Credential Manager")
            if (hasCharts) add("Native Compose Canvas Charts")
        }

        val security = buildList {
            add("Keep secrets out of source code and logs")
            if (hasApi) add("Enforce HTTPS endpoints only (no cleartext traffic)")
            if (hasAuth) add("Store tokens securely via Android Keystore / encrypted preferences")
            if (hasDb) add("Validate all user inputs before persistence")
        }

        val testing = buildList {
            add("JUnit unit tests for ViewModel state transitions")
            if (hasDb) add("Robolectric in-memory Room DAO & Repository tests")
            if (hasApi) add("Mock/faked API error & offline fallback tests")
            add("Compose UI smoke tests verifying key tags and accessibility")
        }

        val questions = buildList {
            if (!hasAuth && (hasApi || hasDb)) {
                add("Should user data stay local on this device, or sync across devices with Google Sign-In?")
            }
            if (hasApi) {
                add("Do you already have a live HTTPS API base URL and schema, or should this target a defined contract?")
            }
            if (hasCamera) {
                add("Do you need live camera capture, or is selecting photos with the zero-permission Photo Picker sufficient?")
            }
            if (hasNotif) {
                add("What exact triggers or cadence should schedule notifications?")
            }
            if (clean.length < 40) {
                add("What are the top 2–3 core actions a user should complete on launch?")
            }
        }

        return RequirementAnalysis(
            appPurpose = clean.ifBlank { "General native Android Kotlin + Compose application" },
            architectureTier = tier,
            screens = screens,
            dataModels = models,
            permissions = permissions,
            integrations = integrations,
            securityRequirements = security,
            testingStrategy = testing,
            clarifyingQuestions = questions,
            userRoles = userRoles,
            backgroundWork = backgroundWork,
            offlineCapable = isOfflineExplicit || (hasDb && !hasApi)
        )
    }
}
