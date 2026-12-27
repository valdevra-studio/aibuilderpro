package com.example.feature.chat

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Quiz
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.ai.offline.InstalledOfflineModel
import com.example.core.ai.offline.OfflineEngineState
import com.example.core.ai.offline.OfflineModelPreset
import com.example.core.common.AiProviderType
import com.example.core.common.DeviceHardwareStatus
import com.example.feature.settings.ProviderGuideCatalog
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.IndigoSpark
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InChatSetupWizardCard(
    wizard: ChatWizardState,
    hardware: DeviceHardwareStatus,
    isOnline: Boolean,
    offlineState: OfflineEngineState,
    recommendedPreset: OfflineModelPreset,
    catalogPresets: List<OfflineModelPreset>,
    configuredProviderIds: Set<String>,
    onSelectStep: (ChatWizardStep) -> Unit,
    onSelectProvider: (AiProviderType) -> Unit,
    onApiKeyChange: (String) -> Unit,
    onTestKey: () -> Unit,
    onSaveKeyAndContinue: () -> Unit,
    onDownloadPreset: (OfflineModelPreset) -> Unit,
    onCancelDownload: () -> Unit,
    onLoadInstalledModel: (InstalledOfflineModel) -> Unit,
    onRunLocalZeroToken: () -> Unit,
    onUpdatePlan: (ProjectPlanAnswers) -> Unit,
    onSubmitPlan: () -> Unit,
    onOpenSettingsFallback: () -> Unit,
    onDismiss: () -> Unit,
    activeProjectName: String? = null,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.4f)),
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(animationSpec = spring())
            .testTag("in_chat_setup_wizard_card")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = ElectricCyan,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = when (wizard.step) {
                            ChatWizardStep.OVERVIEW -> "Valdevra Setup Wizard"
                            ChatWizardStep.CLOUD_API -> "Connect Cloud API Key"
                            ChatWizardStep.OFFLINE_MODEL -> "Offline Model Manager"
                            ChatWizardStep.PROJECT_PLAN -> "Quick Android App Planner"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = wizard.friendlyNote
                            ?: "Everything happens right here in chat — no need to leave.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("chat_wizard_close_btn")
                ) {
                    Icon(
                        Icons.Rounded.Close,
                        contentDescription = "Close setup wizard",
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            // Pending prompt context pill
            if (!wizard.pendingPrompt.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                    Text(
                        text = "Queued prompt: \"${wizard.pendingPrompt.take(90)}${if (wizard.pendingPrompt.length > 90) "…" else ""}\"",
                        style = MaterialTheme.typography.labelSmall,
                        color = ElectricCyan,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }

            // Step selector pills
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ChatWizardStep.entries.forEach { step ->
                    FilterChip(
                        selected = wizard.step == step,
                        onClick = { onSelectStep(step) },
                        label = {
                            Text(
                                text = step.label,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                softWrap = false
                            )
                        },
                        modifier = Modifier.testTag("chat_wizard_step_${step.name.lowercase()}")
                    )
                }
            }

            // Compact device & connection status strip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                WizardStatusChip(
                    icon = if (isOnline) Icons.Rounded.Wifi else Icons.Rounded.WifiOff,
                    text = if (isOnline) "Online" else "Offline",
                    tint = if (isOnline) EmeraldSuccess else AmberWarning
                )
                WizardStatusChip(
                    icon = Icons.Rounded.Memory,
                    text = "${String.format(Locale.US, "%.1f", hardware.availableRamMb / 1024f)} GB free RAM",
                    tint = ElectricCyan
                )
                WizardStatusChip(
                    icon = Icons.Rounded.Key,
                    text = if (configuredProviderIds.isEmpty()) "0 API keys" else "${configuredProviderIds.size} API key(s)",
                    tint = if (configuredProviderIds.isEmpty()) AmberWarning else EmeraldSuccess
                )
                WizardStatusChip(
                    icon = Icons.Rounded.Download,
                    text = if (offlineState.installedModels.isEmpty()) "No local model" else "${offlineState.installedModels.size} local model(s)",
                    tint = if (offlineState.installedModels.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else EmeraldSuccess
                )
            }

            // Calm inline status banner (never harsh red error)
            wizard.inlineStatus?.let { statusText ->
                val accent = if (wizard.inlineStatusIsPositive) EmeraldSuccess else AmberWarning
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = accent.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.4f))
                ) {
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            when (wizard.step) {
                ChatWizardStep.OVERVIEW -> OverviewStepContent(
                    recommendedPreset = recommendedPreset,
                    configuredProviderCount = configuredProviderIds.size,
                    installedModelsCount = offlineState.installedModels.size,
                    isOnline = isOnline,
                    activeProjectName = activeProjectName,
                    onGoCloudApi = { onSelectStep(ChatWizardStep.CLOUD_API) },
                    onGoOffline = { onSelectStep(ChatWizardStep.OFFLINE_MODEL) },
                    onGoPlan = { onSelectStep(ChatWizardStep.PROJECT_PLAN) },
                    onRunLocalZeroToken = onRunLocalZeroToken
                )

                ChatWizardStep.CLOUD_API -> CloudApiStepContent(
                    wizard = wizard,
                    configuredProviderIds = configuredProviderIds,
                    onSelectProvider = onSelectProvider,
                    onApiKeyChange = onApiKeyChange,
                    onTestKey = onTestKey,
                    onSaveKeyAndContinue = onSaveKeyAndContinue
                )

                ChatWizardStep.OFFLINE_MODEL -> OfflineModelStepContent(
                    wizard = wizard,
                    isOnline = isOnline,
                    hardware = hardware,
                    offlineState = offlineState,
                    recommendedPreset = recommendedPreset,
                    catalogPresets = catalogPresets,
                    onDownloadPreset = onDownloadPreset,
                    onCancelDownload = onCancelDownload,
                    onLoadInstalledModel = onLoadInstalledModel,
                    onOpenSettingsFallback = onOpenSettingsFallback
                )

                ChatWizardStep.PROJECT_PLAN -> ProjectPlanStepContent(
                    plan = wizard.planAnswers,
                    onUpdatePlan = onUpdatePlan,
                    onSubmitPlan = onSubmitPlan
                )
            }
        }
    }
}

