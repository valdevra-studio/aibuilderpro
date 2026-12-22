package com.example.core.agent.continuous

import com.example.core.agent.AutonomousBuilderEngine
import com.example.core.ai.UnifiedAiEngine
import com.example.core.common.AiProviderType
import com.example.core.common.ResourceProfile
import com.example.core.database.AppDatabase
import com.example.core.database.StudioRepository
import com.example.core.storage.ProjectIndexer
import com.example.core.storage.StaticAnalyzer
import com.example.core.storage.WorkspaceStorage
import com.valdevra.sdk.Valdevra

/**
 * Module: continuous-generation-core
 * Facade integrating the continuous generation controller, checkpoint store,
 * streaming bus, and default AI/Builder engine delegate into AppContainer.
 */
class ContinuousGenerationCore(
    database: AppDatabase,
    private val repository: StudioRepository,
    private val storage: WorkspaceStorage,
    private val aiEngine: UnifiedAiEngine,
    private val builderEngine: AutonomousBuilderEngine,
    private val indexer: ProjectIndexer,
    private val analyzer: StaticAnalyzer,
    private val valdevra: Valdevra? = null
) {
    val checkpointStore = GenerationCheckpointStore(database, storage)
    val streamBus = GenerationStreamBus()

    @Volatile
    private var activeProvider: AiProviderType = AiProviderType.FIREBASE_GEMINI

    @Volatile
    private var activeModelId: String = AiProviderType.FIREBASE_GEMINI.defaultModel

    @Volatile
    private var activeProfile: ResourceProfile = ResourceProfile.BALANCED

    @Volatile
    private var autoFallback: Boolean = true

    @Volatile
    private var protectExistingFiles: Boolean = true

    @Volatile
    private var dynamicFrameworkTemplatesEnabled: Boolean = true

    fun configureProvider(
        provider: AiProviderType,
        modelId: String,
        profile: ResourceProfile,
        autoFallbackEnabled: Boolean,
        protectExisting: Boolean = true,
        dynamicFrameworkTemplates: Boolean = true
    ) {
        activeProvider = provider
        activeModelId = modelId
        activeProfile = profile
        autoFallback = autoFallbackEnabled
        protectExistingFiles = protectExisting
        dynamicFrameworkTemplatesEnabled = dynamicFrameworkTemplates
    }

    val controller = ContinuousGenerationController(
        storage = storage,
        checkpointStore = checkpointStore,
        streamBus = streamBus,
        delegateFactory = {
            EngineGenerationWorkDelegate(
                aiEngine = aiEngine,
                builderEngine = builderEngine,
                repository = repository,
                storage = storage,
                indexer = indexer,
                analyzer = analyzer,
                provider = activeProvider,
                modelId = activeModelId,
                profile = activeProfile,
                autoFallback = autoFallback,
                protectExistingFiles = protectExistingFiles,
                dynamicFrameworkTemplatesEnabled = dynamicFrameworkTemplatesEnabled,
                valdevra = valdevra
            )
        },
        repository = repository
    )
}
