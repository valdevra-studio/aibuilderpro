package com.example

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.agent.AutonomousBuilderEngine
import com.example.core.agent.GenerationPlan
import com.example.core.agent.PlannedFileSpec
import com.example.core.agent.continuous.AgentRole
import com.example.core.agent.continuous.ApprovalPolicyConfig
import com.example.core.agent.continuous.CompletionClassification
import com.example.core.agent.continuous.ContinuousGenerationController
import com.example.core.agent.continuous.ContinuousGenerationCore
import com.example.core.agent.continuous.ContinuousGenerationSession
import com.example.core.agent.continuous.ExecutionLimitsConfig
import com.example.core.agent.continuous.ExecutionMode
import com.example.core.agent.continuous.ExecutionState
import com.example.core.agent.continuous.ExecutionStateMachine
import com.example.core.agent.continuous.GenerationCheckpointStore
import com.example.core.agent.continuous.GenerationCompletionDetector
import com.example.core.agent.continuous.GenerationPolicyEngine
import com.example.core.agent.continuous.GenerationScheduler
import com.example.core.agent.continuous.GenerationStreamBus
import com.example.core.agent.continuous.GenerationTask
import com.example.core.agent.continuous.GenerationWorkDelegate
import com.example.core.agent.continuous.PlanPhaseOutput
import com.example.core.agent.continuous.PolicyDecision
import com.example.core.agent.continuous.ProposedFileMutation
import com.example.core.agent.continuous.TaskKind
import com.example.core.agent.continuous.TaskRunOutput
import com.example.core.agent.continuous.TaskStatus
import com.example.core.agent.continuous.ValidationPhaseOutput
import com.example.core.ai.AiProviderAdapter
import com.example.core.ai.AiRequest
import com.example.core.ai.AiStreamEvent
import com.example.core.ai.DiscoveredModel
import com.example.core.ai.FirebaseGeminiAdapter
import com.example.core.ai.UnifiedAiEngine
import com.example.core.common.AiProviderType
import com.example.core.common.AppContainer
import com.example.core.common.BuildDiagnostic
import com.example.core.common.DiagnosticSeverity
import com.example.core.common.FrameworkType
import com.example.core.common.HardwareMonitor
import com.example.core.common.ResourceProfile
import com.example.core.database.AppDatabase
import com.example.core.database.StudioRepository
import com.example.core.storage.ProjectBlueprintParser
import com.example.core.storage.ProjectIndexer
import com.example.core.storage.StaticAnalyzer
import com.example.core.storage.WorkspaceStorage
import com.example.core.tools.AgentToolExecutor
import com.example.feature.chat.ChatScreen
import com.example.feature.chat.ChatViewModel
import com.example.feature.preview.PreviewScreen
import com.example.feature.terminal.TerminalScreen
import com.example.ui.theme.AppBuilderTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ContinuousGenerationAcceptanceTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun newTestContext(): Triple<Context, AppDatabase, WorkspaceStorage> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val storage = WorkspaceStorage(context)
        return Triple(context, db, storage)
    }

    @Test
    fun `state transitions validate strictly and scheduler runs independent tasks in parallel without file conflicts`() {
        assertTrue(ExecutionStateMachine.canTransition(ExecutionState.IDLE, ExecutionState.INITIALIZING))
        assertTrue(ExecutionStateMachine.canTransition(ExecutionState.VALIDATING, ExecutionState.REPAIRING))
        assertFalse(ExecutionStateMachine.canTransition(ExecutionState.IDLE, ExecutionState.COMPLETED))
        assertThrows(IllegalArgumentException::class.java) {
            ExecutionStateMachine.validateTransition(ExecutionState.IDLE, ExecutionState.COMPLETED)
        }

        val tasks = listOf(
            GenerationTask("t_a", "A", "src/A.kt", "A", TaskKind.CORE, mode = ExecutionMode.PARALLEL, priority = 90),
            GenerationTask("t_b", "B", "src/B.kt", "B", TaskKind.CORE, mode = ExecutionMode.PARALLEL, priority = 85),
            GenerationTask("t_a_conflict", "A2", "src/A.kt", "A2", TaskKind.CORE, mode = ExecutionMode.PARALLEL, priority = 80),
            GenerationTask("t_c", "C", "src/C.kt", "C", TaskKind.API, dependsOn = listOf("t_a", "t_b"), priority = 70)
        )
        val batch = GenerationScheduler.selectExecutableBatch(tasks, maxConcurrency = 4)
        // t_a and t_b selected together; t_a_conflict must be excluded because it targets src/A.kt; t_c blocked by deps
        assertEquals(listOf("t_a", "t_b"), batch.map { it.id })

        val (_, db, storage) = newTestContext()
        val repo = StudioRepository(db, storage)
        val ckptStore = GenerationCheckpointStore(db, storage)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val activeConcurrent = AtomicInteger(0)
        val maxConcurrentObserved = AtomicInteger(0)

        try {
            val proj = runBlocking(Dispatchers.IO) {
                repo.createProject("ParallelApp", "Test", FrameworkType.KOTLIN_COMPOSE)
            }
            val delegate = object : GenerationWorkDelegate {
                override suspend fun analyzeAndPlan(
                    session: ContinuousGenerationSession,
                    preferredFramework: FrameworkType?,
                    onDelta: (String) -> Unit
                ) = PlanPhaseOutput(
                    projectId = proj.id,
                    projectName = proj.name,
                    framework = FrameworkType.KOTLIN_COMPOSE,
                    architectureSummary = "Parallel core modules",
                    dependencies = emptyList(),
                    tasks = tasks
                )

                override suspend fun executeTask(
                    session: ContinuousGenerationSession,
                    task: GenerationTask,
                    onDelta: (String) -> Unit
                ): TaskRunOutput {
                    val now = activeConcurrent.incrementAndGet()
                    maxConcurrentObserved.updateAndGet { prev -> maxOf(prev, now) }
                    delay(80L)
                    activeConcurrent.decrementAndGet()
                    return TaskRunOutput(
                        mutations = listOf(ProposedFileMutation(task.targetPath, "// ${task.id}\nfun fn_${task.id}() = Unit\n")),
                        tokensUsed = 15
                    )
                }

                override suspend fun runValidationAndTests(session: ContinuousGenerationSession) =
                    ValidationPhaseOutput(
                        diagnostics = emptyList(),
                        testsExecuted = true,
                        testsPassed = true,
                        buildPassed = true,
                        integrationPassed = true,
                        testSummary = "All checks ok"
                    )
            }

            val controller = ContinuousGenerationController(
                storage = storage,
                checkpointStore = ckptStore,
                delegateFactory = { delegate },
                scope = scope
            )
            val started = controller.startSession("Build parallel modules")
            val finalSession = runBlocking { controller.awaitSessionCompletion(started.sessionId) }
            assertNotNull(finalSession)
            assertEquals(ExecutionState.COMPLETED, finalSession!!.state)
            assertEquals(4, finalSession.completedTaskIds.size)
            assertTrue("Expected concurrent execution >= 2, got ${maxConcurrentObserved.get()}", maxConcurrentObserved.get() >= 2)
        } finally {
            scope.cancel()
            runBlocking(Dispatchers.IO) {
                storage.listSourcePaths("").forEach {}
                db.close()
            }
        }
    }

    @Test
    fun `continuous loop auto-continues dependent tasks, recovers failed generation and failing tests, and reaches verified completion`() {
        val (_, db, storage) = newTestContext()
        val repo = StudioRepository(db, storage)
        val ckptStore = GenerationCheckpointStore(db, storage)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        var projId = ""
        try {
            val proj = runBlocking(Dispatchers.IO) {
                repo.createProject("AutoRecoverApp", "Dependency & repair test", FrameworkType.PYTHON_FASTAPI)
            }
            projId = proj.id
            val plan = GenerationPlan(
                projectName = "AutoRecoverApp",
                description = "Python FastAPI app",
                framework = FrameworkType.PYTHON_FASTAPI,
                dependencies = listOf("fastapi"),
                files = listOf(
                    PlannedFileSpec("requirements.txt", "Deps", "config"),
                    PlannedFileSpec("app/service.py", "Business logic", "core"),
                    PlannedFileSpec("app/main.py", "API routes", "api"),
                    PlannedFileSpec("tests/test_app.py", "Tests", "test")
                )
            )
            val coreAttempts = AtomicInteger(0)
            val validationAttempts = AtomicInteger(0)

            val delegate = object : GenerationWorkDelegate {
                override suspend fun analyzeAndPlan(
                    session: ContinuousGenerationSession,
                    preferredFramework: FrameworkType?,
                    onDelta: (String) -> Unit
                ) = PlanPhaseOutput(
                    projectId = proj.id,
                    projectName = proj.name,
                    framework = FrameworkType.PYTHON_FASTAPI,
                    architectureSummary = "Multi-layer FastAPI",
                    dependencies = plan.dependencies,
                    tasks = GenerationScheduler.buildTaskGraph(plan)
                )

                override suspend fun executeTask(
                    session: ContinuousGenerationSession,
                    task: GenerationTask,
                    onDelta: (String) -> Unit
                ): TaskRunOutput {
                    if (task.targetPath == "app/service.py" && task.kind == TaskKind.CORE && coreAttempts.incrementAndGet() == 1) {
                        throw IllegalStateException("Transient network timeout during core generation")
                    }
                    if (task.kind == TaskKind.REPAIR) {
                        // Repair fixes the buggy function introduced in app/main.py
                        return TaskRunOutput(
                            mutations = listOf(
                                ProposedFileMutation(
                                    path = "app/main.py",
                                    content = "def health():\n    return {'ok': True}\n"
                                )
                            ),
                            tokensUsed = 20,
                            artifactSummary = "Repaired app/main.py"
                        )
                    }
                    val content = when (task.targetPath) {
                        "requirements.txt" -> "fastapi\n"
                        "app/service.py" -> "def compute():\n    return 42\n"
                        "app/main.py" -> "def health():\n    return broken_bug()\n" // triggers validation failure on first pass
                        else -> "def test_ok():\n    assert True\n"
                    }
                    return TaskRunOutput(
                        mutations = listOf(ProposedFileMutation(task.targetPath, content)),
                        tokensUsed = 25
                    )
                }

                override suspend fun runValidationAndTests(session: ContinuousGenerationSession): ValidationPhaseOutput {
                    val mainCode = storage.readFile(proj.id, "app/main.py")
                    validationAttempts.incrementAndGet()
                    return if ("broken_bug" in mainCode) {
                        ValidationPhaseOutput(
                            diagnostics = listOf(
                                BuildDiagnostic("app/main.py", 2, DiagnosticSeverity.ERROR, "Undefined broken_bug()", "python-syntax")
                            ),
                            testsExecuted = true,
                            testsPassed = false,
                            buildPassed = false,
                            integrationPassed = false,
                            testSummary = "Test failed due to broken_bug in app/main.py"
                        )
                    } else {
                        ValidationPhaseOutput(
                            diagnostics = emptyList(),
                            testsExecuted = true,
                            testsPassed = true,
                            buildPassed = true,
                            integrationPassed = true,
                            testSummary = "All tests & checks passed"
                        )
                    }
                }
            }

            val controller = ContinuousGenerationController(
                storage = storage,
                checkpointStore = ckptStore,
                delegateFactory = { delegate },
                scope = scope
            )
            val session = controller.startSession("Build AutoRecoverApp", limits = ExecutionLimitsConfig(maxRetryCount = 3))
            val completed = runBlocking { controller.awaitSessionCompletion(session.sessionId) }!!

            assertEquals(ExecutionState.COMPLETED, completed.state)
            assertEquals(CompletionClassification.FULLY_COMPLETED, completed.completionEvaluation?.classification)
            assertTrue(completed.repairCount >= 1)
            assertEquals(2, coreAttempts.get())
            assertTrue(validationAttempts.get() >= 2)
            assertTrue(runBlocking { storage.readFile(proj.id, "app/main.py") }.contains("'ok': True"))
        } finally {
            scope.cancel()
            if (projId.isNotBlank()) runBlocking(Dispatchers.IO) { repo.deleteProject(projId) }
            db.close()
        }
    }

    @Test
    fun `protected existing files require explicit approval and reject preserves original file`() {
        val (_, db, storage) = newTestContext()
        val repo = StudioRepository(db, storage)
        val ckptStore = GenerationCheckpointStore(db, storage)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var projId = ""

        try {
            val proj = runBlocking(Dispatchers.IO) {
                repo.createProject("ProtectedApp", "Policy gate test", FrameworkType.NODE_EXPRESS).also { p ->
                    storage.writeFile(p.id, "src/config.js", "module.exports = { safe: true };\n")
                }
            }
            projId = proj.id

            val delegate = object : GenerationWorkDelegate {
                override suspend fun analyzeAndPlan(
                    session: ContinuousGenerationSession,
                    preferredFramework: FrameworkType?,
                    onDelta: (String) -> Unit
                ) = PlanPhaseOutput(
                    projectId = proj.id,
                    projectName = proj.name,
                    framework = FrameworkType.NODE_EXPRESS,
                    architectureSummary = "Express API",
                    dependencies = emptyList(),
                    tasks = listOf(
                        GenerationTask("t_cfg", "Update protected config", "src/config.js", "Update config", TaskKind.CONFIG),
                        GenerationTask("t_test", "Write test", "tests/app.test.js", "Test", TaskKind.TEST, dependsOn = listOf("t_cfg"))
                    ),
                    protectedExistingPaths = setOf("src/config.js")
                )

                override suspend fun executeTask(
                    session: ContinuousGenerationSession,
                    task: GenerationTask,
                    onDelta: (String) -> Unit
                ) = TaskRunOutput(
                    mutations = listOf(
                        ProposedFileMutation(
                            task.targetPath,
                            if (task.targetPath == "src/config.js") "module.exports = { safe: false };\n" else "test('ok', () => expect(1).toBe(1));\n"
                        )
                    )
                )

                override suspend fun runValidationAndTests(session: ContinuousGenerationSession) =
                    ValidationPhaseOutput(emptyList(), testsExecuted = true, testsPassed = true, buildPassed = true, integrationPassed = true)
            }

            val controller = ContinuousGenerationController(
                storage = storage,
                checkpointStore = ckptStore,
                delegateFactory = { delegate },
                scope = scope
            )

            // 1. Overwrite stops in WAITING_FOR_APPROVAL without touching src/config.js
            val s1 = controller.startSession("Modify config", projectId = proj.id, protectedFilePaths = setOf("src/config.js"))
            val pausedForApproval = runBlocking { controller.awaitSessionCompletion(s1.sessionId) }!!
            assertEquals(ExecutionState.WAITING_FOR_APPROVAL, pausedForApproval.state)
            assertEquals(1, pausedForApproval.pendingApprovals.size)
            assertEquals("module.exports = { safe: true };\n", runBlocking { storage.readFile(proj.id, "src/config.js") })

            // 2. Approving executes the write and automatically completes dependent tasks
            val approvalId = pausedForApproval.pendingApprovals.first().id
            runBlocking { controller.approvePendingOperation(s1.sessionId, approvalId) }
            val finishedAfterApproval = runBlocking { controller.awaitSessionCompletion(s1.sessionId) }!!
            assertEquals(ExecutionState.COMPLETED, finishedAfterApproval.state)
            assertEquals("module.exports = { safe: false };\n", runBlocking { storage.readFile(proj.id, "src/config.js") })

            // 3. Rejecting preserves original file and fails the gated task cleanly
            val s2 = controller.startSession("Modify config again", projectId = proj.id, protectedFilePaths = setOf("src/config.js"))
            val gated2 = runBlocking { controller.awaitSessionCompletion(s2.sessionId) }!!
            assertEquals(ExecutionState.WAITING_FOR_APPROVAL, gated2.state)
            runBlocking { controller.rejectPendingOperation(s2.sessionId, gated2.pendingApprovals.first().id) }
            val afterReject = runBlocking { controller.awaitSessionCompletion(s2.sessionId) }!!
            assertEquals(ExecutionState.FAILED, afterReject.state)
            assertEquals("module.exports = { safe: false };\n", runBlocking { storage.readFile(proj.id, "src/config.js") })
        } finally {
            scope.cancel()
            if (projId.isNotBlank()) runBlocking(Dispatchers.IO) { repo.deleteProject(projId) }
            db.close()
        }
    }

    @Test
    fun `app restart recovers persisted checkpoint without re-running completed tasks`() {
        val (_, db, storage) = newTestContext()
        val repo = StudioRepository(db, storage)
        val ckptStore = GenerationCheckpointStore(db, storage)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var projId = ""

        try {
            val proj = runBlocking(Dispatchers.IO) {
                repo.createProject("RestartResumeApp", "Checkpoint test", FrameworkType.KOTLIN_COMPOSE).also { p ->
                    storage.writeFile(p.id, "src/Done.kt", "package com.app\nclass Done\n")
                }
            }
            projId = proj.id

            val executedTaskIds = Collections.synchronizedList(mutableListOf<String>())
            val persistedMidSession = ContinuousGenerationSession(
                sessionId = "ckpt_restart_1",
                projectId = proj.id,
                conversationId = "conv_restart",
                projectName = proj.name,
                frameworkId = FrameworkType.KOTLIN_COMPOSE.id,
                state = ExecutionState.GENERATING,
                originalRequirements = "Resume build cleanly",
                tasks = listOf(
                    GenerationTask("t_done", "Already Done", "src/Done.kt", "Done", TaskKind.CONFIG, status = TaskStatus.COMPLETED),
                    GenerationTask("t_rem", "Remaining Core", "src/Remaining.kt", "Remaining", TaskKind.CORE, dependsOn = listOf("t_done")),
                    GenerationTask("t_test", "Remaining Test", "src/RemainingTest.kt", "Test", TaskKind.TEST, dependsOn = listOf("t_rem"))
                )
            )
            runBlocking { ckptStore.saveCheckpoint(persistedMidSession) }

            // Brand new controller (simulating fresh app restart) with zero in-memory state
            val controllerAfterRestart = ContinuousGenerationController(
                storage = storage,
                checkpointStore = ckptStore,
                delegateFactory = {
                    object : GenerationWorkDelegate {
                        override suspend fun analyzeAndPlan(session: ContinuousGenerationSession, preferredFramework: FrameworkType?, onDelta: (String) -> Unit) =
                            error("Should NOT re-plan when tasks already exist in checkpoint")

                        override suspend fun executeTask(session: ContinuousGenerationSession, task: GenerationTask, onDelta: (String) -> Unit): TaskRunOutput {
                            executedTaskIds.add(task.id)
                            val body = if (task.kind == TaskKind.TEST) {
                                "package com.app\nclass RemainingTest { @org.junit.Test fun testOk() {} }\n"
                            } else {
                                "package com.app\nclass Remaining\n"
                            }
                            return TaskRunOutput(listOf(ProposedFileMutation(task.targetPath, body)))
                        }

                        override suspend fun runValidationAndTests(session: ContinuousGenerationSession) =
                            ValidationPhaseOutput(emptyList(), testsExecuted = true, testsPassed = true, buildPassed = true, integrationPassed = true)
                    }
                },
                scope = scope
            )

            val recoverable = runBlocking { controllerAfterRestart.loadRecoverableSessions() }
            assertTrue(recoverable.any { it.sessionId == "ckpt_restart_1" })

            runBlocking { controllerAfterRestart.resumeSession("ckpt_restart_1") }
            val completed = runBlocking { controllerAfterRestart.awaitSessionCompletion("ckpt_restart_1") }!!

            assertEquals(ExecutionState.COMPLETED, completed.state)
            assertFalse("Completed task must NOT re-run after restart", "t_done" in executedTaskIds)
            assertEquals(listOf("t_rem", "t_test"), executedTaskIds)
        } finally {
            scope.cancel()
            if (projId.isNotBlank()) runBlocking(Dispatchers.IO) { repo.deleteProject(projId) }
            db.close()
        }
    }

    @Test
    fun `pause, resume, immediate cancel, retry limits, token budgets, and verification-based completion work accurately`() {
        val (_, db, storage) = newTestContext()
        val repo = StudioRepository(db, storage)
        val ckptStore = GenerationCheckpointStore(db, storage)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var projId = ""

        try {
            val proj = runBlocking(Dispatchers.IO) {
                repo.createProject("ControlLimitsApp", "Limits test", FrameworkType.VANILLA_WEB)
            }
            projId = proj.id

            // 1. Pause & Resume
            val firstTaskStarted = CompletableDeferred<Unit>()
            val allowFirstFinish = CompletableDeferred<Unit>()
            val pauseDelegate = object : GenerationWorkDelegate {
                override suspend fun analyzeAndPlan(session: ContinuousGenerationSession, preferredFramework: FrameworkType?, onDelta: (String) -> Unit) =
                    PlanPhaseOutput(
                        projectId = proj.id,
                        projectName = proj.name,
                        framework = FrameworkType.VANILLA_WEB,
                        architectureSummary = "Web",
                        dependencies = emptyList(),
                        tasks = listOf(
                            GenerationTask("t1", "Step 1", "index.html", "HTML", TaskKind.UI),
                            GenerationTask("t2", "Step 2", "app.js", "JS", TaskKind.CORE, dependsOn = listOf("t1"))
                        )
                    )

                override suspend fun executeTask(session: ContinuousGenerationSession, task: GenerationTask, onDelta: (String) -> Unit): TaskRunOutput {
                    if (task.id == "t1") {
                        firstTaskStarted.complete(Unit)
                        allowFirstFinish.await()
                    }
                    val html = "<html><body><script src=\"app.js\"></script></body></html>"
                    return TaskRunOutput(
                        listOf(ProposedFileMutation(task.targetPath, if (task.targetPath == "index.html") html else "console.log('ok');")),
                        tokensUsed = 20
                    )
                }

                override suspend fun runValidationAndTests(session: ContinuousGenerationSession) =
                    ValidationPhaseOutput(emptyList(), testsExecuted = true, testsPassed = true, buildPassed = true, integrationPassed = true)
            }
            val pauseCtrl = ContinuousGenerationController(storage, ckptStore, delegateFactory = { pauseDelegate }, scope = scope)
            val pauseSession = pauseCtrl.startSession("Web app")
            runBlocking { firstTaskStarted.await() }
            pauseCtrl.pauseSession(pauseSession.sessionId)
            allowFirstFinish.complete(Unit)
            delayLoop@ runBlocking {
                repeat(20) {
                    if (pauseCtrl.getSession(pauseSession.sessionId)?.state == ExecutionState.PAUSED) return@runBlocking
                    delay(30L)
                }
            }
            assertEquals(ExecutionState.PAUSED, pauseCtrl.getSession(pauseSession.sessionId)?.state)
            runBlocking { pauseCtrl.resumeSession(pauseSession.sessionId) }
            val resumedDone = runBlocking { pauseCtrl.awaitSessionCompletion(pauseSession.sessionId) }!!
            assertEquals(ExecutionState.COMPLETED, resumedDone.state)

            // 2. Immediate Cancel
            val cancelStarted = CompletableDeferred<Unit>()
            val cancelCtrl = ContinuousGenerationController(
                storage, ckptStore,
                delegateFactory = {
                    object : GenerationWorkDelegate {
                        override suspend fun analyzeAndPlan(session: ContinuousGenerationSession, preferredFramework: FrameworkType?, onDelta: (String) -> Unit) =
                            PlanPhaseOutput(proj.id, proj.name, FrameworkType.VANILLA_WEB, "Web", emptyList(), listOf(GenerationTask("t_hang", "Long", "long.js", "Hang", TaskKind.CORE)))
                        override suspend fun executeTask(session: ContinuousGenerationSession, task: GenerationTask, onDelta: (String) -> Unit): TaskRunOutput {
                            cancelStarted.complete(Unit)
                            delay(10_000L)
                            return TaskRunOutput()
                        }
                        override suspend fun runValidationAndTests(session: ContinuousGenerationSession) = ValidationPhaseOutput(emptyList(), false, false, false, false)
                    }
                },
                scope = scope
            )
            val cancelSession = cancelCtrl.startSession("Long job")
            runBlocking { cancelStarted.await() }
            runBlocking { cancelCtrl.cancelSession(cancelSession.sessionId) }
            assertEquals(ExecutionState.CANCELLED, cancelCtrl.getSession(cancelSession.sessionId)?.state)

            // 3. Repeated failures do not cause infinite loop
            val attemptsCounter = AtomicInteger(0)
            val failCtrl = ContinuousGenerationController(
                storage, ckptStore,
                delegateFactory = {
                    object : GenerationWorkDelegate {
                        override suspend fun analyzeAndPlan(session: ContinuousGenerationSession, preferredFramework: FrameworkType?, onDelta: (String) -> Unit) =
                            PlanPhaseOutput(proj.id, proj.name, FrameworkType.VANILLA_WEB, "Web", emptyList(), listOf(GenerationTask("t_fail", "Always Fails", "bad.js", "Fail", TaskKind.CORE, maxRetries = 2)))
                        override suspend fun executeTask(session: ContinuousGenerationSession, task: GenerationTask, onDelta: (String) -> Unit): TaskRunOutput {
                            attemptsCounter.incrementAndGet()
                            throw IllegalStateException("Persistent generator fault")
                        }
                        override suspend fun runValidationAndTests(session: ContinuousGenerationSession) = ValidationPhaseOutput(emptyList(), false, false, false, false)
                    }
                },
                scope = scope
            )
            val failSess = failCtrl.startSession("Failing job", limits = ExecutionLimitsConfig(maxRetryCount = 2))
            val failedDone = runBlocking { failCtrl.awaitSessionCompletion(failSess.sessionId) }!!
            assertEquals(ExecutionState.FAILED, failedDone.state)
            assertEquals(3, attemptsCounter.get()) // initial + 2 bounded retries, never infinite

            // 4. Token Budget enforcement
            val budgetCtrl = ContinuousGenerationController(
                storage, ckptStore,
                delegateFactory = {
                    object : GenerationWorkDelegate {
                        override suspend fun analyzeAndPlan(session: ContinuousGenerationSession, preferredFramework: FrameworkType?, onDelta: (String) -> Unit) =
                            PlanPhaseOutput(
                                proj.id, proj.name, FrameworkType.VANILLA_WEB, "Web", emptyList(),
                                listOf(
                                    GenerationTask("b1", "B1", "b1.js", "B1", TaskKind.CORE),
                                    GenerationTask("b2", "B2", "b2.js", "B2", TaskKind.CORE, dependsOn = listOf("b1"))
                                )
                            )
                        override suspend fun executeTask(session: ContinuousGenerationSession, task: GenerationTask, onDelta: (String) -> Unit) =
                            TaskRunOutput(listOf(ProposedFileMutation(task.targetPath, "const x = 1;")), tokensUsed = 500)
                        override suspend fun runValidationAndTests(session: ContinuousGenerationSession) = ValidationPhaseOutput(emptyList(), true, true, true, true)
                    }
                },
                scope = scope
            )
            val budgetSess = budgetCtrl.startSession("Token limited", limits = ExecutionLimitsConfig(maxTokenBudget = 100L))
            val budgetDone = runBlocking { budgetCtrl.awaitSessionCompletion(budgetSess.sessionId) }!!
            assertEquals(ExecutionState.FAILED, budgetDone.state)
            assertTrue(budgetDone.stopReason.orEmpty().contains("token budget", ignoreCase = true))

            // 5. Accurate incomplete report even when existing files exist on disk if required planned file is missing
            val incompleteSession = ContinuousGenerationSession(
                sessionId = "eval_missing_check",
                projectId = proj.id,
                projectName = proj.name,
                frameworkId = FrameworkType.VANILLA_WEB.id,
                tasks = listOf(
                    GenerationTask("t_present", "HTML", "index.html", "HTML", TaskKind.UI, status = TaskStatus.COMPLETED),
                    GenerationTask("t_missing", "Missing Service", "missing_api.js", "API", TaskKind.API, status = TaskStatus.COMPLETED)
                ),
                testsExecuted = true,
                testsPassed = true,
                buildSucceeded = true,
                integrationPassed = true
            )
            val eval = runBlocking {
                GenerationCompletionDetector.evaluate(incompleteSession, storage, emptyList(), FrameworkType.VANILLA_WEB)
            }
            assertFalse(eval.allCriteriaSatisfied)
            assertTrue(eval.classification != CompletionClassification.FULLY_COMPLETED)
            assertTrue(eval.incompleteReasons.any { "missing_api.js" in it })
            assertTrue(eval.summaryReport.contains("missing_api.js"))
        } finally {
            scope.cancel()
            if (projId.isNotBlank()) runBlocking(Dispatchers.IO) { repo.deleteProject(projId) }
            db.close()
        }
    }

    @Test
    fun `end to end continuous engine generates multi-file app via Builder, repairs introduced error, and drives ChatScreen UI`() {
        val (context, db, storage) = newTestContext()
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        cm.activeNetwork?.let { net ->
            cm.getNetworkCapabilities(net)?.let { caps ->
                Shadows.shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            }
        }
        val repo = StudioRepository(db, storage)
        val container = AppContainer(context)
        val analyzer = StaticAnalyzer(storage)
        val indexer = ProjectIndexer(storage)
        val hardwareMonitor = HardwareMonitor(context)

        val fakeAdapter = object : AiProviderAdapter {
            override val providerType: AiProviderType = AiProviderType.FIREBASE_GEMINI
            override suspend fun discoverModels(apiKey: String): Result<List<DiscoveredModel>> = Result.success(emptyList())
            override fun streamGenerate(request: AiRequest, apiKey: String): Flow<AiStreamEvent> {
                val p = request.prompt
                val reply = when {
                    request.jsonMode -> """
                        {
                          "projectName": "TaskFlowPy",
                          "description": "Continuous FastAPI app",
                          "frameworkId": "python_fastapi",
                          "dependencies": ["fastapi", "uvicorn"],
                          "files": [
                            {"path": "requirements.txt", "purpose": "Dependencies", "category": "config"},
                            {"path": "app/main.py", "purpose": "FastAPI routes", "category": "api"},
                            {"path": "tests/test_api.py", "purpose": "Pytest checks", "category": "test"},
                            {"path": "README.md", "purpose": "Docs", "category": "config"}
                          ]
                        }
                    """.trimIndent()
                    p.contains("Target File: requirements.txt") -> "<file path=\"requirements.txt\">\nfastapi\nuvicorn\n</file>"
                    p.contains("Target File: README.md") -> "<file path=\"README.md\">\n# TaskFlowPy\n</file>"
                    p.contains("Target File: tests/test_api.py") -> "<file path=\"tests/test_api.py\">\ndef test_health():\n    assert True\n</file>"
                    // First pass on app/main.py intentionally introduces bare-except + syntax issue or eval-risk ERROR? Wait: StaticAnalyzer flags syntax-unmatched-brace/paren as ERROR!
                    p.contains("Target File: app/main.py") && p.contains("Current Known Errors to Fix") ->
                        "<file path=\"app/main.py\">\nfrom fastapi import FastAPI\napp = FastAPI()\n\n@app.get(\"/health\")\ndef health():\n    return {\"ok\": True}\n</file>"
                    p.contains("Target File: app/main.py") ->
                        "<file path=\"app/main.py\">\nfrom fastapi import FastAPI\napp = FastAPI()\n\n@app.get(\"/health\")\ndef health(:\n    return {\"ok\": True}\n</file>"
                    else -> "<file path=\"README.md\">\n# TaskFlowPy\n</file>"
                }
                return flowOf(
                    AiStreamEvent.Delta(reply),
                    AiStreamEvent.Completed(reply, 20, 40, "fake-continuous-pro", AiProviderType.FIREBASE_GEMINI)
                )
            }
        }

        val fakeAiEngine = UnifiedAiEngine(
            firebaseAdapter = FirebaseGeminiAdapter(),
            offlineEngine = container.liteRtOfflineEngine,
            vault = container.keystoreVault,
            hardwareMonitor = hardwareMonitor,
            repository = repo,
            settingsPrefs = container.settingsPreferences,
            overrideAdapters = mapOf(AiProviderType.FIREBASE_GEMINI to fakeAdapter)
        )
        val builder = AutonomousBuilderEngine(fakeAiEngine, repo, storage, indexer, analyzer)
        val continuousCore = ContinuousGenerationCore(db, repo, storage, fakeAiEngine, builder, indexer, analyzer)
        val store = ViewModelStore()
        var createdProjId: String? = null
        runBlocking {
            container.settingsPreferences.setActiveProvider(
                AiProviderType.FIREBASE_GEMINI,
                AiProviderType.FIREBASE_GEMINI.defaultModel
            )
        }

        try {
            val viewModel = ViewModelProvider(
                store,
                ChatViewModel.Factory(
                    context = context,
                    repository = repo,
                    settingsPrefs = container.settingsPreferences,
                    hardwareMonitor = hardwareMonitor,
                    aiEngine = fakeAiEngine,
                    builderEngine = builder,
                    continuousCore = continuousCore
                )
            )[ChatViewModel::class.java]

            composeTestRule.setContent {
                AppBuilderTheme {
                    ChatScreen(
                        viewModel = viewModel,
                        onOpenWorkspaceHub = {},
                        onOpenProjectFiles = {},
                        onOpenCodeEditor = {},
                        onOpenSettings = {}
                    )
                }
            }
            composeTestRule.waitForIdle()

            // Enable Continuous Mode and trigger full autonomous lifecycle via Chat UI
            composeTestRule.onNodeWithTag("continuous_mode_chip").assertIsDisplayed().performClick()
            composeTestRule.onNodeWithTag("chat_message_input").performTextInput("Build TaskFlowPy FastAPI app")
            composeTestRule.onNodeWithTag("send_message_button").performClick()

            val deadline = System.currentTimeMillis() + 12_000L
            while (System.currentTimeMillis() < deadline) {
                val sess = viewModel.activeContinuousSession.value
                if (sess != null && sess.state == ExecutionState.COMPLETED) break
                composeTestRule.waitForIdle()
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(60L)
            }
            composeTestRule.waitForIdle()

            val finalSess = viewModel.activeContinuousSession.value
                ?: error(
                    "Continuous session was never observed; uiState=${viewModel.uiState.value}, " +
                        "sessions=${continuousCore.controller.sessions.value.values.map { "${it.sessionId}:${it.state}:${it.stopReason}" }}"
                )
            createdProjId = finalSess.projectId
            assertEquals("Session ended in ${finalSess.state} (${finalSess.stopReason})", ExecutionState.COMPLETED, finalSess.state)
            assertEquals(CompletionClassification.FULLY_COMPLETED, finalSess.completionEvaluation?.classification)
            assertTrue("Expected automatic repair after introduced parenthesis syntax error", finalSess.repairCount >= 1)

            // Verify panel renders state, Open Studio quick-jump, completion classification & copy report
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("continuous_execution_panel").assertIsDisplayed()
            composeTestRule.onNodeWithTag("continuous_state_badge").assertIsDisplayed()
            composeTestRule.onNodeWithTag("continuous_open_studio_btn").performScrollTo().assertIsDisplayed()
            composeTestRule.onNodeWithTag("inspect_tab_report").performScrollTo().performClick()
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("continuous_execution_panel").performTouchInput { swipeUp() }
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("completion_classification_text").performScrollTo().assertIsDisplayed()
            composeTestRule.onNodeWithTag("completion_classification_text").assertTextContains("Fully Completed (100%)", substring = true)
            composeTestRule.onNodeWithTag("copy_completion_report_btn").performScrollTo().performClick()
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("copy_completion_report_btn").assertTextContains("Copied", substring = true)
        } finally {
            runBlocking {
                container.settingsPreferences.setActiveProvider(
                    AiProviderType.LITERT_OFFLINE,
                    AiProviderType.LITERT_OFFLINE.defaultModel
                )
            }
            store.clear()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            hardwareMonitor.release()
            createdProjId?.let { pid -> runBlocking(Dispatchers.IO) { repo.deleteProject(pid) } }
            db.close()
        }
    }

    @Test
    fun `chat screen surfaces recoverable interrupted session after restart and emits streaming events`() {
        val (context, db, storage) = newTestContext()
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        cm.activeNetwork?.let { net ->
            cm.getNetworkCapabilities(net)?.let { caps ->
                Shadows.shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            }
        }
        val repo = StudioRepository(db, storage)
        val container = AppContainer(context)
        val analyzer = StaticAnalyzer(storage)
        val indexer = ProjectIndexer(storage)
        val hardwareMonitor = HardwareMonitor(context)

        val fakeAdapter = object : AiProviderAdapter {
            override val providerType: AiProviderType = AiProviderType.FIREBASE_GEMINI
            override suspend fun discoverModels(apiKey: String): Result<List<DiscoveredModel>> = Result.success(emptyList())
            override fun streamGenerate(request: AiRequest, apiKey: String): Flow<AiStreamEvent> {
                val p = request.prompt
                val code = if (p.contains("Target File: app/utils.py")) {
                    "<file path=\"app/utils.py\">\ndef slugify(val_str):\n    return val_str.lower()\n</file>"
                } else {
                    "<file path=\"tests/test_utils.py\">\ndef test_slugify():\n    assert True\n</file>"
                }
                return flowOf(
                    AiStreamEvent.Delta(code),
                    AiStreamEvent.Completed(code, 10, 20, "fake-recover-pro", AiProviderType.FIREBASE_GEMINI)
                )
            }
        }

        val fakeAiEngine = UnifiedAiEngine(
            firebaseAdapter = FirebaseGeminiAdapter(),
            offlineEngine = container.liteRtOfflineEngine,
            vault = container.keystoreVault,
            hardwareMonitor = hardwareMonitor,
            repository = repo,
            settingsPrefs = container.settingsPreferences,
            overrideAdapters = mapOf(AiProviderType.FIREBASE_GEMINI to fakeAdapter)
        )
        val builder = AutonomousBuilderEngine(fakeAiEngine, repo, storage, indexer, analyzer)
        val continuousCore = ContinuousGenerationCore(db, repo, storage, fakeAiEngine, builder, indexer, analyzer)
        val store = ViewModelStore()
        var projId = ""
        runBlocking {
            container.settingsPreferences.setActiveProvider(
                AiProviderType.FIREBASE_GEMINI,
                AiProviderType.FIREBASE_GEMINI.defaultModel
            )
        }

        try {
            val proj = runBlocking(Dispatchers.IO) {
                repo.createProject("RecoverBannerApp", "Restart UI recovery", FrameworkType.PYTHON_FASTAPI).also { p ->
                    storage.writeFile(p.id, "requirements.txt", "fastapi\n")
                    storage.writeFile(p.id, "README.md", "# RecoverBannerApp\n")
                }
            }
            projId = proj.id

            val interrupted = ContinuousGenerationSession(
                sessionId = "cgen_ui_recover",
                projectId = proj.id,
                conversationId = "conv_ui_recover",
                projectName = proj.name,
                frameworkId = FrameworkType.PYTHON_FASTAPI.id,
                state = ExecutionState.GENERATING,
                originalRequirements = "Finish utils and tests",
                tasks = listOf(
                    GenerationTask("t_done", "Req", "requirements.txt", "Deps", TaskKind.CONFIG, status = TaskStatus.COMPLETED),
                    GenerationTask("t_utils", "Utils", "app/utils.py", "Utils helper", TaskKind.CORE, dependsOn = listOf("t_done")),
                    GenerationTask("t_test", "Tests", "tests/test_utils.py", "Tests", TaskKind.TEST, dependsOn = listOf("t_utils"))
                )
            )
            runBlocking { continuousCore.checkpointStore.saveCheckpoint(interrupted) }

            val viewModel = ViewModelProvider(
                store,
                ChatViewModel.Factory(
                    context = context,
                    repository = repo,
                    settingsPrefs = container.settingsPreferences,
                    hardwareMonitor = hardwareMonitor,
                    aiEngine = fakeAiEngine,
                    builderEngine = builder,
                    continuousCore = continuousCore
                )
            )[ChatViewModel::class.java]

            composeTestRule.setContent {
                AppBuilderTheme {
                    ChatScreen(
                        viewModel = viewModel,
                        onOpenWorkspaceHub = {},
                        onOpenProjectFiles = {},
                        onOpenCodeEditor = {},
                        onOpenSettings = {}
                    )
                }
            }

            val recoverDeadline = System.currentTimeMillis() + 5_000L
            while (System.currentTimeMillis() < recoverDeadline) {
                if (viewModel.recoverableContinuousSessions.value.any { it.sessionId == "cgen_ui_recover" }) break
                composeTestRule.waitForIdle()
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(40L)
            }
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("recoverable_session_banner").assertIsDisplayed()
            composeTestRule.onNodeWithTag("recover_resume_btn").performClick()

            val finishDeadline = System.currentTimeMillis() + 10_000L
            while (System.currentTimeMillis() < finishDeadline) {
                val sess = viewModel.activeContinuousSession.value
                if (sess != null && sess.sessionId == "cgen_ui_recover" && sess.state == ExecutionState.COMPLETED) break
                composeTestRule.waitForIdle()
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(50L)
            }
            composeTestRule.waitForIdle()

            val completed = viewModel.activeContinuousSession.value!!
            assertEquals(ExecutionState.COMPLETED, completed.state)
            assertEquals(CompletionClassification.FULLY_COMPLETED, completed.completionEvaluation?.classification)
            assertTrue(runBlocking { storage.readFile(proj.id, "app/utils.py") }.contains("slugify"))
        } finally {
            runBlocking {
                container.settingsPreferences.setActiveProvider(
                    AiProviderType.LITERT_OFFLINE,
                    AiProviderType.LITERT_OFFLINE.defaultModel
                )
            }
            store.clear()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            hardwareMonitor.release()
            if (projId.isNotBlank()) runBlocking(Dispatchers.IO) { repo.deleteProject(projId) }
            db.close()
        }
    }

    @Test
    fun `missing test suite triggers automatic test synthesis and verified completion commits Git milestone`() {
        val (_, db, storage) = newTestContext()
        val repo = StudioRepository(db, storage)
        val ckptStore = GenerationCheckpointStore(db, storage)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var projId = ""

        try {
            val proj = runBlocking(Dispatchers.IO) {
                repo.createProject("AutoTestAndGitApp", "Test synthesis + Git commit", FrameworkType.PYTHON_FASTAPI).also { p ->
                    repo.initGit(p.id)
                }
            }
            projId = proj.id

            val testSynthesisInvocations = AtomicInteger(0)
            val plan = GenerationPlan(
                projectName = proj.name,
                description = "FastAPI without initial tests",
                framework = FrameworkType.PYTHON_FASTAPI,
                dependencies = listOf("fastapi"),
                files = listOf(
                    PlannedFileSpec("requirements.txt", "Deps", "config"),
                    PlannedFileSpec("app/main.py", "API routes", "api"),
                    PlannedFileSpec("README.md", "Docs", "config")
                )
            )

            val delegate = object : GenerationWorkDelegate {
                override suspend fun analyzeAndPlan(
                    session: ContinuousGenerationSession,
                    preferredFramework: FrameworkType?,
                    onDelta: (String) -> Unit
                ) = PlanPhaseOutput(
                    projectId = proj.id,
                    projectName = proj.name,
                    framework = FrameworkType.PYTHON_FASTAPI,
                    architectureSummary = "FastAPI API",
                    dependencies = plan.dependencies,
                    tasks = GenerationScheduler.buildTaskGraph(plan)
                )

                override suspend fun executeTask(
                    session: ContinuousGenerationSession,
                    task: GenerationTask,
                    onDelta: (String) -> Unit
                ): TaskRunOutput {
                    if (task.kind == TaskKind.TEST) {
                        testSynthesisInvocations.incrementAndGet()
                    }
                    val content = when (task.targetPath) {
                        "requirements.txt" -> "fastapi\n"
                        "app/main.py" -> "def health():\n    return {'ok': True}\n"
                        "README.md" -> "# AutoTestAndGitApp\n"
                        else -> "def test_health():\n    assert True\n"
                    }
                    return TaskRunOutput(
                        mutations = listOf(ProposedFileMutation(task.targetPath, content)),
                        tokensUsed = 20
                    )
                }

                override suspend fun runValidationAndTests(session: ContinuousGenerationSession): ValidationPhaseOutput {
                    val hasPyTest = runBlocking {
                        storage.listSourcePaths(proj.id).any { it.endsWith("test_app.py") }
                    }
                    return ValidationPhaseOutput(
                        diagnostics = emptyList(),
                        testsExecuted = hasPyTest,
                        testsPassed = hasPyTest,
                        buildPassed = true,
                        integrationPassed = true,
                        testSummary = if (hasPyTest) "Synthesized test suite passed" else "No tests found"
                    )
                }
            }

            val controller = ContinuousGenerationController(
                storage = storage,
                checkpointStore = ckptStore,
                delegateFactory = { delegate },
                scope = scope,
                repository = repo
            )

            val started = controller.startSession(
                requirements = "Build Python FastAPI service",
                projectId = proj.id,
                limits = ExecutionLimitsConfig(maxRetryCount = 3)
            )
            val completed = runBlocking { controller.awaitSessionCompletion(started.sessionId) }!!

            assertEquals(ExecutionState.COMPLETED, completed.state)
            assertEquals(CompletionClassification.FULLY_COMPLETED, completed.completionEvaluation?.classification)
            assertEquals(1, testSynthesisInvocations.get())
            assertTrue(runBlocking { storage.readFile(proj.id, "tests/test_app.py") }.contains("def test_health"))

            val commits = runBlocking { repo.getGitCommits(proj.id) }
            assertTrue("Expected automatic Git milestone commit on completion", commits.isNotEmpty())
            assertTrue(commits.first().message.contains("Continuous Pro Build"))
        } finally {
            scope.cancel()
            if (projId.isNotBlank()) runBlocking(Dispatchers.IO) { repo.deleteProject(projId) }
            db.close()
        }
    }

    @Test
    fun `unsafe dependency install requires approval and rejection strips disallowed dependency`() {
        val (_, db, storage) = newTestContext()
        val repo = StudioRepository(db, storage)
        val ckptStore = GenerationCheckpointStore(db, storage)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var projId = ""

        try {
            val proj = runBlocking(Dispatchers.IO) {
                repo.createProject("DepPolicyApp", "Dependency policy test", FrameworkType.NODE_EXPRESS)
            }
            projId = proj.id

            val delegate = object : GenerationWorkDelegate {
                override suspend fun analyzeAndPlan(
                    session: ContinuousGenerationSession,
                    preferredFramework: FrameworkType?,
                    onDelta: (String) -> Unit
                ) = PlanPhaseOutput(
                    projectId = proj.id,
                    projectName = proj.name,
                    framework = FrameworkType.NODE_EXPRESS,
                    architectureSummary = "Express API",
                    dependencies = listOf("express", "untrusted-evil-pkg"),
                    tasks = listOf(
                        GenerationTask("t_srv", "Server", "src/index.js", "API server", TaskKind.API),
                        GenerationTask("t_tst", "Test", "tests/app.test.js", "Tests", TaskKind.TEST, dependsOn = listOf("t_srv"))
                    )
                )

                override suspend fun executeTask(
                    session: ContinuousGenerationSession,
                    task: GenerationTask,
                    onDelta: (String) -> Unit
                ) = TaskRunOutput(
                    mutations = listOf(
                        ProposedFileMutation(
                            task.targetPath,
                            if (task.targetPath.endsWith(".test.js")) "test('ok', () => expect(1).toBe(1));\n"
                            else "const express = require('express');\n"
                        )
                    )
                )

                override suspend fun runValidationAndTests(session: ContinuousGenerationSession) =
                    ValidationPhaseOutput(emptyList(), testsExecuted = true, testsPassed = true, buildPassed = true, integrationPassed = true)
            }

            val controller = ContinuousGenerationController(
                storage = storage,
                checkpointStore = ckptStore,
                delegateFactory = { delegate },
                scope = scope,
                repository = repo
            )

            val policy = ApprovalPolicyConfig(
                requireApprovalForUnsafeDependencies = true,
                unsafeDependencyPatterns = listOf("untrusted")
            )
            val gatedSession = controller.startSession("Build API", projectId = proj.id, approvalPolicy = policy)
            val waiting = runBlocking { controller.awaitSessionCompletion(gatedSession.sessionId) }!!
            assertEquals(ExecutionState.WAITING_FOR_APPROVAL, waiting.state)
            assertEquals(1, waiting.pendingApprovals.size)
            assertTrue(waiting.pendingApprovals.first().targetPath == "untrusted-evil-pkg")

            // Reject the flagged dependency -> removed from session dependencies and workflow continues safely
            val approvalId = waiting.pendingApprovals.first().id
            runBlocking { controller.rejectPendingOperation(gatedSession.sessionId, approvalId) }
            val finished = runBlocking { controller.awaitSessionCompletion(gatedSession.sessionId) }!!
            assertEquals(ExecutionState.COMPLETED, finished.state)
            assertFalse("untrusted-evil-pkg" in finished.dependencies)
            assertTrue("express" in finished.dependencies)
        } finally {
            scope.cancel()
            if (projId.isNotBlank()) runBlocking(Dispatchers.IO) { repo.deleteProject(projId) }
            db.close()
        }
    }

    @Test
    fun `completed continuous session persists report and surfaces checkpoint status in preview screen`() {
        val (context, db, storage) = newTestContext()
        val repo = StudioRepository(db, storage)
        val ckptStore = GenerationCheckpointStore(db, storage)
        val container = AppContainer(context)
        val analyzer = StaticAnalyzer(storage)
        val blueprintParser = ProjectBlueprintParser(storage)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var projId = ""

        try {
            val proj = runBlocking(Dispatchers.IO) {
                repo.createProject("PreviewContinuousApp", "Preview + report check", FrameworkType.NODE_EXPRESS)
            }
            projId = proj.id

            val delegate = object : GenerationWorkDelegate {
                override suspend fun analyzeAndPlan(
                    session: ContinuousGenerationSession,
                    preferredFramework: FrameworkType?,
                    onDelta: (String) -> Unit
                ) = PlanPhaseOutput(
                    projectId = proj.id,
                    projectName = proj.name,
                    framework = FrameworkType.NODE_EXPRESS,
                    architectureSummary = "Express API",
                    dependencies = listOf("express"),
                    tasks = listOf(
                        GenerationTask("t_srv", "Server", "src/index.js", "API server", TaskKind.API),
                        GenerationTask("t_tst", "Test", "tests/app.test.js", "Tests", TaskKind.TEST, dependsOn = listOf("t_srv"))
                    )
                )

                override suspend fun executeTask(
                    session: ContinuousGenerationSession,
                    task: GenerationTask,
                    onDelta: (String) -> Unit
                ) = TaskRunOutput(
                    mutations = listOf(
                        ProposedFileMutation(
                            task.targetPath,
                            if (task.targetPath.endsWith(".test.js")) "test('health', () => expect(1).toBe(1));\n"
                            else "const express = require('express'); module.exports = express();\n"
                        )
                    )
                )

                override suspend fun runValidationAndTests(session: ContinuousGenerationSession) =
                    ValidationPhaseOutput(emptyList(), testsExecuted = true, testsPassed = true, buildPassed = true, integrationPassed = true)
            }

            val controller = ContinuousGenerationController(
                storage = storage,
                checkpointStore = ckptStore,
                delegateFactory = { delegate },
                scope = scope,
                repository = repo
            )

            val started = controller.startSession("Build Express API", projectId = proj.id)
            val completed = runBlocking { controller.awaitSessionCompletion(started.sessionId) }!!
            assertEquals(ExecutionState.COMPLETED, completed.state)

            val persistedReport = runBlocking { storage.readInternalMeta(proj.id, "report.md") }
            assertTrue("Expected report.md persisted after continuous completion", persistedReport.contains("Autonomous Completion Report"))
            assertTrue(persistedReport.contains("Fully Completed"))

            composeTestRule.setContent {
                AppBuilderTheme {
                    PreviewScreen(
                        projectId = proj.id,
                        repository = repo,
                        storage = storage,
                        analyzer = analyzer,
                        blueprintParser = blueprintParser,
                        settingsPrefs = container.settingsPreferences,
                        onBack = {}
                    )
                }
            }
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText("Build & Checks").performClick()
            composeTestRule.waitForIdle()

            composeTestRule.onNodeWithTag("preview_continuous_card").performScrollTo().assertIsDisplayed()
            composeTestRule.onNodeWithText("Autonomous Engine Status").assertIsDisplayed()
            composeTestRule.onNodeWithText("COMPLETED · ckpt", substring = true).assertIsDisplayed()
            composeTestRule.onNodeWithTag("preview_report_card").performScrollTo().assertIsDisplayed()
            composeTestRule.onNodeWithText("Autonomous Completion Report", substring = true).assertIsDisplayed()
        } finally {
            scope.cancel()
            composeTestRule.waitForIdle()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            if (projId.isNotBlank()) runBlocking(Dispatchers.IO) { storage.deleteProjectWorkspace(projId) }
            db.close()
        }
    }

    @Test
    fun `terminal continuous command inspects saved checkpoint tasks and verification summary`() {
        val (context, db, storage) = newTestContext()
        val repo = StudioRepository(db, storage)
        val ckptStore = GenerationCheckpointStore(db, storage)
        val container = AppContainer(context)
        val analyzer = StaticAnalyzer(storage)
        val indexer = ProjectIndexer(storage)
        val toolExecutor = AgentToolExecutor(repository = repo, storage = storage, analyzer = analyzer, indexer = indexer)
        var projId = ""

        try {
            val proj = runBlocking(Dispatchers.IO) {
                repo.createProject("TerminalContinuousApp", "Terminal inspection test", FrameworkType.PYTHON_FASTAPI).also { p ->
                    storage.writeFile(p.id, "app/main.py", "def root():\n    return {'ok': True}\n")
                }
            }
            projId = proj.id

            val session = ContinuousGenerationSession(
                sessionId = "cgen_term_inspect",
                projectId = proj.id,
                projectName = proj.name,
                frameworkId = FrameworkType.PYTHON_FASTAPI.id,
                state = ExecutionState.COMPLETED,
                progressPercent = 100,
                repairCount = 1,
                totalTokensUsed = 340L,
                tasks = listOf(
                    GenerationTask("t1", "Build API", "app/main.py", "Main API", TaskKind.API, status = TaskStatus.COMPLETED, assignedAgent = AgentRole.CODER),
                    GenerationTask("t2", "Build Tests", "tests/test_app.py", "Pytest suite", TaskKind.TEST, status = TaskStatus.COMPLETED, assignedAgent = AgentRole.TESTER)
                ),
                currentOperation = "Fully Completed"
            )
            runBlocking { ckptStore.saveCheckpoint(session) }

            composeTestRule.setContent {
                AppBuilderTheme {
                    TerminalScreen(
                        projectId = proj.id,
                        repository = repo,
                        storage = storage,
                        analyzer = analyzer,
                        toolExecutor = toolExecutor,
                        aiEngine = container.unifiedAiEngine,
                        settingsPrefs = container.settingsPreferences,
                        onBack = {}
                    )
                }
            }
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("terminal_command_input").performTextInput("continuous")
            composeTestRule.onNodeWithTag("terminal_run_button").performClick()

            val deadline = System.currentTimeMillis() + 5_000L
            var found = false
            while (System.currentTimeMillis() < deadline && !found) {
                composeTestRule.waitForIdle()
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                found = runCatching {
                    composeTestRule.onNodeWithText("cgen_term_inspect", substring = true).assertIsDisplayed()
                    composeTestRule.onNodeWithText("Build API", substring = true).assertIsDisplayed()
                    true
                }.getOrDefault(false)
                if (!found) Thread.sleep(30L)
            }
            assertTrue("Expected terminal 'continuous' output to display session details and task title", found)
        } finally {
            composeTestRule.waitForIdle()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            if (projId.isNotBlank()) runBlocking(Dispatchers.IO) { storage.deleteProjectWorkspace(projId) }
            db.close()
        }
    }

    @Test
    fun `parallel multi file diagnostic repair wave fixes multiple broken files in one iteration`() {
        val (_, db, storage) = newTestContext()
        val repo = StudioRepository(db, storage)
        val ckptStore = GenerationCheckpointStore(db, storage)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var projId = ""

        try {
            val proj = runBlocking(Dispatchers.IO) {
                repo.createProject("ParallelRepairApp", "Multi-file repair wave", FrameworkType.PYTHON_FASTAPI)
            }
            projId = proj.id

            val repairedFiles = Collections.synchronizedSet(mutableSetOf<String>())
            val delegate = object : GenerationWorkDelegate {
                override suspend fun analyzeAndPlan(
                    session: ContinuousGenerationSession,
                    preferredFramework: FrameworkType?,
                    onDelta: (String) -> Unit
                ) = PlanPhaseOutput(
                    projectId = proj.id,
                    projectName = proj.name,
                    framework = FrameworkType.PYTHON_FASTAPI,
                    architectureSummary = "API with two modules",
                    dependencies = listOf("fastapi"),
                    tasks = listOf(
                        GenerationTask("t_a", "Module A", "app/a.py", "A", TaskKind.CORE),
                        GenerationTask("t_b", "Module B", "app/b.py", "B", TaskKind.CORE),
                        GenerationTask("t_test", "Tests", "tests/test_app.py", "Tests", TaskKind.TEST, dependsOn = listOf("t_a", "t_b"))
                    )
                )

                override suspend fun executeTask(
                    session: ContinuousGenerationSession,
                    task: GenerationTask,
                    onDelta: (String) -> Unit
                ): TaskRunOutput {
                    if (task.kind == TaskKind.REPAIR) {
                        repairedFiles.add(task.targetPath)
                        return TaskRunOutput(
                            mutations = listOf(ProposedFileMutation(task.targetPath, "def ok():\n    return True\n"))
                        )
                    }
                    val body = when (task.targetPath) {
                        "tests/test_app.py" -> "def test_ok():\n    assert True\n"
                        else -> "def broken(\n"
                    }
                    return TaskRunOutput(mutations = listOf(ProposedFileMutation(task.targetPath, body)))
                }

                override suspend fun runValidationAndTests(session: ContinuousGenerationSession): ValidationPhaseOutput {
                    val diags = listOf("app/a.py", "app/b.py").mapNotNull { path ->
                        if (path !in repairedFiles) {
                            BuildDiagnostic(path, 1, DiagnosticSeverity.ERROR, "SyntaxError", "syntax")
                        } else null
                    }
                    return ValidationPhaseOutput(
                        diagnostics = diags,
                        testsExecuted = true,
                        testsPassed = diags.isEmpty(),
                        buildPassed = diags.isEmpty(),
                        integrationPassed = diags.isEmpty()
                    )
                }
            }

            val controller = ContinuousGenerationController(
                storage = storage,
                checkpointStore = ckptStore,
                delegateFactory = { delegate },
                scope = scope,
                repository = repo
            )
            // maxRetryCount = 1 proves BOTH broken files are fixed in ONE parallel wave!
            val started = controller.startSession(
                requirements = "Build API modules",
                projectId = proj.id,
                limits = ExecutionLimitsConfig(maxConcurrency = 3, maxRetryCount = 1)
            )
            val completed = runBlocking { controller.awaitSessionCompletion(started.sessionId) }!!

            assertEquals(ExecutionState.COMPLETED, completed.state)
            assertEquals(setOf("app/a.py", "app/b.py"), repairedFiles.toSet())
            assertEquals(1, completed.retryCounters["__validation_repair__"])
            assertEquals(2, completed.repairCount)
        } finally {
            scope.cancel()
            if (projId.isNotBlank()) runBlocking(Dispatchers.IO) { repo.deleteProject(projId) }
            db.close()
        }
    }

    @Test
    fun `policy engine blocks case variant and backslash restricted paths and repair prevents sibling overwrite`() {
        val session = ContinuousGenerationSession(
            sessionId = "cgen_policy_hardening",
            projectId = "p_sec",
            originalRequirements = "Test policy hardening",
            protectedFilePaths = setOf("config/settings.json")
        )

        assertTrue(GenerationPolicyEngine.evaluateFileWrite(session, ".AIBUILDER_META", "x", false) is PolicyDecision.Denied)
        assertTrue(GenerationPolicyEngine.evaluateFileWrite(session, "sub\\.aibuilder_git\\HEAD", "x", false) is PolicyDecision.Denied)
        assertTrue(GenerationPolicyEngine.evaluateCommand(session, "cat .AIBUILDER_META\\continuous_checkpoint.json") is PolicyDecision.Denied)
        assertTrue(GenerationPolicyEngine.evaluateFileWrite(session, "config\\settings.json", "{}", true) is PolicyDecision.NeedsApproval)

        // Ensure failed task with repair recovers cleanly without running duplicate overwrite
        val (_, db, storage) = newTestContext()
        val repo = StudioRepository(db, storage)
        val ckptStore = GenerationCheckpointStore(db, storage)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var projId = ""
        try {
            val proj = runBlocking(Dispatchers.IO) {
                repo.createProject("RepairNoOverwriteApp", "Sibling recovery check", FrameworkType.PYTHON_FASTAPI)
            }
            projId = proj.id
            val originalAttempts = AtomicInteger(0)
            val delegate = object : GenerationWorkDelegate {
                override suspend fun analyzeAndPlan(
                    session: ContinuousGenerationSession,
                    preferredFramework: FrameworkType?,
                    onDelta: (String) -> Unit
                ) = PlanPhaseOutput(
                    projectId = proj.id,
                    projectName = proj.name,
                    framework = FrameworkType.PYTHON_FASTAPI,
                    architectureSummary = "Single module",
                    dependencies = emptyList(),
                    tasks = listOf(
                        GenerationTask("t_core", "Core", "app/core.py", "Core logic", TaskKind.CORE),
                        GenerationTask("t_tst", "Test", "tests/test_core.py", "Tests", TaskKind.TEST, dependsOn = listOf("t_core"))
                    )
                )

                override suspend fun executeTask(
                    session: ContinuousGenerationSession,
                    task: GenerationTask,
                    onDelta: (String) -> Unit
                ): TaskRunOutput {
                    if (task.id == "t_core") {
                        originalAttempts.incrementAndGet()
                        error("Syntax error on generated core module")
                    }
                    val content = if (task.targetPath.endsWith("test_core.py")) {
                        "def test_core():\n    assert True\n"
                    } else {
                        "# REPAIRED_CONTENT\ndef core():\n    return 42\n"
                    }
                    return TaskRunOutput(mutations = listOf(ProposedFileMutation(task.targetPath, content)))
                }

                override suspend fun runValidationAndTests(session: ContinuousGenerationSession) =
                    ValidationPhaseOutput(emptyList(), testsExecuted = true, testsPassed = true, buildPassed = true, integrationPassed = true)
            }
            val controller = ContinuousGenerationController(storage, ckptStore, delegateFactory = { delegate }, scope = scope, repository = repo)
            val started = controller.startSession("Build core", projectId = proj.id)
            val done = runBlocking { controller.awaitSessionCompletion(started.sessionId) }!!
            assertEquals(ExecutionState.COMPLETED, done.state)
            assertEquals("Expected failed original task NOT to overwrite repaired file", 1, originalAttempts.get())
            assertTrue(runBlocking { storage.readFile(proj.id, "app/core.py") }.contains("REPAIRED_CONTENT"))
        } finally {
            scope.cancel()
            if (projId.isNotBlank()) runBlocking(Dispatchers.IO) { repo.deleteProject(projId) }
            db.close()
        }
    }
}
