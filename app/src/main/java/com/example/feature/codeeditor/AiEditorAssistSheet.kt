package com.example.feature.codeeditor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.agent.ProjectScaffolder
import com.example.core.ai.AiRequest
import com.example.core.ai.AiStreamEvent
import com.example.core.ai.UnifiedAiEngine
import com.example.core.common.AiProviderType
import com.example.core.common.BuildDiagnostic
import com.example.core.common.SettingsPreferences
import com.example.core.common.StudioSettings
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalSyntaxPalette
import com.example.ui.theme.RoseError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal data class AssistDiffLine(
    val prefix: Char,
    val text: String
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AiEditorAssistSheet(
    filePath: String,
    currentContent: String,
    fileDiagnostics: List<BuildDiagnostic>,
    initialInstruction: String,
    aiEngine: UnifiedAiEngine,
    settingsPrefs: SettingsPreferences,
    frameworkName: String = "",
    projectSymbolsSummary: String = "",
    projectId: String? = null,
    onApplyCode: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val syntaxPalette = LocalSyntaxPalette.current
    val settings by settingsPrefs.settings.collectAsStateWithLifecycle(initialValue = StudioSettings())

    var instruction by remember(filePath, initialInstruction) {
        mutableStateOf(
            initialInstruction.ifBlank {
                if (fileDiagnostics.isNotEmpty()) {
                    "Fix all static diagnostics in this file while preserving existing behavior."
                } else {
                    "Refactor for clarity, null-safety, and clean architecture."
                }
            }
        )
    }
    var isStreaming by remember { mutableStateOf(false) }
    var rawOutput by remember { mutableStateOf("") }
    var extractedCode by remember { mutableStateOf<String?>(null) }
    var previewDiffMode by remember { mutableStateOf(true) }
    var copiedNotice by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var activeJob by remember { mutableStateOf<Job?>(null) }

    fun runAssist(promptText: String) {
        activeJob?.cancel()
        isStreaming = true
        rawOutput = ""
        extractedCode = null
        copiedNotice = false
        errorText = null

        val diagContext = if (fileDiagnostics.isEmpty()) "None"
        else fileDiagnostics.joinToString("\n") { "- Line ${it.line} [${it.severity}]: ${it.message}" }

        val fullPrompt = buildString {
            append("File: $filePath\n")
            if (frameworkName.isNotBlank()) {
                append("Framework: $frameworkName\n")
            }
            if (projectSymbolsSummary.isNotBlank()) {
                append("Project Indexed Symbols (match exact names/signatures):\n")
                append(projectSymbolsSummary.take(1_600)).append("\n\n")
            }
            append("Diagnostics:\n$diagContext\n\n")
            append("Instruction: $promptText\n\n")
            append("Current File Content:\n```\n${currentContent.take(18_000)}\n```\n\n")
            append(
                "Return the complete updated file inside a single fenced code block (```...```) or targeted <patch path=\"$filePath\"><search>...</search><replace>...</replace></patch> hunks. If only explaining, provide a concise explanation without a code fence."
            )
        }

        val provider = AiProviderType.fromId(settings.activeProviderId)
        activeJob = scope.launch {
            try {
                val acc = StringBuilder()
                aiEngine.stream(
                    provider = provider,
                    request = AiRequest(
                        prompt = fullPrompt,
                        systemInstruction = "You are a senior software engineer inside AIBuilder Pro's Code Editor. Produce clean, complete, production-ready code without placeholders.",
                        modelId = settings.activeModelId,
                        temperature = 0.2,
                        taskTag = "editor_assist",
                        projectId = projectId
                    ),
                    profile = settings.resourceProfile,
                    autoFallback = settings.autoFallbackEnabled
                ).collect { evt ->
                    when (evt) {
                        is AiStreamEvent.Delta -> {
                            acc.append(evt.text)
                            rawOutput = com.valdevra.sdk.codegen.ValdevraAutoRepair.stripReasoningTags(acc.toString())
                        }
                        is AiStreamEvent.Completed -> {
                            val finalRaw = evt.fullText.ifBlank { acc.toString() }
                            rawOutput = com.valdevra.sdk.codegen.ValdevraAutoRepair.stripReasoningTags(finalRaw)
                            extractedCode = extractGeneratedCode(finalRaw, currentContent, filePath)
                        }
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                errorText = e.localizedMessage ?: "AI assist request failed."
            } finally {
                isStreaming = false
            }
        }
    }

    LaunchedEffect(initialInstruction) {
        if (initialInstruction.isNotBlank()) {
            runAssist(initialInstruction)
        }
    }

    ModalBottomSheet(onDismissRequest = {
        activeJob?.cancel()
        onDismiss()
    }) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = ElectricCyan)
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("AI Inline Code Assist", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "$filePath · ${AiProviderType.fromId(settings.activeProviderId).displayName}",
                        style = MaterialTheme.typography.labelSmall,
                        color = ElectricCyan
                    )
                }
            }

            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    "Fix Diagnostics" to "Fix all errors and warnings in this file cleanly.",
                    "Refactor" to "Refactor for clean architecture, readability, and performance.",
                    "Harden Security" to "Audit for security issues, input validation, error handling, and edge cases.",
                    "Add Tests" to "Write comprehensive unit tests covering normal behavior and edge cases for this file.",
                    "Add Docs" to "Add concise doc comments and edge-case validation.",
                    "Explain" to "Explain what this file does and identify potential edge cases."
                ).forEach { (label, prompt) ->
                    FilterChip(
                        selected = instruction == prompt,
                        onClick = { instruction = prompt },
                        label = { Text(label) },
                        modifier = Modifier.testTag("ai_assist_preset_${label.lowercase().replace(" ", "_")}")
                    )
                }
            }

            OutlinedTextField(
                value = instruction,
                onValueChange = { instruction = it },
                label = { Text("Instruction for AI") },
                maxLines = 3,
                modifier = Modifier.fillMaxWidth()
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (isStreaming) {
                    OutlinedButton(onClick = {
                        activeJob?.cancel()
                        isStreaming = false
                    }) {
                        Icon(Icons.Rounded.Stop, contentDescription = null, tint = RoseError, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Stop")
                    }
                } else {
                    Button(
                        onClick = { runAssist(instruction) },
                        enabled = instruction.isNotBlank(),
                        modifier = Modifier.testTag("ai_assist_run_button")
                    ) {
                        Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Generate Patch")
                    }
                }

                val candidate = extractedCode
                if (!isStreaming && !candidate.isNullOrBlank()) {
                    Button(
                        onClick = {
                            onApplyCode(candidate)
                            onDismiss()
                        },
                        modifier = Modifier.testTag("ai_assist_apply_button")
                    ) {
                        Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Apply to Tab")
                    }
                }
            }

            if (isStreaming) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = ElectricCyan)
            }

            errorText?.let { err ->
                Text(err, style = MaterialTheme.typography.bodySmall, color = RoseError)
            }

            if (rawOutput.isNotBlank()) {
                val candidate = extractedCode
                val displayText = candidate ?: rawOutput
                val diffLines = remember(currentContent, candidate) {
                    if (candidate != null) computeLineDiff(currentContent, candidate) else emptyList()
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val statusNote = if (candidate != null) {
                        val added = diffLines.count { it.prefix == '+' }
                        val removed = diffLines.count { it.prefix == '-' }
                        "Patch ready (+$added / -$removed lines)"
                    } else {
                        "AI Response"
                    }
                    Text(
                        text = statusNote,
                        style = MaterialTheme.typography.labelSmall,
                        color = EmeraldSuccess,
                        modifier = Modifier.weight(1f)
                    )
                    if (candidate != null) {
                        FilterChip(
                            selected = previewDiffMode,
                            onClick = { previewDiffMode = true },
                            label = { Text("Diff") }
                        )
                        FilterChip(
                            selected = !previewDiffMode,
                            onClick = { previewDiffMode = false },
                            label = { Text("Code") }
                        )
                    }
                    OutlinedButton(onClick = {
                        clipboard.setText(AnnotatedString(displayText))
                        copiedNotice = true
                    }) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy response", modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (copiedNotice) "Copied" else "Copy")
                    }
                }
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.background,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 100.dp, max = 260.dp)
                ) {
                    if (candidate != null && previewDiffMode && diffLines.isNotEmpty()) {
                        Column(
                            modifier = Modifier
                                .verticalScroll(rememberScrollState())
                                .padding(8.dp)
                        ) {
                            diffLines.take(250).forEach { dl ->
                                val bg = when (dl.prefix) {
                                    '+' -> syntaxPalette.diffAddedBg
                                    '-' -> syntaxPalette.diffRemovedBg
                                    else -> Color.Transparent
                                }
                                val fg = when (dl.prefix) {
                                    '+' -> syntaxPalette.diffAddedText
                                    '-' -> syntaxPalette.diffRemovedText
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                }
                                Text(
                                    text = "${dl.prefix} ${dl.text}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                    color = fg,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(bg)
                                        .padding(horizontal = 4.dp, vertical = 1.dp)
                                )
                            }
                        }
                    } else {
                        Text(
                            text = displayText.take(12_000),
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            modifier = Modifier
                                .verticalScroll(rememberScrollState())
                                .padding(10.dp)
                        )
                    }
                }
            }
        }
    }
}

