package com.example.core.common

import kotlinx.serialization.Serializable

@Serializable
enum class ResourceProfile(
    val displayName: String,
    val maxConcurrentOps: Int,
    val cpuThreads: Int,
    val maxContextFiles: Int,
    val maxContextChars: Int,
    val autoUnloadMinutes: Int
) {
    LOW_END(
        displayName = "Low-End",
        maxConcurrentOps = 1,
        cpuThreads = 2,
        maxContextFiles = 6,
        maxContextChars = 16_000,
        autoUnloadMinutes = 2
    ),
    BALANCED(
        displayName = "Balanced",
        maxConcurrentOps = 2,
        cpuThreads = 4,
        maxContextFiles = 12,
        maxContextChars = 36_000,
        autoUnloadMinutes = 5
    ),
    PERFORMANCE(
        displayName = "Performance",
        maxConcurrentOps = 4,
        cpuThreads = 6,
        maxContextFiles = 24,
        maxContextChars = 72_000,
        autoUnloadMinutes = 15
    )
}

@Serializable
enum class ThinkingEffort(val displayName: String) {
    MINIMAL("Minimal"),
    LOW("Low"),
    MEDIUM("Medium"),
    HIGH("High")
}

@Serializable
enum class AiProviderType(
    val id: String,
    val displayName: String,
    val defaultModel: String,
    val requiresApiKey: Boolean,
    val isOffline: Boolean = false,
    val baseUrl: String = ""
) {
    FIREBASE_GEMINI(
        id = "firebase_gemini",
        displayName = "Google Gemini (Built-in)",
        defaultModel = "gemini-4-hydrogen",
        requiresApiKey = false
    ),
    OPENAI(
        id = "openai",
        displayName = "OpenAI",
        defaultModel = "gpt-4o-mini",
        requiresApiKey = true,
        baseUrl = "https://api.openai.com/v1"
    ),
    ANTHROPIC(
        id = "anthropic",
        displayName = "Anthropic",
        defaultModel = "claude-3-5-sonnet-latest",
        requiresApiKey = true,
        baseUrl = "https://api.anthropic.com/v1"
    ),
    GEMINI_API(
        id = "gemini_api",
        displayName = "Google Gemini (API Key)",
        defaultModel = "gemini-2.5-flash",
        requiresApiKey = true,
        baseUrl = "https://generativelanguage.googleapis.com/v1beta"
    ),
    DEEPSEEK(
        id = "deepseek",
        displayName = "DeepSeek",
        defaultModel = "deepseek-chat",
        requiresApiKey = true,
        baseUrl = "https://api.deepseek.com"
    ),
    MISTRAL(
        id = "mistral",
        displayName = "Mistral AI",
        defaultModel = "mistral-large-latest",
        requiresApiKey = true,
        baseUrl = "https://api.mistral.ai/v1"
    ),
    XAI(
        id = "xai",
        displayName = "xAI (Grok)",
        defaultModel = "grok-2-latest",
        requiresApiKey = true,
        baseUrl = "https://api.x.ai/v1"
    ),
    GROQ(
        id = "groq",
        displayName = "Groq",
        defaultModel = "llama-3.3-70b-versatile",
        requiresApiKey = true,
        baseUrl = "https://api.groq.com/openai/v1"
    ),
    OPENROUTER(
        id = "openrouter",
        displayName = "OpenRouter",
        defaultModel = "anthropic/claude-3.5-sonnet",
        requiresApiKey = true,
        baseUrl = "https://openrouter.ai/api/v1"
    ),
    LITERT_OFFLINE(
        id = "litert_offline",
        displayName = "LiteRT-LM (Offline)",
        defaultModel = "Qwen3-0.6B.litertlm",
        requiresApiKey = false,
        isOffline = true
    );

    companion object {
        fun fromId(id: String): AiProviderType =
            entries.firstOrNull { it.id == id } ?: FIREBASE_GEMINI

        val cloudProviders: List<AiProviderType>
            get() = entries.filter { !it.isOffline }
    }
}

