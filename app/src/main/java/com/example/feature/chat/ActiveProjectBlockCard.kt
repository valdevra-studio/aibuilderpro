package com.example.feature.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.common.FrameworkType
import com.example.core.common.GenerationStatus
import com.example.core.database.ProjectEntity
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.IndigoSpark
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.RoseError
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.text.NumberFormat
import java.util.Locale

private data class QuickImproveAction(
    val id: String,
    val label: String,
    val buildPrompt: (String) -> String
)

private val quickImproveActions = listOf(
    QuickImproveAction("polish_ui", "Polish UI") { name ->
        "Polish $name's Jetpack Compose Material 3 layout, visual hierarchy, animations, loading/empty states, and accessibility."
    },
    QuickImproveAction("fix_errors", "Fix Errors") { name ->
        "Audit all Kotlin files and AndroidManifest.xml in $name, automatically fix any issues or warnings, and improve stability."
    },
    QuickImproveAction("add_search", "Add Search") { name ->
        "Add a real-time search bar and category filter chips to $name's main Compose screen."
    },
    QuickImproveAction("add_tests", "Add Tests") { name ->
        "Generate clean JUnit unit tests covering $name's core business logic, ViewModel state, and edge cases."
    },
    QuickImproveAction("offline_db", "Offline DB") { name ->
        "Add or upgrade Room local persistence in $name so user data survives app restarts cleanly."
    }
)

/**
 * Sticky on-screen project dock displayed above the chat timeline whenever a project is active
 * or currently building. Shows live build percentage, concise real-time AI activity text,
 * real-time tokens/speed/elapsed telemetry, restore-point rollback access, a compact Preview
 * button, and quick-improve chat prompts permanently accessible while staying in chat.
 */