internal fun extractGeneratedCode(
    text: String,
    originalContent: String = "",
    targetPath: String = ""
): String? {
    val cleaned = com.valdevra.sdk.codegen.ValdevraAutoRepair.stripReasoningTags(text)
    val patchBlocks = ProjectScaffolder.parsePatchBlocks(cleaned)
    if (patchBlocks.isNotEmpty() && originalContent.isNotEmpty()) {
        val (patched, applied) = ProjectScaffolder.applyPatchHunks(originalContent, patchBlocks)
        if (applied > 0 && patched != originalContent) {
            return if (targetPath.isNotBlank()) {
                com.valdevra.sdk.codegen.ValdevraAutoRepair.repairGeneratedFile(targetPath, patched).content
            } else patched
        }
    }
    val xmlBlocks = ProjectScaffolder.parseFileBlocks(cleaned)
    val candidate = when {
        xmlBlocks.isNotEmpty() -> xmlBlocks.first().second
        else -> {
            val fenceRegex = Regex("""```[A-Za-z0-9_+-]*\r?\n([\s\S]*?)```""")
            fenceRegex.find(cleaned)?.groupValues?.get(1)?.trimEnd()
                ?: Regex("""```[A-Za-z0-9_+-]*\r?\n([\s\S]+)$""").find(cleaned)?.groupValues?.getOrNull(1)?.trimEnd()
        }
    } ?: return null
    return if (targetPath.isNotBlank() && candidate.isNotBlank()) {
        com.valdevra.sdk.codegen.ValdevraAutoRepair.repairGeneratedFile(targetPath, candidate).content
    } else candidate
}

