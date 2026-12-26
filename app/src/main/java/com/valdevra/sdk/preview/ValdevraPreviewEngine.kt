package com.valdevra.sdk.preview

import com.valdevra.sdk.templates.BuildEnvironmentCapabilities
import kotlinx.serialization.Serializable

/**
 * Distinct preview execution modes exposed by the Valdevra Preview SDK.
 * Availability is reported honestly based on actual host device capabilities.
 */
@Serializable
enum class PreviewMode(val label: String, val shortLabel: String) {
    COMPOSE_COMPONENT_PREVIEW("Compose Component Preview", "Component"),
    FULL_RUNTIME_PREVIEW("Full Android Runtime Preview", "Runtime"),
    PHYSICAL_DEVICE_PREVIEW("Physical Device Preview", "Device")
}

@Serializable
enum class PreviewDevicePreset(val label: String, val widthDp: Int, val heightDp: Int, val densityScale: Float) {
    PHONE("Phone", 360, 800, 3.0f),
    FOLDABLE("Foldable", 673, 841, 2.625f),
    TABLET("Tablet", 800, 1280, 2.0f),
    DESKTOP("Desktop", 1280, 800, 1.5f)
}

@Serializable
data class PreviewModeCapability(
    val mode: PreviewMode,
    val available: Boolean,
    val statusLabel: String,
    val detail: String
)

@Serializable
data class ComposePreviewTarget(
    val composableName: String,
    val filePath: String,
    val line: Int,
    val hasPreviewAnnotation: Boolean,
    val isScreen: Boolean,
    val detectedActions: List<String> = emptyList(),
    val detectedStateFields: List<String> = emptyList()
)

@Serializable
enum class PreviewWorkflowStage(val label: String) {
    GENERATE("Generate"),
    BUILD("Build"),
    INSTALL("Install"),
    LAUNCH("Launch"),
    PREVIEW("Preview"),
    MODIFY("Modify"),
    REBUILD("Rebuild"),
    RELOAD("Reload")
}

@Serializable
data class PreviewInspectionReport(
    val projectId: String,
    val activeMode: PreviewMode,
    val capabilities: List<PreviewModeCapability>,
    val targets: List<ComposePreviewTarget>,
    val completedStages: Set<PreviewWorkflowStage>,
    val currentStage: PreviewWorkflowStage,
    val honestyNote: String
) {
    val previewAnnotatedCount: Int get() = targets.count { it.hasPreviewAnnotation }
    val screenCount: Int get() = targets.count { it.isScreen }

    fun toMarkdown(): String = buildString {
        appendLine("# Valdevra Preview SDK Report — `$projectId`")
        appendLine()
        appendLine("- **Active Mode:** ${activeMode.label}")
        appendLine("- **Workflow Stage:** ${currentStage.label} (${completedStages.size}/${PreviewWorkflowStage.entries.size} completed)")
        appendLine("- **Targets:** ${targets.size} composable(s) ($screenCount screen(s), $previewAnnotatedCount `@Preview` annotated)")
        appendLine("- **Note:** $honestyNote")
        appendLine()
        appendLine("## Capabilities")
        capabilities.forEach { cap ->
            appendLine("- [${if (cap.available) "x" else " "}] **${cap.mode.label}** (${cap.statusLabel}) — ${cap.detail}")
        }
        if (targets.isNotEmpty()) {
            appendLine()
            appendLine("## Previewable Targets")
            targets.take(20).forEach { t ->
                val tag = if (t.hasPreviewAnnotation) "@Preview" else if (t.isScreen) "Screen" else "Composable"
                appendLine("- `${t.composableName}` [$tag] — `${t.filePath}:${t.line}`")
            }
        }
    }.trim()
}

/**
 * Native Kotlin inspector and capability detector for Valdevra Preview Studio.
 * Parses real `@Composable` screens and `@Preview` functions directly from workspace
 * source files while reporting emulator/device execution availability honestly.
 */
object ValdevraPreviewEngine {
    private val previewComposableRegex = Regex(
        """(@Preview\b[\s\S]{0,160}?)?@Composable\s+(?:private\s+|internal\s+|public\s+)?fun\s+([A-Z][A-Za-z0-9_]*)\s*\("""
    )
    private val actionLabelRegex = Regex(
        """\b(?:Button|OutlinedButton|TextButton|FloatingActionButton|FilterChip|AssistChip|NavigationBarItem)\s*\([^)]*\)[\s\S]{0,120}?Text\s*\(\s*"([^"]{1,32})""""
    )
    private val stateFieldRegex = Regex("""\bremember(?:\s*\([^)]*\))?\s*\{\s*mutable[A-Za-z]*State(?:List)?Of\s*[(<]""")
    private val rememberVarRegex = Regex("""\b(?:var|val)\s+([a-zA-Z_][A-Za-z0-9_]*)\s+(?:by|=)\s+remember\b""")