@Composable
private fun WizardStatusChip(
    icon: ImageVector,
    text: String,
    tint: Color
) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = tint.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, tint.copy(alpha = 0.3f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(12.dp))
            Text(text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
private fun OverviewStepContent(
    recommendedPreset: OfflineModelPreset,
    configuredProviderCount: Int,
    installedModelsCount: Int,
    isOnline: Boolean,
    activeProjectName: String?,
    onGoCloudApi: () -> Unit,
    onGoOffline: () -> Unit,
    onGoPlan: () -> Unit,
    onRunLocalZeroToken: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        WizardActionOption(
            icon = Icons.Rounded.Key,
            accent = ElectricCyan,
            title = "Add Cloud API Key here",
            subtitle = if (configuredProviderCount > 0) {
                "$configuredProviderCount provider(s) saved — switch or add Gemini, OpenAI, Claude, Groq & more."
            } else {
                "Paste a key encrypted in Android Keystore (Gemini, OpenAI, Claude, DeepSeek, Groq & more)."
            },
            badge = if (isOnline) "FASTEST" else "NEEDS NET",
            testTag = "wizard_option_cloud_api",
            onClick = onGoCloudApi
        )
        WizardActionOption(
            icon = Icons.Rounded.Download,
            accent = IndigoSpark,
            title = if (installedModelsCount > 0) "Load Offline Model ($installedModelsCount ready)" else "Download Offline Model",
            subtitle = "Best for this phone: ${recommendedPreset.displayName} (~${recommendedPreset.sizeBytes / (1024 * 1024)} MB). Runs 100% locally.",
            badge = "OFFLINE",
            testTag = "wizard_option_offline_model",
            onClick = onGoOffline
        )
        WizardActionOption(
            icon = Icons.Rounded.Bolt,
            accent = EmeraldSuccess,
            title = if (!activeProjectName.isNullOrBlank()) {
                "Repair & Improve $activeProjectName (0 Tokens)"
            } else {
                "Build Now Locally (0 Tokens)"
            },
            subtitle = if (!activeProjectName.isNullOrBlank()) {
                "Runs automatic repair, UX & policy upgrades, and posts a detailed report of what improved (deterministic, not AI)."
            } else {
                "Deterministic Kotlin + Compose scaffold engine — instant, no API or model needed (not AI)."
            },
            badge = if (!activeProjectName.isNullOrBlank()) "IMPROVE" else "INSTANT",
            testTag = "wizard_option_zero_token",
            onClick = onRunLocalZeroToken
        )
        WizardActionOption(
            icon = Icons.Rounded.Quiz,
            accent = AmberWarning,
            title = "Plan App with Quick Wizard",
            subtitle = "Pick app name, database, navigation & features before generating.",
            badge = "GUIDED",
            testTag = "wizard_option_plan",
            onClick = onGoPlan
        )
    }
}