@Serializable
enum class PackageManagerType(val command: String) {
    GRADLE("gradle"),
    MAVEN("mvn"),
    NPM("npm"),
    PNPM("pnpm"),
    YARN("yarn"),
    PIP("pip"),
    POETRY("poetry"),
    CARGO("cargo"),
    COMPOSER("composer"),
    GO_MOD("go"),
    DOTNET("dotnet"),
    SWIFT_PM("swift"),
    NONE("none")
}

@Serializable
enum class FrameworkCategory(val label: String) {
    ANDROID("Android & Mobile"),
    WEB_FRONTEND("Web Frontend"),
    BACKEND("Backend & APIs"),
    SYSTEMS_OTHER("Other Environments")
}

@Serializable
enum class FrameworkType(
    val id: String,
    val displayName: String,
    val language: String,
    val category: FrameworkCategory,
    val packageManager: PackageManagerType,
    val supportsLiveWebPreview: Boolean = false,
    val localCompilationNote: String = "Static analysis on-device; export or CI/remote runner for native binary compilation"
) {
    KOTLIN_COMPOSE(
        id = "kotlin_compose",
        displayName = "Android (Kotlin + Compose)",
        language = "Kotlin",
        category = FrameworkCategory.ANDROID,
        packageManager = PackageManagerType.GRADLE,
        localCompilationNote = "Static Kotlin/Gradle/Manifest analysis on-device; APK build via remote runner or GitHub Actions CI"
    ),
    ANDROID_JAVA(
        id = "android_java",
        displayName = "Android (Java + Views)",
        language = "Java",
        category = FrameworkCategory.ANDROID,
        packageManager = PackageManagerType.GRADLE
    ),
    FLUTTER(
        id = "flutter",
        displayName = "Flutter",
        language = "Dart",
        category = FrameworkCategory.ANDROID,
        packageManager = PackageManagerType.NONE
    ),
    REACT_NATIVE(
        id = "react_native",
        displayName = "React Native",
        language = "TypeScript",
        category = FrameworkCategory.ANDROID,
        packageManager = PackageManagerType.NPM
    ),
    VANILLA_WEB(
        id = "vanilla_web",
        displayName = "HTML / CSS / JavaScript",
        language = "JavaScript",
        category = FrameworkCategory.WEB_FRONTEND,
        packageManager = PackageManagerType.NONE,
        supportsLiveWebPreview = true,
        localCompilationNote = "Executable live preview supported directly on-device"
    ),
    REACT(
        id = "react",
        displayName = "React",
        language = "TypeScript",
        category = FrameworkCategory.WEB_FRONTEND,
        packageManager = PackageManagerType.NPM,
        supportsLiveWebPreview = true,
        localCompilationNote = "Live sandbox preview (bundled index) & remote/CI Vite build"
    ),
    NEXTJS(
        id = "nextjs",
        displayName = "Next.js",
        language = "TypeScript",
        category = FrameworkCategory.WEB_FRONTEND,
        packageManager = PackageManagerType.NPM,
        supportsLiveWebPreview = true
    ),
    VUE(
        id = "vue",
        displayName = "Vue",
        language = "TypeScript",
        category = FrameworkCategory.WEB_FRONTEND,
        packageManager = PackageManagerType.NPM,
        supportsLiveWebPreview = true
    ),
    NUXT(
        id = "nuxt",
        displayName = "Nuxt",
        language = "TypeScript",
        category = FrameworkCategory.WEB_FRONTEND,
        packageManager = PackageManagerType.PNPM
    ),
    ANGULAR(
        id = "angular",
        displayName = "Angular",
        language = "TypeScript",
        category = FrameworkCategory.WEB_FRONTEND,
        packageManager = PackageManagerType.NPM
    ),
    SVELTE(
        id = "svelte",
        displayName = "Svelte / SvelteKit",
        language = "TypeScript",
        category = FrameworkCategory.WEB_FRONTEND,
        packageManager = PackageManagerType.NPM
    ),
    SOLIDJS(
        id = "solidjs",
        displayName = "SolidJS",
        language = "TypeScript",
        category = FrameworkCategory.WEB_FRONTEND,
        packageManager = PackageManagerType.NPM
    ),
    ASTRO(
        id = "astro",
        displayName = "Astro",
        language = "TypeScript",
        category = FrameworkCategory.WEB_FRONTEND,
        packageManager = PackageManagerType.NPM
    ),
    NODE_EXPRESS(
        id = "node_express",
        displayName = "Node.js + Express",
        language = "TypeScript",
        category = FrameworkCategory.BACKEND,
        packageManager = PackageManagerType.NPM
    ),
    NESTJS(
        id = "nestjs",
        displayName = "NestJS",
        language = "TypeScript",
        category = FrameworkCategory.BACKEND,
        packageManager = PackageManagerType.NPM
    ),
    FASTIFY(
        id = "fastify",
        displayName = "Fastify",
        language = "TypeScript",
        category = FrameworkCategory.BACKEND,
        packageManager = PackageManagerType.NPM
    ),
    PYTHON_FASTAPI(
        id = "python_fastapi",
        displayName = "Python + FastAPI",
        language = "Python",
        category = FrameworkCategory.BACKEND,
        packageManager = PackageManagerType.PIP
    ),
    DJANGO(
        id = "django",
        displayName = "Python + Django",
        language = "Python",
        category = FrameworkCategory.BACKEND,
        packageManager = PackageManagerType.POETRY
    ),
    FLASK(
        id = "flask",
        displayName = "Python + Flask",
        language = "Python",
        category = FrameworkCategory.BACKEND,
        packageManager = PackageManagerType.PIP
    ),
    PHP_LARAVEL(
        id = "php_laravel",
        displayName = "PHP + Laravel",
        language = "PHP",
        category = FrameworkCategory.BACKEND,
        packageManager = PackageManagerType.COMPOSER
    ),
    GO(
        id = "go",
        displayName = "Go",
        language = "Go",
        category = FrameworkCategory.BACKEND,
        packageManager = PackageManagerType.GO_MOD
    ),
    RUST(
        id = "rust",
        displayName = "Rust",
        language = "Rust",
        category = FrameworkCategory.BACKEND,
        packageManager = PackageManagerType.CARGO
    ),
    CSHARP_DOTNET(
        id = "csharp_dotnet",
        displayName = "C# / .NET",
        language = "C#",
        category = FrameworkCategory.SYSTEMS_OTHER,
        packageManager = PackageManagerType.DOTNET
    ),
    CPP(
        id = "cpp",
        displayName = "C++",
        language = "C++",
        category = FrameworkCategory.SYSTEMS_OTHER,
        packageManager = PackageManagerType.NONE
    ),
    SWIFT(
        id = "swift",
        displayName = "Swift",
        language = "Swift",
        category = FrameworkCategory.SYSTEMS_OTHER,
        packageManager = PackageManagerType.SWIFT_PM
    ),
    UNITY(
        id = "unity",
        displayName = "Unity",
        language = "C#",
        category = FrameworkCategory.SYSTEMS_OTHER,
        packageManager = PackageManagerType.NONE
    ),
    GODOT(
        id = "godot",
        displayName = "Godot",
        language = "GDScript",
        category = FrameworkCategory.SYSTEMS_OTHER,
        packageManager = PackageManagerType.NONE
    );

    companion object {
        fun fromId(id: String): FrameworkType =
            entries.firstOrNull { it.id == id } ?: KOTLIN_COMPOSE

        fun inferFromPrompt(prompt: String): FrameworkType {
            val lower = prompt.lowercase()
            return when {
                "next.js" in lower || "nextjs" in lower -> NEXTJS
                "nuxt" in lower -> NUXT
                "solidjs" in lower || "solid.js" in lower -> SOLIDJS
                "astro" in lower -> ASTRO
                "react native" in lower -> REACT_NATIVE
                "flutter" in lower || "dart" in lower -> FLUTTER
                "react" in lower -> REACT
                "vue" in lower -> VUE
                "svelte" in lower || "sveltekit" in lower -> SVELTE
                "angular" in lower -> ANGULAR
                "html" in lower || "landing page" in lower || "website" in lower || "web app" in lower -> VANILLA_WEB
                "fastapi" in lower -> PYTHON_FASTAPI
                "django" in lower -> DJANGO
                "flask" in lower -> FLASK
                "fastify" in lower -> FASTIFY
                "express" in lower || "node" in lower -> NODE_EXPRESS
                "nestjs" in lower -> NESTJS
                "laravel" in lower || "php" in lower -> PHP_LARAVEL
                "rust" in lower || "cargo" in lower -> RUST
                "golang" in lower || "go api" in lower || "gin" in lower -> GO
                "unity" in lower -> UNITY
                "godot" in lower -> GODOT
                "c#" in lower || "csharp" in lower || ".net" in lower || "dotnet" in lower -> CSHARP_DOTNET
                "c++" in lower || "cpp" in lower -> CPP
                "swift" in lower || "swiftui" in lower -> SWIFT
                "java" in lower && "javascript" !in lower -> ANDROID_JAVA
                else -> KOTLIN_COMPOSE
            }
        }
    }
}