@Composable
fun ActiveProjectBlockCard(
    project: ProjectEntity?,
    projectNameFallback: String,
    buildPercent: Int,
    buildStatus: GenerationStatus,
    currentOperation: String,
    currentFile: String = "",
    activePhaseTitle: String = "",
    tokensGenerated: Long = 0L,
    filesCreated: Int = 0,
    filesModified: Int = 0,
    totalFiles: Int,
    errorCount: Int = 0,
    warningCount: Int = 0,
    qualityScore: Int = 0,
    modelLabel: String = "",
    restorePointsCount: Int = 0,
    canPreview: Boolean,
    canRestore: Boolean = false,
    onOpenFullPreview: () -> Unit,
    onOpenRestorePoints: () -> Unit = {},
    onOpenFiles: () -> Unit,
    onOpenStudio: () -> Unit,
    onQuickImprove: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }

    val displayName = project?.name?.takeIf { it.isNotBlank() }
        ?: projectNameFallback.ifBlank { "Generating Android App..." }
    val frameworkLabel = project?.let {
        FrameworkType.fromId(it.frameworkId).displayName.substringBefore(" (")
    } ?: "Kotlin Compose"
    val clampedPercent = buildPercent.coerceIn(0, 100)
    val isBuilding = buildStatus == GenerationStatus.RUNNING
    val isPaused = buildStatus == GenerationStatus.PAUSED
    val isFailed = buildStatus == GenerationStatus.FAILED

    // Live elapsed build timer while generating
    var elapsedSeconds by remember { mutableLongStateOf(0L) }
    var runStartTokens by remember { mutableLongStateOf(0L) }
    LaunchedEffect(isBuilding) {
        if (isBuilding) {
            elapsedSeconds = 0L
            runStartTokens = tokensGenerated
            while (isActive) {
                delay(1_000L)
                elapsedSeconds++
            }
        }
    }

    val liveTokensDelta = (tokensGenerated - runStartTokens).coerceAtLeast(0L)
    val tokensPerSec = if (isBuilding && elapsedSeconds > 0L && liveTokensDelta > 0L) {
        (liveTokensDelta / elapsedSeconds).coerceAtLeast(1L)
    } else 0L

    val numFmt = remember { NumberFormat.getIntegerInstance(Locale.getDefault()) }

    val accentColor = when {
        isBuilding -> ElectricCyan
        isPaused -> AmberWarning
        isFailed -> RoseError
        clampedPercent >= 100 -> EmeraldSuccess
        else -> IndigoSpark
    }

    val animatedFraction by animateFloatAsState(
        targetValue = (clampedPercent / 100f),
        animationSpec = tween(durationMillis = 320),
        label = "sticky_project_progress"
    )

    val pulseTransition = rememberInfiniteTransition(label = "sticky_project_pulse")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(700, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "sticky_project_pulse_alpha"
    )

    val liveActivityLine = remember(buildStatus, currentOperation, currentFile, activePhaseTitle, clampedPercent, frameworkLabel, totalFiles) {
        val fileShort = currentFile.substringAfterLast('/').trim()
        when {
            isBuilding -> buildString {
                val base = currentOperation.ifBlank {
                    if (activePhaseTitle.isNotBlank()) activePhaseTitle else "AI is building your app..."
                }
                append(base)
                if (fileShort.isNotBlank() && !base.contains(fileShort, ignoreCase = true)) {
                    append(" · ")
                    append(fileShort)
                }
            }
            isPaused -> "Paused at $clampedPercent% · Ask below or resume"
            isFailed -> "Needs attention · Ask below or tap Restore / Fix"
            totalFiles > 0 -> "$frameworkLabel · $totalFiles files · Ready to improve"
            else -> "$frameworkLabel · Ready to improve in chat"
        }
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .animateContentSize()
            .testTag("active_project_block_card"),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, accentColor.copy(alpha = if (isBuilding) 0.6f else 0.38f)),
        tonalElevation = 4.dp
    ) {
        Column(modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(9.dp)
                        .clip(CircleShape)
                        .background(accentColor)
                        .alpha(if (isBuilding) pulseAlpha else 1f)
                )
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = displayName,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = accentColor.copy(alpha = 0.16f)
                        ) {
                            Text(
                                text = "$clampedPercent%",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontWeight = FontWeight.Bold
                                ),
                                color = accentColor,
                                modifier = Modifier
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                    .testTag("active_project_block_percent")
                            )
                        }
                    }
                    // Small concise live text describing what the AI is doing right now
                    Text(
                        text = liveActivityLine,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isBuilding) ElectricCyan else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("active_project_live_activity")
                    )
                }

                if (canRestore) {
                    IconButton(
                        onClick = onOpenRestorePoints,
                        modifier = Modifier.testTag("project_block_restore_button")
                    ) {
                        Icon(
                            Icons.Rounded.History,
                            contentDescription = "Restore points and rollback",
                            tint = if (restorePointsCount > 0) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                if (canPreview) {
                    FilledTonalButton(
                        onClick = onOpenFullPreview,
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = ElectricCyan.copy(alpha = 0.18f),
                            contentColor = ElectricCyan
                        ),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.testTag("project_block_preview_button")
                    ) {
                        Icon(
                            Icons.Rounded.Visibility,
                            contentDescription = "Open full-screen live preview",
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "Preview",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            maxLines = 1
                        )
                    }
                }

                IconButton(
                    onClick = { expanded = !expanded },
                    modifier = Modifier.testTag("project_block_expand_toggle")
                ) {
                    Icon(
                        imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = if (expanded) "Hide project actions" else "Show quick improve prompts",
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            // Sleek horizontal gradient progress bar
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = 6.dp, top = 6.dp)
                    .height(5.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(animatedFraction.coerceAtLeast(if (isBuilding) 0.04f else 0f))
                        .height(5.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(
                            Brush.horizontalGradient(
                                colors = listOf(ElectricCyan, IndigoSpark, accentColor)
                            )
                        )
                )
            }

            // Compact real-time telemetry strip: tokens, speed, time, files, errors, quality, restore points
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp, end = 6.dp)
                    .horizontalScroll(rememberScrollState())
                    .testTag("active_project_telemetry_strip"),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TelemetryChip(
                    text = "${numFmt.format(tokensGenerated)} tok",
                    color = IndigoSpark,
                    tag = "active_project_tokens_chip"
                )
                if (isBuilding && tokensPerSec > 0L) {
                    TelemetryChip(text = "$tokensPerSec tok/s", color = ElectricCyan)
                }
                if (isBuilding || elapsedSeconds > 0L) {
                    val mm = (elapsedSeconds / 60L).toString().padStart(2, '0')
                    val ss = (elapsedSeconds % 60L).toString().padStart(2, '0')
                    TelemetryChip(text = "$mm:$ss", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (filesCreated > 0 || filesModified > 0) {
                    val parts = buildList {
                        if (filesCreated > 0) add("+$filesCreated")
                        if (filesModified > 0) add("~$filesModified")
                    }.joinToString(" ")
                    TelemetryChip(text = "$parts files", color = EmeraldSuccess)
                } else if (totalFiles > 0) {
                    TelemetryChip(text = "$totalFiles files", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (errorCount > 0) {
                    TelemetryChip(text = "$errorCount err", color = RoseError)
                } else if (totalFiles > 0 && !isBuilding) {
                    TelemetryChip(text = "0 err", color = EmeraldSuccess)
                }
                if (warningCount > 0) {
                    TelemetryChip(text = "$warningCount warn", color = AmberWarning)
                }
                if (qualityScore > 0) {
                    val qColor = when {
                        qualityScore >= 90 -> EmeraldSuccess
                        qualityScore >= 75 -> ElectricCyan
                        else -> AmberWarning
                    }
                    TelemetryChip(text = "Q $qualityScore/100", color = qColor)
                }
                if (canRestore) {
                    TelemetryChip(
                        text = "$restorePointsCount restore pts",
                        color = ElectricCyan,
                        onClick = onOpenRestorePoints,
                        tag = "active_project_restore_count_chip"
                    )
                }
                if (modelLabel.isNotBlank()) {
                    TelemetryChip(text = modelLabel.take(18), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp, end = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (isBuilding && activePhaseTitle.isNotBlank()) {
                        Text(
                            text = "Phase: $activePhaseTitle",
                            style = MaterialTheme.typography.labelSmall,
                            color = ElectricCyan
                        )
                    }
                    // Quick-improve prompt strip right inside the pinned project block
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        quickImproveActions.forEach { action ->
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .clickable(enabled = !isBuilding) {
                                        onQuickImprove(action.buildPrompt(displayName))
                                    }
                                    .testTag("project_block_improve_${action.id}")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        Icons.Rounded.AutoAwesome,
                                        contentDescription = null,
                                        tint = ElectricCyan,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Text(
                                        text = action.label,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isBuilding) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }

                    if (project != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "Release Gate: GENERATED (static only)",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = onOpenRestorePoints,
                                modifier = Modifier.testTag("project_block_restore_text_button")
                            ) {
                                Icon(Icons.Rounded.History, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Restore", style = MaterialTheme.typography.labelSmall)
                            }
                            TextButton(
                                onClick = onOpenFiles,
                                modifier = Modifier.testTag("project_block_files_button")
                            ) {
                                Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Files", style = MaterialTheme.typography.labelSmall)
                            }
                            TextButton(
                                onClick = onOpenStudio,
                                modifier = Modifier.testTag("project_block_studio_button")
                            ) {
                                Icon(Icons.Rounded.Code, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Studio", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TelemetryChip(
    text: String,
    color: Color,
    tag: String? = null,
    onClick: (() -> Unit)? = null
) {
    val baseMod = if (onClick != null) {
        Modifier
            .minimumInteractiveComponentSize()
            .clickable(onClick = onClick)
    } else Modifier
    val taggedMod = if (tag != null) baseMod.testTag(tag) else baseMod

    Surface(
        shape = RoundedCornerShape(6.dp),
        color = color.copy(alpha = 0.12f),
        border = BorderStroke(0.5.dp, color.copy(alpha = 0.28f)),
        modifier = taggedMod
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.Medium
            ),
            color = color,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
        )
    }
}