@Composable
private fun WizardActionOption(
    icon: ImageVector,
    accent: Color,
    title: String,
    subtitle: String,
    badge: String,
    testTag: String,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.28f)),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = accent.copy(alpha = 0.14f)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier
                        .padding(8.dp)
                        .size(18.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = accent.copy(alpha = 0.16f)
                    ) {
                        Text(
                            text = badge,
                            style = MaterialTheme.typography.labelSmall,
                            color = accent,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    }
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun CloudApiStepContent(
    wizard: ChatWizardState,
    configuredProviderIds: Set<String>,
    onSelectProvider: (AiProviderType) -> Unit,
    onApiKeyChange: (String) -> Unit,
    onTestKey: () -> Unit,
    onSaveKeyAndContinue: () -> Unit
) {
    val context = LocalContext.current
    var showKey by remember { mutableStateOf(false) }
    val provider = wizard.selectedProvider
    val spec = remember(provider) { ProviderGuideCatalog.specFor(provider) }
    val alreadySaved = provider.id in configuredProviderIds

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = "Pick a provider",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            (listOf(AiProviderType.FIREBASE_GEMINI) + ProviderGuideCatalog.bestEightProviders).forEach { p ->
                val hasKey = p.id in configuredProviderIds
                FilterChip(
                    selected = p == provider,
                    onClick = { onSelectProvider(p) },
                    label = {
                        Text(
                            text = if (p == AiProviderType.FIREBASE_GEMINI) "Built-in Gemini"
                            else ProviderGuideCatalog.specFor(p).shortName,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            softWrap = false
                        )
                    },
                    leadingIcon = if (hasKey) {
                        {
                            Icon(
                                Icons.Rounded.CheckCircle,
                                contentDescription = "Key saved",
                                tint = EmeraldSuccess,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    } else null,
                    modifier = Modifier.testTag("chat_wizard_provider_${p.id}")
                )
            }
        }

        if (provider.requiresApiKey) {
            OutlinedTextField(
                value = wizard.apiKeyInput,
                onValueChange = onApiKeyChange,
                label = { Text("${spec.shortName} API Key") },
                placeholder = { Text(spec.keyFormatHint) },
                singleLine = true,
                visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showKey = !showKey }) {
                        Icon(
                            imageVector = if (showKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            contentDescription = if (showKey) "Hide API key" else "Show API key"
                        )
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("chat_wizard_api_key_input")
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(Icons.Rounded.Security, contentDescription = null, tint = EmeraldSuccess, modifier = Modifier.size(14.dp))
                Text(
                    text = "Encrypted in Android Keystore. Never stored in chat history.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(spec.consoleUrl)))
                        }
                    }
                ) {
                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Get Key", style = MaterialTheme.typography.labelSmall)
                }
            }
        } else {
            Text(
                text = "Built-in Gemini uses Firebase AI Logic with no manual API key. Tap Use & Continue to try it immediately.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (provider.requiresApiKey) {
                OutlinedButton(
                    onClick = onTestKey,
                    enabled = !wizard.isTestingConnection && (wizard.apiKeyInput.isNotBlank() || alreadySaved),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("chat_wizard_test_key_btn")
                ) {
                    if (wizard.isTestingConnection) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(6.dp))
                    }
                    Text("Test")
                }
            }
            Button(
                onClick = onSaveKeyAndContinue,
                enabled = !wizard.isSavingOrLoading && (!provider.requiresApiKey || wizard.apiKeyInput.isNotBlank() || alreadySaved),
                modifier = Modifier
                    .weight(1.4f)
                    .testTag("chat_wizard_save_key_btn")
            ) {
                if (wizard.isSavingOrLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Spacer(Modifier.width(6.dp))
                } else {
                    Icon(Icons.Rounded.CloudDone, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    when {
                        !provider.requiresApiKey -> "Use & Continue"
                        wizard.apiKeyInput.isNotBlank() -> "Save & Continue"
                        alreadySaved -> "Use Saved Key"
                        else -> "Save & Continue"
                    }
                )
            }
        }
    }
}