    fun detectCapabilities(
        env: BuildEnvironmentCapabilities,
        remoteBuildConfigured: Boolean
    ): List<PreviewModeCapability> {
        val fullRuntimeAvailable = env.localAndroidSdkAvailable && env.localGradleAvailable
        return listOf(
            PreviewModeCapability(
                mode = PreviewMode.COMPOSE_COMPONENT_PREVIEW,
                available = true,
                statusLabel = "Available",
                detail = "Parses @Composable screens, @Preview annotations, actions, and state flows natively on-device. Distinct from full APK runtime execution."
            ),
            PreviewModeCapability(
                mode = PreviewMode.FULL_RUNTIME_PREVIEW,
                available = fullRuntimeAvailable,
                statusLabel = if (fullRuntimeAvailable) "Local SDK Ready" else if (remoteBuildConfigured) "Remote CI Only" else "Requires External Emulator",
                detail = if (fullRuntimeAvailable) {
                    "Local Android SDK and Gradle detected for APK compilation and emulator execution."
                } else {
                    "Standard handheld devices cannot host a full Android emulator runtime. Export ZIP or configure a Remote Build Server URL to compile and execute the real APK."
                }
            ),
            PreviewModeCapability(
                mode = PreviewMode.PHYSICAL_DEVICE_PREVIEW,
                available = false,
                statusLabel = "External Install",
                detail = "Requires an exported/built APK installed onto a physical device with user permission (no silent USB/ADB execution inside a sandboxed app)."
            )
        )
    }

    fun extractComposePreviews(files: Map<String, String>): List<ComposePreviewTarget> {
        val targets = mutableListOf<ComposePreviewTarget>()
        files.entries
            .filter { (path, _) -> path.endsWith(".kt", ignoreCase = true) && !path.contains("/test/", ignoreCase = true) }
            .forEach { (path, content) ->
                previewComposableRegex.findAll(content).forEach { m ->
                    val hasPreview = m.groupValues[1].isNotBlank()
                    val name = m.groupValues[2]
                    val isScreen = name.endsWith("Screen") || name.endsWith("Page") || name.endsWith("Dashboard")
                    if (!hasPreview && !isScreen) return@forEach

                    val line = content.substring(0, m.range.first).count { it == '\n' } + 1
                    val windowEnd = (m.range.first + 2_400).coerceAtMost(content.length)
                    val window = content.substring(m.range.first, windowEnd)
                    val actions = actionLabelRegex.findAll(window)
                        .map { it.groupValues[1].trim() }
                        .distinct()
                        .take(8)
                        .toList()
                    val stateFields = rememberVarRegex.findAll(window)
                        .map { it.groupValues[1] }
                        .distinct()
                        .take(8)
                        .toList()
                    targets.add(
                        ComposePreviewTarget(
                            composableName = name,
                            filePath = path,
                            line = line,
                            hasPreviewAnnotation = hasPreview,
                            isScreen = isScreen,
                            detectedActions = actions,
                            detectedStateFields = stateFields
                        )
                    )
                }
            }
        return targets.sortedWith(compareByDescending<ComposePreviewTarget> { it.hasPreviewAnnotation }.thenByDescending { it.isScreen }.thenBy { it.composableName })
    }

    fun inspect(
        projectId: String,
        files: Map<String, String>,
        env: BuildEnvironmentCapabilities,
        remoteBuildConfigured: Boolean = false,
        buildVerified: Boolean = false,
        installVerified: Boolean = false
    ): PreviewInspectionReport {
        val capabilities = detectCapabilities(env, remoteBuildConfigured)
        val targets = extractComposePreviews(files)
        val completed = linkedSetOf<PreviewWorkflowStage>()
        if (files.isNotEmpty()) completed.add(PreviewWorkflowStage.GENERATE)
        if (buildVerified) completed.add(PreviewWorkflowStage.BUILD)
        if (installVerified) {
            completed.add(PreviewWorkflowStage.INSTALL)
            completed.add(PreviewWorkflowStage.LAUNCH)
        }
        if (targets.isNotEmpty()) completed.add(PreviewWorkflowStage.PREVIEW)

        val currentStage = when {
            !buildVerified -> PreviewWorkflowStage.BUILD
            !installVerified -> PreviewWorkflowStage.INSTALL
            else -> PreviewWorkflowStage.PREVIEW
        }

        val activeMode = if (capabilities.firstOrNull { it.mode == PreviewMode.FULL_RUNTIME_PREVIEW }?.available == true) {
            PreviewMode.FULL_RUNTIME_PREVIEW
        } else {
            PreviewMode.COMPOSE_COMPONENT_PREVIEW
        }

        val stateHookCount = files.values.sumOf { stateFieldRegex.findAll(it).count() }
        val honestyNote = if (activeMode == PreviewMode.COMPOSE_COMPONENT_PREVIEW) {
            "On-device component blueprint mode (${targets.size} target(s), $stateHookCount state hook(s)). Full APK rendering requires Android Studio/emulator or Remote CI."
        } else {
            "Full runtime environment detected (${targets.size} target(s), $stateHookCount state hook(s))."
        }

        return PreviewInspectionReport(
            projectId = projectId,
            activeMode = activeMode,
            capabilities = capabilities,
            targets = targets,
            completedStages = completed,
            currentStage = currentStage,
            honestyNote = honestyNote
        )
    }
}
