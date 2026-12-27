package com.valdevra.sdk.intelligence

import kotlinx.serialization.Serializable

/**
 * Honest provenance label distinguishing retrieval-augmented reference snippets
 * and deterministic rules from actual trained neural model weights.
 */
@Serializable
enum class KnowledgeProvenance(val label: String) {
    CURATED_RETRIEVAL_REFERENCE("Curated reference (retrieval, NOT trained weights)"),
    DETERMINISTIC_ENGINEERING_RULE("Deterministic engineering rule")
}

@Serializable
enum class KnowledgeDomain(val displayName: String) {
    KOTLIN("Kotlin Language"),
    ANDROID_SDK("Android SDK & Lifecycle"),
    JETPACK_COMPOSE("Jetpack Compose & Material 3"),
    GRADLE("Gradle Kotlin DSL & AGP"),
    ARCHITECTURE("Clean Architecture & MVVM"),
    SECURITY("Android Security & Play Policy"),
    TESTING("Unit & Robolectric Testing"),
    RELEASE("Release Engineering & Signing")
}

@Serializable
data class KnowledgeRecord(
    val id: String,
    val domain: KnowledgeDomain,
    val title: String,
    val keywords: List<String>,
    val guidance: String,
    val version: String = "1.0.0",
    val provenance: KnowledgeProvenance = KnowledgeProvenance.CURATED_RETRIEVAL_REFERENCE
)

/**
 * Lightweight, load-on-demand Kotlin/Android specialist knowledge router for VCIM-K.
 * Selects only the domain modules relevant to the current engineering prompt to keep
 * context compact and accurate on both cloud and on-device LiteRT-LM models.
 */
object ValdevraKnowledgeEngine {

    val records: List<KnowledgeRecord> = listOf(
        KnowledgeRecord(
            id = "kt_core_safety",
            domain = KnowledgeDomain.KOTLIN,
            title = "Kotlin Type Safety & Coroutines",
            keywords = listOf("kotlin", "coroutine", "flow", "stateflow", "sealed", "null", "viewmodel", "data class", "app"),
            guidance = "Use idiomatic Kotlin exclusively: immutable data classes, sealed UI state interfaces, strict null-safety, structured Coroutines with Flow/StateFlow, explicit imports, matching package declarations, and zero stub/TODO bodies."
        ),
        KnowledgeRecord(
            id = "android_lifecycle_sdk",
            domain = KnowledgeDomain.ANDROID_SDK,
            title = "Android Lifecycle, Insets & Permissions",
            keywords = listOf("android", "activity", "manifest", "permission", "notification", "camera", "location", "service", "workmanager", "edge"),
            guidance = "Follow Android API 24-36+ best practices: enableEdgeToEdge() with proper WindowInsets, ActivityResultContracts for runtime permissions, zero-permission Photo Picker instead of broad storage permissions, and explicit android:exported on intent-filter components."
        ),
        KnowledgeRecord(
            id = "compose_m3_ui",
            domain = KnowledgeDomain.JETPACK_COMPOSE,
            title = "Jetpack Compose & Material 3",
            keywords = listOf("compose", "ui", "screen", "material", "theme", "navigation", "scaffold", "button", "card", "list", "form", "dashboard", "animation"),
            guidance = "Build native Jetpack Compose Material 3 UIs using centralized MaterialTheme colorScheme/typography/shapes, 48.dp minimum interactive touch targets, non-null contentDescriptions on meaningful icons/images, loading/empty/error states, and @Preview functions clearly marked as component previews."
        ),
        KnowledgeRecord(
            id = "gradle_ksp_deps",
            domain = KnowledgeDomain.GRADLE,
            title = "Gradle Kotlin DSL, AGP & KSP",
            keywords = listOf("gradle", "dependency", "dependencies", "ksp", "agp", "toml", "build", "compile", "plugin", "proguard", "r8", "hilt", "room", "retrofit"),
            guidance = "Use Gradle Kotlin DSL (.gradle.kts) with compatible AGP/Kotlin/KSP versions, version catalogs where present, minify/ProGuard rules for release builds, and zero hardcoded keystore passwords."
        ),
        KnowledgeRecord(
            id = "arch_clean_mvvm",
            domain = KnowledgeDomain.ARCHITECTURE,
            title = "Clean Architecture & Unidirectional Data Flow",
            keywords = listOf("architecture", "clean", "mvvm", "repository", "usecase", "room", "database", "dao", "api", "retrofit", "hilt", "di", "offline", "app"),
            guidance = "Structure native Android apps cleanly into ui/presentation (Compose + ViewModel + StateFlow), domain (models/use-cases), and data (Room/DataStore/Retrofit/OkHttp repositories) scaled proportionally to project complexity."
        ),
        KnowledgeRecord(
            id = "sec_play_policy",
            domain = KnowledgeDomain.SECURITY,
            title = "Security & Google Play Compliance",
            keywords = listOf("security", "auth", "login", "token", "secret", "key", "keystore", "https", "network", "webview", "backup", "privacy", "play", "release"),
            guidance = "Never hardcode API keys, tokens, or signing passwords; enforce HTTPS-only networking (usesCleartextTraffic=\"false\"); disable allowBackup or declare explicit extraction rules; use Android Keystore for runtime secrets; keep app titles <= 30 chars; and avoid broad storage or dynamic code loading."
        ),
        KnowledgeRecord(
            id = "testing_robolectric",
            domain = KnowledgeDomain.TESTING,
            title = "Testing & Verification Standards",
            keywords = listOf("test", "junit", "robolectric", "verify", "qa", "bug", "fix", "repair", "error", "crash", "debug"),
            guidance = "Write deterministic JUnit/Robolectric JVM unit and Compose tests covering both happy paths and failure cases (missing inputs, network errors, invalid state). Report skipped checks separately and never claim tests passed without running them."
        ),
        KnowledgeRecord(
            id = "release_signing",
            domain = KnowledgeDomain.RELEASE,
            title = "Release Engineering & Signing",
            keywords = listOf("release", "apk", "aab", "bundle", "sign", "signing", "publish", "play store", "version", "ci"),
            guidance = "Require explicit user approval for release signing; validate package ID, versionCode/versionName, targetSdk, R8/ProGuard rules, and Play readiness checks; distinguish static readiness from verified Gradle/CI APK/AAB artifacts."
        )
    )