internal fun computeLineDiff(original: String, updated: String): List<AssistDiffLine> {
    val oldLines = original.lines()
    val newLines = updated.lines()
    // Bound DP matrix size on huge files for responsiveness
    if (oldLines.size > 350 || newLines.size > 350) {
        val out = mutableListOf<AssistDiffLine>()
        oldLines.take(80).forEach { out.add(AssistDiffLine('-', it)) }
        newLines.take(80).forEach { out.add(AssistDiffLine('+', it)) }
        return out
    }
    val n = oldLines.size
    val m = newLines.size
    val lcs = Array(n + 1) { IntArray(m + 1) }
    for (i in n - 1 downTo 0) {
        for (j in m - 1 downTo 0) {
            lcs[i][j] = if (oldLines[i] == newLines[j]) {
                1 + lcs[i + 1][j + 1]
            } else {
                maxOf(lcs[i + 1][j], lcs[i][j + 1])
            }
        }
    }
    val out = mutableListOf<AssistDiffLine>()
    var i = 0
    var j = 0
    while (i < n && j < m) {
        if (oldLines[i] == newLines[j]) {
            out.add(AssistDiffLine(' ', oldLines[i]))
            i++
            j++
        } else if (lcs[i + 1][j] >= lcs[i][j + 1]) {
            out.add(AssistDiffLine('-', oldLines[i]))
            i++
        } else {
            out.add(AssistDiffLine('+', newLines[j]))
            j++
        }
    }
    while (i < n) out.add(AssistDiffLine('-', oldLines[i++]))
    while (j < m) out.add(AssistDiffLine('+', newLines[j++]))
    return out
}