@Composable
private fun OfflineModelStepContent(
    wizard: ChatWizardState,
    isOnline: Boolean,
    hardware: DeviceHardwareStatus,
    offlineState: OfflineEngineState,
    recommendedPreset: OfflineModelPreset,
    catalogPresets: List<OfflineModelPreset>,
    onDownloadPreset: (OfflineModelPreset) -> Unit,
    onCancelDownload: () -> Unit,
    onLoadInstalledModel: (InstalledOfflineModel) -> Unit,
    onOpenSettingsFallback: () -> Unit
) {
    val topPresets = remember(catalogPresets, recommendedPreset, hardware.totalRamMb) {
        val sorted = buildList {
            add(recommendedPreset)
            addAll(
                catalogPresets
                    .filter { it.id != recommendedPreset.id && it.minRamMb <= hardware.totalRamMb.coerceAtLeast(1800L) }
                    .sortedBy { it.sizeBytes }
            )
        }
        sorted.take(4)
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Active download progress banner
        val dlPct = offlineState.downloadProgress
        if (dlPct != null && offlineState.downloadingModelName != null) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = IndigoSpark.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, IndigoSpark.copy(alpha = 0.4f))
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "Downloading ${offlineState.downloadingModelName} · $dlPct%",
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onCancelDownload) {
                            Text("Cancel")
                        }
                    }
                    LinearProgressIndicator(
                        progress = { (dlPct / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    val dlMb = offlineState.downloadedBytes / (1024L * 1024L)
                    val totalMb = (offlineState.downloadTotalBytes / (1024L * 1024L)).coerceAtLeast(1L)
                    Text(
                        text = "$dlMb MB / $totalMb MB — auto-loads & continues when finished",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // Installed models section
        if (offlineState.installedModels.isNotEmpty()) {
            Text(
                text = "Already on this device",
                style = MaterialTheme.typography.labelMedium,
                color = EmeraldSuccess
            )
            offlineState.installedModels.forEach { model ->
                val isLoadingThis = wizard.isLoadingOfflineModelPath == model.absolutePath
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, EmeraldSuccess.copy(alpha = 0.35f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(model.name, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${model.sizeBytes / (1024L * 1024L)} MB · ${model.compatibilityNote}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Button(
                            onClick = { onLoadInstalledModel(model) },
                            enabled = !isLoadingThis && offlineState.downloadProgress == null,
                            modifier = Modifier.testTag("chat_wizard_load_model_btn")
                        ) {
                            if (isLoadingThis) {
                                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                            } else {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Load")
                            }
                        }
                    }
                }
            }
        }

        Text(
            text = "Recommended downloads for your device",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        topPresets.forEach { preset ->
            val sizeMb = preset.sizeBytes / (1024L * 1024L)
            val isRecommended = preset.id == recommendedPreset.id
            val isDownloadingThis = offlineState.downloadingModelId == preset.id
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, if (isRecommended) ElectricCyan.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                preset.displayName,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (isRecommended) {
                                Text(
                                    "BEST FIT",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ElectricCyan
                                )
                            }
                        }
                        Text(
                            "$sizeMb MB · ${preset.quantization} · ${preset.contextWindow / 1024}K ctx · min ${String.format(Locale.US, "%.1f", preset.minRamMb / 1024f)} GB RAM",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Button(
                        onClick = { onDownloadPreset(preset) },
                        enabled = isOnline && offlineState.downloadProgress == null && !isDownloadingThis,
                        modifier = Modifier.testTag("chat_wizard_download_${preset.id}")
                    ) {
                        Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Get")
                    }
                }
            }
        }

        if (!isOnline) {
            Text(
                text = "Reconnect to Wi-Fi/internet to download a model, or import a local .litertlm/.task file in Settings → Offline AI.",
                style = MaterialTheme.typography.labelSmall,
                color = AmberWarning
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            TextButton(onClick = onOpenSettingsFallback) {
                Text("Import local file / All 12 models", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProjectPlanStepContent(
    plan: ProjectPlanAnswers,
    onUpdatePlan: (ProjectPlanAnswers) -> Unit,
    onSubmitPlan: () -> Unit
) {
    val storageOptions = listOf("Room Database", "DataStore", "In-Memory Only")
    val navOptions = listOf("Bottom Tabs", "Single Screen", "List + Detail")
    val themeOptions = listOf("Material 3 Dark", "Material 3 Light", "Dynamic System")
    val extraOptions = listOf("Unit Tests", "Search & Filter", "Offline-First", "REST API", "Settings Screen")

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = plan.appName,
            onValueChange = { onUpdatePlan(plan.copy(appName = it.take(30))) },
            label = { Text("App Name") },
            placeholder = { Text("e.g. Habit Pulse") },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("chat_wizard_plan_app_name")
        )

        Text("Data & Storage", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            storageOptions.forEach { opt ->
                FilterChip(
                    selected = plan.storage == opt,
                    onClick = { onUpdatePlan(plan.copy(storage = opt)) },
                    label = { Text(opt, style = MaterialTheme.typography.labelSmall) }
                )
            }
        }

        Text("Navigation", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            navOptions.forEach { opt ->
                FilterChip(
                    selected = plan.navigation == opt,
                    onClick = { onUpdatePlan(plan.copy(navigation = opt)) },
                    label = { Text(opt, style = MaterialTheme.typography.labelSmall) }
                )
            }
        }

        Text("Theme", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            themeOptions.forEach { opt ->
                FilterChip(
                    selected = plan.themeStyle == opt,
                    onClick = { onUpdatePlan(plan.copy(themeStyle = opt)) },
                    label = { Text(opt, style = MaterialTheme.typography.labelSmall) }
                )
            }
        }

        Text("Include", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            extraOptions.forEach { opt ->
                val selected = opt in plan.extras
                FilterChip(
                    selected = selected,
                    onClick = {
                        val next = if (selected) plan.extras - opt else plan.extras + opt
                        onUpdatePlan(plan.copy(extras = next))
                    },
                    label = { Text(opt, style = MaterialTheme.typography.labelSmall) }
                )
            }
        }

        Spacer(Modifier.height(2.dp))
        Button(
            onClick = onSubmitPlan,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("chat_wizard_plan_start_btn")
        ) {
            Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Start Building This App")
        }
    }
}
