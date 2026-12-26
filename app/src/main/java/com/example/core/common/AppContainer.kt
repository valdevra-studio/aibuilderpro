package com.example.core.common

import android.content.Context
import com.example.core.agent.AutonomousBuilderEngine
import com.example.core.agent.continuous.ContinuousGenerationCore
import com.example.core.ai.FirebaseGeminiAdapter
import com.example.core.ai.UnifiedAiEngine
import com.example.core.ai.offline.LiteRtOfflineEngine
import com.example.core.database.AppDatabase
import com.example.core.database.StudioRepository
import com.example.core.security.KeystoreVault
import com.example.core.storage.ProjectBlueprintParser
import com.example.core.storage.ProjectIndexer
import com.example.core.storage.StaticAnalyzer
import com.example.core.storage.WorkspaceStorage
import com.example.core.tools.AgentToolExecutor
import com.valdevra.sdk.Valdevra
import com.valdevra.sdk.ci.DynamicRemoteBuildAdapter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile
    private var cachedRemoteBuildUrl: String = ""
    @Volatile
    private var valdevraInstance: Valdevra? = null

    val hardwareMonitor by lazy { HardwareMonitor(appContext) }
    val keystoreVault by lazy { KeystoreVault(appContext) }
    val settingsPreferences by lazy { SettingsPreferences(appContext) }

    val database by lazy { AppDatabase.getInstance(appContext) }
    val workspaceStorage by lazy { WorkspaceStorage(appContext) }
    val projectIndexer by lazy { ProjectIndexer(workspaceStorage) }
    val staticAnalyzer by lazy { StaticAnalyzer(workspaceStorage) }
    val projectBlueprintParser by lazy { ProjectBlueprintParser(workspaceStorage) }

    val repository by lazy { StudioRepository(database, workspaceStorage) }

    val firebaseGeminiAdapter by lazy { FirebaseGeminiAdapter() }
    val liteRtOfflineEngine by lazy {
        LiteRtOfflineEngine(appContext, workspaceStorage, hardwareMonitor)
    }

    val unifiedAiEngine by lazy {
        UnifiedAiEngine(
            firebaseAdapter = firebaseGeminiAdapter,
            offlineEngine = liteRtOfflineEngine,
            vault = keystoreVault,
            hardwareMonitor = hardwareMonitor,
            repository = repository,
            settingsPrefs = settingsPreferences,
            unhealthyProviderIdsProvider = { valdevraInstance?.usageTracker?.unhealthyProviderIds().orEmpty() }
        )
    }

    val agentToolExecutor by lazy {
        AgentToolExecutor(
            repository = repository,
            storage = workspaceStorage,
            analyzer = staticAnalyzer,
            indexer = projectIndexer
        )
    }

    val valdevra by lazy {
        appScope.launch {
            settingsPreferences.settings.first().let { initial ->
                val modelPath = initial.activeOfflineModelPath
                if (initial.liteRtSettings.autoLoadLastModel &&
                    !modelPath.isNullOrBlank() &&
                    java.io.File(modelPath).isFile &&
                    !liteRtOfflineEngine.state.value.isLoaded
                ) {
                    runCatching {
                        liteRtOfflineEngine.loadModel(
                            modelPath = modelPath,
                            useGpu = initial.offlineUseGpu,
                            profile = initial.resourceProfile,
                            liteRtSettings = initial.liteRtSettings
                        )
                    }
                }
            }
            settingsPreferences.settings.collect { s ->
                cachedRemoteBuildUrl = s.remoteBuildServerUrl
            }
        }
        Valdevra.builder(appContext)
            .database(database)
            .aiEngine(unifiedAiEngine)
            .toolExecutor(agentToolExecutor)
            .repository(repository)
            .workspaceStorage(workspaceStorage)
            .staticAnalyzer(staticAnalyzer)
            .projectIndexer(projectIndexer)
            .hardwareMonitor(hardwareMonitor)
            .remoteBuildAdapter(
                DynamicRemoteBuildAdapter(
                    urlProvider = { settingsPreferences.settings.first().remoteBuildServerUrl },
                    cachedUrlProvider = { cachedRemoteBuildUrl }
                )
            )
            .build()
            .also { sdk ->
                valdevraInstance = sdk
                agentToolExecutor.attachValdevra(sdk)
                unifiedAiEngine.setTelemetryListener { provId, modelId, pTok, cTok, latencyMs, ok, fallbackFrom, err, projId, verified ->
                    sdk.recordHostAiCall(
                        providerId = provId,
                        modelId = modelId,
                        promptTokens = pTok,
                        completionTokens = cTok,
                        latencyMs = latencyMs,
                        success = ok,
                        fallbackFromProviderId = fallbackFrom,
                        errorMessage = err,
                        projectId = projId,
                        isVerifiedProviderUsage = verified
                    )
                }
            }
    }

    val autonomousBuilderEngine by lazy {
        AutonomousBuilderEngine(
            aiEngine = unifiedAiEngine,
            repository = repository,
            storage = workspaceStorage,
            indexer = projectIndexer,
            analyzer = staticAnalyzer,
            valdevra = valdevra
        )
    }

    val continuousGenerationCore by lazy {
        ContinuousGenerationCore(
            database = database,
            repository = repository,
            storage = workspaceStorage,
            aiEngine = unifiedAiEngine,
            builderEngine = autonomousBuilderEngine,
            indexer = projectIndexer,
            analyzer = staticAnalyzer,
            valdevra = valdevra
        )
    }
}
