package com.example.feature.preview

import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BatteryFull
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SignalCellular4Bar
import androidx.compose.material.icons.rounded.TabletAndroid
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.core.storage.WorkspaceStorage
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.IndigoSpark
import com.example.ui.theme.JetBrainsMonoFontFamily
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class LiveViewportMode(val label: String) {
    FULL("Full"),
    PHONE("Phone"),
    TABLET("Tablet")
}

private val QuickPreviewImprovePrompts = listOf(
    "Polish UI" to "Polish the Jetpack Compose Material 3 layout, spacing, visual hierarchy, and empty states.",
    "Add Search" to "Add a working live search bar with instant filtering on the main list screen.",
    "Dark Mode" to "Add a clean light/dark theme toggle persisted with DataStore.",
    "Fix Errors" to "Audit all Kotlin files and manifest, repair any issues, and ensure production readiness."
)

/**
 * Full-screen, edge-to-edge, real-time interactive native Android preview overlay.
 * Watches workspace files continuously while visible and re-renders parsed Material 3 Compose
 * screens natively on-device so users can inspect and improve their app in real time.
 */
@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FullScreenLivePreviewDialog(
    projectId: String,
    projectName: String,
    storage: WorkspaceStorage,
    isBuilding: Boolean = false,
    buildPercent: Int = 100,
    liveOperation: String = "",
    liveCurrentFile: String = "",
    tokensGenerated: Long = 0L,
    errorCount: Int = 0,
    externalRefreshNonce: Int = 0,
    onOpenRestorePoints: (() -> Unit)? = null,
    onSendImprovePrompt: ((String) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    var model by remember(projectId) { mutableStateOf<LivePreviewAppModel?>(null) }
    var lastSignature by remember(projectId) { mutableStateOf("") }
    var isSyncing by remember { mutableStateOf(false) }
    var manualRefreshNonce by remember { mutableIntStateOf(0) }
    var viewportMode by remember { mutableStateOf(LiveViewportMode.FULL) }
    var selectedScreenName by remember(projectId) { mutableStateOf<String?>(null) }
    var showImproveDock by remember { mutableStateOf(false) }
    var showCapabilityInfo by remember { mutableStateOf(false) }
    var improveInput by remember { mutableStateOf("") }
    var previewThemeDarkOverride by remember(projectId) { mutableStateOf<Boolean?>(null) }

    // Initial load & reactive reload whenever build emits updates
    LaunchedEffect(projectId, externalRefreshNonce, manualRefreshNonce) {
        isSyncing = true
        val parsed = LiveNativePreviewParser.parseFromStorage(
            storage = storage,
            projectId = projectId,
            fallbackProjectName = projectName
        )
        model = parsed
        lastSignature = parsed.snapshotSignature
        if (selectedScreenName == null || parsed.screens.none { it.name == selectedScreenName }) {
            selectedScreenName = parsed.screens.firstOrNull()?.name
        }
        isSyncing = false
    }

    // Real-time hot-reload watcher: polls file metadata signature while preview is open
    LaunchedEffect(projectId) {
        while (isActive) {
            delay(900L)
            val sig = LiveNativePreviewParser.computeWorkspaceSignature(storage, projectId)
            if (sig.isNotBlank() && sig != lastSignature) {
                isSyncing = true
                val parsed = LiveNativePreviewParser.parseFromStorage(
                    storage = storage,
                    projectId = projectId,
                    fallbackProjectName = projectName
                )
                model = parsed
                lastSignature = parsed.snapshotSignature
                if (selectedScreenName == null || parsed.screens.none { it.name == selectedScreenName }) {
                    selectedScreenName = parsed.screens.firstOrNull()?.name
                }
                isSyncing = false
            }
        }
    }

    val pulseTransition = rememberInfiniteTransition(label = "live_preview_dot")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 0.4f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(700, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "live_preview_dot_alpha"
    )
    val animatedBuildFraction by animateFloatAsState(
        targetValue = (buildPercent.coerceIn(0, 100) / 100f),
        animationSpec = tween(durationMillis = 300),
        label = "preview_build_fraction"
    )

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false
        )
    ) {
        BackHandler(onBack = onDismiss)

        Surface(
            modifier = Modifier
                .fillMaxSize()
                .testTag("fullscreen_live_preview_dialog"),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .imePadding()
            ) {
                // Compact floating-style Live Preview HUD Header
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    tonalElevation = 3.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = onDismiss,
                                modifier = Modifier.testTag("fullscreen_preview_close_button")
                            ) {
                                Icon(
                                    Icons.Rounded.Close,
                                    contentDescription = "Close full-screen preview",
                                    modifier = Modifier.size(22.dp)
                                )
                            }

                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(if (isBuilding || isSyncing) ElectricCyan else EmeraldSuccess)
                                            .alpha(if (isBuilding || isSyncing) pulseAlpha else 1f)
                                    )
                                    Text(
                                        text = model?.appName ?: projectName,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = if (isBuilding) ElectricCyan.copy(alpha = 0.16f) else EmeraldSuccess.copy(alpha = 0.16f)
                                    ) {
                                        Text(
                                            text = when {
                                                isBuilding -> "LIVE ${buildPercent.coerceIn(0, 100)}%"
                                                isSyncing -> "SYNCING"
                                                else -> "LIVE"
                                            },
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontFamily = JetBrainsMonoFontFamily,
                                                fontWeight = FontWeight.SemiBold
                                            ),
                                            color = if (isBuilding) ElectricCyan else EmeraldSuccess,
                                            modifier = Modifier
                                                .padding(horizontal = 6.dp, vertical = 2.dp)
                                                .testTag("fullscreen_preview_live_badge")
                                        )
                                    }
                                }
                                Text(
                                    text = when {
                                        isBuilding -> {
                                            val fileShort = liveCurrentFile.substringAfterLast('/').trim()
                                            val tokPart = if (tokensGenerated > 0L) " · $tokensGenerated tok" else ""
                                            val op = liveOperation.ifBlank { "AI is updating your app..." }
                                            val filePart = if (fileShort.isNotBlank() && !op.contains(fileShort, ignoreCase = true)) " ($fileShort)" else ""
                                            "$op$filePart$tokPart"
                                        }
                                        model != null -> buildString {
                                            append("${model!!.screens.size} screen(s) · ${model!!.totalFiles} files")
                                            if (tokensGenerated > 0L) append(" · $tokensGenerated tok")
                                            if (errorCount > 0) append(" · $errorCount err")
                                        }
                                        else -> "Loading live native preview..."
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isBuilding) ElectricCyan else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.testTag("fullscreen_preview_live_status")
                                )
                            }

                            if (onOpenRestorePoints != null) {
                                TextButton(
                                    onClick = onOpenRestorePoints,
                                    modifier = Modifier.testTag("fullscreen_preview_restore_button")
                                ) {
                                    Text("Restore", style = MaterialTheme.typography.labelSmall)
                                }
                            }

                            IconButton(
                                onClick = { manualRefreshNonce++ },
                                modifier = Modifier.testTag("fullscreen_preview_refresh_button")
                            ) {
                                Icon(
                                    Icons.Rounded.Refresh,
                                    contentDescription = "Reload live preview",
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            IconButton(
                                onClick = { showCapabilityInfo = true },
                                modifier = Modifier.testTag("fullscreen_preview_info_button")
                            ) {
                                Icon(
                                    Icons.Rounded.Info,
                                    contentDescription = "Preview capabilities info",
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }

                        // Thin real-time build progress strip while auto-building/modifying
                        if (isBuilding || isSyncing) {
                            LinearProgressIndicator(
                                progress = { animatedBuildFraction },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(3.dp),
                                color = ElectricCyan
                            )
                        }

                        // Compact viewport & theme switcher row
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            LiveViewportMode.entries.forEach { mode ->
                                val icon = when (mode) {
                                    LiveViewportMode.FULL -> Icons.Rounded.Fullscreen
                                    LiveViewportMode.PHONE -> Icons.Rounded.PhoneAndroid
                                    LiveViewportMode.TABLET -> Icons.Rounded.TabletAndroid
                                }
                                FilterChip(
                                    selected = viewportMode == mode,
                                    onClick = { viewportMode = mode },
                                    leadingIcon = {
                                        Icon(icon, contentDescription = null, modifier = Modifier.size(14.dp))
                                    },
                                    label = { Text(mode.label, style = MaterialTheme.typography.labelSmall) },
                                    modifier = Modifier.testTag("preview_viewport_${mode.name.lowercase()}")
                                )
                            }
                            Spacer(Modifier.weight(1f))
                            if (onSendImprovePrompt != null) {
                                FilterChip(
                                    selected = showImproveDock,
                                    onClick = { showImproveDock = !showImproveDock },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Rounded.AutoAwesome,
                                            contentDescription = null,
                                            modifier = Modifier.size(14.dp),
                                            tint = if (showImproveDock) ElectricCyan else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    },
                                    label = { Text("Improve", style = MaterialTheme.typography.labelSmall) },
                                    modifier = Modifier.testTag("fullscreen_preview_improve_toggle")
                                )
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }

                // Live Interactive App Surface (Full-bleed or Framed Device)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(
                            if (viewportMode == LiveViewportMode.FULL) {
                                MaterialTheme.colorScheme.background
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerLowest
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    val currentModel = model
                    when {
                        currentModel == null -> {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.Widgets,
                                    contentDescription = null,
                                    tint = ElectricCyan,
                                    modifier = Modifier.size(36.dp)
                                )
                                Text(
                                    "Building real-time preview...",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        currentModel.hasWebIndex && currentModel.webHtmlPayload != null && currentModel.screens.isEmpty() -> {
                            SandboxedFullScreenWebView(
                                htmlPayload = currentModel.webHtmlPayload,
                                key = "$projectId|$manualRefreshNonce|${currentModel.snapshotSignature}",
                                viewportMode = viewportMode
                            )
                        }
                        currentModel.screens.isEmpty() -> {
                            Column(
                                modifier = Modifier.padding(28.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.Widgets,
                                    contentDescription = null,
                                    tint = ElectricCyan,
                                    modifier = Modifier.size(44.dp)
                                )
                                Text(
                                    "Waiting for @Composable screens",
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    "As files are generated, native Material 3 screens appear here automatically in real time.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        else -> {
                            val activeScreen = currentModel.screens.firstOrNull { it.name == selectedScreenName }
                                ?: currentModel.screens.first()
                            val useDark = previewThemeDarkOverride ?: currentModel.prefersDark

                            val deviceModifier = when (viewportMode) {
                                LiveViewportMode.FULL -> Modifier.fillMaxSize()
                                LiveViewportMode.PHONE -> Modifier
                                    .widthIn(max = 392.dp)
                                    .fillMaxSize()
                                    .padding(vertical = 12.dp, horizontal = 10.dp)
                                LiveViewportMode.TABLET -> Modifier
                                    .widthIn(max = 760.dp)
                                    .fillMaxSize()
                                    .padding(vertical = 12.dp, horizontal = 14.dp)
                            }

                            val frameShape = if (viewportMode == LiveViewportMode.FULL) {
                                RoundedCornerShape(0.dp)
                            } else {
                                RoundedCornerShape(28.dp)
                            }

                            Surface(
                                modifier = deviceModifier,
                                shape = frameShape,
                                border = if (viewportMode == LiveViewportMode.FULL) {
                                    null
                                } else {
                                    BorderStroke(2.dp, MaterialTheme.colorScheme.outline)
                                },
                                tonalElevation = if (viewportMode == LiveViewportMode.FULL) 0.dp else 8.dp
                            ) {
                                Column(modifier = Modifier.fillMaxSize()) {
                                    if (viewportMode != LiveViewportMode.FULL) {
                                        SimulatedAndroidStatusBar(isDark = useDark)
                                    }
                                    LiveNativeComposeAppCanvas(
                                        appModel = currentModel,
                                        activeScreen = activeScreen,
                                        isDarkTheme = useDark,
                                        onToggleDarkTheme = { previewThemeDarkOverride = !useDark },
                                        onSelectScreen = { targetName ->
                                            if (currentModel.screens.any { it.name == targetName }) {
                                                selectedScreenName = targetName
                                            }
                                        },
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxWidth()
                                    )
                                }
                            }
                        }
                    }
                }

                // Optional floating-style collapsible Live Improve Prompt Dock
                AnimatedVisibility(
                    visible = showImproveDock && onSendImprovePrompt != null,
                    enter = fadeIn(),
                    exit = fadeOut()
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        tonalElevation = 6.dp,
                        border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                                .animateContentSize(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                QuickPreviewImprovePrompts.forEach { (label, prompt) ->
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = ElectricCyan.copy(alpha = 0.14f),
                                        border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.35f)),
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .clickable {
                                                onSendImprovePrompt?.invoke(prompt)
                                            }
                                    ) {
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = ElectricCyan,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                        )
                                    }
                                }
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Surface(
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(18.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                                ) {
                                    BasicTextField(
                                        value = improveInput,
                                        onValueChange = { improveInput = it },
                                        singleLine = true,
                                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                                            color = MaterialTheme.colorScheme.onSurface
                                        ),
                                        cursorBrush = SolidColor(ElectricCyan),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 12.dp)
                                            .testTag("fullscreen_preview_improve_input"),
                                        decorationBox = { inner ->
                                            if (improveInput.isBlank()) {
                                                Text(
                                                    text = "Improve this app live (e.g. add dark theme, chart...)",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            inner()
                                        }
                                    )
                                }
                                FilledIconButton(
                                    onClick = {
                                        val clean = improveInput.trim()
                                        if (clean.isNotEmpty()) {
                                            onSendImprovePrompt?.invoke(clean)
                                            improveInput = ""
                                        }
                                    },
                                    enabled = improveInput.isNotBlank() && !isBuilding,
                                    colors = IconButtonDefaults.filledIconButtonColors(
                                        containerColor = ElectricCyan,
                                        contentColor = MaterialTheme.colorScheme.onPrimary
                                    ),
                                    modifier = Modifier.testTag("fullscreen_preview_improve_send")
                                ) {
                                    Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "Send live improvement prompt")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCapabilityInfo) {
        AlertDialog(
            onDismissRequest = { showCapabilityInfo = false },
            title = { Text("Real-Time Native Preview") },
            text = {
                Text(
                    "This full-screen preview parses your project's actual Kotlin/Compose screens, theme colors, inputs, cards, buttons, and navigation routes natively on-device and hot-reloads automatically whenever files change.\n\n" +
                        "Note: It is an interactive on-device Compose blueprint renderer — not a compiled APK running in an embedded Android emulator. Export ZIP or run CI/Gradle to verify full APK compilation.",
                    style = MaterialTheme.typography.bodySmall
                )
            },
            confirmButton = {
                TextButton(onClick = { showCapabilityInfo = false }) {
                    Text("Got it")
                }
            }
        )
    }
}

@Composable
private fun SimulatedAndroidStatusBar(isDark: Boolean) {
    val bg = if (isDark) Color(0xFF101318) else Color(0xFFF3F6FA)
    val fg = if (isDark) Color(0xFFE6EBF2) else Color(0xFF1C232D)
    val clockText = remember { SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date()) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(bg)
            .padding(horizontal = 18.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = clockText,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = fg
        )
        Spacer(Modifier.weight(1f))
        Icon(Icons.Rounded.Wifi, contentDescription = null, tint = fg, modifier = Modifier.size(13.dp))
        Spacer(Modifier.width(4.dp))
        Icon(Icons.Rounded.SignalCellular4Bar, contentDescription = null, tint = fg, modifier = Modifier.size(13.dp))
        Spacer(Modifier.width(4.dp))
        Icon(Icons.Rounded.BatteryFull, contentDescription = null, tint = fg, modifier = Modifier.size(14.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun LiveNativeComposeAppCanvas(
    appModel: LivePreviewAppModel,
    activeScreen: LivePreviewScreen,
    isDarkTheme: Boolean,
    onToggleDarkTheme: () -> Unit,
    onSelectScreen: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val primary = appModel.primaryColor ?: ElectricCyan
    val secondary = appModel.secondaryColor ?: IndigoSpark
    val scheme = if (isDarkTheme) {
        darkColorScheme(primary = primary, secondary = secondary)
    } else {
        lightColorScheme(primary = primary, secondary = secondary)
    }

    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val textValues = remember(activeScreen.name) { mutableStateMapOf<String, String>() }
    val toggleValues = remember(activeScreen.name) { mutableStateMapOf<String, Boolean>() }
    val selectedChips = remember(activeScreen.name) { mutableStateMapOf<String, Boolean>() }
    var searchQuery by remember(activeScreen.name) { mutableStateOf("") }
    var tapCount by remember(activeScreen.name) { mutableIntStateOf(0) }

    val filteredElements = remember(activeScreen.elements, searchQuery) {
        if (searchQuery.isBlank()) {
            activeScreen.elements
        } else {
            activeScreen.elements.filter {
                it.label.contains(searchQuery, ignoreCase = true) ||
                    it.kind == LivePreviewElementKind.TEXT_FIELD
            }
        }
    }

    MaterialTheme(colorScheme = scheme) {
        Scaffold(
            modifier = modifier,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                text = activeScreen.title.ifBlank { appModel.appName },
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = appModel.appName,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                    },
                    actions = {
                        TextButton(onClick = onToggleDarkTheme) {
                            Text(if (isDarkTheme) "Light" else "Dark", style = MaterialTheme.typography.labelSmall)
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                    )
                )
            },
            floatingActionButton = {
                if (activeScreen.hasFab) {
                    FloatingActionButton(
                        onClick = {
                            tapCount++
                            scope.launch {
                                snackbarHostState.showSnackbar("${activeScreen.fabLabel ?: "Action"} triggered (#$tapCount)")
                            }
                        },
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = activeScreen.fabLabel ?: "Add")
                    }
                }
            },
            bottomBar = {
                if (appModel.navTabs.size >= 2) {
                    NavigationBar {
                        appModel.navTabs.forEach { tab ->
                            val isSelected = tab.targetScreenName == activeScreen.name
                            NavigationBarItem(
                                selected = isSelected,
                                onClick = {
                                    if (tab.targetScreenName.isNotBlank()) {
                                        onSelectScreen(tab.targetScreenName)
                                    }
                                },
                                icon = {
                                    Icon(Icons.Rounded.Widgets, contentDescription = tab.label, modifier = Modifier.size(18.dp))
                                },
                                label = {
                                    Text(tab.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Screen switcher pills when app has multiple screens and no bottom bar
                if (appModel.screens.size > 1 && appModel.navTabs.size < 2) {
                    item(key = "screen_switcher") {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            appModel.screens.forEach { scr ->
                                FilterChip(
                                    selected = scr.name == activeScreen.name,
                                    onClick = { onSelectScreen(scr.name) },
                                    label = { Text(scr.title, maxLines = 1) }
                                )
                            }
                        }
                    }
                }

                if (activeScreen.hasSearchField) {
                    item(key = "live_search_field") {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = { Text("Search ${activeScreen.title.lowercase()}...") },
                            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                // Render chips grouped together like a real Compose FlowRow
                val chips = filteredElements.filter { it.kind == LivePreviewElementKind.CHIP }
                if (chips.isNotEmpty()) {
                    item(key = "chips_group") {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            chips.forEach { chip ->
                                val isSelected = selectedChips[chip.id] == true
                                FilterChip(
                                    selected = isSelected,
                                    onClick = {
                                        selectedChips[chip.id] = !isSelected
                                        scope.launch {
                                            snackbarHostState.showSnackbar("${chip.label}: ${if (!isSelected) "selected" else "cleared"}")
                                        }
                                    },
                                    label = { Text(chip.label) }
                                )
                            }
                        }
                    }
                }

                // Render main interactive native elements in order
                val nonChipElements = filteredElements.filter { it.kind != LivePreviewElementKind.CHIP }
                items(nonChipElements, key = { it.id }) { el ->
                    when (el.kind) {
                        LivePreviewElementKind.HEADING -> {
                            Text(
                                text = el.label,
                                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        LivePreviewElementKind.STAT_BADGE -> {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.primaryContainer
                            ) {
                                Text(
                                    text = el.label,
                                    style = MaterialTheme.typography.displaySmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(16.dp)
                                )
                            }
                        }
                        LivePreviewElementKind.TEXT_BODY -> {
                            Text(
                                text = el.label,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        LivePreviewElementKind.TEXT_FIELD -> {
                            OutlinedTextField(
                                value = textValues[el.id].orEmpty(),
                                onValueChange = { textValues[el.id] = it },
                                label = { Text(el.label) },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        LivePreviewElementKind.BUTTON -> {
                            Button(
                                onClick = {
                                    val matchingScreen = appModel.screens.firstOrNull { scr ->
                                        scr.name != activeScreen.name && (
                                            el.label.contains(scr.title, ignoreCase = true) ||
                                                scr.name.removeSuffix("Screen").contains(el.label.replace(" ", ""), ignoreCase = true)
                                            )
                                    }
                                    if (matchingScreen != null) {
                                        onSelectScreen(matchingScreen.name)
                                    } else {
                                        tapCount++
                                        scope.launch {
                                            snackbarHostState.showSnackbar("Tapped '${el.label}' (#$tapCount)")
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                            ) {
                                Text(el.label)
                            }
                        }
                        LivePreviewElementKind.OUTLINED_BUTTON -> {
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        snackbarHostState.showSnackbar("Action '${el.label}'")
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Text(el.label)
                            }
                        }
                        LivePreviewElementKind.SWITCH_ITEM -> {
                            val checked = toggleValues[el.id] == true
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { toggleValues[el.id] = !checked }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(el.label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                                    Switch(checked = checked, onCheckedChange = { toggleValues[el.id] = it })
                                }
                            }
                        }
                        LivePreviewElementKind.CHECKBOX_ITEM -> {
                            val checked = toggleValues[el.id] == true
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { toggleValues[el.id] = !checked }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Checkbox(checked = checked, onCheckedChange = { toggleValues[el.id] = it })
                                    Text(el.label, style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                        LivePreviewElementKind.CARD_ITEM -> {
                            Card(
                                onClick = {
                                    scope.launch { snackbarHostState.showSnackbar("Opened '${el.label}'") }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(16.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
                            ) {
                                Row(
                                    modifier = Modifier.padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(10.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.primary)
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(el.label, style = MaterialTheme.typography.titleSmall)
                                        Text(
                                            text = "Interactive live card · tap to test",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                        LivePreviewElementKind.CHIP, LivePreviewElementKind.FAB -> Unit
                    }
                }

                if (filteredElements.isEmpty()) {
                    item(key = "empty_elements_card") {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(activeScreen.title, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    text = "Rendered from ${activeScreen.filePath.substringAfterLast('/')}:${activeScreen.line}. Ask AI in chat to add controls, cards, or inputs to see them appear live here.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                // Subtle honest footer inside the preview canvas
                item(key = "preview_source_footer") {
                    Text(
                        text = "${activeScreen.filePath}:${activeScreen.line} · Live Compose Blueprint",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun SandboxedFullScreenWebView(
    htmlPayload: String,
    key: String,
    viewportMode: LiveViewportMode
) {
    val boxMod = when (viewportMode) {
        LiveViewportMode.FULL -> Modifier.fillMaxSize()
        LiveViewportMode.PHONE -> Modifier.widthIn(max = 392.dp).fillMaxSize().padding(12.dp)
        LiveViewportMode.TABLET -> Modifier.widthIn(max = 760.dp).fillMaxSize().padding(12.dp)
    }
    Surface(
        modifier = boxMod,
        shape = if (viewportMode == LiveViewportMode.FULL) RoundedCornerShape(0.dp) else RoundedCornerShape(24.dp),
        border = if (viewportMode == LiveViewportMode.FULL) null else BorderStroke(2.dp, MaterialTheme.colorScheme.outline)
    ) {
        AndroidView(
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    settings.cacheMode = WebSettings.LOAD_NO_CACHE
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                            val scheme = request?.url?.scheme?.lowercase().orEmpty()
                            val host = request?.url?.host?.lowercase().orEmpty()
                            return scheme == "file" || scheme == "content" || scheme == "javascript" ||
                                (scheme != "https" || host != "preview.local")
                        }
                    }
                }
            },
            update = { webView ->
                if (webView.tag != key) {
                    webView.tag = key
                    webView.loadDataWithBaseURL("https://preview.local/", htmlPayload, "text/html", "UTF-8", null)
                }
            },
            modifier = Modifier.fillMaxSize()
        )
    }
}
