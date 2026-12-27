package com.example.feature.settings

import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.example.core.ai.offline.LiteRtOfflineEngine
import com.example.core.ai.offline.OfflineEngineState
import com.example.core.ai.offline.OfflineModelPreset
import com.example.core.common.AiProviderType
import com.example.core.common.DeviceHardwareStatus
import com.example.core.common.LiteRtSettings
import com.example.core.common.OfflineActivationType
import com.example.core.common.OfflineBackendType
import com.example.core.common.OfflineModelCategory
import com.example.core.common.SettingsPreferences
import com.example.core.common.StudioSettings
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.IndigoSpark
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.RoseError
import kotlinx.coroutines.launch
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsOfflineAiPane(
    settings: StudioSettings,
    offlineState: OfflineEngineState,
    hwStatus: DeviceHardwareStatus,
    offlineEngine: LiteRtOfflineEngine,
    settingsPrefs: SettingsPreferences,
    snackbarHostState: SnackbarHostState,
    onImportModelClick: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var selectedCategory by remember { mutableStateOf(OfflineModelCategory.ALL) }
    var searchQuery by remember { mutableStateOf("") }
    var configDraft by remember(settings.liteRtSettings) { mutableStateOf(settings.liteRtSettings) }
    var showHardwareGroup by remember { mutableStateOf(true) }
    var showSamplingGroup by remember { mutableStateOf(true) }
    var showAgentGroup by remember { mutableStateOf(true) }

    val recommendedPreset = remember(hwStatus.totalRamMb) {
        offlineEngine.recommendedPresetForDevice(hwStatus.totalRamMb)
    }

    val filteredPresets = remember(offlineEngine.recommendedPresets, selectedCategory, searchQuery) {
        val q = searchQuery.trim()
        offlineEngine.recommendedPresets.filter { preset ->
            val catMatch = selectedCategory == OfflineModelCategory.ALL || preset.category == selectedCategory
            val qMatch = q.isEmpty() ||
                preset.displayName.contains(q, ignoreCase = true) ||
                preset.family.contains(q, ignoreCase = true) ||
                preset.description.contains(q, ignoreCase = true) ||
                preset.badge.contains(q, ignoreCase = true)
            catMatch && qMatch
        }
    }

    val installedByName = remember(offlineState.installedModels) {
        offlineState.installedModels.associateBy { it.name.lowercase() }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("settings_offline_ai_list"),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Engine Status Card
        item {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(
                    width = 1.dp,
                    color = if (offlineState.isLoaded) EmeraldSuccess.copy(alpha = 0.5f)
                    else MaterialTheme.colorScheme.outlineVariant
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            Icons.Rounded.Memory,
                            contentDescription = null,
                            tint = if (offlineState.isLoaded) EmeraldSuccess else ElectricCyan
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("LiteRT-LM On-Device Engine", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = if (settings.activeProviderId == AiProviderType.LITERT_OFFLINE.id) {
                                    "Default Active Engine · Offline-First"
                                } else {
                                    "Standby · Cloud API currently active"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (settings.activeProviderId == AiProviderType.LITERT_OFFLINE.id) ElectricCyan
                                else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (offlineState.isLoaded) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = EmeraldSuccess.copy(alpha = 0.16f)
                            ) {
                                Text(
                                    text = "READY",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = EmeraldSuccess,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }

                    val freeBytes = remember(hwStatus.availableRamMb, offlineState.installedModels.size) {
                        offlineEngine.currentFreeStorageBytes()
                    }
                    val freeLabel = remember(freeBytes) {
                        when {
                            freeBytes >= 1024L * 1024L * 1024L -> String.format(Locale.US, "Storage %.1f GB", freeBytes / (1024.0 * 1024.0 * 1024.0))
                            freeBytes > 0L -> "Storage ${freeBytes / (1024L * 1024L)} MB"
                            else -> "Storage N/A"
                        }
                    }
                    val isWifi = remember(hwStatus.isOnline) { offlineEngine.isOnWifiOrUnmetered() }
                    val networkLabel = when {
                        !hwStatus.isOnline -> "Net: Offline"
                        isWifi -> "Net: Wi-Fi / Unmetered"
                        else -> "Net: Metered"
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OfflineStatPill(
                            label = "RAM ${hwStatus.availableRamMb}/${hwStatus.totalRamMb} MB",
                            highlight = !hwStatus.isLowMemory
                        )
                        OfflineStatPill(label = "${hwStatus.cpuCores} Cores")
                        OfflineStatPill(label = freeLabel, highlight = freeBytes >= 512L * 1024L * 1024L)
                        OfflineStatPill(label = networkLabel, highlight = hwStatus.isOnline && isWifi)
                        OfflineStatPill(label = "Thermal: ${hwStatus.thermalLevel}")
                        OfflineStatPill(label = "Backend: ${if (offlineState.isLoaded) offlineState.backendLabel else configDraft.backend.displayName}")
                        OfflineStatPill(label = "Ctx: ${configDraft.contextLength / 1024}K")
                    }

                    if (offlineState.isGenerating) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    "Generating locally...",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ElectricCyan
                                )
                                Text(
                                    "${offlineState.generationProgressPercent}% · ${offlineState.generatedTokens} tok",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                    color = ElectricCyan
                                )
                            }
                            LinearProgressIndicator(
                                progress = { offlineState.generationProgressPercent.coerceIn(0, 100) / 100f },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(5.dp)
                                    .clip(RoundedCornerShape(3.dp)),
                                color = ElectricCyan
                            )
                        }
                    }

                    Text(
                        text = offlineState.statusMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    offlineState.error?.let { err ->
                        Text(err, style = MaterialTheme.typography.bodySmall, color = RoseError)
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onImportModelClick,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("import_offline_model_btn")
                        ) {
                            Icon(Icons.Rounded.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Import .litertlm / .task", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (offlineState.isLoaded) {
                            OutlinedButton(
                                onClick = { scope.launch { offlineEngine.unloadModel() } },
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = AmberWarning),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("unload_offline_model_btn")
                            ) {
                                Text("Unload")
                            }
                        } else if (settings.activeProviderId != AiProviderType.LITERT_OFFLINE.id) {
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        settingsPrefs.setActiveProvider(
                                            AiProviderType.LITERT_OFFLINE,
                                            offlineState.loadedModelName ?: recommendedPreset.fileName
                                        )
                                        snackbarHostState.showSnackbar("Switched default engine to LiteRT-LM Offline")
                                    }
                                },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("use_offline_default_btn")
                            ) {
                                Text("Use Offline")
                            }
                        }
                    }
                }
            }
        }

        // 2. Global Download Progress Banner
        offlineState.downloadProgress?.let { pct ->
            item {
                val dlMb = offlineState.downloadedBytes / (1024L * 1024L)
                val totalMb = (offlineState.downloadTotalBytes / (1024L * 1024L)).coerceAtLeast(1L)
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.55f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("offline_download_banner")
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Downloading ${offlineState.downloadingModelName ?: "model"}",
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "$pct%",
                                style = MaterialTheme.typography.labelLarge.copy(fontFamily = JetBrainsMonoFontFamily),
                                color = ElectricCyan
                            )
                        }
                        LinearProgressIndicator(
                            progress = { pct / 100f },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp)),
                            color = ElectricCyan
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "$dlMb MB / $totalMb MB",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            TextButton(
                                onClick = { offlineEngine.cancelDownload() },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(16.dp), tint = RoseError)
                                Spacer(Modifier.width(4.dp))
                                Text("Cancel", color = RoseError)
                            }
                        }
                    }
                }
            }
        }

        // 3. Comprehensive LiteRT-LM Configuration Card
        item {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("litert_settings_config_card")
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.Tune, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("LiteRT-LM & Agent Configuration", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(
                                "Best defaults tuned for fast, accurate Kotlin & Compose code",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    // Quick Coding Presets
                    Text("Performance Presets", style = MaterialTheme.typography.labelMedium, color = ElectricCyan)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        FilterChip(
                            selected = configDraft == LiteRtSettings.BEST_AGENT_CODING,
                            onClick = { configDraft = LiteRtSettings.BEST_AGENT_CODING },
                            leadingIcon = { Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(15.dp)) },
                            label = { Text("Best Coding", style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.testTag("litert_preset_best_coding")
                        )
                        FilterChip(
                            selected = configDraft == LiteRtSettings.ULTRA_FAST,
                            onClick = { configDraft = LiteRtSettings.ULTRA_FAST },
                            leadingIcon = { Icon(Icons.Rounded.Bolt, contentDescription = null, modifier = Modifier.size(15.dp)) },
                            label = { Text("Ultra-Fast", style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.testTag("litert_preset_ultra_fast")
                        )
                        FilterChip(
                            selected = configDraft == LiteRtSettings.DEEP_REASONING,
                            onClick = { configDraft = LiteRtSettings.DEEP_REASONING },
                            label = { Text("Deep Reasoning", style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.testTag("litert_preset_reasoning")
                        )
                        FilterChip(
                            selected = configDraft == LiteRtSettings.LOW_RAM_SAFE,
                            onClick = { configDraft = LiteRtSettings.LOW_RAM_SAFE },
                            label = { Text("Low-RAM Safe", style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.testTag("litert_preset_low_ram")
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                    // Group A: Hardware & Runtime
                    CollapsibleGroupHeader(
                        title = "Hardware & Runtime",
                        subtitle = "${configDraft.backend.displayName} · ${configDraft.contextLength / 1024}K ctx · ${if (configDraft.cpuThreads == 0) "Auto threads" else "${configDraft.cpuThreads}T"}",
                        expanded = showHardwareGroup,
                        onToggle = { showHardwareGroup = !showHardwareGroup }
                    )
                    AnimatedVisibility(visible = showHardwareGroup) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Accelerator Backend", style = MaterialTheme.typography.bodySmall)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OfflineBackendType.entries.forEach { backend ->
                                    FilterChip(
                                        selected = configDraft.backend == backend,
                                        onClick = { configDraft = configDraft.copy(backend = backend) },
                                        label = { Text(backend.displayName, style = MaterialTheme.typography.labelSmall) }
                                    )
                                }
                            }
                            Text(
                                configDraft.backend.shortHint,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            Text("Context Window (Max Tokens)", style = MaterialTheme.typography.bodySmall)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(2048, 4096, 8192, 16384, 32768).forEach { ctx ->
                                    FilterChip(
                                        selected = configDraft.contextLength == ctx,
                                        onClick = { configDraft = configDraft.copy(contextLength = ctx) },
                                        label = { Text("${ctx / 1024}K", style = MaterialTheme.typography.labelSmall) }
                                    )
                                }
                            }

                            Text("CPU Threads", style = MaterialTheme.typography.bodySmall)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(0 to "Auto", 2 to "2T", 4 to "4T", 6 to "6T", 8 to "8T").forEach { (threads, label) ->
                                    FilterChip(
                                        selected = configDraft.cpuThreads == threads,
                                        onClick = { configDraft = configDraft.copy(cpuThreads = threads) },
                                        label = { Text(label, style = MaterialTheme.typography.labelSmall) }
                                    )
                                }
                            }

                            Text("Activation Data Type", style = MaterialTheme.typography.bodySmall)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OfflineActivationType.entries.forEach { act ->
                                    FilterChip(
                                        selected = configDraft.activationType == act,
                                        onClick = { configDraft = configDraft.copy(activationType = act) },
                                        label = { Text(act.displayName, style = MaterialTheme.typography.labelSmall) }
                                    )
                                }
                            }

                            Text("Auto-Unload Idle Model", style = MaterialTheme.typography.bodySmall)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(0 to "Never", 2 to "2m", 5 to "5m", 10 to "10m", 15 to "15m", 30 to "30m").forEach { (mins, label) ->
                                    FilterChip(
                                        selected = configDraft.autoUnloadMinutes == mins,
                                        onClick = { configDraft = configDraft.copy(autoUnloadMinutes = mins) },
                                        label = { Text(label, style = MaterialTheme.typography.labelSmall) }
                                    )
                                }
                            }

                            SettingToggleRow(
                                title = "Auto-Load Last Model on Launch",
                                subtitle = "Warm up your active .litertlm model automatically when the app starts",
                                checked = configDraft.autoLoadLastModel,
                                onCheckedChange = { configDraft = configDraft.copy(autoLoadLastModel = it) }
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                    // Group B: Sampling & Output Quality
                    CollapsibleGroupHeader(
                        title = "Sampling & Output Quality",
                        subtitle = "Temp ${String.format(Locale.US, "%.2f", configDraft.temperature)} · Top-K ${configDraft.topK} · Out ${configDraft.maxOutputTokens}",
                        expanded = showSamplingGroup,
                        onToggle = { showSamplingGroup = !showSamplingGroup }
                    )
                    AnimatedVisibility(visible = showSamplingGroup) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Column {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("Temperature", style = MaterialTheme.typography.bodySmall)
                                    Text(
                                        String.format(Locale.US, "%.2f", configDraft.temperature),
                                        style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                                        color = ElectricCyan
                                    )
                                }
                                Slider(
                                    value = configDraft.temperature,
                                    onValueChange = { configDraft = configDraft.copy(temperature = it) },
                                    valueRange = 0f..1.5f,
                                    steps = 29,
                                    modifier = Modifier.testTag("offline_temperature_slider")
                                )
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    listOf(0.05f to "Strict 0.05", 0.15f to "Coding 0.15", 0.35f to "Balanced 0.35", 0.7f to "Creative 0.7").forEach { (t, label) ->
                                        FilterChip(
                                            selected = kotlin.math.abs(configDraft.temperature - t) < 0.03f,
                                            onClick = { configDraft = configDraft.copy(temperature = t) },
                                            label = { Text(label, style = MaterialTheme.typography.labelSmall) }
                                        )
                                    }
                                }
                            }

                            Text("Max Output Tokens", style = MaterialTheme.typography.bodySmall)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(512 to "512", 1024 to "1K", 2048 to "2K", 4096 to "4K", 8192 to "8K").forEach { (tok, label) ->
                                    FilterChip(
                                        selected = configDraft.maxOutputTokens == tok,
                                        onClick = { configDraft = configDraft.copy(maxOutputTokens = tok) },
                                        label = { Text(label, style = MaterialTheme.typography.labelSmall) }
                                    )
                                }
                            }

                            Column {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("Top-K Sampling", style = MaterialTheme.typography.bodySmall)
                                    Text(
                                        "${configDraft.topK}",
                                        style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                                        color = ElectricCyan
                                    )
                                }
                                Slider(
                                    value = configDraft.topK.toFloat(),
                                    onValueChange = { configDraft = configDraft.copy(topK = it.toInt().coerceIn(1, 64)) },
                                    valueRange = 1f..64f,
                                    steps = 62
                                )
                            }

                            Column {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("Top-P (Nucleus)", style = MaterialTheme.typography.bodySmall)
                                    Text(
                                        String.format(Locale.US, "%.2f", configDraft.topP),
                                        style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                                        color = ElectricCyan
                                    )
                                }
                                Slider(
                                    value = configDraft.topP,
                                    onValueChange = { configDraft = configDraft.copy(topP = it) },
                                    valueRange = 0.1f..1.0f,
                                    steps = 17
                                )
                            }

                            Text("Deterministic Seed", style = MaterialTheme.typography.bodySmall)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(42 to "Fixed 42", 1337 to "1337", 0 to "Random").forEach { (seed, label) ->
                                    FilterChip(
                                        selected = configDraft.seed == seed,
                                        onClick = { configDraft = configDraft.copy(seed = seed) },
                                        label = { Text(label, style = MaterialTheme.typography.labelSmall) }
                                    )
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                    // Group C: Agent AI & Speed Optimizations
                    CollapsibleGroupHeader(
                        title = "Agent AI & Speed Optimizations",
                        subtitle = "Fast Code ${if (configDraft.fastCodeMode) "ON" else "OFF"} · Thinking ${if (configDraft.enableThinking) "ON" else "OFF"} · JSON ${if (configDraft.responseFormatJson) "ON" else "OFF"}",
                        expanded = showAgentGroup,
                        onToggle = { showAgentGroup = !showAgentGroup }
                    )
                    AnimatedVisibility(visible = showAgentGroup) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            SettingToggleRow(
                                title = "Fast Code Generation Mode",
                                subtitle = "Enforces low-temperature tight sampling on Kotlin/Compose files for speed and accuracy",
                                checked = configDraft.fastCodeMode,
                                onCheckedChange = { configDraft = configDraft.copy(fastCodeMode = it) }
                            )
                            SettingToggleRow(
                                title = "Strict JSON Response Format",
                                subtitle = "Helps agent planning and patch steps stay valid JSON on compact local models",
                                checked = configDraft.responseFormatJson,
                                onCheckedChange = { configDraft = configDraft.copy(responseFormatJson = it) }
                            )
                            SettingToggleRow(
                                title = "Prefill System Preface on Init",
                                subtitle = "Precomputes system prompt KV cache for faster first token latency",
                                checked = configDraft.prefillPrefaceOnInit,
                                onCheckedChange = { configDraft = configDraft.copy(prefillPrefaceOnInit = it) }
                            )
                            SettingToggleRow(
                                title = "Speculative Decoding (Experimental)",
                                subtitle = "Accelerates decode speed on models that ship with draft heads",
                                checked = configDraft.speculativeDecoding,
                                onCheckedChange = { configDraft = configDraft.copy(speculativeDecoding = it) }
                            )
                            SettingToggleRow(
                                title = "Strip <think> Reasoning Tags",
                                subtitle = "Keeps generated Kotlin files and JSON free of internal reasoning blocks",
                                checked = configDraft.stripReasoningTags,
                                onCheckedChange = { configDraft = configDraft.copy(stripReasoningTags = it) }
                            )
                            SettingToggleRow(
                                title = "Enable Local Thinking Mode",
                                subtitle = "Turns on reasoning tokens for chat/debugging (disabled automatically for strict JSON)",
                                checked = configDraft.enableThinking,
                                onCheckedChange = { configDraft = configDraft.copy(enableThinking = it) }
                            )
                            if (configDraft.enableThinking) {
                                Text("Thinking Token Budget", style = MaterialTheme.typography.bodySmall)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    listOf(128, 256, 512, 1024).forEach { budget ->
                                        FilterChip(
                                            selected = configDraft.thinkingBudget == budget,
                                            onClick = { configDraft = configDraft.copy(thinkingBudget = budget) },
                                            label = { Text("$budget tok", style = MaterialTheme.typography.labelSmall) }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                scope.launch {
                                    settingsPrefs.saveLiteRtSettings(configDraft)
                                    snackbarHostState.showSnackbar("Saved LiteRT-LM configuration")
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("save_offline_config_button")
                        ) {
                            Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Save Config")
                        }
                        OutlinedButton(
                            onClick = {
                                configDraft = LiteRtSettings.BEST_AGENT_CODING
                                scope.launch {
                                    settingsPrefs.resetLiteRtSettings()
                                    snackbarHostState.showSnackbar("Applied best Agent AI coding defaults")
                                }
                            },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("reset_offline_config_button")
                        ) {
                            Icon(Icons.Rounded.RestartAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Best Defaults")
                        }
                    }
                }
            }
        }

        // 4. LiteRT-LM Model Catalog Header + Search + Category Chips
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "LiteRT-LM Model Catalog (${offlineEngine.recommendedPresets.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Best: ${recommendedPreset.displayName}",
                        style = MaterialTheme.typography.labelSmall,
                        color = EmeraldSuccess
                    )
                }

                SettingToggleRow(
                    title = "Wi-Fi-only downloads",
                    subtitle = "Blocks model downloads on metered cellular connections (enforced at runtime)",
                    checked = settings.vcimkSettings.offlineDownloadWifiOnly,
                    onCheckedChange = { enabled ->
                        scope.launch {
                            settingsPrefs.updateVcimkSettings {
                                it.copy(offlineDownloadWifiOnly = enabled)
                            }
                            snackbarHostState.showSnackbar(
                                if (enabled) "Wi-Fi-only downloads enabled"
                                else "Metered network downloads allowed"
                            )
                        }
                    },
                    modifier = Modifier.testTag("offline_wifi_only_switch")
                )

                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search Qwen, Gemma, Phi, DeepSeek, Llama...") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(Icons.Rounded.Clear, contentDescription = "Clear model search")
                            }
                        }
                    },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("offline_model_search_input")
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    OfflineModelCategory.entries.forEach { cat ->
                        FilterChip(
                            selected = selectedCategory == cat,
                            onClick = { selectedCategory = cat },
                            label = { Text(cat.label, style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.testTag("offline_cat_${cat.name.lowercase()}")
                        )
                    }
                }
            }
        }

        // 5. Catalog Model Cards with Cleanly Arranged Download / Activate Buttons
        items(filteredPresets, key = { it.id }) { preset ->
            val installed = installedByName[preset.fileName.lowercase()]
            val isLoaded = installed != null && offlineState.loadedModelPath == installed.absolutePath
            val isThisDownloading = offlineState.downloadingModelId == preset.id
            val isRecommended = preset.id == recommendedPreset.id
            val isRamFit = hwStatus.totalRamMb >= preset.minRamMb

            LiteRtModelPresetCard(
                preset = preset,
                isRecommended = isRecommended,
                isRamFit = isRamFit,
                isInstalled = installed != null,
                isLoaded = isLoaded,
                isLoading = offlineState.isLoading,
                isThisDownloading = isThisDownloading,
                anyDownloading = offlineState.downloadProgress != null,
                downloadPercent = if (isThisDownloading) offlineState.downloadProgress ?: 0 else 0,
                onDownload = {
                    scope.launch {
                        offlineEngine.downloadPreset(
                            preset = preset,
                            wifiOnly = settings.vcimkSettings.offlineDownloadWifiOnly
                        ).onSuccess { model ->
                            snackbarHostState.showSnackbar("Downloaded ${preset.displayName}")
                            settingsPrefs.setActiveProvider(AiProviderType.LITERT_OFFLINE, model.name)
                        }.onFailure { err ->
                            snackbarHostState.showSnackbar(err.localizedMessage ?: "Download failed")
                        }
                    }
                },
                onCancelDownload = { offlineEngine.cancelDownload() },
                onActivate = {
                    if (installed != null) {
                        scope.launch {
                            offlineEngine.loadModel(
                                modelPath = installed.absolutePath,
                                useGpu = configDraft.backend == OfflineBackendType.GPU,
                                profile = settings.resourceProfile,
                                liteRtSettings = configDraft
                            ).onSuccess {
                                settingsPrefs.setActiveOfflineModel(installed.absolutePath)
                                settingsPrefs.setActiveProvider(AiProviderType.LITERT_OFFLINE, installed.name)
                                snackbarHostState.showSnackbar("Offline AI active with ${preset.displayName}")
                            }.onFailure { err ->
                                snackbarHostState.showSnackbar(err.localizedMessage ?: "Load failed")
                            }
                        }
                    }
                },
                onDelete = {
                    if (installed != null) {
                        scope.launch {
                            offlineEngine.deleteModel(installed.absolutePath)
                            snackbarHostState.showSnackbar("Removed ${installed.name}")
                        }
                    }
                },
                onOpenRepo = {
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, preset.repoUrl.toUri()))
                    }.onFailure {
                        scope.launch { snackbarHostState.showSnackbar("Could not open browser") }
                    }
                }
            )
        }

        // 6. Custom / Imported Local Models
        if (offlineState.installedModels.isNotEmpty()) {
            item {
                Text(
                    "Installed Local Models (${offlineState.installedModels.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }
            items(offlineState.installedModels, key = { it.absolutePath }) { model ->
                val isLoaded = offlineState.loadedModelPath == model.absolutePath
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (isLoaded) EmeraldSuccess else MaterialTheme.colorScheme.outlineVariant
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    model.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    "${model.sizeBytes / (1024 * 1024)} MB · ${model.compatibilityNote}" +
                                        if (model.sha256.isNotBlank()) " · SHA-256: ${model.sha256.take(12)}…" else "",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (model.compatibleWithDevice) EmeraldSuccess else AmberWarning
                                )
                            }
                            IconButton(
                                onClick = {
                                    scope.launch {
                                        offlineEngine.verifyInstalledModelSha256(model.absolutePath)
                                            .onSuccess { sha ->
                                                snackbarHostState.showSnackbar("SHA-256 verified: ${sha.take(16)}…")
                                            }
                                            .onFailure { err ->
                                                snackbarHostState.showSnackbar(err.localizedMessage ?: "Verification failed")
                                            }
                                    }
                                },
                                modifier = Modifier.testTag("verify_sha_btn_${model.name}")
                            ) {
                                Icon(Icons.Rounded.Verified, contentDescription = "Verify SHA-256", tint = ElectricCyan)
                            }
                            IconButton(
                                onClick = { scope.launch { offlineEngine.deleteModel(model.absolutePath) } }
                            ) {
                                Icon(Icons.Rounded.Delete, contentDescription = "Delete model", tint = RoseError)
                            }
                        }
                        Button(
                            onClick = {
                                scope.launch {
                                    offlineEngine.loadModel(
                                        modelPath = model.absolutePath,
                                        useGpu = configDraft.backend == OfflineBackendType.GPU,
                                        profile = settings.resourceProfile,
                                        liteRtSettings = configDraft
                                    ).onSuccess {
                                        settingsPrefs.setActiveOfflineModel(model.absolutePath)
                                        settingsPrefs.setActiveProvider(AiProviderType.LITERT_OFFLINE, model.name)
                                        snackbarHostState.showSnackbar("Offline AI active with ${model.name}")
                                    }.onFailure { err ->
                                        snackbarHostState.showSnackbar(err.localizedMessage ?: "Load failed")
                                    }
                                }
                            },
                            enabled = model.compatibleWithDevice && !offlineState.isLoading,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                        ) {
                            Icon(
                                if (isLoaded) Icons.Rounded.CheckCircle else Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(if (isLoaded) "Loaded & Active" else "Load & Activate")
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LiteRtModelPresetCard(
    preset: OfflineModelPreset,
    isRecommended: Boolean,
    isRamFit: Boolean,
    isInstalled: Boolean,
    isLoaded: Boolean,
    isLoading: Boolean,
    isThisDownloading: Boolean,
    anyDownloading: Boolean,
    downloadPercent: Int,
    onDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onActivate: () -> Unit,
    onDelete: () -> Unit,
    onOpenRepo: () -> Unit
) {
    val sizeMb = preset.sizeBytes / (1024L * 1024L)
    val sizeLabel = if (sizeMb >= 1000L) {
        String.format(Locale.US, "%.1f GB", preset.sizeBytes / 1_000_000_000.0)
    } else {
        "$sizeMb MB"
    }

    Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (isLoaded) EmeraldSuccess.copy(alpha = 0.08f) else MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            width = if (isLoaded || isRecommended) 1.5.dp else 1.dp,
            color = when {
                isLoaded -> EmeraldSuccess
                isRecommended -> ElectricCyan.copy(alpha = 0.7f)
                else -> MaterialTheme.colorScheme.outlineVariant
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("offline_preset_card_${preset.id}")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Header row: Model title + compact badge pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = preset.displayName,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${preset.family} · ${preset.category.label}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (isRecommended) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = EmeraldSuccess.copy(alpha = 0.16f)
                        ) {
                            Text(
                                text = "BEST FIT",
                                style = MaterialTheme.typography.labelSmall,
                                color = EmeraldSuccess,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                            )
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = ElectricCyan.copy(alpha = 0.14f)
                    ) {
                        Text(
                            text = preset.badge,
                            style = MaterialTheme.typography.labelSmall,
                            color = ElectricCyan,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            // Spec chips row
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                OfflineStatPill(label = preset.quantization)
                OfflineStatPill(label = sizeLabel)
                OfflineStatPill(
                    label = "RAM ${preset.minRamMb} MB+",
                    highlight = isRamFit,
                    warn = !isRamFit
                )
                OfflineStatPill(label = "${preset.contextWindow / 1024}K ctx")
                if (preset.supportsNpu) OfflineStatPill(label = "NPU", highlight = true)
            }

            Text(
                text = preset.description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            // Inline download progress
            if (isThisDownloading) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    LinearProgressIndicator(
                        progress = { downloadPercent / 100f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = ElectricCyan
                    )
                    Text(
                        text = "Downloading... $downloadPercent%",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                        color = ElectricCyan
                    )
                }
            }

            // Rearranged clean bottom action bar (balanced 48dp touch targets)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                when {
                    isThisDownloading -> {
                        OutlinedButton(
                            onClick = onCancelDownload,
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = RoseError),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("download_btn_${preset.id}")
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Cancel ($downloadPercent%)", maxLines = 1)
                        }
                    }
                    isLoaded -> {
                        Button(
                            onClick = onActivate,
                            colors = ButtonDefaults.buttonColors(containerColor = EmeraldSuccess),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("download_btn_${preset.id}")
                        ) {
                            Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Active Model", maxLines = 1)
                        }
                    }
                    isInstalled -> {
                        Button(
                            onClick = onActivate,
                            enabled = !isLoading,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("download_btn_${preset.id}")
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Load & Activate", maxLines = 1)
                        }
                    }
                    else -> {
                        Button(
                            onClick = onDownload,
                            enabled = !anyDownloading,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("download_btn_${preset.id}")
                        ) {
                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Download · $sizeLabel", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }

                if (isInstalled) {
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier.testTag("delete_preset_${preset.id}")
                    ) {
                        Icon(Icons.Rounded.Delete, contentDescription = "Delete ${preset.displayName}", tint = RoseError)
                    }
                }

                OutlinedButton(
                    onClick = onOpenRepo,
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("repo_btn_${preset.id}")
                ) {
                    Icon(
                        Icons.AutoMirrored.Rounded.OpenInNew,
                        contentDescription = "Open ${preset.displayName} repository",
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun OfflineStatPill(
    label: String,
    highlight: Boolean = false,
    warn: Boolean = false
) {
    val bg = when {
        warn -> AmberWarning.copy(alpha = 0.14f)
        highlight -> EmeraldSuccess.copy(alpha = 0.12f)
        else -> MaterialTheme.colorScheme.surfaceContainerHighest
    }
    val fg = when {
        warn -> AmberWarning
        highlight -> EmeraldSuccess
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = bg
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
        )
    }
}

@Composable
private fun CollapsibleGroupHeader(
    title: String,
    subtitle: String,
    expanded: Boolean,
    onToggle: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .clickable(onClick = onToggle)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.labelLarge, color = IndigoSpark)
            Text(
                subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Icon(
            imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
            contentDescription = if (expanded) "Collapse $title" else "Expand $title",
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun SettingToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, style = MaterialTheme.typography.bodySmall)
            Text(
                subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}
