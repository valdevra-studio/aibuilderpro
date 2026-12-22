package com.example.feature.settings

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.ai.UnifiedAiEngine
import com.example.core.ai.offline.LiteRtOfflineEngine
import com.example.core.common.AiProviderType
import com.example.core.common.HardwareMonitor
import com.example.core.common.ResourceProfile
import com.example.core.common.SettingsPreferences
import com.example.core.common.StudioSettings
import com.example.core.database.StudioRepository
import com.example.core.security.KeystoreVault
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.RoseError
import com.example.ui.theme.ThemePreference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class SettingsNavSection(
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTagName: String
) {
    CLOUD_AI("Cloud AI", Icons.Rounded.Cloud, Icons.Outlined.CloudQueue, "settings_nav_cloud_ai"),
    OFFLINE_AI("Offline AI", Icons.Rounded.Memory, Icons.Outlined.Memory, "settings_nav_offline_ai"),
    VALDEVRA_SDK("Valdevra SDK", Icons.Rounded.Extension, Icons.Outlined.Extension, "settings_nav_valdevra_sdk"),
    DEVICE("Device", Icons.Rounded.Tune, Icons.Outlined.Tune, "settings_nav_device"),
    SECURITY("Security", Icons.Rounded.Security, Icons.Outlined.Security, "settings_nav_security")
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    settingsPrefs: SettingsPreferences,
    vault: KeystoreVault,
    hardwareMonitor: HardwareMonitor,
    aiEngine: UnifiedAiEngine,
    offlineEngine: LiteRtOfflineEngine,
    repository: StudioRepository,
    valdevra: com.valdevra.sdk.Valdevra? = null,
    resolvedActiveProjectId: String? = null,
    onOpenAgentBuilder: () -> Unit = {},
    onOpenWorkflowBuilder: () -> Unit = {},
    onOpenValdevraEcosystem: () -> Unit = {},
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val settings by settingsPrefs.settings.collectAsStateWithLifecycle(initialValue = StudioSettings())
    val configuredProviders by vault.observeConfiguredProviders().collectAsStateWithLifecycle(initialValue = emptySet())
    val offlineState by offlineEngine.state.collectAsStateWithLifecycle()
    val auditLogs by repository.recentAuditLogs.collectAsStateWithLifecycle(initialValue = emptyList())
    val totalTokens by repository.totalTokensUsed.collectAsStateWithLifecycle(initialValue = 0L)

    var selectedSection by rememberSaveable { mutableStateOf(SettingsNavSection.CLOUD_AI) }
    var isNavExpanded by rememberSaveable { mutableStateOf(false) } // Default: icons only
    val navWidth by animateDpAsState(
        targetValue = if (isNavExpanded) 172.dp else 64.dp,
        animationSpec = spring(),
        label = "settings_rail_width"
    )

    var hwStatus by remember { mutableStateOf(hardwareMonitor.snapshot()) }
    var remoteBuildDraft by remember(settings.remoteBuildServerUrl) { mutableStateOf(settings.remoteBuildServerUrl) }

    val modelImportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    val name = context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                        val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (i >= 0 && c.moveToFirst()) c.getString(i) else null
                    } ?: "imported_model.litertlm"
                    val stream = context.contentResolver.openInputStream(uri)
                        ?: return@withContext Result.failure(IllegalStateException("Could not open selected file"))
                    stream.use { offlineEngine.importModelStream(name, it) }
                }
                result
                    .onSuccess { snackbarHostState.showSnackbar("Imported ${it.name}") }
                    .onFailure { snackbarHostState.showSnackbar(it.message ?: "Import failed") }
            }
        }
    }

    LaunchedEffect(selectedSection) {
        hwStatus = hardwareMonitor.snapshot()
        offlineEngine.refreshInstalledModels()
    }

    Scaffold(
        contentWindowInsets = WindowInsets.navigationBars,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Studio Settings", style = MaterialTheme.typography.titleMedium)
                        Text(
                            selectedSection.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = ElectricCyan
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            // Vertical Icon Menu Rail (starts icons-only; arrow opens/closes text + icons)
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier
                    .width(navWidth)
                    .fillMaxHeight()
                    .testTag("settings_vertical_menu")
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(vertical = 8.dp, horizontal = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    // Arrow toggle button for expanding/collapsing text + icons
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .clickable { isNavExpanded = !isNavExpanded }
                            .testTag("settings_nav_toggle")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = if (isNavExpanded) Arrangement.SpaceBetween else Arrangement.Center
                        ) {
                            AnimatedVisibility(visible = isNavExpanded) {
                                Text(
                                    "Menu",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                            Icon(
                                imageVector = if (isNavExpanded) {
                                    Icons.AutoMirrored.Rounded.KeyboardArrowLeft
                                } else {
                                    Icons.AutoMirrored.Rounded.KeyboardArrowRight
                                },
                                contentDescription = if (isNavExpanded) "Collapse menu labels" else "Expand menu labels",
                                tint = ElectricCyan
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                    SettingsNavSection.entries.forEach { section ->
                        val active = selectedSection == section
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = if (active) ElectricCyan.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceContainerLow,
                            border = if (active) BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.65f)) else null,
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .clickable { selectedSection = section }
                                .testTag(section.testTagName)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = if (isNavExpanded) Arrangement.Start else Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = if (active) section.selectedIcon else section.unselectedIcon,
                                    contentDescription = section.label,
                                    tint = if (active) ElectricCyan else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(22.dp)
                                )
                                AnimatedVisibility(visible = isNavExpanded) {
                                    Row {
                                        Spacer(Modifier.width(10.dp))
                                        Text(
                                            text = section.label,
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                            color = if (active) ElectricCyan else MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // Main settings pane
            Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                when (selectedSection) {
                    SettingsNavSection.CLOUD_AI -> {
                        SettingsCloudAiPane(
                            settings = settings,
                            configuredProviders = configuredProviders,
                            settingsPrefs = settingsPrefs,
                            vault = vault,
                            aiEngine = aiEngine,
                            snackbarHostState = snackbarHostState
                        )
                    }

                    SettingsNavSection.OFFLINE_AI -> {
                        LazyColumn(
                            contentPadding = PaddingValues(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            item {
                                Surface(
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                ) {
                                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(Icons.Rounded.Memory, contentDescription = null, tint = ElectricCyan)
                                            Spacer(Modifier.width(8.dp))
                                            Text("LiteRT-LM On-Device Engine", style = MaterialTheme.typography.titleMedium)
                                        }
                                        Text(
                                            text = "RAM: ${hwStatus.availableRamMb} MB free / ${hwStatus.totalRamMb} MB total · ${hwStatus.cpuCores} CPU cores · Thermal: ${hwStatus.thermalLevel}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (hwStatus.isLowMemory) RoseError else EmeraldSuccess
                                        )
                                        Text(
                                            text = offlineState.statusMessage,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        offlineState.error?.let { err ->
                                            Text(err, style = MaterialTheme.typography.bodySmall, color = RoseError)
                                        }
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text("GPU Acceleration (OpenCL)", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                            Switch(
                                                checked = settings.offlineUseGpu,
                                                onCheckedChange = { scope.launch { settingsPrefs.setOfflineUseGpu(it) } }
                                            )
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            OutlinedButton(onClick = { modelImportLauncher.launch(arrayOf("*/*")) }) {
                                                Icon(Icons.Rounded.FileUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(4.dp))
                                                Text("Import .litertlm")
                                            }
                                            if (offlineState.isLoaded) {
                                                OutlinedButton(onClick = { scope.launch { offlineEngine.unloadModel() } }) {
                                                    Text("Unload")
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            offlineState.downloadProgress?.let { pct ->
                                item {
                                    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                                        Column(modifier = Modifier.padding(14.dp)) {
                                            Text("Downloading ${offlineState.downloadingModelName} ($pct%)", style = MaterialTheme.typography.titleSmall)
                                            Spacer(Modifier.height(6.dp))
                                            LinearProgressIndicator(progress = { pct / 100f }, modifier = Modifier.fillMaxWidth())
                                            TextButton(onClick = { offlineEngine.cancelDownload() }) { Text("Cancel Download") }
                                        }
                                    }
                                }
                            }

                            item {
                                Text("Recommended Open Models (litert-community)", style = MaterialTheme.typography.titleSmall)
                            }
                            items(offlineEngine.recommendedPresets, key = { it.id }) { preset ->
                                Surface(
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                ) {
                                    Column(modifier = Modifier.padding(14.dp)) {
                                        Text(preset.displayName, style = MaterialTheme.typography.titleSmall)
                                        Text(
                                            "${preset.quantization} · ${preset.sizeBytes / (1024 * 1024)} MB · Min RAM ${preset.minRamMb} MB",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = ElectricCyan
                                        )
                                        Text(preset.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        Spacer(Modifier.height(6.dp))
                                        Button(
                                            onClick = { scope.launch { offlineEngine.downloadPreset(preset) } },
                                            enabled = offlineState.downloadProgress == null
                                        ) {
                                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("Download Model")
                                        }
                                    }
                                }
                            }

                            item {
                                Text("Installed Local Models (${offlineState.installedModels.size})", style = MaterialTheme.typography.titleSmall)
                            }
                            items(offlineState.installedModels, key = { it.absolutePath }) { model ->
                                val isLoaded = offlineState.loadedModelPath == model.absolutePath
                                Surface(
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    border = if (isLoaded) BorderStroke(1.dp, EmeraldSuccess) else null
                                ) {
                                    Column(modifier = Modifier.padding(14.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(model.name, style = MaterialTheme.typography.titleSmall)
                                                Text(
                                                    "${model.sizeBytes / (1024 * 1024)} MB · ${model.compatibilityNote}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (model.compatibleWithDevice) EmeraldSuccess else AmberWarning
                                                )
                                            }
                                            IconButton(onClick = { scope.launch { offlineEngine.deleteModel(model.absolutePath) } }) {
                                                Icon(Icons.Rounded.Delete, contentDescription = "Delete model", tint = RoseError)
                                            }
                                        }
                                        Spacer(Modifier.height(6.dp))
                                        Button(
                                            onClick = {
                                                scope.launch {
                                                    offlineEngine.loadModel(
                                                        modelPath = model.absolutePath,
                                                        useGpu = settings.offlineUseGpu,
                                                        profile = settings.resourceProfile
                                                    ).onSuccess {
                                                        settingsPrefs.setActiveProvider(AiProviderType.LITERT_OFFLINE, model.name)
                                                        snackbarHostState.showSnackbar("Offline AI active with ${model.name}")
                                                    }.onFailure { err ->
                                                        snackbarHostState.showSnackbar(err.localizedMessage ?: "Load failed")
                                                    }
                                                }
                                            },
                                            enabled = model.compatibleWithDevice && !offlineState.isLoading
                                        ) {
                                            Text(if (isLoaded) "Loaded & Active" else "Load & Activate")
                                        }
                                    }
                                }
                            }
                        }
                    }

                    SettingsNavSection.DEVICE -> {
                        LazyColumn(
                            contentPadding = PaddingValues(14.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            item {
                                LoopGenerationSettingCard(
                                    enabled = settings.loopGenerationEnabled,
                                    maxPasses = settings.loopMaxIterations,
                                    onToggle = { enabled ->
                                        scope.launch {
                                            settingsPrefs.setLoopGenerationEnabled(enabled)
                                            snackbarHostState.showSnackbar(
                                                if (enabled) "Loop Generation (Pro Edition) enabled"
                                                else "Loop Generation disabled"
                                            )
                                        }
                                    },
                                    onSelectMaxPasses = { passes ->
                                        scope.launch { settingsPrefs.setLoopMaxIterations(passes) }
                                    }
                                )
                            }
                            item {
                                DynamicFrameworkTemplatesSettingCard(
                                    enabled = settings.dynamicFrameworkTemplatesEnabled,
                                    onToggle = { enabled ->
                                        scope.launch {
                                            settingsPrefs.setDynamicFrameworkTemplatesEnabled(enabled)
                                            snackbarHostState.showSnackbar(
                                                if (enabled) "Dynamic framework templates enabled (non-limiting)"
                                                else "Dynamic framework templates disabled"
                                            )
                                        }
                                    }
                                )
                            }
                            item {
                                ContinuousEnginePolicyCard(
                                    protectExisting = settings.continuousProtectExisting,
                                    requireDepApproval = settings.continuousRequireDepApproval,
                                    maxConcurrency = settings.continuousMaxConcurrency,
                                    maxRetries = settings.continuousMaxRetries,
                                    tokenBudget = settings.continuousTokenBudget,
                                    onUpdate = { protect, depApr, conc, retries, budget ->
                                        scope.launch {
                                            settingsPrefs.saveContinuousConfig(
                                                protectExisting = protect,
                                                requireDepApproval = depApr,
                                                maxConcurrency = conc,
                                                maxRetries = retries,
                                                tokenBudget = budget
                                            )
                                        }
                                    }
                                )
                            }
                            item {
                                Surface(
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                ) {
                                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text("Device Hardware Telemetry", style = MaterialTheme.typography.titleSmall)
                                            TextButton(
                                                onClick = { hwStatus = hardwareMonitor.snapshot() },
                                                modifier = Modifier.testTag("refresh_hardware_telemetry_btn")
                                            ) {
                                                Text("Refresh")
                                            }
                                        }
                                        Text(
                                            text = "Memory: ${hwStatus.availableRamMb} MB free / ${hwStatus.totalRamMb} MB total" +
                                                if (hwStatus.isLowMemory) " (Low Memory)" else "",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (hwStatus.isLowMemory) RoseError else EmeraldSuccess
                                        )
                                        Text(
                                            text = "CPU: ${hwStatus.cpuCores} cores · Thermal: ${hwStatus.thermalLevel}" +
                                                " · Battery: ${hwStatus.batteryPercent}%" +
                                                (if (hwStatus.isCharging) " (Charging)" else "") +
                                                " · Network: ${if (hwStatus.isOnline) "Online" else "Offline"}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (hwStatus.isThermalThrottled) AmberWarning else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        if (settings.resourceProfile != hwStatus.recommendedProfile) {
                                            OutlinedButton(
                                                onClick = {
                                                    scope.launch {
                                                        settingsPrefs.setResourceProfile(hwStatus.recommendedProfile)
                                                        snackbarHostState.showSnackbar("Applied ${hwStatus.recommendedProfile.displayName} profile")
                                                    }
                                                },
                                                modifier = Modifier.testTag("apply_recommended_profile_btn")
                                            ) {
                                                Text("Apply Recommended (${hwStatus.recommendedProfile.displayName})")
                                            }
                                        }
                                    }
                                }
                            }
                            item {
                                Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
                                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text("Resource & Low-End Device Profile", style = MaterialTheme.typography.titleSmall)
                                        Text(
                                            "Recommended for this device: ${hwStatus.recommendedProfile.displayName} (${hwStatus.totalRamMb} MB RAM)",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = ElectricCyan
                                        )
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            ResourceProfile.entries.forEach { prof ->
                                                FilterChip(
                                                    selected = settings.resourceProfile == prof,
                                                    onClick = { scope.launch { settingsPrefs.setResourceProfile(prof) } },
                                                    label = { Text(prof.displayName) }
                                                )
                                            }
                                        }
                                        Text(
                                            "Max concurrent ops: ${settings.resourceProfile.maxConcurrentOps} · Context budget: ${settings.resourceProfile.maxContextChars / 1000}K chars · Auto-unload: ${settings.resourceProfile.autoUnloadMinutes}m",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }

                            item {
                                Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
                                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text("Studio Theme", style = MaterialTheme.typography.titleSmall)
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            ThemePreference.entries.forEach { t ->
                                                FilterChip(
                                                    selected = settings.themePreference == t,
                                                    onClick = { scope.launch { settingsPrefs.setThemePreference(t) } },
                                                    label = { Text(t.name) }
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            item {
                                Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
                                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text("Remote Build & CI Server (Optional)", style = MaterialTheme.typography.titleSmall)
                                        OutlinedTextField(
                                            value = remoteBuildDraft,
                                            onValueChange = { remoteBuildDraft = it },
                                            placeholder = { Text("https://build-runner.yourdomain.com/build") },
                                            singleLine = true,
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                        Button(onClick = {
                                            val candidate = remoteBuildDraft.trim()
                                            scope.launch {
                                                if (candidate.isNotEmpty() && !candidate.startsWith("https://", ignoreCase = true)) {
                                                    snackbarHostState.showSnackbar("Remote build URL must start with https:// (or leave blank to clear).")
                                                } else {
                                                    settingsPrefs.setRemoteBuildServerUrl(candidate)
                                                    snackbarHostState.showSnackbar(
                                                        if (candidate.isEmpty()) "Cleared remote build URL"
                                                        else "Saved HTTPS remote build URL"
                                                    )
                                                }
                                            }
                                        }) {
                                            Text("Save Build URL")
                                        }
                                    }
                                }
                            }
                        }
                    }

                    SettingsNavSection.VALDEVRA_SDK -> {
                        SettingsValdevraSdkPane(
                            valdevra = valdevra,
                            remoteBuildUrl = settings.remoteBuildServerUrl,
                            activeProjectId = resolvedActiveProjectId ?: settings.activeProjectId,
                            onOpenAgentBuilder = onOpenAgentBuilder,
                            onOpenWorkflowBuilder = onOpenWorkflowBuilder,
                            onOpenValdevraEcosystem = onOpenValdevraEcosystem,
                            onCopied = { label ->
                                scope.launch { snackbarHostState.showSnackbar("Copied $label") }
                            }
                        )
                    }

                    SettingsNavSection.SECURITY -> {
                        LazyColumn(
                            contentPadding = PaddingValues(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            item {
                                Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
                                    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Rounded.Security, contentDescription = null, tint = EmeraldSuccess)
                                        Spacer(Modifier.width(10.dp))
                                        Column {
                                            Text("Android Keystore AES-256-GCM Active", style = MaterialTheme.typography.titleSmall)
                                            Text(
                                                "Cumulative AI tokens tracked: $totalTokens",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = ElectricCyan
                                            )
                                        }
                                    }
                                }
                            }
                            item {
                                Text("Operation Audit Log (${auditLogs.size})", style = MaterialTheme.typography.titleSmall)
                            }
                            items(auditLogs, key = { it.id }) { log ->
                                Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                                    Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            Icons.Rounded.CheckCircle,
                                            contentDescription = null,
                                            tint = if (log.status == "OK") EmeraldSuccess else AmberWarning,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text("${log.action} · ${log.targetPath}", style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFontFamily))
                                            Text(log.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ContinuousEnginePolicyCard(
    protectExisting: Boolean,
    requireDepApproval: Boolean,
    maxConcurrency: Int,
    maxRetries: Int,
    tokenBudget: Long,
    onUpdate: (Boolean, Boolean, Int, Int, Long) -> Unit
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("continuous_policy_settings_card")
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Continuous Engine Policy & Limits", style = MaterialTheme.typography.titleSmall, color = ElectricCyan)
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Protect Existing Files", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Require explicit approval before overwriting or deleting existing files",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = protectExisting,
                    onCheckedChange = { onUpdate(it, requireDepApproval, maxConcurrency, maxRetries, tokenBudget) },
                    modifier = Modifier.testTag("switch_protect_existing_files")
                )
            }
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Unsafe Dependency Guard", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Pause for approval if flagged packages are planned",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = requireDepApproval,
                    onCheckedChange = { onUpdate(protectExisting, it, maxConcurrency, maxRetries, tokenBudget) },
                    modifier = Modifier.testTag("switch_unsafe_dep_guard")
                )
            }
            Text("Max Parallel Workers", style = MaterialTheme.typography.labelMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(1, 2, 3, 4).forEach { workers ->
                    FilterChip(
                        selected = maxConcurrency == workers,
                        onClick = { onUpdate(protectExisting, requireDepApproval, workers, maxRetries, tokenBudget) },
                        label = { Text("${workers}x") }
                    )
                }
            }
            Text("Max Retries / Task", style = MaterialTheme.typography.labelMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(1, 2, 3, 5).forEach { retries ->
                    FilterChip(
                        selected = maxRetries == retries,
                        onClick = { onUpdate(protectExisting, requireDepApproval, maxConcurrency, retries, tokenBudget) },
                        label = { Text("$retries") }
                    )
                }
            }
            Text("Token Budget / Session", style = MaterialTheme.typography.labelMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(25_000L to "25K", 60_000L to "60K", 120_000L to "120K", 250_000L to "250K").forEach { (budget, label) ->
                    FilterChip(
                        selected = tokenBudget == budget,
                        onClick = { onUpdate(protectExisting, requireDepApproval, maxConcurrency, maxRetries, budget) },
                        label = { Text(label) }
                    )
                }
            }
        }
    }
}