    fun validateCatalog(): List<String> {
        val issues = mutableListOf<String>()
        val seenIds = mutableSetOf<String>()
        records.forEach { rec ->
            if (!seenIds.add(rec.id)) issues.add("Duplicate knowledge record ID: ${rec.id}")
            if (rec.guidance.isBlank()) issues.add("Blank guidance for: ${rec.id}")
            if (rec.keywords.isEmpty()) issues.add("No keywords for: ${rec.id}")
        }
        return issues
    }

    fun selectForTask(taskPrompt: String, maxDomains: Int = 4): List<KnowledgeRecord> {
        val lower = taskPrompt.lowercase()
        val scored = records.map { rec ->
            val hits = rec.keywords.count { kw -> kw in lower }
            rec to hits
        }
        val matched = scored.filter { it.second > 0 }
            .sortedByDescending { it.second }
            .map { it.first }
            .take(maxDomains)
        return if (matched.isNotEmpty()) {
            matched
        } else {
            // Default lightweight Kotlin + Android + Compose baseline
            records.filter {
                it.domain in setOf(
                    KnowledgeDomain.KOTLIN,
                    KnowledgeDomain.JETPACK_COMPOSE,
                    KnowledgeDomain.ARCHITECTURE
                )
            }.take(maxDomains)
        }
    }

    fun buildPromptContext(
        taskPrompt: String,
        reasoningLevel: String = "HIGH",
        architecturePattern: String = "CLEAN_ARCHITECTURE",
        minSdk: Int = 26,
        database: String = "ROOM",
        di: String = "HILT",
        networking: String = "RETROFIT_OKHTTP",
        codeQuality: String = "PROFESSIONAL",
        httpsOnly: Boolean = true,
        planningEnabled: Boolean = true,
        maxChars: Int = 1_600
    ): String {
        val selected = selectForTask(taskPrompt)
        return buildString {
            appendLine("VCIM-K Native Android Profile (Kotlin-only, minSdk=$minSdk, arch=$architecturePattern, db=$database, di=$di, net=$networking, reasoning=$reasoningLevel, quality=$codeQuality):")
            if (planningEnabled) {
                appendLine("- [Planning] Outline architecture, screens, state, and files before emitting code.")
            }
            if (httpsOnly) {
                appendLine("- [Network Policy] Enforce HTTPS-only endpoints; do not emit cleartext HTTP URLs.")
            }
            selected.forEach { rec ->
                append("- [${rec.domain.displayName}] ").appendLine(rec.guidance)
            }
            append("- Grounding: Curated engineering references (retrieval rules, not trained model weights).")
        }.trim().take(maxChars)
    }
}
