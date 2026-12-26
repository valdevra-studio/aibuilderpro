package com.example.feature.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AllInclusive
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.ai.DiscoveredModel
import com.example.core.ai.ProviderTestResult
import com.example.core.ai.UnifiedAiEngine
import com.example.core.common.AiProviderType
import com.example.core.common.SettingsPreferences
import com.example.core.common.StudioSettings
import com.example.core.common.ThinkingEffort
import com.example.core.security.KeystoreVault
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.RoseError
import kotlinx.coroutines.launch
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsCloudAiPane(
    settings: StudioSettings,
    configuredProviders: Set<String>,
    settingsPrefs: SettingsPreferences,
    vault: KeystoreVault,
    aiEngine: UnifiedAiEngine,
    snackbarHostState: SnackbarHostState,
    onOpenOfflineAi: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val activeProvider = remember(settings.activeProviderId) {
        AiProviderType.fromId(settings.activeProviderId)
    }

    var hasUserPickedProvider by remember { mutableStateOf(false) }
    var selectedProvider by remember {
        mutableStateOf(
            if (activeProvider == AiProviderType.FIREBASE_GEMINI || activeProvider.isOffline) {
                AiProviderType.OPENAI
            } else {
                activeProvider
            }
        )
    }
    LaunchedEffect(activeProvider) {
        if (!hasUserPickedProvider &&
            activeProvider != AiProviderType.FIREBASE_GEMINI &&
            !activeProvider.isOffline
        ) {
            selectedProvider = activeProvider
        }
    }
    var selectedModelId by remember(selectedProvider.id, settings.activeProviderId, settings.activeModelId) {
        mutableStateOf(
            if (settings.activeProviderId == selectedProvider.id && settings.activeModelId.isNotBlank()) {
                settings.activeModelId
            } else {
                selectedProvider.defaultModel
            }
        )
    }

    var discoveredModels by remember { mutableStateOf<Map<AiProviderType, List<DiscoveredModel>>>(emptyMap()) }
    var isFetchingModels by remember { mutableStateOf(false) }
    var modelSearchQuery by remember(selectedProvider.id) { mutableStateOf("") }

    // Model configuration drafts synced to persisted settings
    var tempDraft by remember(settings.modelTemperature) { mutableFloatStateOf(settings.modelTemperature) }
    var maxTokensDraft by remember(settings.modelMaxTokens) { mutableIntStateOf(settings.modelMaxTokens) }
    var topPDraft by remember(settings.modelTopP) { mutableFloatStateOf(settings.modelTopP) }
    var streamingDraft by remember(settings.modelStreamingEnabled) { mutableStateOf(settings.modelStreamingEnabled) }
    var thinkingDraft by remember(settings.modelThinkingEffort) { mutableStateOf(settings.modelThinkingEffort) }
    var systemPromptDraft by remember(settings.customSystemPrompt) { mutableStateOf(settings.customSystemPrompt) }

    // API key & connection test state for selected provider
    var apiKeyDraft by remember(selectedProvider.id) { mutableStateOf("") }
    var showApiKeyText by remember(selectedProvider.id) { mutableStateOf(false) }
    var maskedStoredKey by remember(selectedProvider.id, configuredProviders) { mutableStateOf("") }
    var isTestingConnection by remember { mutableStateOf(false) }
    var testResult by remember(selectedProvider.id) { mutableStateOf<ProviderTestResult?>(null) }
    var showGuideDialog by remember { mutableStateOf(false) }

    LaunchedEffect(selectedProvider.id, configuredProviders) {
        val raw = if (selectedProvider.requiresApiKey) vault.getProviderKey(selectedProvider.id) else ""
        maskedStoredKey = vault.maskSecret(raw)
    }

    val spec = remember(selectedProvider) { ProviderGuideCatalog.specFor(selectedProvider) }
    val allModelsForSelected = remember(selectedProvider, discoveredModels) {
        val fetched = discoveredModels[selectedProvider]
        if (!fetched.isNullOrEmpty()) fetched else spec.starterModels
    }
    val hasFetchedLive = discoveredModels[selectedProvider]?.isNotEmpty() == true
    val filteredModels = remember(allModelsForSelected, modelSearchQuery) {
        val q = modelSearchQuery.trim()
        if (q.isEmpty()) allModelsForSelected
        else allModelsForSelected.filter {
            it.id.contains(q, ignoreCase = true) || it.displayName.contains(q, ignoreCase = true)
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("settings_cloud_ai_list"),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 0. Built-in Gemini & Auto-Fallback bar
        item {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Active: ${activeProvider.displayName}",
                                style = MaterialTheme.typography.titleSmall,
                                color = ElectricCyan
                            )
                            Text(
                                "Model: ${settings.activeModelId}",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        FilterChip(
                            selected = selectedProvider == AiProviderType.FIREBASE_GEMINI ||
                                activeProvider == AiProviderType.FIREBASE_GEMINI,
                            onClick = {
                                hasUserPickedProvider = true
                                selectedProvider = AiProviderType.FIREBASE_GEMINI
                                scope.launch {
                                    settingsPrefs.setActiveProvider(
                                        AiProviderType.FIREBASE_GEMINI,
                                        AiProviderType.FIREBASE_GEMINI.defaultModel
                                    )
                                    snackbarHostState.showSnackbar("Selected Built-in Gemini")
                                }
                            },
                            leadingIcon = {
                                Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                            },
                            label = { Text("Built-in") },
                            modifier = Modifier.testTag("provider_block_firebase_gemini")
                        )
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Automatic Fallback", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "Fall back to Built-in Gemini or Offline LiteRT-LM on error",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = settings.autoFallbackEnabled,
                            onCheckedChange = { scope.launch { settingsPrefs.setAutoFallback(it) } }
                        )
                    }
                    if (activeProvider.isOffline) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                "Default offline mode active. Add any API key below to switch to cloud AI, or configure LiteRT-LM models.",
                                style = MaterialTheme.typography.labelSmall,
                                color = ElectricCyan,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = onOpenOfflineAi,
                                modifier = Modifier.testTag("open_offline_ai_from_cloud_btn")
                            ) {
                                Text("Models")
                            }
                        }
                    }
                }
            }
        }

        // 0b. Autonomous Loop Generation (Pro Edition)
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

        // 0c. Dynamic Framework Templates (non-limiting accelerator)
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

        // 1. 8 Best AI Providers Block Grid
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Best AI Providers (${ProviderGuideCatalog.bestEightProviders.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    val cols = if (maxWidth >= 560.dp) 4 else 2
                    val rows = ProviderGuideCatalog.bestEightProviders.chunked(cols)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        rows.forEach { rowProviders ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                rowProviders.forEach { prov ->
                                    val provSpec = ProviderGuideCatalog.specFor(prov)
                                    val isSelectedInUi = selectedProvider == prov
                                    val isActiveEngine = activeProvider == prov
                                    val hasKey = prov.id in configuredProviders

                                    Surface(
                                        shape = MaterialTheme.shapes.medium,
                                        color = if (isSelectedInUi) {
                                            provSpec.accent.copy(alpha = 0.14f)
                                        } else {
                                            MaterialTheme.colorScheme.surfaceContainerLow
                                        },
                                        border = BorderStroke(
                                            width = if (isSelectedInUi) 1.5.dp else 1.dp,
                                            color = when {
                                                isSelectedInUi -> provSpec.accent
                                                isActiveEngine -> EmeraldSuccess
                                                else -> MaterialTheme.colorScheme.outlineVariant
                                            }
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .minimumInteractiveComponentSize()
                                            .clickable {
                                                hasUserPickedProvider = true
                                                selectedProvider = prov
                                            }
                                            .testTag("provider_block_${prov.id}")
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(10.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Icon(
                                                    imageVector = provSpec.icon,
                                                    contentDescription = provSpec.shortName,
                                                    tint = provSpec.accent,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                                Surface(
                                                    shape = MaterialTheme.shapes.extraSmall,
                                                    color = when {
                                                        isActiveEngine -> EmeraldSuccess.copy(alpha = 0.18f)
                                                        hasKey -> ElectricCyan.copy(alpha = 0.16f)
                                                        else -> MaterialTheme.colorScheme.surfaceContainerHighest
                                                    }
                                                ) {
                                                    Text(
                                                        text = when {
                                                            isActiveEngine -> "ACTIVE"
                                                            hasKey -> "KEY OK"
                                                            else -> provSpec.badge
                                                        },
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = when {
                                                            isActiveEngine -> EmeraldSuccess
                                                            hasKey -> ElectricCyan
                                                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                                                        },
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                    )
                                                }
                                            }
                                            Text(
                                                text = provSpec.shortName,
                                                style = MaterialTheme.typography.titleSmall,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = provSpec.tagline,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                                repeat(cols - rowProviders.size) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }
        }

        // 2. Models List & "Fetch All Models" directly below the 8 provider block buttons
        item {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "${spec.shortName} Models",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                if (hasFetchedLive) "${allModelsForSelected.size} live models loaded from API"
                                else "${allModelsForSelected.size} curated models (tap Fetch All for complete catalog)",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (hasFetchedLive) EmeraldSuccess else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Button(
                            onClick = {
                                scope.launch {
                                    isFetchingModels = true
                                    val res = aiEngine.discoverModels(selectedProvider, apiKeyOverride = apiKeyDraft)
                                    isFetchingModels = false
                                    res.onSuccess { list ->
                                        discoveredModels = discoveredModels + (selectedProvider to list)
                                        snackbarHostState.showSnackbar("Loaded all ${list.size} models for ${spec.shortName}")
                                    }.onFailure { err ->
                                        snackbarHostState.showSnackbar(err.localizedMessage ?: "Failed to fetch models")
                                    }
                                }
                            },
                            enabled = !isFetchingModels,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            modifier = Modifier.testTag("fetch_all_models_button")
                        ) {
                            if (isFetchingModels) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                            } else {
                                Icon(Icons.Rounded.CloudSync, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                            Spacer(Modifier.width(6.dp))
                            Text(if (isFetchingModels) "Fetching..." else "Fetch All Models")
                        }
                    }

                    OutlinedTextField(
                        value = modelSearchQuery,
                        onValueChange = { modelSearchQuery = it },
                        placeholder = { Text("Search ${allModelsForSelected.size} models...") },
                        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                        trailingIcon = {
                            if (modelSearchQuery.isNotEmpty()) {
                                IconButton(onClick = { modelSearchQuery = "" }) {
                                    Icon(Icons.Rounded.Clear, contentDescription = "Clear model filter")
                                }
                            }
                        },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("model_search_input")
                    )

                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceContainerLowest,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 110.dp, max = 260.dp)
                    ) {
                        if (filteredModels.isEmpty()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    "No models matching \"$modelSearchQuery\"",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("models_list")
                            ) {
                                items(filteredModels, key = { "${selectedProvider.id}_${it.id}" }) { model ->
                                    val isChosen = selectedModelId == model.id
                                    val isCurrentlyActive = isChosen && activeProvider == selectedProvider
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .minimumInteractiveComponentSize()
                                            .clickable {
                                                selectedModelId = model.id
                                                val keyReady = !selectedProvider.requiresApiKey ||
                                                    selectedProvider.id in configuredProviders
                                                scope.launch {
                                                    if (keyReady) {
                                                        settingsPrefs.setActiveProvider(selectedProvider, model.id)
                                                        snackbarHostState.showSnackbar("Active: ${spec.shortName} · ${model.id}")
                                                    } else {
                                                        snackbarHostState.showSnackbar("Selected ${model.id}. Add & save API key below to activate.")
                                                    }
                                                }
                                            }
                                            .padding(horizontal = 12.dp, vertical = 8.dp)
                                            .testTag("model_item_${model.id}"),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = if (isChosen) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                                            contentDescription = if (isChosen) "Selected model" else "Select model",
                                            tint = when {
                                                isCurrentlyActive -> EmeraldSuccess
                                                isChosen -> ElectricCyan
                                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(Modifier.width(10.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = model.displayName,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = if (isChosen) FontWeight.SemiBold else FontWeight.Normal,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (model.displayName != model.id) {
                                                Text(
                                                    text = model.id,
                                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                        Text(
                                            text = "${model.contextWindow / 1000}K",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = ElectricCyan
                                        )
                                    }
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                                }
                            }
                        }
                    }

                    val canActivateSelected = !selectedProvider.requiresApiKey || selectedProvider.id in configuredProviders
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Selected: $selectedModelId",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            color = ElectricCyan,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    settingsPrefs.setActiveProvider(selectedProvider, selectedModelId)
                                    snackbarHostState.showSnackbar("Activated ${spec.shortName} (${selectedModelId})")
                                }
                            },
                            enabled = canActivateSelected,
                            modifier = Modifier.testTag("activate_selected_model_button")
                        ) {
                            Text(
                                if (activeProvider == selectedProvider && settings.activeModelId == selectedModelId) {
                                    "Active Model"
                                } else "Use This Model"
                            )
                        }
                    }
                }
            }
        }

        // 3. Complete Settings Configuration for Model
        item {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.testTag("model_config_section")
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Tune, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Model Configuration", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    }

                    // Temperature
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Temperature", style = MaterialTheme.typography.bodySmall)
                            Text(
                                String.format(Locale.US, "%.2f", tempDraft),
                                style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                                color = ElectricCyan
                            )
                        }
                        Slider(
                            value = tempDraft,
                            onValueChange = { tempDraft = it },
                            valueRange = 0f..2f,
                            steps = 19,
                            modifier = Modifier.testTag("model_temperature_slider")
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(
                                0.1f to "Strict 0.1",
                                0.2f to "Best Code 0.2",
                                0.4f to "Balanced 0.4",
                                0.9f to "Creative 0.9"
                            ).forEach { (preset, label) ->
                                FilterChip(
                                    selected = kotlin.math.abs(tempDraft - preset) < 0.05f,
                                    onClick = { tempDraft = preset },
                                    label = { Text(label, style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                        }
                    }

                    // Max Output Tokens
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Max Output Tokens", style = MaterialTheme.typography.bodySmall)
                            Text(
                                "$maxTokensDraft tokens",
                                style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                                color = ElectricCyan
                            )
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(2048, 4096, 8192, 16384, 32768).forEach { tok ->
                                FilterChip(
                                    selected = maxTokensDraft == tok,
                                    onClick = { maxTokensDraft = tok },
                                    label = { Text("${tok / 1024}K", style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                        }
                    }

                    // Top-P
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Top-P (Nucleus Sampling)", style = MaterialTheme.typography.bodySmall)
                            Text(
                                String.format(Locale.US, "%.2f", topPDraft),
                                style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                                color = ElectricCyan
                            )
                        }
                        Slider(
                            value = topPDraft,
                            onValueChange = { topPDraft = it },
                            valueRange = 0.1f..1.0f,
                            steps = 17
                        )
                    }

                    // Thinking / Reasoning Effort
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Reasoning / Thinking Effort", style = MaterialTheme.typography.bodySmall)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            ThinkingEffort.entries.forEach { effort ->
                                FilterChip(
                                    selected = thinkingDraft == effort,
                                    onClick = { thinkingDraft = effort },
                                    label = { Text(effort.displayName, style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                        }
                    }

                    // Streaming toggle
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Stream Responses Live", style = MaterialTheme.typography.bodySmall)
                            Text(
                                "Token-by-token streaming in chat and code generation",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = streamingDraft,
                            onCheckedChange = { streamingDraft = it }
                        )
                    }

                    // Global System Prompt
                    OutlinedTextField(
                        value = systemPromptDraft,
                        onValueChange = { systemPromptDraft = it },
                        label = { Text("Custom System Instructions (Optional)") },
                        placeholder = { Text("e.g. Prefer clean modular code and concise explanations") },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("model_system_prompt_input")
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                scope.launch {
                                    settingsPrefs.saveModelConfiguration(
                                        temperature = tempDraft,
                                        maxTokens = maxTokensDraft,
                                        topP = topPDraft,
                                        streamingEnabled = streamingDraft,
                                        thinkingEffort = thinkingDraft,
                                        customSystemPrompt = systemPromptDraft
                                    )
                                    snackbarHostState.showSnackbar("Saved model configuration")
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("save_model_config_button")
                        ) {
                            Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Save Config")
                        }
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    settingsPrefs.resetModelConfiguration()
                                    snackbarHostState.showSnackbar("Reset model configuration to defaults")
                                }
                            },
                            modifier = Modifier.testTag("reset_model_config_button")
                        ) {
                            Icon(Icons.Rounded.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Reset")
                        }
                    }
                }
            }
        }

        // 4. API Key Input, Test Button & Complete Instructions Button
        item {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.testTag("api_key_section")
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Key, contentDescription = null, tint = spec.accent, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "${spec.shortName} API Credentials",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = when {
                                    !selectedProvider.requiresApiKey -> "Built-in Firebase App Check active (no key required)"
                                    maskedStoredKey.isNotBlank() -> "Encrypted in Keystore: $maskedStoredKey"
                                    else -> "No API key saved yet"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (!selectedProvider.requiresApiKey || maskedStoredKey.isNotBlank()) EmeraldSuccess else AmberWarning
                            )
                        }
                    }

                    if (selectedProvider.requiresApiKey) {
                        OutlinedTextField(
                            value = apiKeyDraft,
                            onValueChange = { apiKeyDraft = it },
                            label = { Text("API Key (${spec.shortName})") },
                            placeholder = { Text("Paste key (${spec.keyFormatHint})") },
                            visualTransformation = if (showApiKeyText) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                Row {
                                    if (apiKeyDraft.isNotEmpty()) {
                                        IconButton(onClick = { apiKeyDraft = "" }) {
                                            Icon(Icons.Rounded.Clear, contentDescription = "Clear API key input")
                                        }
                                    }
                                    IconButton(onClick = { showApiKeyText = !showApiKeyText }) {
                                        Icon(
                                            imageVector = if (showApiKeyText) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                            contentDescription = if (showApiKeyText) "Hide API key" else "Show API key"
                                        )
                                    }
                                }
                            },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("api_key_input")
                        )

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    val trimmed = apiKeyDraft.trim()
                                    if (trimmed.isEmpty()) {
                                        scope.launch {
                                            snackbarHostState.showSnackbar("Enter an API key first")
                                        }
                                        return@Button
                                    }
                                    scope.launch {
                                        vault.saveProviderKey(selectedProvider.id, trimmed)
                                        settingsPrefs.setActiveProvider(selectedProvider, selectedModelId)
                                        apiKeyDraft = ""
                                        snackbarHostState.showSnackbar("${spec.shortName} key encrypted & activated")
                                    }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("save_api_key_button")
                            ) {
                                Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Save & Activate Key")
                            }
                            if (maskedStoredKey.isNotBlank()) {
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            vault.saveProviderKey(selectedProvider.id, "")
                                            snackbarHostState.showSnackbar("Removed ${spec.shortName} key")
                                        }
                                    },
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = RoseError)
                                ) {
                                    Text("Clear")
                                }
                            }
                        }
                    }

                    // Test Button + Complete Instructions Button
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                scope.launch {
                                    isTestingConnection = true
                                    testResult = null
                                    testResult = aiEngine.testProviderConnection(
                                        provider = selectedProvider,
                                        modelId = selectedModelId,
                                        apiKeyOverride = apiKeyDraft
                                    )
                                    isTestingConnection = false
                                }
                            },
                            enabled = !isTestingConnection,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("test_api_button")
                        ) {
                            if (isTestingConnection) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                            } else {
                                Icon(Icons.Rounded.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                            Spacer(Modifier.width(6.dp))
                            Text(if (isTestingConnection) "Testing..." else "Test API")
                        }

                        OutlinedButton(
                            onClick = { showGuideDialog = true },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("api_instructions_button")
                        ) {
                            Icon(
                                Icons.AutoMirrored.Rounded.HelpOutline,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("How to Get API")
                        }
                    }

                    testResult?.let { res ->
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = if (res.success) EmeraldSuccess.copy(alpha = 0.12f) else RoseError.copy(alpha = 0.12f),
                            border = BorderStroke(1.dp, if (res.success) EmeraldSuccess else RoseError),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("test_api_result")
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                Icon(
                                    imageVector = if (res.success) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                                    contentDescription = null,
                                    tint = if (res.success) EmeraldSuccess else RoseError,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        res.message,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (res.success) EmeraldSuccess else RoseError
                                    )
                                    if (res.sampleOutput.isNotBlank()) {
                                        Text(
                                            "Response: ${res.sampleOutput}",
                                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showGuideDialog) {
        AlertDialog(
            onDismissRequest = { showGuideDialog = false },
            modifier = Modifier.testTag("api_instructions_dialog"),
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(spec.icon, contentDescription = null, tint = spec.accent)
                    Spacer(Modifier.width(8.dp))
                    Text("How to Obtain ${spec.shortName} API Key")
                }
            },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text("Official Console URL", style = MaterialTheme.typography.labelSmall, color = ElectricCyan)
                            Text(
                                spec.consoleUrl,
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily)
                            )
                            Text(
                                "Key format: ${spec.keyFormatHint}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Text("Step-by-Step Instructions", style = MaterialTheme.typography.titleSmall)
                    spec.setupSteps.forEachIndexed { idx, step ->
                        Row(verticalAlignment = Alignment.Top) {
                            Text(
                                "${idx + 1}. ",
                                style = MaterialTheme.typography.labelMedium,
                                color = spec.accent,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                step,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }

                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = spec.accent.copy(alpha = 0.1f)
                    ) {
                        Text(
                            text = "${spec.billingNote}\nAll keys are encrypted locally on-device with AES-256-GCM Android Keystore.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        clipboard?.setPrimaryClip(ClipData.newPlainText("${spec.shortName} Console", spec.consoleUrl))
                        scope.launch { snackbarHostState.showSnackbar("Copied ${spec.consoleUrl}") }
                    }) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Copy URL")
                    }
                    Button(onClick = {
                        runCatching {
                            require(spec.consoleUrl.startsWith("https://")) { "Only HTTPS links are allowed" }
                            context.startActivity(Intent(Intent.ACTION_VIEW, spec.consoleUrl.toUri()))
                        }.onFailure {
                            scope.launch { snackbarHostState.showSnackbar("Open ${spec.consoleUrl} in a browser") }
                        }
                    }) {
                        Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Open Portal")
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { showGuideDialog = false }) { Text("Close") }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LoopGenerationSettingCard(
    enabled: Boolean,
    maxPasses: Int,
    onToggle: (Boolean) -> Unit,
    onSelectMaxPasses: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (enabled) ElectricCyan.copy(alpha = 0.08f) else MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = if (enabled) 1.5.dp else 1.dp,
            color = if (enabled) ElectricCyan else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = modifier.testTag("loop_generation_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.AllInclusive,
                    contentDescription = null,
                    tint = if (enabled) ElectricCyan else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            "Loop Generation",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Surface(
                            shape = MaterialTheme.shapes.extraSmall,
                            color = if (enabled) EmeraldSuccess.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceContainerHigh
                        ) {
                            Text(
                                text = "PRO BUILD",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (enabled) EmeraldSuccess else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Text(
                        "Continue automatically after each task until 100% of your prompt is implemented, error-free, and built to Pro edition standards.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.width(6.dp))
                Switch(
                    checked = enabled,
                    onCheckedChange = onToggle,
                    modifier = Modifier.testTag("loop_generation_switch")
                )
            }

            AnimatedVisibility(visible = enabled) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Max Auto-Verification Passes", style = MaterialTheme.typography.bodySmall)
                        Text(
                            "Up to $maxPasses passes",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            color = ElectricCyan
                        )
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(3, 4, 6, 8).forEach { count ->
                            FilterChip(
                                selected = maxPasses == count,
                                onClick = { onSelectMaxPasses(count) },
                                label = { Text("$count passes", style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.testTag("loop_passes_$count")
                            )
                        }
                    }
                    Text(
                        "Every build audits missing features, repairs static errors, enforces Pro architecture, and verifies 100% readiness.",
                        style = MaterialTheme.typography.labelSmall,
                        color = EmeraldSuccess
                    )
                }
            }
        }
    }
}

@Composable
fun DynamicFrameworkTemplatesSettingCard(
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (enabled) ElectricCyan.copy(alpha = 0.08f) else MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = if (enabled) 1.5.dp else 1.dp,
            color = if (enabled) ElectricCyan else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = modifier.testTag("dynamic_framework_templates_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = "Dynamic framework templates",
                    tint = if (enabled) ElectricCyan else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            "Dynamic Framework Templates",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Surface(
                            shape = MaterialTheme.shapes.extraSmall,
                            color = if (enabled) EmeraldSuccess.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceContainerHigh
                        ) {
                            Text(
                                text = "ADAPTIVE",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (enabled) EmeraldSuccess else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Text(
                        "When the AI detects a framework, inject a tailored starter blueprint for faster, higher-quality generation without limiting architecture, files, or creativity.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.width(6.dp))
                Switch(
                    checked = enabled,
                    onCheckedChange = onToggle,
                    modifier = Modifier.testTag("dynamic_framework_templates_switch")
                )
            }
            AnimatedVisibility(visible = enabled) {
                Text(
                    "Non-limiting mode active: AI can freely add, rename, skip, or reorganize any files and features beyond the detected framework hint.",
                    style = MaterialTheme.typography.labelSmall,
                    color = EmeraldSuccess
                )
            }
        }
    }
}