@Serializable
enum class PhaseState {
    PENDING,
    IN_PROGRESS,
    COMPLETED,
    FAILED
}

@Serializable
data class DevelopmentPhase(
    val id: String,
    val title: String,
    val weight: Int,
    val status: PhaseState = PhaseState.PENDING
)

@Serializable
enum class GenerationStatus {
    IDLE,
    RUNNING,
    PAUSED,
    COMPLETED,
    CANCELLED,
    FAILED
}

@Serializable
data class BuildDiagnostic(
    val filePath: String,
    val line: Int,
    val severity: DiagnosticSeverity,
    val message: String,
    val rule: String = "static-check"
)

@Serializable
enum class DiagnosticSeverity {
    ERROR,
    WARNING,
    INFO
}

@Serializable
data class BuildProgressState(
    val sessionId: String = "",
    val projectId: String = "",
    val projectName: String = "",
    val currentOperation: String = "Ready",
    val progressPercent: Int = 0,
    val status: GenerationStatus = GenerationStatus.IDLE,
    val phases: List<DevelopmentPhase> = defaultPhases(),
    val filesCreated: Int = 0,
    val filesModified: Int = 0,
    val filesDeleted: Int = 0,
    val totalFiles: Int = 0,
    val charactersWritten: Long = 0,
    val wordsWritten: Long = 0,
    val tokensGenerated: Long = 0,
    val estimatedRemainingOps: Int = 0,
    val providerName: String = "",
    val modelName: String = "",
    val frameworkName: String = "",
    val currentFile: String = "",
    val buildStatusText: String = "Pending",
    val errorCount: Int = 0,
    val warningCount: Int = 0,
    val logs: List<String> = emptyList(),
    val diagnostics: List<BuildDiagnostic> = emptyList(),
    val generatedFilePaths: List<String> = emptyList(),
    val errorMessage: String? = null,
    val isLoopMode: Boolean = false,
    val loopPass: Int = 0,
    val maxLoopPasses: Int = 1,
    val isProEdition: Boolean = false,
    val qualityScore: Int = 0,
    val qualityLabel: String = "",
    val codegenTierLabel: String = "",
    val autoRepairsCount: Int = 0,
    val skeletonFilesCount: Int = 0
) {
    companion object {
        fun defaultPhases(): List<DevelopmentPhase> = listOf(
            DevelopmentPhase("analyze", "Analyzing requirements", 8),
            DevelopmentPhase("plan", "Planning architecture", 10),
            DevelopmentPhase("structure", "Creating project structure", 10),
            DevelopmentPhase("deps", "Configuring dependencies", 10),
            DevelopmentPhase("source", "Generating source code", 28),
            DevelopmentPhase("api", "Implementing API integration", 12),
            DevelopmentPhase("ui", "Generating UI components", 12),
            DevelopmentPhase("validate", "Running validation", 6),
            DevelopmentPhase("build", "Building application", 4)
        )
    }
}

data class DeviceHardwareStatus(
    val availableRamMb: Long = 0L,
    val totalRamMb: Long = 0L,
    val isLowMemory: Boolean = false,
    val cpuCores: Int = 2,
    val thermalLevel: String = "Nominal",
    val isThermalThrottled: Boolean = false,
    val batteryPercent: Int = 100,
    val isCharging: Boolean = false,
    val isOnline: Boolean = true,
    val recommendedProfile: ResourceProfile = ResourceProfile.BALANCED
)
