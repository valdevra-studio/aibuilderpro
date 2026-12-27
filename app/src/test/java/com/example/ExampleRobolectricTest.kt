package com.example

import android.content.Context
import android.os.Looper
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import org.robolectric.Shadows
import com.example.core.agent.AutonomousBuilderEngine
import com.example.core.agent.PlannedFileSpec
import com.example.core.agent.ProCodeQualityValidator
import com.example.core.agent.ProLoopVerifier
import com.example.core.agent.ProjectScaffolder
import com.example.core.ai.AiProviderAdapter
import com.example.core.ai.AiRequest
import com.example.core.ai.AiStreamEvent
import com.example.core.ai.DiscoveredModel
import com.example.core.ai.FirebaseGeminiAdapter
import com.example.core.ai.UnifiedAiEngine
import com.example.core.common.AiProviderType
import com.example.core.common.AppContainer
import com.example.core.common.BuildProgressState
import com.example.core.common.DiagnosticSeverity
import com.example.core.common.FrameworkType
import com.example.core.common.GenerationStatus
import com.example.core.common.ThinkingEffort
import com.example.core.database.ApiEndpointEntity
import com.example.core.database.AppDatabase
import com.example.core.database.EnvVariableEntity
import com.example.core.database.StudioRepository
import com.example.core.storage.ProjectBlueprintParser
import com.example.core.storage.ProjectIndexer
import com.example.core.storage.StaticAnalyzer
import com.example.core.storage.WorkspaceStorage
import com.example.core.tools.AgentToolExecutor
import com.example.core.tools.ToolExecutionResult
import com.example.feature.apimanager.ApiRequestEngine
import com.example.feature.apimanager.ClientSnippetLanguage
import com.example.feature.apimanager.JsonInspectorNode
import com.example.feature.codeeditor.CodeLanguage
import com.example.feature.codeeditor.CodeSyntaxEngine
import com.example.feature.codeeditor.extractGeneratedCode
import com.example.feature.chat.ChatScreen
import com.example.feature.chat.ChatViewModel
import com.example.feature.chat.LiveBuildProgressCard
import com.example.feature.settings.ProviderGuideCatalog
import com.example.feature.settings.SettingsScreen
import com.example.feature.workspace.ProjectWorkspaceScreen
import com.example.feature.workspace.WorkspaceToolTab
import com.example.ui.WorkspaceHubScreen
import com.example.ui.theme.AppBuilderTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `app name matches AIBuilder Pro`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("AIBuilder Pro", appName)
    }

    @Test
    fun `workspace storage isolates paths, snapshots history, respects gitignore, and strips env from zip`(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val storage = WorkspaceStorage(context)
        val projectId = "test_proj_isolation"
        storage.deleteProjectWorkspace(projectId)

        // Path traversal must throw SecurityException
        var blocked = false
        try {
            storage.resolveSafe(projectId, "../../etc/passwd")
        } catch (_: SecurityException) {
            blocked = true
        }
        assertTrue(blocked)

        // Write, update, and restore history snapshot
        val first = storage.writeFile(projectId, "src/App.kt", "fun main() { println(\"v1\") }")
        assertTrue(first.created)
        val second = storage.writeFile(projectId, "src/App.kt", "fun main() { println(\"v2\") }")
        assertFalse(second.created)

        val history = storage.getFileHistory(projectId, "src/App.kt")
        assertTrue(history.isNotEmpty())
        val preview = storage.readFileSnapshotContent(projectId, "src/App.kt", history.first().versionId)
        assertTrue(preview.contains("v1"))
        assertTrue(storage.restoreFileSnapshot(projectId, "src/App.kt", history.first().versionId))
        assertTrue(storage.readFile(projectId, "src/App.kt").contains("v1"))

        // .gitignore pattern matching
        storage.writeFile(projectId, ".gitignore", "dist/\n*.tmp\n")
        val patterns = storage.readGitIgnorePatterns(projectId)
        assertTrue(storage.isIgnoredPath("dist/bundle.js", patterns))
        assertTrue(storage.isIgnoredPath("cache/scratch.tmp", patterns))
        assertFalse(storage.isIgnoredPath("src/App.kt", patterns))

        // .env must never be included in exported ZIP
        storage.writeFile(projectId, ".env", "SECRET_TOKEN=supersecret")
        val baos = ByteArrayOutputStream()
        storage.exportProjectZip(projectId, baos)
        val entryNames = mutableListOf<String>()
        ZipInputStream(ByteArrayInputStream(baos.toByteArray())).use { zis ->
            var e = zis.nextEntry
            while (e != null) {
                entryNames.add(e.name)
                e = zis.nextEntry
            }
        }
        assertTrue("src/App.kt" in entryNames)
        assertFalse(".env" in entryNames)

        storage.deleteProjectWorkspace(projectId)
    }

    @Test
    fun `static analyzer detects secrets, brackets, xml mismatch, json errors, and empty catch`(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val storage = WorkspaceStorage(context)
        val analyzer = StaticAnalyzer(storage)
        val projectId = "test_proj_analyzer"
        storage.deleteProjectWorkspace(projectId)

        val badKotlin = """
            fun broken() {
                val key = "sk-1234567890abcdefghij12345"
                val arr = listOf(1, 2
                try { println("ok") } catch (e: Exception) {}
                if (true) {
            }
        """.trimIndent()
        val diags = analyzer.analyzeFileContent("Broken.kt", badKotlin)
        assertTrue(diags.any { it.rule == "security-secret-scan" && it.severity == DiagnosticSeverity.ERROR })
        assertTrue(diags.any { it.rule == "brace-balance" && it.severity == DiagnosticSeverity.ERROR })
        assertTrue(diags.any { it.rule == "paren-balance" && it.severity == DiagnosticSeverity.ERROR })
        assertTrue(diags.any { it.rule == "empty-catch" && it.severity == DiagnosticSeverity.WARNING })

        val badXml = "<LinearLayout><TextView></LinearLayout>"
        val xmlDiags = analyzer.analyzeFileContent("layout.xml", badXml)
        assertTrue(xmlDiags.any { it.rule == "xml-balance" && it.severity == DiagnosticSeverity.ERROR })

        storage.writeFile(projectId, ".gitignore", "ignored/\n")
        storage.writeFile(projectId, "ignored/bad.json", "{invalid")
        storage.writeFile(projectId, "config.json", "{invalid")
        val projDiags = analyzer.analyzeProject(projectId)
        assertTrue(projDiags.any { it.filePath == "config.json" && it.rule == "json-syntax" })
        assertFalse(projDiags.any { it.filePath == "ignored/bad.json" })

        storage.deleteProjectWorkspace(projectId)
    }

    @Test
    fun `blueprint parser extracts compose screens, routes, endpoints, and readiness checks`(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val storage = WorkspaceStorage(context)
        val parser = ProjectBlueprintParser(storage)
        val projectId = "test_proj_blueprint"
        storage.deleteProjectWorkspace(projectId)

        storage.writeFile(projectId, "app/build.gradle.kts", "plugins {}")
        storage.writeFile(
            projectId,
            "app/src/MainActivity.kt",
            """
            @Serializable object HomeRoute
            data class ProductItem(val id: String)
            @Composable
            fun CatalogScreen() {
                Scaffold {
                    LazyColumn {
                        Text("Featured Gear")
                        Button(onClick = {}) { Text("Checkout") }
                    }
                }
            }
            """.trimIndent()
        )
        storage.writeFile(
            projectId,
            "backend/main.py",
            """
            @app.get("/api/products")
            def list_products():
                return []
            """.trimIndent()
        )

        val blueprint = parser.parse(projectId, FrameworkType.KOTLIN_COMPOSE, diagnosticErrorCount = 0)
        assertTrue(blueprint.screens.any { it.name == "CatalogScreen" && "Scaffold" in it.uiPrimitives })
        assertTrue(blueprint.routes.any { it.routeName == "HomeRoute" })
        assertTrue(blueprint.endpoints.any { it.method == "GET" && it.path == "/api/products" && it.handler == "list_products" })
        assertTrue("ProductItem" in blueprint.models)
        assertTrue(blueprint.readinessChecks.any { it.label == "Build Manifest / Config" && it.passed })
        assertTrue(blueprint.readinessChecks.any { it.label == "Static Syntax & Security" && it.passed })

        storage.deleteProjectWorkspace(projectId)
    }

    @Test
    fun `api request engine parses curl, exports curl, formats json, and flattens inspector tree`() {
        val curl = """
            curl -X POST "https://api.shop.io/v1/orders" \
              -H "Content-Type: application/json" \
              -H "X-Client: android" \
              -d '{"item":"sku_1","qty":2}'
        """.trimIndent()
        val imported = ApiRequestEngine.fromCurlCommand(curl, "p1", "Development")
        assertNotNull(imported)
        assertEquals("POST", imported!!.method)
        assertEquals("https://api.shop.io/v1/orders", imported.url)
        assertTrue(imported.body.contains("sku_1"))

        val withAuth = imported.copy(authType = "Bearer", authValue = "{{TOKEN}}")
        val env = listOf(EnvVariableEntity(id = "1", projectId = "p1", environment = "Development", varKey = "TOKEN", varValue = "abc_secret"))
        val exported = ApiRequestEngine.toCurlCommand(withAuth, env, interpolateValues = true)
        assertTrue(exported.contains("Authorization: Bearer abc_secret"))

        val formattedJson = CodeSyntaxEngine.formatCode("""{"user":{"name":"Ada","roles":["admin","dev"]}}""", CodeLanguage.JSON)
        assertTrue(formattedJson.contains("\n  \"user\""))

        val nodes = ApiRequestEngine.flattenJsonForInspector(formattedJson)
        assertTrue(nodes.any { it is JsonInspectorNode.ObjectNode && it.keyLabel == "user" })
        assertTrue(nodes.any { it is JsonInspectorNode.LeafNode && it.keyLabel == "name" && it.valueDisplay == "\"Ada\"" })

        val spec = """{"servers":[{"url":"https://svc.io"}],"paths":{"/items":{"get":{"summary":"List items"}}}}"""
        val openApiEndpoints = ApiRequestEngine.importOpenApiSpec("p1", spec, "Development")
        assertEquals(1, openApiEndpoints.size)
        assertEquals("https://svc.io/items", openApiEndpoints.first().url)

        val compactCurl = ApiRequestEngine.fromCurlCommand("curl -XPOST --url https://svc.io/ping", "p1", "Development")
        assertNotNull(compactCurl)
        assertEquals("POST", compactCurl!!.method)
        assertEquals("https://svc.io/ping", compactCurl.url)

        runBlocking {
            val missingVarEp = withAuth.copy(url = "{{UNSET_HOST}}/v1/orders")
            val missingRes = ApiRequestEngine.execute(missingVarEp, env)
            assertEquals(0, missingRes.updatedEndpoint.lastStatusCode)
            assertTrue(missingRes.updatedEndpoint.lastResponseBody!!.contains("UNSET_HOST"))

            val badSchemeEp = withAuth.copy(url = "ftp://example.com/file")
            val badSchemeRes = ApiRequestEngine.execute(badSchemeEp, env)
            assertEquals(0, badSchemeRes.updatedEndpoint.lastStatusCode)
            assertTrue(badSchemeRes.updatedEndpoint.lastResponseBody!!.contains("Invalid URL scheme"))
        }
    }

    @Test
    fun `repository git diffs, discard working file, and agent tool executor work end to end`(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val storage = WorkspaceStorage(context)
        val repo = StudioRepository(db, storage)
        val analyzer = StaticAnalyzer(storage)
        val indexer = ProjectIndexer(storage)
        val executor = AgentToolExecutor(repo, storage, analyzer, indexer)

        try {
            val project = repo.createProject("ShopApp", "Native Store", FrameworkType.KOTLIN_COMPOSE)
            repo.initGit(project.id)

            // Commit 1
            storage.writeFile(project.id, "src/Main.kt", "fun main() { println(\"v1\") }")
            val commit1 = repo.commitProject(project.id, "Initial commit")
            assertEquals(1, commit1.filesChangedCount)

            // Wait 2ms so snapshotDir timestamp is distinct
            Thread.sleep(2)

            // Commit 2 modifies Main.kt and adds Utils.kt
            storage.writeFile(project.id, "src/Main.kt", "fun main() { println(\"v2\") }")
            storage.writeFile(project.id, "src/Utils.kt", "fun helper() = 42")
            val commit2 = repo.commitProject(project.id, "Add utils")
            assertEquals(2, commit2.filesChangedCount)

            val commits = repo.getGitCommits(project.id)
            assertEquals(2, commits.size)
            assertEquals(commit2.id, commits.first().id)
            assertEquals(commit1.id, commits.last().id)

            val commit2Diffs = repo.getCommitDiffs(project.id, commit2)
            assertTrue(commit2Diffs.any { it.path == "src/Main.kt" && it.changeType == "MODIFIED" })
            assertTrue(commit2Diffs.any { it.path == "src/Utils.kt" && it.changeType == "ADDED" })

            // Working tree edits + discard + discardAll
            storage.writeFile(project.id, "src/Main.kt", "fun main() { println(\"dirty\") }")
            storage.writeFile(project.id, "src/Scratch.kt", "val tmp = true")
            assertEquals(2, repo.computeWorkingDiff(project.id).size)

            assertTrue(repo.discardWorkingFile(project.id, "src/Main.kt"))
            assertTrue(storage.readFile(project.id, "src/Main.kt").contains("v2"))
            assertEquals(1, repo.discardAllWorkingFiles(project.id))
            assertTrue(repo.computeWorkingDiff(project.id).isEmpty())

            // Duplicate-line diff detection (e.g., extra closing brace)
            storage.writeFile(project.id, "src/Main.kt", "fun main() { println(\"v2\") }\n}")
            val dupDiff = repo.computeWorkingDiff(project.id).first { it.path == "src/Main.kt" }
            assertTrue(dupDiff.diffLines.any { it.startsWith("+ ") && it.contains("}") })
            assertTrue(repo.discardWorkingFile(project.id, "src/Main.kt"))

            // AgentToolExecutor operations
            val replaceRes = executor.execute(
                projectId = project.id,
                toolName = "replace_code",
                args = JSONObject().apply {
                    put("path", "src/Utils.kt")
                    put("target", "42")
                    put("replacement", "99")
                }
            )
            assertTrue(replaceRes is ToolExecutionResult.Ok)
            assertTrue(storage.readFile(project.id, "src/Utils.kt").contains("99"))

            val lintRes = executor.execute(project.id, "run_linter", JSONObject())
            assertTrue(lintRes.success)

            storage.writeFile(project.id, "package.json", """{"dependencies":{"react":"^18.3.1"}}""")
            val depRes = executor.execute(project.id, "inspect_dependencies", JSONObject())
            assertTrue(depRes is ToolExecutionResult.Ok && depRes.payload.contains("react"))

            val patchRes = executor.execute(
                projectId = project.id,
                toolName = "apply_patch",
                args = JSONObject().apply {
                    put("path", "src/Utils.kt")
                    put("target", "99")
                    put("replacement", "123")
                }
            )
            assertTrue(patchRes is ToolExecutionResult.Ok)
            assertTrue(storage.readFile(project.id, "src/Utils.kt").contains("123"))

            val needsApproval = executor.execute(
                projectId = project.id,
                toolName = "delete_file",
                args = JSONObject().apply { put("path", "src/Utils.kt") },
                requireApprovalForDestructive = true
            )
            assertTrue(needsApproval is ToolExecutionResult.NeedsApproval)

            val deleted = executor.execute(
                projectId = project.id,
                toolName = "delete_file",
                args = JSONObject().apply { put("path", "src/Utils.kt") },
                requireApprovalForDestructive = false
            )
            assertTrue(deleted is ToolExecutionResult.Ok)

            storage.deleteProjectWorkspace(project.id)
        } finally {
            db.close()
        }
    }

    @Test
    fun `unified workspace tabs switch cleanly and preserve editor and terminal state`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val container = AppContainer(context)
        val projectId = runBlocking {
            val proj = container.repository.createProject(
                name = "WorkspaceCujApp",
                description = "UI Verification",
                framework = FrameworkType.KOTLIN_COMPOSE
            )
            container.workspaceStorage.writeFile(
                proj.id,
                "app/src/Main.kt",
                "package demo\nfun main() { println(\"hello\") }"
            )
            proj.id
        }

        try {
            composeTestRule.setContent {
                AppBuilderTheme {
                    ProjectWorkspaceScreen(
                        projectId = projectId,
                        initialTab = WorkspaceToolTab.EDITOR,
                        initialFilePath = "app/src/Main.kt",
                        container = container,
                        onBackToChat = {},
                        onOpenProjects = {},
                        onOpenSettings = {},
                        onAskAiInChat = {}
                    )
                }
            }

            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("code_editor_textfield").assertIsDisplayed()

            // Switch to Terminal and run pwd + format commands
            composeTestRule.onNodeWithTag("workspace_tab_terminal").performClick()
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("terminal_command_input").performTextInput("pwd")
            composeTestRule.onNodeWithTag("terminal_run_button").performClick()
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText("$ pwd", substring = true).assertIsDisplayed()

            composeTestRule.onNodeWithTag("terminal_command_input").performTextInput("format app/src/Main.kt")
            composeTestRule.onNodeWithTag("terminal_run_button").performClick()
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText("Formatted app/src/Main.kt", substring = true).assertIsDisplayed()

            // Visit Files, Preview, API, Git tabs
            composeTestRule.onNodeWithTag("workspace_tab_files").performClick()
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("fm_search_input").assertIsDisplayed()

            composeTestRule.onNodeWithTag("workspace_tab_preview").performClick()
            composeTestRule.waitForIdle()

            composeTestRule.onNodeWithTag("workspace_tab_api").performClick()
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("import_curl_button").assertIsDisplayed()

            composeTestRule.onNodeWithTag("workspace_tab_git").performClick()
            composeTestRule.waitForIdle()

            // Return to Terminal and verify command history output survived tab switches
            composeTestRule.onNodeWithTag("workspace_tab_terminal").performClick()
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText("Formatted app/src/Main.kt", substring = true).assertIsDisplayed()

            // Return to Editor and verify editor tab survived
            composeTestRule.onNodeWithTag("workspace_tab_editor").performClick()
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("code_editor_textfield").assertIsDisplayed()

            // Switch to Git tab, create a commit snapshot, verify commit button works
            composeTestRule.onNodeWithTag("workspace_tab_git").performClick()
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("git_commit_button").assertIsDisplayed()
            composeTestRule.onNodeWithTag("git_commit_button").performClick()
            composeTestRule.waitUntil(timeoutMillis = 3_000) {
                runBlocking { container.repository.getGitCommits(projectId).isNotEmpty() }
            }
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("git_list")
                .performScrollToNode(hasText("Update workspace files"))
            composeTestRule.onNodeWithText("Update workspace files").assertIsDisplayed()
        } finally {
            runBlocking {
                container.workspaceStorage.deleteProjectWorkspace(projectId)
            }
        }
    }

    @Test
    fun `chat screen renders hero, project selector, and all composer controls`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val container = AppContainer(context)
        val store = ViewModelStore()
        val viewModel = ViewModelProvider(
            store,
            ChatViewModel.Factory(
                context = context,
                repository = container.repository,
                settingsPrefs = container.settingsPreferences,
                hardwareMonitor = container.hardwareMonitor,
                aiEngine = container.unifiedAiEngine,
                builderEngine = container.autonomousBuilderEngine
            )
        )[ChatViewModel::class.java]

        try {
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
            composeTestRule.onNodeWithText("AIBuilder Pro").assertIsDisplayed()
            composeTestRule.onNodeWithTag("open_workspace_hub_button").assertIsDisplayed()
            composeTestRule.onNodeWithTag("project_context_selector").assertIsDisplayed()
            composeTestRule.onNodeWithTag("chat_history_button").assertIsDisplayed()
            composeTestRule.onNodeWithTag("chat_settings_button").assertIsDisplayed()
            composeTestRule.onNodeWithTag("chat_message_input").assertIsDisplayed()
            composeTestRule.onNodeWithTag("attach_file_button").assertIsDisplayed()
            composeTestRule.onNodeWithTag("attach_image_button").assertIsDisplayed()
            composeTestRule.onNodeWithTag("voice_input_button").assertIsDisplayed()
            composeTestRule.onNodeWithTag("force_new_build_chip").assertIsDisplayed()
            composeTestRule.onNodeWithTag("send_message_button").assertIsDisplayed()

            assertTrue(viewModel.isBuildOrCreateIntent("Build a todo list"))
            assertTrue(viewModel.isBuildOrCreateIntent("Create a portfolio in React"))
            assertFalse(viewModel.isBuildOrCreateIntent("What is dependency injection?"))

            // Empty state keeps composer compact without expand button
            composeTestRule.onNodeWithTag("toggle_prompt_expand_button").assertDoesNotExist()

            // Entering a prompt expands the input field and reveals expand toggle & line counter
            composeTestRule.onNodeWithTag("chat_message_input")
                .performTextInput("Build an analytics dashboard\nwith charts\nand dark theme")
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("toggle_prompt_expand_button").assertIsDisplayed()
            composeTestRule.onNodeWithTag("toggle_prompt_expand_button").performClick()
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("chat_message_input").assertIsDisplayed()

            viewModel.toggleForceNewBuild()
            assertTrue(viewModel.uiState.value.forceNewBuild)
        } finally {
            store.clear()
        }
    }

    @Test
    fun `settings screen renders collapsed icon rail, expands labels on arrow tap, and displays 8 providers, models, config, api input, test and guide`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val container = AppContainer(context)

        composeTestRule.setContent {
            AppBuilderTheme {
                SettingsScreen(
                    settingsPrefs = container.settingsPreferences,
                    vault = container.keystoreVault,
                    hardwareMonitor = container.hardwareMonitor,
                    aiEngine = container.unifiedAiEngine,
                    offlineEngine = container.liteRtOfflineEngine,
                    repository = container.repository,
                    onBack = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        // Vertical menu opens collapsed (icons only) by default
        composeTestRule.onNodeWithTag("settings_vertical_menu").assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_nav_toggle").assertIsDisplayed()
        composeTestRule.onNodeWithText("Offline AI").assertDoesNotExist()
        composeTestRule.onNodeWithText("Security").assertDoesNotExist()

        // Tap arrow to reveal text + icons
        composeTestRule.onNodeWithTag("settings_nav_toggle").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Offline AI").assertIsDisplayed()
        composeTestRule.onNodeWithText("Device").assertIsDisplayed()
        composeTestRule.onNodeWithText("Security").assertIsDisplayed()

        // All 8 best providers present as block buttons
        assertEquals(8, ProviderGuideCatalog.bestEightProviders.size)
        ProviderGuideCatalog.bestEightProviders.forEach { provider ->
            composeTestRule.onNodeWithTag("settings_cloud_ai_list")
                .performScrollToNode(hasTestTag("provider_block_${provider.id}"))
            composeTestRule.onNodeWithTag("provider_block_${provider.id}").assertIsDisplayed()
        }

        // Fetch all models button, model list, complete model config, API input, Test button & Obtain Guide
        composeTestRule.onNodeWithTag("settings_cloud_ai_list")
            .performScrollToNode(hasTestTag("fetch_all_models_button"))
        composeTestRule.onNodeWithTag("fetch_all_models_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("model_search_input").assertIsDisplayed()
        composeTestRule.onNodeWithTag("models_list").assertIsDisplayed()

        composeTestRule.onNodeWithTag("settings_cloud_ai_list")
            .performScrollToNode(hasTestTag("model_config_section"))
        composeTestRule.onNodeWithTag("model_config_section").assertIsDisplayed()

        composeTestRule.onNodeWithTag("settings_cloud_ai_list")
            .performScrollToNode(hasTestTag("api_key_section"))
        composeTestRule.onNodeWithTag("api_key_input").assertIsDisplayed()
        composeTestRule.onNodeWithTag("test_api_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("api_instructions_button").assertIsDisplayed()

        // Tap Obtain API Guide button and verify complete instructions modal opens
        composeTestRule.onNodeWithTag("api_instructions_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("api_instructions_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithText("Step-by-Step Instructions").assertIsDisplayed()
    }

    @Test
    fun `settings preferences persists and resets complete model configuration`(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val container = AppContainer(context)
        val prefs = container.settingsPreferences

        prefs.saveModelConfiguration(
            temperature = 0.85f,
            maxTokens = 16384,
            topP = 0.88f,
            streamingEnabled = false,
            thinkingEffort = ThinkingEffort.HIGH,
            customSystemPrompt = "Use strict types"
        )
        val saved = prefs.settings.first()
        assertEquals(0.85f, saved.modelTemperature, 0.01f)
        assertEquals(16384, saved.modelMaxTokens)
        assertEquals(0.88f, saved.modelTopP, 0.01f)
        assertFalse(saved.modelStreamingEnabled)
        assertEquals(ThinkingEffort.HIGH, saved.modelThinkingEffort)
        assertEquals("Use strict types", saved.customSystemPrompt)

        prefs.resetModelConfiguration()
        val reset = prefs.settings.first()
        assertEquals(0.2f, reset.modelTemperature, 0.01f)
        assertEquals(8192, reset.modelMaxTokens)
        assertEquals(0.90f, reset.modelTopP, 0.01f)
        assertTrue(reset.modelStreamingEnabled)
        assertEquals(ThinkingEffort.LOW, reset.modelThinkingEffort)
        assertEquals("", reset.customSystemPrompt)
    }

    @Test
    fun `pro loop verifier audits missing files, parses incomplete tasks, and persists loop settings`(): Unit = runBlocking {
        val planned = listOf(
            PlannedFileSpec("app/Main.kt", "Entry", "ui"),
            PlannedFileSpec("app/Tests.kt", "Unit tests", "test")
        )
        val missing = ProLoopVerifier.findMissingPlannedFiles(planned, listOf("app/Main.kt"))
        assertEquals(1, missing.size)
        assertEquals("app/Tests.kt", missing.first().path)

        val incompleteAudit = ProLoopVerifier.parseAuditResponse(
            """
            {
              "completionPercent": 72,
              "isProReady": false,
              "missingFeatures": ["Missing offline cache"],
              "brokenIssues": ["Unresolved import in Main.kt"],
              "filesToCreateOrUpdate": [
                {"path": "app/Cache.kt", "purpose": "Implement persistent cache", "category": "core"}
              ]
            }
            """.trimIndent()
        )
        assertEquals(72, incompleteAudit.completionPercent)
        assertFalse(incompleteAudit.isProReady)
        assertEquals(1, incompleteAudit.filesToFixOrAdd.size)
        assertEquals("app/Cache.kt", incompleteAudit.filesToFixOrAdd.first().path)

        val completeAudit = ProLoopVerifier.parseAuditResponse(
            """
            {"completionPercent": 100, "isProReady": true, "missingFeatures": [], "brokenIssues": [], "filesToCreateOrUpdate": []}
            """.trimIndent()
        )
        assertEquals(100, completeAudit.completionPercent)
        assertTrue(completeAudit.isProReady)
        assertTrue(completeAudit.filesToFixOrAdd.isEmpty())

        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = AppContainer(context).settingsPreferences
        prefs.setLoopGenerationEnabled(true)
        prefs.setLoopMaxIterations(6)
        val updated = prefs.settings.first()
        assertTrue(updated.loopGenerationEnabled)
        assertEquals(6, updated.loopMaxIterations)
        prefs.setLoopGenerationEnabled(false)
    }

    @Test
    fun `settings screen toggles loop generation and displays max auto-verification passes`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val container = AppContainer(context)
        runBlocking(kotlinx.coroutines.Dispatchers.IO) {
            container.settingsPreferences.setLoopGenerationEnabled(false)
        }

        composeTestRule.setContent {
            AppBuilderTheme {
                SettingsScreen(
                    settingsPrefs = container.settingsPreferences,
                    vault = container.keystoreVault,
                    hardwareMonitor = container.hardwareMonitor,
                    aiEngine = container.unifiedAiEngine,
                    offlineEngine = container.liteRtOfflineEngine,
                    repository = container.repository,
                    onBack = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("settings_cloud_ai_list")
            .performScrollToNode(hasTestTag("loop_generation_card"))
        composeTestRule.onNodeWithTag("loop_generation_switch").assertIsDisplayed()
        composeTestRule.onNodeWithTag("loop_generation_switch").performClick()

        composeTestRule.waitUntil(timeoutMillis = 3_000) {
            composeTestRule.onAllNodes(hasTestTag("loop_passes_6")).fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithTag("settings_cloud_ai_list")
            .performScrollToNode(hasTestTag("loop_passes_6"))
        composeTestRule.onNodeWithTag("loop_passes_6").assertIsDisplayed()
        composeTestRule.onNodeWithTag("loop_passes_6").performClick()

        val persisted = runBlocking(kotlinx.coroutines.Dispatchers.IO) {
            kotlinx.coroutines.withTimeout(3_000) {
                container.settingsPreferences.settings.first {
                    it.loopGenerationEnabled && it.loopMaxIterations == 6
                }
            }
        }
        assertTrue(persisted.loopGenerationEnabled)
        assertEquals(6, persisted.loopMaxIterations)
        runBlocking(kotlinx.coroutines.Dispatchers.IO) {
            container.settingsPreferences.setLoopGenerationEnabled(false)
        }
    }

    @Test
    fun `dynamic framework templates toggle defaults on and persists changes in settings`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val container = AppContainer(context)
        runBlocking(kotlinx.coroutines.Dispatchers.IO) {
            container.settingsPreferences.setDynamicFrameworkTemplatesEnabled(true)
        }

        val initial = runBlocking(kotlinx.coroutines.Dispatchers.IO) {
            container.settingsPreferences.settings.first()
        }
        assertTrue(initial.dynamicFrameworkTemplatesEnabled)

        composeTestRule.setContent {
            AppBuilderTheme {
                SettingsScreen(
                    settingsPrefs = container.settingsPreferences,
                    vault = container.keystoreVault,
                    hardwareMonitor = container.hardwareMonitor,
                    aiEngine = container.unifiedAiEngine,
                    offlineEngine = container.liteRtOfflineEngine,
                    repository = container.repository,
                    onBack = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("settings_cloud_ai_list")
            .performScrollToNode(hasTestTag("dynamic_framework_templates_card"))
        composeTestRule.onNodeWithTag("dynamic_framework_templates_switch").assertIsDisplayed()
        composeTestRule.onNodeWithTag("dynamic_framework_templates_switch").performClick()

        val disabled = runBlocking(kotlinx.coroutines.Dispatchers.IO) {
            kotlinx.coroutines.withTimeout(3_000) {
                container.settingsPreferences.settings.first { !it.dynamicFrameworkTemplatesEnabled }
            }
        }
        assertFalse(disabled.dynamicFrameworkTemplatesEnabled)
        composeTestRule.waitUntil(timeoutMillis = 3_000) {
            composeTestRule.onAllNodes(hasTestTag("dynamic_framework_templates_switch") and androidx.compose.ui.test.isOff())
                .fetchSemanticsNodes().isNotEmpty()
        }

        composeTestRule.onNodeWithTag("dynamic_framework_templates_switch").performClick()
        val reenabled = runBlocking(kotlinx.coroutines.Dispatchers.IO) {
            kotlinx.coroutines.withTimeout(3_000) {
                container.settingsPreferences.settings.first { it.dynamicFrameworkTemplatesEnabled }
            }
        }
        assertTrue(reenabled.dynamicFrameworkTemplatesEnabled)
    }

    @Test
    fun `static analyzer handles kotlin raw strings, js templates, rust lifetimes, and jsx apostrophes cleanly`(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val storage = WorkspaceStorage(context)
        val analyzer = StaticAnalyzer(storage)

        val validKt = """
            val banner = ""${'"'}
                {unclosed brace inside raw string is fine
            ""${'"'}
            fun ok(): Int { return 1 }
        """.trimIndent()
        assertTrue(analyzer.analyzeFileContent("Raw.kt", validKt).none { it.severity == DiagnosticSeverity.ERROR })

        val validRust = """
            pub fn borrow<'a>(input: &'a str) -> &'a str {
                let marker = 'x';
                if marker == 'x' { input } else { "" }
            }
        """.trimIndent()
        assertTrue(analyzer.analyzeFileContent("lib.rs", validRust).none { it.severity == DiagnosticSeverity.ERROR })

        val validTsx = """
            export function Hero({ count }: { count: number }) {
              const title = `Showing ${'$'}{format({ count })} items`;
              return <p>It's ready and isn't broken: {title}</p>;
            }
        """.trimIndent()
        assertTrue(analyzer.analyzeFileContent("Hero.tsx", validTsx).none { it.severity == DiagnosticSeverity.ERROR })
    }

    @Test
    fun `blueprint parser extracts vue components, go handlers, and rust routes`(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val storage = WorkspaceStorage(context)
        val parser = ProjectBlueprintParser(storage)
        val projectId = "test_proj_polyglot_bp"
        storage.deleteProjectWorkspace(projectId)

        storage.writeFile(projectId, "src/Dashboard.vue", "<template><Card><Button>Refresh</Button></Card></template>")
        storage.writeFile(
            projectId,
            "cmd/main.go",
            """
            package main
            func main() {
                http.HandleFunc("/api/health", healthHandler)
                r.POST("/api/orders", createOrder)
            }
            """.trimIndent()
        )
        storage.writeFile(
            projectId,
            "src/routes.rs",
            """
            #[get("/api/metrics")]
            async fn get_metrics() {}
            """.trimIndent()
        )

        val bp = parser.parse(projectId, FrameworkType.GO, diagnosticErrorCount = 0)
        assertTrue(bp.screens.any { it.name == "Dashboard" && "Card" in it.uiPrimitives })
        assertTrue(bp.endpoints.any { it.path == "/api/health" && it.handler == "healthHandler" })
        assertTrue(bp.endpoints.any { it.method == "POST" && it.path == "/api/orders" })
        assertTrue(bp.endpoints.any { it.method == "GET" && it.path == "/api/metrics" && it.handler == "get_metrics" })

        storage.deleteProjectWorkspace(projectId)
    }

    @Test
    fun `chat viewmodel isolates conversations and drafts per project and preserves them across switches`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val storage = WorkspaceStorage(context)
        val repo = StudioRepository(db, storage)
        val container = AppContainer(context)
        val engine = AutonomousBuilderEngine(
            aiEngine = container.unifiedAiEngine,
            repository = repo,
            storage = storage,
            indexer = ProjectIndexer(storage),
            analyzer = StaticAnalyzer(storage)
        )
        val projA = runBlocking(Dispatchers.IO) {
            repo.createProject("AlphaApp", "First project", FrameworkType.KOTLIN_COMPOSE)
        }
        val projB = runBlocking(Dispatchers.IO) {
            repo.createProject("BetaWeb", "Second project", FrameworkType.REACT)
        }
        val store = ViewModelStore()

        try {
            val viewModel = ViewModelProvider(
                store,
                ChatViewModel.Factory(
                    context = context,
                    repository = repo,
                    settingsPrefs = container.settingsPreferences,
                    hardwareMonitor = container.hardwareMonitor,
                    aiEngine = container.unifiedAiEngine,
                    builderEngine = engine
                )
            )[ChatViewModel::class.java]
            Shadows.shadowOf(Looper.getMainLooper()).idle()

            // Switch to Project A -> independent conversation & draft
            viewModel.selectActiveProject(projA.id)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            val convA = viewModel.uiState.value.conversationId
            assertEquals(projA.id, viewModel.uiState.value.contextProjectId)
            viewModel.onInputChanged("Draft for Alpha")
            runBlocking(Dispatchers.IO) {
                repo.saveMessage(
                    projectId = projA.id,
                    conversationId = convA,
                    role = "user",
                    content = "Build Alpha authentication"
                )
            }

            // Switch to Project B -> completely different conversation & clean draft
            viewModel.selectActiveProject(projB.id)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            val convB = viewModel.uiState.value.conversationId
            assertEquals(projB.id, viewModel.uiState.value.contextProjectId)
            assertFalse(convA == convB)
            assertEquals("", viewModel.uiState.value.inputText)
            viewModel.onInputChanged("Draft for Beta")
            runBlocking(Dispatchers.IO) {
                repo.saveMessage(
                    projectId = projB.id,
                    conversationId = convB,
                    role = "user",
                    content = "Build Beta pricing table"
                )
            }

            val msgsInB = runBlocking(Dispatchers.IO) { repo.observeMessages(convB).first() }
            assertEquals(1, msgsInB.size)
            assertEquals("Build Beta pricing table", msgsInB.first().content)

            // Switch to Autonomous Mode -> independent context, empty draft
            viewModel.selectActiveProject(null, startFreshIfNull = true)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            val convAuto = viewModel.uiState.value.conversationId
            assertEquals(null, viewModel.uiState.value.contextProjectId)
            assertFalse(convAuto == convA || convAuto == convB)
            assertEquals("", viewModel.uiState.value.inputText)

            // Switch back to Project A -> restores convA and Alpha's draft untouched
            viewModel.selectActiveProject(projA.id)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertEquals(convA, viewModel.uiState.value.conversationId)
            assertEquals("Draft for Alpha", viewModel.uiState.value.inputText)
            val msgsInA = runBlocking(Dispatchers.IO) { repo.observeMessages(convA).first() }
            assertEquals(1, msgsInA.size)
            assertEquals("Build Alpha authentication", msgsInA.first().content)

            // Starting a second thread inside Project A stays scoped to Project A
            viewModel.startNewConversation(clearProjectContext = false)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            val convA2 = viewModel.uiState.value.conversationId
            assertEquals(projA.id, viewModel.uiState.value.contextProjectId)
            assertFalse(convA2 == convA)
        } finally {
            store.clear()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            runBlocking(Dispatchers.IO) {
                container.settingsPreferences.setActiveProjectId(null)
                repo.deleteProject(projA.id)
                repo.deleteProject(projB.id)
            }
            db.close()
        }
    }

    @Test
    fun `repository deleteProject and builder sessions maintain strict project isolation`(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val storage = WorkspaceStorage(context)
        val repo = StudioRepository(db, storage)
        val container = AppContainer(context)

        try {
            val projA = repo.createProject("IsoOne", "First", FrameworkType.KOTLIN_COMPOSE)
            val projB = repo.createProject("IsoTwo", "Second", FrameworkType.NODE_EXPRESS)

            repo.saveMessage(projectId = projA.id, conversationId = "conv_iso_a", role = "user", content = "Hello A")
            repo.saveMessage(projectId = projB.id, conversationId = "conv_iso_b", role = "user", content = "Hello B")
            repo.upsertEndpoint(ApiEndpointEntity(id = "ep_a", projectId = projA.id, name = "GetA", method = "GET", url = "https://a.test"))
            repo.upsertEndpoint(ApiEndpointEntity(id = "ep_b", projectId = projB.id, name = "GetB", method = "GET", url = "https://b.test"))
            repo.upsertEnvVar(EnvVariableEntity(id = "env_a", projectId = projA.id, environment = "Development", varKey = "KEY_A", varValue = "1"))
            repo.upsertEnvVar(EnvVariableEntity(id = "env_b", projectId = projB.id, environment = "Development", varKey = "KEY_B", varValue = "2"))
            storage.writeFile(projA.id, "src/A.kt", "val a = 1")
            storage.writeFile(projB.id, "src/b.js", "const b = 2;")

            // Delete Project A -> purges A completely while leaving B intact
            repo.deleteProject(projA.id)
            assertTrue(repo.getConversationMessages("conv_iso_a").isEmpty())
            assertTrue(repo.observeEndpoints(projA.id).first().isEmpty())
            assertTrue(repo.observeEnvVars(projA.id).first().isEmpty())
            assertTrue(storage.listSourcePaths(projA.id).isEmpty())

            assertEquals(1, repo.getConversationMessages("conv_iso_b").size)
            assertEquals(1, repo.observeEndpoints(projB.id).first().size)
            assertEquals(1, repo.observeEnvVars(projB.id).first().size)
            assertTrue(storage.readFile(projB.id, "src/b.js").contains("const b = 2;"))

            // AutonomousBuilderEngine session key isolation
            val engine = AutonomousBuilderEngine(
                aiEngine = container.unifiedAiEngine,
                repository = repo,
                storage = storage,
                indexer = ProjectIndexer(storage),
                analyzer = StaticAnalyzer(storage)
            )
            // Seed two independent sessions via pause/cancel API behavior check
            val emptyProgress = engine.progressForKey("unknown_session")
            assertEquals(GenerationStatus.IDLE, emptyProgress.status)
            assertEquals("conv_123", engine.resolveSessionKeyFor(null, "conv_123"))
            assertEquals(projB.id, engine.resolveSessionKeyFor(projB.id, "conv_123"))

            repo.deleteProject(projB.id)
        } finally {
            db.close()
        }
    }

    @Test
    fun `pro code quality validator catches broken relative imports, stubs, package mismatches, and scores clean builds`() {
        val sanitized = ProCodeQualityValidator.sanitizeGeneratedFile(
            path = "src/App.kt",
            rawContent = "```kotlin\npackage com.app\nfun main() {}\n```"
        )
        assertFalse(sanitized.contains("```"))
        assertTrue(sanitized.startsWith("package com.app"))

        val brokenFiles = mapOf(
            "src/App.tsx" to "import { MissingWidget } from './widgets/Missing';\nexport const App = () => <MissingWidget />;",
            "src/service.ts" to "export function fetchOrders() { throw new NotImplementedError('todo'); }\nconst key = process.env.STRIPE_SECRET;",
            "app/src/main/java/com/wrong/Pkg.kt" to "package com.other.pkg\nclass Pkg"
        )
        val brokenReport = ProCodeQualityValidator.inspectFiles(brokenFiles, FrameworkType.REACT, emptyList())
        assertTrue(brokenReport.extraDiagnostics.any { it.rule == "cross-file-import" && it.severity == DiagnosticSeverity.ERROR })
        assertTrue(brokenReport.extraDiagnostics.any { it.rule == "unimplemented-stub" && it.severity == DiagnosticSeverity.ERROR })
        assertTrue(brokenReport.extraDiagnostics.any { it.rule == "package-path-mismatch" && it.severity == DiagnosticSeverity.WARNING })
        assertTrue("STRIPE_SECRET" in brokenReport.missingEnvKeysInExample)
        assertTrue(brokenReport.score < 75)

        val cleanFiles = mapOf(
            "package.json" to """{"name":"pro-app","scripts":{"test":"vitest"},"dependencies":{"react":"^18.2.0"}}""",
            "README.md" to "# Pro App",
            ".github/workflows/ci.yml" to "name: CI",
            ".env.example" to "API_BASE_URL=https://api.example.com\n",
            "src/api/client.ts" to "export const baseUrl = import.meta.env.API_BASE_URL;\nexport function getItems() { return []; }",
            "src/App.tsx" to "import { getItems } from './api/client';\nexport function App() { return getItems().length; }",
            "src/App.test.tsx" to "import { App } from './App';\nexport const ok = !!App;"
        )
        val cleanReport = ProCodeQualityValidator.inspectFiles(cleanFiles, FrameworkType.REACT, emptyList())
        assertTrue(cleanReport.extraDiagnostics.isEmpty())
        assertTrue(cleanReport.hasTests)
        assertTrue(cleanReport.missingEnvKeysInExample.isEmpty())
        assertTrue(cleanReport.score >= 95)
        assertEquals("Production Ready", cleanReport.label)
    }

    @Test
    fun `scaffolder parses delete directives, indexer summarizes polyglot symbols, and analyzer flags GlobalScope`(): Unit = runBlocking {
        val response = """
            <file path="src/NewScreen.kt">
            package com.app
            class NewScreen
            </file>
            <delete path="src/LegacyScreen.kt" />
            <delete path="src/OldHelper.kt"></delete>
        """.trimIndent()
        val files = ProjectScaffolder.parseFileBlocks(response)
        val deletes = ProjectScaffolder.parseDeletePaths(response)
        assertEquals(1, files.size)
        assertEquals(listOf("src/LegacyScreen.kt", "src/OldHelper.kt"), deletes)
        assertTrue(ProjectScaffolder.proGuidelinesFor(FrameworkType.KOTLIN_COMPOSE).contains("enableEdgeToEdge"))

        val context = ApplicationProvider.getApplicationContext<Context>()
        val storage = WorkspaceStorage(context)
        val analyzer = StaticAnalyzer(storage)
        val indexer = ProjectIndexer(storage)
        val projectId = "test_proj_symbols_pro"
        storage.deleteProjectWorkspace(projectId)

        storage.writeFile(projectId, "src/User.kt", "class UserRepo {\n    suspend fun loadUsers() {}\n}")
        storage.writeFile(projectId, "cmd/main.go", "func handleHealth() {}")
        storage.writeFile(projectId, "src/Bad.kt", "fun fire() { GlobalScope.launch {} }")

        val symbols = indexer.extractSymbols(projectId)
        val summary = indexer.buildSymbolMapSummary(symbols)
        assertTrue(summary.contains("UserRepo"))
        assertTrue(summary.contains("loadUsers"))
        assertTrue(summary.contains("handleHealth"))

        val diags = analyzer.analyzeProject(projectId)
        assertTrue(diags.any { it.rule == "kotlin-global-scope" && it.severity == DiagnosticSeverity.WARNING })

        storage.deleteProjectWorkspace(projectId)
    }

    @Test
    fun `live build progress card shows quality badge and opens tapped generated file`() {
        var openedPath: String? = null
        val progress = BuildProgressState(
            sessionId = "sess_quality_1",
            projectId = "proj_q_1",
            projectName = "Commerce Pro",
            currentOperation = "Build complete — 8 files created",
            progressPercent = 100,
            status = GenerationStatus.COMPLETED,
            filesCreated = 8,
            totalFiles = 8,
            qualityScore = 96,
            qualityLabel = "Production Ready",
            generatedFilePaths = listOf("app/build.gradle.kts", "app/src/MainActivity.kt"),
            isProEdition = true
        )

        composeTestRule.setContent {
            AppBuilderTheme {
                androidx.compose.foundation.layout.Box(
                    modifier = Modifier.verticalScroll(rememberScrollState())
                ) {
                    LiveBuildProgressCard(
                        progress = progress,
                        onOpenDiagnostic = { path, _ -> openedPath = path }
                    )
                }
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("progress_quality_badge").assertIsDisplayed()
        composeTestRule.onNodeWithText("Quality 96/100 • Production Ready").assertIsDisplayed()

        // Expand card to reveal generated file chips and tap MainActivity.kt
        composeTestRule.onNodeWithTag("progress_expand_toggle").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("MainActivity.kt").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("MainActivity.kt").performClick()
        assertEquals("app/src/MainActivity.kt", openedPath)
    }

    @Test
    fun `terminal screen executes quality, lint, and blueprint commands with cross-file and symbol reporting`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val storage = WorkspaceStorage(context)
        val repo = StudioRepository(db, storage)
        val analyzer = StaticAnalyzer(storage)
        val indexer = ProjectIndexer(storage)
        val toolExecutor = AgentToolExecutor(repo, storage, analyzer, indexer)
        val container = AppContainer(context)

        val proj = runBlocking(Dispatchers.IO) {
            repo.createProject("TerminalPro", "Terminal audit test", FrameworkType.KOTLIN_COMPOSE).also { p ->
                storage.writeFile(
                    p.id,
                    "app/src/HomeScreen.kt",
                    "package com.app\nimport kotlinx.coroutines.GlobalScope\n@Composable fun DemoScreen() { GlobalScope.launch {} }"
                )
                storage.writeFile(
                    p.id,
                    "src/App.tsx",
                    "import { MissingWidget } from './widgets/Missing';\nexport const App = () => <MissingWidget />;"
                )
                storage.writeFile(p.id, "README.md", "# Terminal Pro")
            }
        }

        try {
            composeTestRule.setContent {
                AppBuilderTheme {
                    com.example.feature.terminal.TerminalScreen(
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

            // Run 'quality' command
            composeTestRule.onNodeWithTag("terminal_command_input").performTextInput("quality")
            composeTestRule.onNodeWithTag("terminal_run_button").performClick()
            composeTestRule.waitUntil(timeoutMillis = 5_000) {
                composeTestRule.onAllNodes(hasText("Pro Quality Report", substring = true))
                    .fetchSemanticsNodes().isNotEmpty()
            }

            // Run 'lint' command
            composeTestRule.onNodeWithTag("terminal_command_input").performTextInput("lint")
            composeTestRule.onNodeWithTag("terminal_run_button").performClick()
            composeTestRule.waitUntil(timeoutMillis = 5_000) {
                composeTestRule.onAllNodes(hasText("Pro Readiness Score:", substring = true))
                    .fetchSemanticsNodes().isNotEmpty() &&
                    composeTestRule.onAllNodes(hasText("GlobalScope", substring = true))
                        .fetchSemanticsNodes().isNotEmpty()
            }

            // Run 'blueprint' command
            composeTestRule.onNodeWithTag("terminal_command_input").performTextInput("blueprint")
            composeTestRule.onNodeWithTag("terminal_run_button").performClick()
            composeTestRule.waitUntil(timeoutMillis = 5_000) {
                composeTestRule.onAllNodes(hasText("DemoScreen", substring = true))
                    .fetchSemanticsNodes().isNotEmpty()
            }
        } finally {
            runBlocking(Dispatchers.IO) {
                repo.deleteProject(proj.id)
            }
            db.close()
        }
    }

    @Test
    fun `preview screen Build and Checks tab displays Pro Quality Readiness card and cross-file diagnostics`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val storage = WorkspaceStorage(context)
        val repo = StudioRepository(db, storage)
        val analyzer = StaticAnalyzer(storage)
        val blueprintParser = ProjectBlueprintParser(storage)
        val container = AppContainer(context)

        val proj = runBlocking(Dispatchers.IO) {
            repo.createProject("PreviewPro", "Preview quality test", FrameworkType.KOTLIN_COMPOSE).also { p ->
                storage.writeFile(p.id, "app/src/CatalogScreen.kt", "package com.app\n@Composable fun CatalogScreen() {}")
                storage.writeFile(
                    p.id,
                    "src/widget.ts",
                    "export function run() { throw new NotImplementedError('todo'); }\nconst key = process.env.BILLING_KEY;"
                )
                storage.writeFile(p.id, "README.md", "# Preview Pro")
            }
        }

        try {
            composeTestRule.setContent {
                AppBuilderTheme {
                    com.example.feature.preview.PreviewScreen(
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
            composeTestRule.waitUntil(timeoutMillis = 5_000) {
                composeTestRule.onAllNodes(hasTestTag("preview_quality_card"))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            composeTestRule.onNodeWithText("Pro Quality Readiness").assertIsDisplayed()
            composeTestRule.onNodeWithText("Tests: Missing · README: Present", substring = true).assertIsDisplayed()
            composeTestRule.onNodeWithText("BILLING_KEY", substring = true).assertIsDisplayed()
        } finally {
            composeTestRule.waitForIdle()
            runBlocking(Dispatchers.IO) {
                storage.deleteProjectWorkspace(proj.id)
            }
            db.close()
        }
    }

    @Test
    fun `chat view model retryLastPrompt falls back to persisted user message after reload`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val storage = WorkspaceStorage(context)
        val repo = StudioRepository(db, storage)
        val container = AppContainer(context)
        val store = ViewModelStore()

        val proj = runBlocking(Dispatchers.IO) {
            repo.createProject("RetryProj", "Retry fallback test", FrameworkType.KOTLIN_COMPOSE).also { p ->
                repo.saveMessage(
                    projectId = p.id,
                    conversationId = "conv_retry_1",
                    role = "user",
                    content = "Add offline caching to products list"
                )
            }
        }

        try {
            val engine = AutonomousBuilderEngine(
                aiEngine = container.unifiedAiEngine,
                repository = repo,
                storage = storage,
                indexer = ProjectIndexer(storage),
                analyzer = StaticAnalyzer(storage)
            )
            val viewModel = ViewModelProvider(
                store,
                ChatViewModel.Factory(
                    context = context,
                    repository = repo,
                    settingsPrefs = container.settingsPreferences,
                    hardwareMonitor = container.hardwareMonitor,
                    aiEngine = container.unifiedAiEngine,
                    builderEngine = engine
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

            viewModel.selectActiveProject(proj.id)
            composeTestRule.waitUntil(timeoutMillis = 5_000) {
                composeTestRule.onAllNodes(hasText("Add offline caching to products list", substring = true))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            // lastUserPrompt is null prior to sending in this session
            assertEquals(null, viewModel.uiState.value.lastUserPrompt)

            // Retry falls back to the persisted user message
            viewModel.retryLastPrompt()
            assertEquals("Add offline caching to products list", viewModel.uiState.value.lastUserPrompt)
            viewModel.cancelGeneration()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
        } finally {
            store.clear()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            runBlocking(Dispatchers.IO) {
                container.settingsPreferences.setActiveProjectId(null)
                repo.deleteProject(proj.id)
            }
            db.close()
        }
    }

    @Test
    fun `builder engine enforces test and readme plan specs, persists internal meta, and terminal report displays it`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val storage = WorkspaceStorage(context)
        val repo = StudioRepository(db, storage)
        val analyzer = StaticAnalyzer(storage)
        val indexer = ProjectIndexer(storage)
        val toolExecutor = AgentToolExecutor(repo, storage, analyzer, indexer)
        val container = AppContainer(context)

        val engine = AutonomousBuilderEngine(
            aiEngine = container.unifiedAiEngine,
            repository = repo,
            storage = storage,
            indexer = indexer,
            analyzer = analyzer
        )

        // 1. Traversal rejection & flexible <file> attributes
        assertEquals("", ProjectScaffolder.normalizeParsedPath("../../etc/passwd"))
        val attrParsed = ProjectScaffolder.parseFileBlocks(
            """
            <file path="src/Main.kt" mode="create">
            package com.app
            fun run() {}
            </file>
            <file path="../secret.txt">blocked</file>
            """.trimIndent()
        )
        assertEquals(listOf("src/Main.kt"), attrParsed.map { it.first })

        // 2. Plan parser enforces test + README.md specs even if AI omitted them
        val rawPlanJson = """
            {
              "projectName": "ShopPro",
              "description": "Mobile store",
              "frameworkId": "kotlin_compose",
              "files": [
                {"path": "app/src/main/java/com/app/MainActivity.kt", "purpose": "Entry", "category": "ui"},
                {"path": "../../escape.txt", "purpose": "Bad", "category": "core"}
              ]
            }
        """.trimIndent()
        val parsedPlan = engine.parseGenerationPlan(rawPlanJson, "Fallback", FrameworkType.KOTLIN_COMPOSE)
        assertFalse(parsedPlan.files.any { it.path.contains("..") })
        assertTrue(parsedPlan.files.any { it.category == "test" })
        assertTrue(parsedPlan.files.any { it.path.equals("README.md", ignoreCase = true) })

        val proj = runBlocking(Dispatchers.IO) {
            repo.createProject("MetaPro", "Saved meta report test", FrameworkType.KOTLIN_COMPOSE).also { p ->
                engine.savePlanMeta(p.id, "Build MetaPro store", parsedPlan)
                storage.writeInternalMeta(p.id, "report.md", "Created **MetaPro** — Pro Readiness: 98/100 (Production Ready)")
                storage.writeFile(p.id, "app/src/Main.kt", "package com.app\nfun main() {}")
            }
        }

        try {
            // Internal .aibuilder_meta files stay hidden from source listings & reloads cleanly
            val (loadedPrompt, loadedPlan) = runBlocking(Dispatchers.IO) {
                val sources = storage.listSourcePaths(proj.id)
                assertEquals(listOf("app/src/Main.kt"), sources)
                engine.loadPlanMeta(proj)
            }
            assertEquals("Build MetaPro store", loadedPrompt)
            assertTrue(loadedPlan.files.any { it.path == "README.md" })

            composeTestRule.setContent {
                AppBuilderTheme {
                    com.example.feature.terminal.TerminalScreen(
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
            composeTestRule.onNodeWithTag("terminal_command_input").performTextInput("report")
            composeTestRule.onNodeWithTag("terminal_run_button").performClick()
            composeTestRule.waitUntil(timeoutMillis = 5_000) {
                composeTestRule.onAllNodes(hasText("Pro Readiness: 98/100", substring = true))
                    .fetchSemanticsNodes().isNotEmpty()
            }
        } finally {
            runBlocking(Dispatchers.IO) {
                repo.deleteProject(proj.id)
            }
            db.close()
        }
    }

    @Test
    fun `live build progress card exposes Continue and Retry buttons on cancelled build with projectId`() {
        var continued = false
        var retried = false
        val progress = BuildProgressState(
            sessionId = "sess_cancel_1",
            projectId = "proj_cancel_1",
            projectName = "Partial App",
            currentOperation = "Generation cancelled",
            progressPercent = 45,
            status = GenerationStatus.CANCELLED,
            filesCreated = 3,
            totalFiles = 3
        )

        composeTestRule.setContent {
            AppBuilderTheme {
                LiveBuildProgressCard(
                    progress = progress,
                    onContinue = { continued = true },
                    onRetry = { retried = true }
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("progress_continue_button").assertIsDisplayed().performClick()
        composeTestRule.onNodeWithTag("progress_retry_button").assertIsDisplayed().performClick()
        assertTrue(continued)
        assertTrue(retried)
    }

    @Test
    fun `pro code quality validator audits Python relative imports, AndroidManifest, and package json`() {
        val pyFiles = mapOf(
            "app/main.py" to "from .schemas import Item\nfrom .missing_router import broken\n",
            "app/schemas.py" to "class Item: pass\n",
            "package.json" to "{}"
        )
        val pyReport = ProCodeQualityValidator.inspectFiles(pyFiles, FrameworkType.PYTHON_FASTAPI, emptyList())
        assertEquals(1, pyReport.extraDiagnostics.count { it.rule == "cross-file-import" })
        assertTrue(pyReport.extraDiagnostics.any { it.rule == "cross-file-import" && it.message.contains(".missing_router") })
        assertTrue(pyReport.extraDiagnostics.any { it.rule == "manifest-completeness" })

        val androidFiles = mapOf(
            "app/src/main/AndroidManifest.xml" to """<manifest><application><activity android:name=".MainActivity"/></application></manifest>""",
            "app/src/main/java/com/app/NetClient.kt" to "package com.app\nval client = OkHttpClient()"
        )
        val androidReport = ProCodeQualityValidator.inspectFiles(androidFiles, FrameworkType.KOTLIN_COMPOSE, emptyList())
        assertTrue(androidReport.extraDiagnostics.any { it.rule == "android-manifest-exported" })
        assertTrue(androidReport.extraDiagnostics.any { it.rule == "missing-internet-permission" })
    }

    @Test
    fun `chat viewmodel detects continue build intent and code editor surfaces cross-file diagnostics`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val storage = WorkspaceStorage(context)
        val repo = StudioRepository(db, storage)
        val analyzer = StaticAnalyzer(storage)
        val indexer = ProjectIndexer(storage)
        val container = AppContainer(context)
        val store = ViewModelStore()

        val proj = runBlocking(Dispatchers.IO) {
            repo.createProject("EditorDiagPro", "Merged diag test", FrameworkType.PYTHON_FASTAPI).also { p ->
                storage.writeFile(p.id, "app/main.py", "from .nonexistent import handler\n")
            }
        }

        try {
            val engine = AutonomousBuilderEngine(
                aiEngine = container.unifiedAiEngine,
                repository = repo,
                storage = storage,
                indexer = indexer,
                analyzer = analyzer
            )
            val viewModel = ViewModelProvider(
                store,
                ChatViewModel.Factory(
                    context = context,
                    repository = repo,
                    settingsPrefs = container.settingsPreferences,
                    hardwareMonitor = container.hardwareMonitor,
                    aiEngine = container.unifiedAiEngine,
                    builderEngine = engine
                )
            )[ChatViewModel::class.java]

            assertTrue(viewModel.isContinueBuildIntent("continue build"))
            assertTrue(viewModel.isContinueBuildIntent("finish missing files"))
            assertFalse(viewModel.isContinueBuildIntent("add a dark mode toggle and profile screen"))

            var reportedDiagCount = 0
            composeTestRule.setContent {
                AppBuilderTheme {
                    com.example.feature.codeeditor.CodeEditorScreen(
                        projectId = proj.id,
                        initialFilePath = "app/main.py",
                        repository = repo,
                        storage = storage,
                        indexer = indexer,
                        analyzer = analyzer,
                        aiEngine = container.unifiedAiEngine,
                        settingsPrefs = container.settingsPreferences,
                        onDiagnosticsCountChanged = { reportedDiagCount = it },
                        onBack = {},
                        onOpenFileManager = {}
                    )
                }
            }
            composeTestRule.waitUntil(timeoutMillis = 5_000) { reportedDiagCount > 0 }
            composeTestRule.onNodeWithText("Python · 1 issues", substring = true).assertIsDisplayed()
        } finally {
            store.clear()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            runBlocking(Dispatchers.IO) {
                container.settingsPreferences.setActiveProjectId(null)
                repo.deleteProject(proj.id)
            }
            db.close()
        }
    }

    @Test
    fun `pro code quality validator audits Dart imports, HTML, manifests and deterministically auto-fixes Android issues`(): Unit = runBlocking {
        val polyglotFiles = mapOf(
            "lib/main.dart" to "import './screens/missing_home.dart';\nvoid main() {}",
            "pubspec.yaml" to "version: 1.0.0\n",
            "index.html" to "<h1>Hello World</h1>",
            "requirements.txt" to "# TODO add packages\n"
        )
        val polyReport = ProCodeQualityValidator.inspectFiles(polyglotFiles, FrameworkType.FLUTTER, emptyList())
        assertTrue(polyReport.extraDiagnostics.any { it.rule == "cross-file-import" && it.filePath == "lib/main.dart" })
        assertTrue(polyReport.extraDiagnostics.any { it.rule == "html-structure" && it.filePath == "index.html" })
        assertEquals(2, polyReport.extraDiagnostics.count { it.rule == "manifest-completeness" })

        val context = ApplicationProvider.getApplicationContext<Context>()
        val storage = WorkspaceStorage(context)
        val analyzer = StaticAnalyzer(storage)
        val projectId = "test_autofix_android_pro"
        storage.deleteProjectWorkspace(projectId)

        try {
            storage.writeFile(
                projectId,
                "app/src/main/AndroidManifest.xml",
                """<manifest package="com.app"><application><activity android:name=".MainActivity"/></application></manifest>"""
            )
            storage.writeFile(
                projectId,
                "app/src/main/java/com/app/data/NetRepo.kt",
                "package com.wrong.pkg\nclass NetRepo { val client = OkHttpClient(); val key = BuildConfig.MAPS_KEY }"
            )

            val fixed = ProCodeQualityValidator.autoFixDeterministicIssues(
                projectId = projectId,
                framework = FrameworkType.KOTLIN_COMPOSE,
                storage = storage,
                existingDiagnostics = analyzer.analyzeProject(projectId)
            )
            assertTrue("app/src/main/AndroidManifest.xml" in fixed)
            assertTrue("app/src/main/java/com/app/data/NetRepo.kt" in fixed)
            assertTrue(".env.example" in fixed)

            val updatedManifest = storage.readFile(projectId, "app/src/main/AndroidManifest.xml")
            assertTrue(updatedManifest.contains("android.permission.INTERNET"))
            assertTrue(updatedManifest.contains("android:exported=\"true\""))

            val updatedKt = storage.readFile(projectId, "app/src/main/java/com/app/data/NetRepo.kt")
            assertTrue(updatedKt.startsWith("package com.app.data"))

            val afterReport = ProCodeQualityValidator.auditWorkspace(
                projectId = projectId,
                framework = FrameworkType.KOTLIN_COMPOSE,
                storage = storage,
                existingDiagnostics = analyzer.analyzeProject(projectId)
            )
            assertTrue(afterReport.extraDiagnostics.isEmpty())
            assertTrue(afterReport.missingEnvKeysInExample.isEmpty())
        } finally {
            storage.deleteProjectWorkspace(projectId)
        }
    }

    @Test
    fun `preview and terminal surface autofix action and saved build report`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val storage = WorkspaceStorage(context)
        val repo = StudioRepository(db, storage)
        val analyzer = StaticAnalyzer(storage)
        val blueprintParser = ProjectBlueprintParser(storage)
        val container = AppContainer(context)

        val proj = runBlocking(Dispatchers.IO) {
            repo.createProject("AutoFixUiPro", "Auto-fix UI check", FrameworkType.KOTLIN_COMPOSE).also { p ->
                storage.writeFile(
                    p.id,
                    "app/src/main/AndroidManifest.xml",
                    """<manifest><application><activity android:name=".MainActivity"/></application></manifest>"""
                )
                storage.writeFile(
                    p.id,
                    "app/src/main/java/com/app/ApiClient.kt",
                    "package com.app\nval client = OkHttpClient()"
                )
                storage.writeInternalMeta(p.id, "report.md", "Created AutoFixUiPro (Android). Ready for export.")
            }
        }

        val showPreview = androidx.compose.runtime.mutableStateOf(true)
        try {
            composeTestRule.setContent {
                AppBuilderTheme {
                    if (showPreview.value) {
                        com.example.feature.preview.PreviewScreen(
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
            }
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText("Build & Checks").performClick()
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("preview_report_card").assertIsDisplayed()
            composeTestRule.onNodeWithTag("preview_copy_report_button").assertIsDisplayed().performClick()
            composeTestRule.onNodeWithTag("preview_autofix_button").assertIsDisplayed().performClick()
            composeTestRule.waitUntil(timeoutMillis = 5_000) {
                runBlocking(Dispatchers.IO) {
                    storage.readFile(proj.id, "app/src/main/AndroidManifest.xml")
                        .contains("android.permission.INTERNET")
                }
            }
        } finally {
            showPreview.value = false
            composeTestRule.waitForIdle()
            runBlocking(Dispatchers.IO) {
                storage.deleteProjectWorkspace(proj.id)
            }
            db.close()
        }
    }

    @Test
    fun `builder orders test generation after api and ui, validator audits Cargo and go mod, and api generates client snippets`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val storage = WorkspaceStorage(context)
        val repo = StudioRepository(db, storage)
        val container = AppContainer(context)

        try {
            val engine = AutonomousBuilderEngine(
                aiEngine = container.unifiedAiEngine,
                repository = repo,
                storage = storage,
                indexer = ProjectIndexer(storage),
                analyzer = StaticAnalyzer(storage)
            )
            // Even when tests are listed before core/api/ui in JSON plan, partitionOrderedBatches places them last
            val mixedSpecs = listOf(
                PlannedFileSpec("tests/ApiTest.kt", "Tests", "test"),
                PlannedFileSpec("ui/HomeScreen.kt", "UI", "ui"),
                PlannedFileSpec("api/Client.kt", "API", "api"),
                PlannedFileSpec("core/Repo.kt", "Repo", "core"),
                PlannedFileSpec("build.gradle.kts", "Config", "config")
            )
            val ordered = engine.partitionOrderedBatches(mixedSpecs)
            assertEquals(listOf("build.gradle.kts"), ordered.config.map { it.path })
            assertEquals(listOf("core/Repo.kt"), ordered.core.map { it.path })
            assertEquals(listOf("api/Client.kt"), ordered.api.map { it.path })
            assertEquals(listOf("ui/HomeScreen.kt"), ordered.ui.map { it.path })
            assertEquals(listOf("tests/ApiTest.kt"), ordered.test.map { it.path })

            // Cargo.toml, go.mod, and AndroidManifest activity cross-file validation
            val cargoAndGoFiles = mapOf(
                "Cargo.toml" to "[dependencies]\nserde = \"1.0\"",
                "go.mod" to "go 1.22\n"
            )
            val cargoGoReport = ProCodeQualityValidator.inspectFiles(cargoAndGoFiles, FrameworkType.RUST, emptyList())
            assertEquals(2, cargoGoReport.extraDiagnostics.count { it.rule == "manifest-completeness" })

            val activityFiles = mapOf(
                "app/src/main/AndroidManifest.xml" to """<manifest><application><activity android:name=".MainActivity" android:exported="true"/><activity android:name=".MissingDetailActivity" android:exported="false"/></application></manifest>""",
                "app/src/main/java/com/app/MainActivity.kt" to "package com.app\nclass MainActivity"
            )
            val actReport = ProCodeQualityValidator.inspectFiles(activityFiles, FrameworkType.KOTLIN_COMPOSE, emptyList())
            assertEquals(1, actReport.extraDiagnostics.count { it.rule == "missing-manifest-activity" })
            assertTrue(actReport.extraDiagnostics.first { it.rule == "missing-manifest-activity" }.message.contains("MissingDetailActivity"))

            // Multi-language API client snippets
            val ep = ApiEndpointEntity(
                id = "ep_snip",
                projectId = "p1",
                name = "Create Item",
                method = "POST",
                url = "https://api.demo.dev/items",
                authType = "Bearer",
                authValue = "{{API_TOKEN}}",
                body = """{"name":"Widget"}""",
                environment = "Development"
            )
            val ktSnippet = ApiRequestEngine.generateClientSnippet(ep, emptyList(), ClientSnippetLanguage.KOTLIN_OKHTTP)
            assertTrue(ktSnippet.contains("OkHttpClient"))
            assertTrue(ktSnippet.contains("Authorization"))
            assertTrue(ktSnippet.contains(".method(\"POST\""))

            val jsSnippet = ApiRequestEngine.generateClientSnippet(ep, emptyList(), ClientSnippetLanguage.JS_FETCH)
            assertTrue(jsSnippet.contains("await fetch(\"https://api.demo.dev/items\""))
            assertTrue(jsSnippet.contains("method: \"POST\""))

            val pySnippet = ApiRequestEngine.generateClientSnippet(ep, emptyList(), ClientSnippetLanguage.PYTHON_HTTPX)
            assertTrue(pySnippet.contains("import httpx"))
            assertTrue(pySnippet.contains("httpx.post("))
        } finally {
            db.close()
        }
    }

    @Test
    fun `scaffolder sanitizes prompt punctuation, analyzer flags Stripe PEM and SQL risks, and blueprint parses Ktor Laravel Dotnet`(): Unit = runBlocking {
        // 1. Clean project name inference despite quotes/colons & <file name="..."> attribute parsing
        val inferred = ProjectScaffolder.inferProjectName(
            prompt = """Build a "Notes Pro" app: markdown & sync!""",
            framework = FrameworkType.KOTLIN_COMPOSE
        )
        assertFalse(inferred.contains("\""))
        assertFalse(inferred.contains(":"))
        assertTrue(inferred.startsWith("Notes Pro"))

        val nameParsed = ProjectScaffolder.parseFileBlocks(
            """
            <file name="src/App.kt">
            package com.app
            fun main() {}
            </file>
            """.trimIndent()
        )
        assertEquals(listOf("src/App.kt"), nameParsed.map { it.first })

        // 2. Expanded security & SQL interpolation checks
        val context = ApplicationProvider.getApplicationContext<Context>()
        val storage = WorkspaceStorage(context)
        val analyzer = StaticAnalyzer(storage)
        val blueprintParser = ProjectBlueprintParser(storage)
        val projectId = "test_pro_security_polyglot"
        storage.deleteProjectWorkspace(projectId)

        try {
            val stripeDiags = analyzer.analyzeFileContent(
                "src/billing.ts",
                """
                const stripeKey = "sk_live_51TestDummyStripeKey123456";
                const slackToken = "xoxb-1234567890-abcdefghi";
                const pem = "-----BEGIN PRIVATE KEY-----";
                const query = `SELECT * FROM users WHERE email = ${'$'}{email}`;
                """.trimIndent()
            )
            assertEquals(3, stripeDiags.count { it.rule == "security-secret-scan" })
            assertEquals(1, stripeDiags.count { it.rule == "sql-injection-risk" && it.severity == DiagnosticSeverity.WARNING })

            // 3. Ktor, PHP Laravel, and C# ASP.NET endpoint & manifest detection
            storage.writeFile(projectId, "composer.json", """{"name":"acme/api"}""")
            storage.writeFile(
                projectId,
                "src/Routing.kt",
                """
                fun Route.configure() {
                    get("/api/health") { }
                }
                """.trimIndent()
            )
            storage.writeFile(
                projectId,
                "routes/api.php",
                """
                <?php
                Route::post('/api/orders', [OrderController::class, 'store']);
                """.trimIndent()
            )
            storage.writeFile(
                projectId,
                "Program.cs",
                """
                app.MapDelete("/api/items/{id}", () => Results.Ok());
                """.trimIndent()
            )
            val bp = blueprintParser.parse(projectId, FrameworkType.PHP_LARAVEL, diagnosticErrorCount = 0)
            assertTrue(bp.endpoints.any { it.method == "GET" && it.path == "/api/health" })
            assertTrue(bp.endpoints.any { it.method == "POST" && it.path == "/api/orders" })
            assertTrue(bp.endpoints.any { it.method == "DELETE" && it.path == "/api/items/{id}" })
            assertTrue(bp.readinessChecks.first { it.label == "Build Manifest / Config" }.passed)
        } finally {
            storage.deleteProjectWorkspace(projectId)
        }
    }

    @Test
    fun `patch hunks, dependency-graph indexing, HTML script checks, and terminal symbols command work end to end`() {
        // 1. Surgical <patch> blocks & whitespace-tolerant line matching
        val aiPatchReply = """
            Applied targeted edit cleanly.
            <patch path="src/Counter.kt">
            <search>
              fun increment(value: Int): Int {
                  return value + 1
              }
            </search>
            <replace>
                fun increment(value: Int, step: Int = 1): Int {
                    return value + step
                }
            </replace>
            </patch>
            <delete path="src/Legacy.kt" />
        """.trimIndent()
        val patches = ProjectScaffolder.parsePatchBlocks(aiPatchReply)
        assertEquals(1, patches.size)
        val originalSource = """
            package com.app
            class Counter {
                fun increment(value: Int): Int {
                    return value + 1
                }
            }
        """.trimIndent()
        val (patchedSource, appliedCount) = ProjectScaffolder.applyPatchHunks(originalSource, patches)
        assertEquals(1, appliedCount)
        assertTrue(patchedSource.contains("step: Int = 1"))
        assertEquals("Applied targeted edit cleanly.", ProjectScaffolder.stripDirectives(aiPatchReply))

        // 2. HTML missing local asset, trivial test file, composer/csproj audits, Python bare except & unsafe eval
        val webAndDotnetFiles = mapOf(
            "index.html" to """<html><body><script type="module" src="/src/missing_entry.tsx"></script><div>Open</body></html>""",
            "tests/app.test.ts" to "// placeholder empty test",
            "composer.json" to "{}",
            "App.csproj" to "<Project Sdk=\"Microsoft.NET.Sdk\"></Project>"
        )
        val quality = ProCodeQualityValidator.inspectFiles(webAndDotnetFiles, FrameworkType.REACT, emptyList())
        assertTrue(quality.extraDiagnostics.any { it.rule == "cross-file-import" && it.message.contains("/src/missing_entry.tsx") })
        assertTrue(quality.extraDiagnostics.any { it.rule == "trivial-test-file" && it.filePath == "tests/app.test.ts" })
        assertEquals(2, quality.extraDiagnostics.count { it.rule == "manifest-completeness" })

        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val storage = WorkspaceStorage(context)
        val repo = StudioRepository(db, storage)
        val analyzer = StaticAnalyzer(storage)
        val indexer = ProjectIndexer(storage)
        val toolExecutor = AgentToolExecutor(repo, storage, analyzer, indexer)
        val container = AppContainer(context)

        val htmlDiags = analyzer.analyzeFileContent("index.html", webAndDotnetFiles.getValue("index.html"))
        assertTrue(htmlDiags.any { it.rule == "html-tag-balance" && it.severity == DiagnosticSeverity.WARNING })

        val pyDiags = analyzer.analyzeFileContent(
            "app/worker.py",
            """
            import subprocess
            def run(cmd):
                try:
                    return subprocess.run(cmd, shell=True)
                except:
                    return None
            """.trimIndent()
        )
        assertTrue(pyDiags.any { it.rule == "security-unsafe-exec" })
        assertTrue(pyDiags.any { it.rule == "python-bare-except" })

        // 3. 1-hop dependency boost, AgentTool search_symbols & deps, and Terminal 'symbols' command
        val proj = runBlocking(Dispatchers.IO) {
            repo.createProject("GraphPro", "Dependency graph test", FrameworkType.KOTLIN_COMPOSE).also { p ->
                storage.writeFile(p.id, "go.mod", "module demo\nrequire github.com/gin-gonic/gin v1.9.1\n")
                storage.writeFile(
                    p.id,
                    "src/ui/BillingScreen.kt",
                    "package com.app.ui\nclass BillingScreen(private val ledger: InvoiceLedgerRepo)"
                )
                storage.writeFile(
                    p.id,
                    "src/data/InvoiceLedgerRepo.kt",
                    "package com.app.data\nclass InvoiceLedgerRepo { fun totalDue(): Int = 42 }"
                )
                for (i in 1..6) {
                    storage.writeFile(p.id, "src/misc/Filler$i.kt", "package com.app.misc\nclass Filler$i")
                }
            }
        }

        try {
            val (ctxBundle, symbolRes, depsList) = runBlocking(Dispatchers.IO) {
                val bundle = indexer.buildContextForQuery(proj.id, "BillingScreen", com.example.core.common.ResourceProfile.LOW_END)
                val symTool = toolExecutor.execute(proj.id, "search_symbols", org.json.JSONObject().put("query", "InvoiceLedger"))
                val deps = toolExecutor.inspectDependencies(proj.id)
                Triple(bundle, symTool, deps)
            }
            assertTrue(ctxBundle.selectedFiles.any { it.first == "src/data/InvoiceLedgerRepo.kt" })
            assertTrue(symbolRes.success && symbolRes is com.example.core.tools.ToolExecutionResult.Ok)
            assertTrue((symbolRes as com.example.core.tools.ToolExecutionResult.Ok).payload.contains("InvoiceLedgerRepo"))
            assertTrue(depsList.any { it.contains("github.com/gin-gonic/gin") })

            composeTestRule.setContent {
                AppBuilderTheme {
                    com.example.feature.terminal.TerminalScreen(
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
            composeTestRule.onNodeWithTag("terminal_command_input").performTextInput("symbols InvoiceLedger")
            composeTestRule.onNodeWithTag("terminal_run_button").performClick()
            composeTestRule.waitUntil(timeoutMillis = 5_000) {
                composeTestRule.onAllNodes(hasText("InvoiceLedgerRepo", substring = true))
                    .fetchSemanticsNodes().isNotEmpty()
            }
        } finally {
            runBlocking(Dispatchers.IO) { repo.deleteProject(proj.id) }
            db.close()
        }
    }

    @Test
    fun `pro validator detects and autofixes jvm package headers, pypi requirements, and npm deps plus ai assist patch extraction`() {
        // 1. JVM missing package header + auto-fix
        val ktPath = "app/src/main/java/com/demo/app/MainActivity.kt"
        val pyPath = "app/main.py"
        val reqPath = "requirements.txt"
        val tsxPath = "src/App.tsx"
        val pkgJsonPath = "package.json"
        val files = mapOf(
            ktPath to "class MainActivity {\n    fun greet() = \"hi\"\n}\n",
            pyPath to "from fastapi import FastAPI\nimport uvicorn\napp = FastAPI()\n",
            reqPath to "pydantic>=2.0\n",
            tsxPath to "import axios from 'axios'\nexport const App = () => null\n",
            pkgJsonPath to """{"name":"demo","dependencies":{"react":"^18.3.1"}}"""
        )

        val ktReport = ProCodeQualityValidator.inspectFiles(
            mapOf(ktPath to files.getValue(ktPath)),
            FrameworkType.KOTLIN_COMPOSE,
            emptyList()
        )
        assertTrue(ktReport.extraDiagnostics.any { it.rule == "missing-jvm-package" && it.filePath == ktPath })
        assertTrue(ProCodeQualityValidator.hasAutoFixableDiagnostics(emptyList(), ktReport))

        val pyReport = ProCodeQualityValidator.inspectFiles(
            mapOf(pyPath to files.getValue(pyPath), reqPath to files.getValue(reqPath)),
            FrameworkType.PYTHON_FASTAPI,
            emptyList()
        )
        assertTrue(pyReport.extraDiagnostics.any { it.rule == "missing-requirements-dep" && it.message.contains("fastapi") })
        assertTrue(pyReport.extraDiagnostics.any { it.rule == "missing-requirements-dep" && it.message.contains("uvicorn") })
        assertTrue(ProCodeQualityValidator.hasAutoFixableDiagnostics(emptyList(), pyReport))

        val webReport = ProCodeQualityValidator.inspectFiles(
            mapOf(tsxPath to files.getValue(tsxPath), pkgJsonPath to files.getValue(pkgJsonPath)),
            FrameworkType.REACT,
            emptyList()
        )
        assertTrue(webReport.extraDiagnostics.any { it.rule == "missing-package-dep" && it.message.contains("axios") })

        val context = ApplicationProvider.getApplicationContext<Context>()
        val storage = WorkspaceStorage(context)
        val combinedReport = ProCodeQualityValidator.inspectFiles(files, FrameworkType.PYTHON_FASTAPI, emptyList())
        val fixProjectId = "test_autofix_jvm_py"
        try {
            runBlocking(Dispatchers.IO) {
                storage.deleteProjectWorkspace(fixProjectId)
                files.forEach { (p, content) -> storage.writeFile(fixProjectId, p, content) }
                val fixed = ProCodeQualityValidator.autoFixDeterministicIssues(
                    projectId = fixProjectId,
                    framework = FrameworkType.PYTHON_FASTAPI,
                    storage = storage,
                    existingDiagnostics = combinedReport.extraDiagnostics
                )
                assertTrue(fixed.contains(ktPath))
                assertTrue(fixed.contains(reqPath))
                val updatedKt = storage.readFile(fixProjectId, ktPath)
                assertTrue(updatedKt.startsWith("package com.demo.app"))
                val updatedReq = storage.readFile(fixProjectId, reqPath)
                assertTrue(updatedReq.contains("fastapi"))
                assertTrue(updatedReq.contains("uvicorn"))
            }
        } finally {
            runBlocking(Dispatchers.IO) { storage.deleteProjectWorkspace(fixProjectId) }
        }

        // 2. AiEditorAssistSheet extractGeneratedCode handles <patch> against originalContent + <file> + markdown fences
        val orig = "class Calc {\n    fun add(a: Int, b: Int): Int = a + b\n}"
        val patchReply = """
            <patch path="Calc.kt">
            <search>
                fun add(a: Int, b: Int): Int = a + b
            </search>
            <replace>
                fun add(a: Int, b: Int): Int = (a + b)
            </replace>
            </patch>
        """.trimIndent()
        val extractedPatch = extractGeneratedCode(patchReply, orig)
        assertNotNull(extractedPatch)
        assertTrue(extractedPatch!!.contains("(a + b)"))

        val fileReply = "<file path=\"Calc.kt\">\npackage demo\nclass Calc\n</file>"
        assertEquals("package demo\nclass Calc", extractGeneratedCode(fileReply, orig))

        val fenceReply = "Here is the update:\n```kotlin\nval x = 42\n```"
        assertEquals("val x = 42", extractGeneratedCode(fenceReply, orig))
    }

    @Test
    fun `builder honors preferredFramework, applies surgical patches in modifications, and chat stack selector updates ui state`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        cm.activeNetwork?.let { net ->
            cm.getNetworkCapabilities(net)?.let { caps ->
                Shadows.shadowOf(caps).addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
            }
        }
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val storage = WorkspaceStorage(context)
        val repo = StudioRepository(db, storage)
        val container = AppContainer(context)
        val analyzer = StaticAnalyzer(storage)
        val indexer = ProjectIndexer(storage)
        val hardwareMonitor = com.example.core.common.HardwareMonitor(context)

        val fakeAdapter = object : AiProviderAdapter {
            override val providerType: AiProviderType = AiProviderType.FIREBASE_GEMINI
            override suspend fun discoverModels(apiKey: String): Result<List<DiscoveredModel>> = Result.success(emptyList())
            override fun streamGenerate(request: AiRequest, apiKey: String): Flow<AiStreamEvent> {
                val reply = when {
                    request.jsonMode -> """
                        {
                          "projectName": "LedgerApi",
                          "description": "FastAPI ledger service",
                          "dependencies": ["fastapi", "uvicorn"],
                          "files": [
                            {"path": "requirements.txt", "purpose": "Dependencies", "phase": "config"},
                            {"path": "app/main.py", "purpose": "FastAPI entrypoint", "phase": "api"},
                            {"path": "tests/test_main.py", "purpose": "API tests", "phase": "test"},
                            {"path": "README.md", "purpose": "Documentation", "phase": "config"}
                          ]
                        }
                    """.trimIndent()
                    request.systemInstruction.contains("modifying project") -> """
                        Applied surgical patch and cleaned legacy file.
                        <patch path="app/main.py">
                        <search>
                        def health():
                            return {"ok": True}
                        </search>
                        <replace>
                        def health():
                            return {"ok": True, "version": "2.0"}
                        </replace>
                        </patch>
                        <delete path="app/legacy.py" />
                    """.trimIndent()
                    else -> """
                        <file path="requirements.txt">
                        fastapi==0.115.0
                        uvicorn==0.30.0
                        </file>
                        <file path="app/main.py">
                        from fastapi import FastAPI
                        app = FastAPI()

                        @app.get("/health")
                        def health():
                            return {"ok": True}
                        </file>
                        <file path="tests/test_main.py">
                        def test_health():
                            assert True
                        </file>
                        <file path="README.md">
                        # LedgerApi
                        </file>
                    """.trimIndent()
                }
                return flowOf(
                    AiStreamEvent.Delta(reply),
                    AiStreamEvent.Completed(
                        fullText = reply,
                        promptTokens = 40,
                        completionTokens = 80,
                        modelUsed = "fake-pro",
                        providerUsed = AiProviderType.FIREBASE_GEMINI
                    )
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
        val engine = AutonomousBuilderEngine(
            aiEngine = fakeAiEngine,
            repository = repo,
            storage = storage,
            indexer = indexer,
            analyzer = analyzer
        )
        val store = ViewModelStore()
        var createdProjId: String? = null

        try {
            // 1. Ambiguous prompt with non-Android preferredFramework coerces strictly to native Android (KOTLIN_COMPOSE)
            val createResult = runBlocking(Dispatchers.IO) {
                engine.runAutonomousCreate(
                    userPrompt = "Create a simple ledger service",
                    attachmentContext = "",
                    images = emptyList(),
                    provider = AiProviderType.FIREBASE_GEMINI,
                    modelId = "fake-pro",
                    profile = com.example.core.common.ResourceProfile.BALANCED,
                    autoFallback = false,
                    remoteBuildUrl = "",
                    loopGenerationEnabled = false,
                    sessionKey = "test_pref_fw",
                    preferredFramework = FrameworkType.PYTHON_FASTAPI,
                    onStreamSummary = {}
                )
            }
            assertTrue(createResult.isSuccess)
            val (createdProj, _) = createResult.getOrThrow()
            createdProjId = createdProj.id
            assertEquals(FrameworkType.KOTLIN_COMPOSE.id, createdProj.frameworkId)
            val initialMain = runBlocking(Dispatchers.IO) { storage.readFile(createdProj.id, "app/main.py") }
            assertTrue(initialMain.contains("FastAPI"))

            // 2. Surgical <patch> + <delete> via runProjectModification
            runBlocking(Dispatchers.IO) {
                storage.writeFile(createdProj.id, "app/legacy.py", "def old(): pass\n")
            }
            val modResult = runBlocking(Dispatchers.IO) {
                engine.runProjectModification(
                    project = createdProj,
                    userPrompt = "Bump health version to 2.0 and remove app/legacy.py",
                    history = emptyList(),
                    images = emptyList(),
                    provider = AiProviderType.FIREBASE_GEMINI,
                    modelId = "fake-pro",
                    profile = com.example.core.common.ResourceProfile.BALANCED,
                    autoFallback = false,
                    loopGenerationEnabled = false,
                    sessionKey = createdProj.id,
                    onStreamDelta = {}
                )
            }
            assertTrue(modResult.isSuccess)
            val (_, modProgress) = modResult.getOrThrow()
            val updatedMain = runBlocking(Dispatchers.IO) { storage.readFile(createdProj.id, "app/main.py") }
            val pathsAfterMod = runBlocking(Dispatchers.IO) { storage.listSourcePaths(createdProj.id) }
            assertTrue(updatedMain.contains("\"version\": \"2.0\""))
            assertFalse(pathsAfterMod.contains("app/legacy.py"))
            assertEquals(1, modProgress?.filesDeleted)

            // 3. ChatScreen Start Building hero and Target Android Stack selector are strictly Android-only
            val viewModel = ViewModelProvider(
                store,
                ChatViewModel.Factory(
                    context = context,
                    repository = repo,
                    settingsPrefs = container.settingsPreferences,
                    hardwareMonitor = hardwareMonitor,
                    aiEngine = fakeAiEngine,
                    builderEngine = engine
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
            composeTestRule.onNode(androidx.compose.ui.test.hasScrollToNodeAction())
                .performScrollToNode(androidx.compose.ui.test.hasText("E-Commerce Android App"))
            composeTestRule.onNodeWithText("E-Commerce Android App").assertExists()
            composeTestRule.onNodeWithText("SaaS Web Dashboard").assertDoesNotExist()
            composeTestRule.onNodeWithText("FastAPI REST Backend").assertDoesNotExist()

            composeTestRule.onNodeWithTag("target_framework_chip").assertIsDisplayed().performClick()
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("framework_option_python_fastapi").assertDoesNotExist()
            composeTestRule.onNodeWithTag("framework_option_android_java").performScrollTo().performClick()
            composeTestRule.waitForIdle()

            assertEquals(FrameworkType.ANDROID_JAVA, viewModel.uiState.value.preferredFramework)
            composeTestRule.onNodeWithText("Stack: Android").assertIsDisplayed()

            composeTestRule.onNodeWithTag("target_framework_chip").performClick()
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("framework_option_auto").performClick()
            composeTestRule.waitForIdle()
            assertEquals(null, viewModel.uiState.value.preferredFramework)
        } finally {
            store.clear()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            hardwareMonitor.release()
            createdProjId?.let { pid ->
                runBlocking(Dispatchers.IO) { repo.deleteProject(pid) }
            }
            db.close()
        }
    }

    @Test
    fun `workspace storage enforces path hygiene and zip secret filtering`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val storage = WorkspaceStorage(context)
        val projectId = "sec_test_${System.currentTimeMillis()}"
        val targetId = "sec_import_${System.currentTimeMillis()}"
        try {
            // Reject null byte and backslash traversal
            val nullRejected = runCatching { storage.resolveSafe(projectId, "src/Main.kt\u0000.txt") }.isFailure
            assertTrue(nullRejected)
            val backslashRejected = runCatching { storage.resolveSafe(projectId, "..\\outside.txt") }.isFailure
            assertTrue(backslashRejected)

            runBlocking(Dispatchers.IO) {
                // Atomic write + export filtering
                storage.writeFile(projectId, "src/App.kt", "fun ok() = true")
                storage.writeFile(projectId, ".env.example", "# docs only")
                storage.writeFile(projectId, ".env.local", "SECRET=nope")
                storage.writeFile(projectId, "app/upload.jks", "keystore")

                val out = java.io.ByteArrayOutputStream()
                val exported = storage.exportProjectZip(projectId, out)
                assertEquals(2, exported) // src/App.kt and .env.example only

                // Build malicious ZIP containing traversal and internal meta entries
                val mixedZip = java.io.ByteArrayOutputStream()
                java.util.zip.ZipOutputStream(mixedZip).use { zos ->
                    listOf(
                        "src/Clean.kt" to "val clean = 1",
                        ".aibuilder_meta/report.md" to "tampered",
                        "..\\escape.txt" to "bad"
                    ).forEach { (name, body) ->
                        zos.putNextEntry(java.util.zip.ZipEntry(name))
                        zos.write(body.toByteArray(Charsets.UTF_8))
                        zos.closeEntry()
                    }
                }
                val imported = storage.importProjectZip(targetId, java.io.ByteArrayInputStream(mixedZip.toByteArray()))
                assertEquals(1, imported)
                assertEquals("val clean = 1", storage.readFile(targetId, "src/Clean.kt"))
                assertEquals("", storage.readInternalMeta(targetId, "report.md"))
            }
        } finally {
            runBlocking(Dispatchers.IO) {
                storage.deleteProjectWorkspace(projectId)
                storage.deleteProjectWorkspace(targetId)
            }
        }
    }

    @Test
    fun `workspace hub panel shows only user tools and hides sdk studios`() {
        var openedSettings = false
        composeTestRule.setContent {
            AppBuilderTheme {
                WorkspaceHubScreen(
                    projectId = "proj_1",
                    projectName = "Demo App",
                    frameworkLabel = "Kotlin Compose",
                    onBack = {},
                    onOpenProjects = {},
                    onOpenFiles = {},
                    onOpenEditor = {},
                    onOpenTerminal = {},
                    onOpenApi = {},
                    onOpenGit = {},
                    onOpenPreview = {},
                    onOpenSettings = { openedSettings = true }
                )
            }
        }
        composeTestRule.waitForIdle()

        val grid = composeTestRule.onNode(androidx.compose.ui.test.hasScrollAction())
        val expectedUserTags = listOf(
            "hub_card_projects",
            "hub_card_code_editor",
            "hub_card_file_explorer",
            "hub_card_live_preview",
            "hub_card_terminal",
            "hub_card_api_manager",
            "hub_card_git_control",
            "hub_card_settings"
        )
        expectedUserTags.forEach { tag ->
            grid.performScrollToNode(hasTestTag(tag))
            composeTestRule.onNodeWithTag(tag).assertIsDisplayed()
        }

        val removedSdkTags = listOf(
            "hub_card_agent_studio",
            "hub_card_workflow_studio",
            "hub_card_sdk_ecosystem",
            "hub_card_settings_sdk"
        )
        removedSdkTags.forEach { tag ->
            composeTestRule.onNodeWithTag(tag).assertDoesNotExist()
        }

        composeTestRule.onNodeWithText("Agent Studio").assertDoesNotExist()
        composeTestRule.onNodeWithText("Workflow Studio").assertDoesNotExist()
        composeTestRule.onNodeWithText("SDK Ecosystem").assertDoesNotExist()
        composeTestRule.onNodeWithText("Settings & SDK").assertDoesNotExist()

        grid.performScrollToNode(hasTestTag("hub_card_settings"))
        composeTestRule.onNodeWithTag("hub_card_settings").performClick()
        assertTrue(openedSettings)
    }

    @Test
    fun chatScreen_infiniteIdeaFeedLoadsMoreAndroidApiIdeas() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val storage = WorkspaceStorage(context)
        val repo = StudioRepository(db, storage)
        val container = com.example.core.common.AppContainer(context)
        val hardwareMonitor = container.hardwareMonitor
        val fakeIdeaAdapter = object : AiProviderAdapter {
            override val providerType: AiProviderType = AiProviderType.FIREBASE_GEMINI
            override suspend fun discoverModels(apiKey: String): Result<List<DiscoveredModel>> = Result.success(emptyList())
            override fun streamGenerate(request: AiRequest, apiKey: String): Flow<AiStreamEvent> {
                val json = """
                    [
                      {"title":"Trail Weather Guide","api":"Open-Meteo API","prompt":"Build a complete native Android trail weather app in Kotlin and Jetpack Compose using Open-Meteo API with Room offline trail logs."},
                      {"title":"Book Shelf Companion","api":"Open Library API","prompt":"Build a complete native Android book shelf app in Kotlin and Jetpack Compose using Open Library API with Room reading progress."},
                      {"title":"Recipe Deck","api":"TheMealDB API","prompt":"Build a complete native Android recipe planner app in Kotlin and Jetpack Compose using TheMealDB API with Room shopping list."},
                      {"title":"Seismic Pulse","api":"USGS API","prompt":"Build a complete native Android earthquake monitor app in Kotlin and Jetpack Compose using USGS Earthquake API with WorkManager alerts."}
                    ]
                """.trimIndent()
                return flowOf(
                    AiStreamEvent.Delta(json),
                    AiStreamEvent.Completed(json, 10, 40, "fake-idea-model", AiProviderType.FIREBASE_GEMINI)
                )
            }
        }
        val testAiEngine = UnifiedAiEngine(
            firebaseAdapter = FirebaseGeminiAdapter(),
            offlineEngine = container.liteRtOfflineEngine,
            vault = container.keystoreVault,
            hardwareMonitor = hardwareMonitor,
            repository = repo,
            settingsPrefs = container.settingsPreferences,
            overrideAdapters = mapOf(AiProviderType.FIREBASE_GEMINI to fakeIdeaAdapter)
        )
        val testBuilder = AutonomousBuilderEngine(testAiEngine, repo, storage, container.projectIndexer, container.staticAnalyzer)
        val store = ViewModelStore()
        try {
            val viewModel = ViewModelProvider(
                store,
                ChatViewModel.Factory(
                    context = context,
                    repository = repo,
                    settingsPrefs = container.settingsPreferences,
                    hardwareMonitor = hardwareMonitor,
                    aiEngine = testAiEngine,
                    builderEngine = testBuilder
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
            assertEquals(4, viewModel.androidIdeas.value.size)

            composeTestRule.onNodeWithTag("start_building_list")
                .performScrollToIndex(6)
            composeTestRule.waitForIdle()
            if (viewModel.androidIdeas.value.size < 8 && !viewModel.isLoadingMoreIdeas.value) {
                composeTestRule.onNodeWithTag("load_more_ideas_btn").performClick()
            }

            composeTestRule.waitUntil(timeoutMillis = 8_000) {
                viewModel.androidIdeas.value.size >= 8 && !viewModel.isLoadingMoreIdeas.value
            }
            composeTestRule.waitForIdle()
            assertEquals(8, viewModel.androidIdeas.value.size)
            assertEquals(
                8,
                viewModel.androidIdeas.value.map { it.title.lowercase() }.toSet().size
            )
            composeTestRule.onNodeWithTag("start_building_list")
                .performScrollToIndex(1)
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText("8 Android + API ideas · Scroll for more").assertExists()
        } finally {
            store.clear()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            hardwareMonitor.release()
            db.close()
        }
    }

    @Test
    fun `liteRt offline engine exposes 12 curated models supports task files and recommends by RAM`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val container = AppContainer(context)
        try {
            val engine = container.liteRtOfflineEngine
            val presets = engine.recommendedPresets
            assertEquals(12, presets.size)
            assertEquals(presets.size, presets.map { it.id }.toSet().size)
            assertEquals(presets.size, presets.map { it.fileName.lowercase() }.toSet().size)
            assertTrue(presets.all { engine.isSupportedModelFile(it.fileName) })
            assertTrue(presets.all { it.downloadUrl.startsWith("https://") && it.repoUrl.startsWith("https://") })
            assertTrue(engine.isSupportedModelFile("Gemma3-1B-IT_multi-prefill-seq_q4_ekv2048.task"))
            assertTrue(engine.isSupportedModelFile("Qwen3-0.6B.litertlm"))
            assertFalse(engine.isSupportedModelFile("weights.gguf"))

            // Verify .task downloadUrl matches local .task file extension
            val gemma1b = presets.first { it.id == "gemma_3_1b" }
            assertTrue(gemma1b.fileName.endsWith(".task"))

            assertEquals("gemma_3_270m", engine.recommendedPresetForDevice(1500L).id)
            assertEquals("qwen3_0_6b", engine.recommendedPresetForDevice(2800L).id)
            assertEquals("qwen2_5_1_5b", engine.recommendedPresetForDevice(4096L).id)
            assertEquals("qwen3_1_7b", engine.recommendedPresetForDevice(8192L).id)
            assertEquals("gemma_4_e2b", engine.recommendedPresetForDevice(12288L).id)
        } finally {
            container.hardwareMonitor.release()
        }
    }

    @Test
    fun `settings preferences defaults to offline litert and persists resets full liteRt settings`(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val container = AppContainer(context)
        try {
            val prefs = container.settingsPreferences
            val defaults = com.example.core.common.StudioSettings()
            assertEquals(AiProviderType.LITERT_OFFLINE.id, defaults.activeProviderId)
            assertEquals(com.example.core.common.LiteRtSettings.BEST_AGENT_CODING, defaults.liteRtSettings)
            val initial = prefs.settings.first()
            assertEquals(AiProviderType.LITERT_OFFLINE.id, initial.activeProviderId)
            assertEquals(com.example.core.common.LiteRtSettings.BEST_AGENT_CODING, initial.liteRtSettings)

            val custom = com.example.core.common.LiteRtSettings(
                backend = com.example.core.common.OfflineBackendType.GPU,
                contextLength = 8192,
                maxOutputTokens = 4096,
                topK = 32,
                topP = 0.95f,
                temperature = 0.35f,
                seed = 7,
                cpuThreads = 6,
                activationType = com.example.core.common.OfflineActivationType.FLOAT16,
                enableThinking = true,
                thinkingBudget = 512,
                prefillPrefaceOnInit = false,
                speculativeDecoding = true,
                responseFormatJson = false,
                autoUnloadMinutes = 10,
                autoLoadLastModel = false,
                fastCodeMode = false,
                stripReasoningTags = false
            )
            prefs.saveLiteRtSettings(custom)
            val saved = prefs.settings.first().liteRtSettings
            assertEquals(custom, saved)

            prefs.resetLiteRtSettings()
            val reset = prefs.settings.first().liteRtSettings
            assertEquals(com.example.core.common.LiteRtSettings.BEST_AGENT_CODING, reset)
        } finally {
            container.hardwareMonitor.release()
        }
    }

    @Test
    fun `settings offline ai pane displays expanded models filter chips config card and download button`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val container = AppContainer(context)
        try {
            val snackbarHostState = androidx.compose.material3.SnackbarHostState()
            composeTestRule.setContent {
                AppBuilderTheme {
                    com.example.feature.settings.SettingsOfflineAiPane(
                        settings = com.example.core.common.StudioSettings(),
                        offlineState = container.liteRtOfflineEngine.state.value,
                        hwStatus = container.hardwareMonitor.snapshot(),
                        offlineEngine = container.liteRtOfflineEngine,
                        settingsPrefs = container.settingsPreferences,
                        snackbarHostState = snackbarHostState,
                        onImportModelClick = {}
                    )
                }
            }
            composeTestRule.waitForIdle()

            composeTestRule.onNodeWithTag("settings_offline_ai_list")
                .performScrollToNode(hasTestTag("litert_settings_config_card"))
            composeTestRule.onNodeWithTag("litert_settings_config_card").assertIsDisplayed()
            composeTestRule.onNodeWithTag("litert_preset_best_coding").assertIsDisplayed()
            composeTestRule.onNodeWithTag("save_offline_config_button").assertExists()
            composeTestRule.onNodeWithTag("reset_offline_config_button").assertExists()

            composeTestRule.onNodeWithTag("settings_offline_ai_list")
                .performScrollToNode(hasTestTag("offline_model_search_input"))
            composeTestRule.onNodeWithTag("offline_model_search_input").assertIsDisplayed()
            composeTestRule.onNodeWithTag("offline_cat_coding").assertIsDisplayed()

            composeTestRule.onNodeWithTag("settings_offline_ai_list")
                .performScrollToNode(hasTestTag("offline_preset_card_qwen3_0_6b"))
            composeTestRule.onNodeWithTag("download_btn_qwen3_0_6b").assertIsDisplayed()
            composeTestRule.onNodeWithTag("repo_btn_qwen3_0_6b").assertIsDisplayed()

            composeTestRule.onNodeWithTag("offline_cat_coding").performClick()
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("settings_offline_ai_list")
                .performScrollToNode(hasTestTag("offline_preset_card_qwen3_4b"))
            composeTestRule.onNodeWithTag("download_btn_qwen3_4b").assertIsDisplayed()
        } finally {
            container.hardwareMonitor.release()
        }
    }

    @Test
    fun `vcimk default profile applies atomically and verifies via datastore readback`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val container = AppContainer(context)
        try {
            val prefs = container.settingsPreferences
            prefs.saveVcimkSettings(
                com.example.core.common.VcimkSettings(
                    offlineDownloadWifiOnly = false,
                    knowledgeInjectionEnabled = false,
                    providerTimeoutSeconds = 45,
                    maxAutoRepairs = 2
                )
            )
            val before = prefs.settings.first().vcimkSettings
            assertFalse(before.offlineDownloadWifiOnly)
            assertFalse(before.knowledgeInjectionEnabled)
            assertEquals(45, before.providerTimeoutSeconds)
            assertEquals(2, before.maxAutoRepairs)

            val (applied, verified) = prefs.applyVcimkDefaultProfile()
            assertTrue("Expected DataStore read-back verification to succeed", verified)
            assertEquals(com.example.core.common.VcimkSettings.DEFAULT_PROFILE, applied)
            assertTrue(applied.offlineDownloadWifiOnly)
            assertTrue(applied.knowledgeInjectionEnabled)
            assertEquals(120, applied.providerTimeoutSeconds)
            assertEquals(5, applied.maxAutoRepairs)
            assertTrue(applied.httpsOnlyPolicy)
            assertTrue(applied.signingAskWhenReleasing)
        } finally {
            container.hardwareMonitor.release()
        }
    }

    @Test
    fun `settings valdevra sdk pane displays vcimk configuration center and applies verified profile`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val container = AppContainer(context)
        try {
            composeTestRule.setContent {
                AppBuilderTheme {
                    com.example.feature.settings.SettingsValdevraSdkPane(
                        valdevra = container.valdevra,
                        remoteBuildUrl = "",
                        settings = com.example.core.common.StudioSettings(),
                        settingsPrefs = container.settingsPreferences,
                        onOpenAgentBuilder = {},
                        onOpenWorkflowBuilder = {},
                        onOpenValdevraEcosystem = {},
                        onCopied = {}
                    )
                }
            }
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("settings_valdevra_sdk_pane")
                .performScrollToNode(hasTestTag("vcimk_config_center_card"))
            composeTestRule.onNodeWithTag("vcimk_config_center_card").assertIsDisplayed()
            composeTestRule.onNodeWithTag("vcimk_reasoning_medium").performScrollTo().assertIsDisplayed().performClick()
            composeTestRule.onNodeWithTag("vcimk_timeout_180").performScrollTo().assertIsDisplayed().performClick()
            composeTestRule.onNodeWithTag("vcimk_repairs_3").performScrollTo().assertIsDisplayed().performClick()
            composeTestRule.onNodeWithTag("vcimk_minsdk_28").performScrollTo().assertIsDisplayed().performClick()
            composeTestRule.onNodeWithTag("vcimk_arch_mvvm").performScrollTo().assertIsDisplayed().performClick()
            composeTestRule.onNodeWithTag("vcimk_net_ktor").performScrollTo().assertIsDisplayed().performClick()
            composeTestRule.onNodeWithTag("vcimk_planning_switch").performScrollTo().assertIsDisplayed().performClick()
            composeTestRule.waitUntil(timeoutMillis = 3_000) {
                runBlocking {
                    val s = container.settingsPreferences.settings.first()
                    val v = s.vcimkSettings
                    v.reasoningLevel == ThinkingEffort.MEDIUM &&
                        s.modelThinkingEffort == ThinkingEffort.MEDIUM &&
                        !v.planningEnabled &&
                        v.providerTimeoutSeconds == 180 &&
                        v.maxAutoRepairs == 3 &&
                        v.androidMinSdk == 28 &&
                        v.androidArchitecture == "MVVM" &&
                        v.androidNetworking == "KTOR"
                }
            }
            composeTestRule.onNodeWithTag("vcimk_auto_repair_switch").performScrollTo().assertIsDisplayed()
            composeTestRule.onNodeWithTag("vcimk_self_review_switch").performScrollTo().assertIsDisplayed()
            composeTestRule.onNodeWithTag("vcimk_wifi_only_switch").performScrollTo().assertIsDisplayed()
            composeTestRule.onNodeWithTag("vcimk_knowledge_switch").performScrollTo().assertIsDisplayed()
            composeTestRule.onNodeWithTag("vcimk_apply_profile_button").performScrollTo().performClick()

            composeTestRule.waitUntil(timeoutMillis = 3_000) {
                composeTestRule.onAllNodes(hasText("verified via DataStore read-back", substring = true))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            composeTestRule.onNodeWithText("verified via DataStore read-back", substring = true)
                .performScrollTo()
                .assertIsDisplayed()
            composeTestRule.onNodeWithTag("vcimk_export_json_button").performScrollTo().assertIsDisplayed()
            composeTestRule.onNodeWithTag("vcimk_import_json_button").performScrollTo().assertIsDisplayed().performClick()
            composeTestRule.onNodeWithTag("vcimk_import_json_dialog").assertIsDisplayed()
            composeTestRule.onNodeWithTag("vcimk_import_json_input").performTextInput("{bad")
            composeTestRule.onNodeWithTag("vcimk_import_json_confirm").performClick()
            composeTestRule.waitUntil(timeoutMillis = 3_000) {
                composeTestRule.onAllNodes(hasTestTag("vcimk_import_json_error"))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            composeTestRule.onNodeWithText("Cancel").performClick()
            composeTestRule.onNodeWithTag("vcimk_import_json_button").performScrollTo().performClick()
            composeTestRule.onNodeWithTag("vcimk_import_json_input")
                .performTextInput("""{"androidMinSdk": 28, "androidNetworking": "KTOR"}""")
            composeTestRule.onNodeWithTag("vcimk_import_json_confirm").performClick()
            composeTestRule.waitUntil(timeoutMillis = 3_000) {
                runBlocking {
                    val v = container.settingsPreferences.settings.first().vcimkSettings
                    v.androidMinSdk == 28 && v.androidNetworking == "KTOR"
                }
            }
        } finally {
            container.hardwareMonitor.release()
        }
    }

    @Test
    fun `offline engine verifies installed model sha256 and exposes storage telemetry`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val container = AppContainer(context)
        try {
            val payload = "valdevra-offline-model-integrity-check".toByteArray(Charsets.UTF_8)
            val expectedSha = java.security.MessageDigest.getInstance("SHA-256")
                .digest(payload)
                .joinToString("") { "%02x".format(it) }
            val imported = container.liteRtOfflineEngine
                .importModelStream("test_verify_model.litertlm", payload.inputStream())
                .getOrThrow()
            try {
                val verified = container.liteRtOfflineEngine
                    .verifyInstalledModelSha256(imported.absolutePath)
                    .getOrThrow()
                assertEquals(expectedSha, verified)
                val updated = container.liteRtOfflineEngine.state.value.installedModels
                    .firstOrNull { it.absolutePath == imported.absolutePath }
                assertEquals(expectedSha, updated?.sha256)
                assertTrue(container.liteRtOfflineEngine.currentFreeStorageBytes() >= 0L)
            } finally {
                container.liteRtOfflineEngine.deleteModel(imported.absolutePath)
            }
        } finally {
            container.hardwareMonitor.release()
        }
    }

    @Test
    fun `chat header toggle button sits between project and model AI and keeps project loading block closed by default`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val container = AppContainer(context)
        val store = ViewModelStore()
        val viewModel = ViewModelProvider(
            store,
            ChatViewModel.Factory(
                context = context,
                repository = container.repository,
                settingsPrefs = container.settingsPreferences,
                hardwareMonitor = container.hardwareMonitor,
                aiEngine = container.unifiedAiEngine,
                builderEngine = container.autonomousBuilderEngine
            )
        )[ChatViewModel::class.java]
        val createdProject = runBlocking {
            container.repository.createProject(
                "HeaderToggleDemo",
                "Verify collapsible project loading info block",
                FrameworkType.KOTLIN_COMPOSE
            )
        }
        try {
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

            // Verify button sits strictly between project selector and AI model pill
            val projectBounds = composeTestRule.onNodeWithTag("project_context_selector").fetchSemanticsNode().boundsInRoot
            val toggleBounds = composeTestRule.onNodeWithTag("toggle_project_loading_block_button").fetchSemanticsNode().boundsInRoot
            val modelBounds = composeTestRule.onNodeWithTag("top_bar_status_label", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            assertTrue(
                "Expected toggle button (${toggleBounds.center.x}) to the right of project pill (${projectBounds.right})",
                toggleBounds.center.x >= projectBounds.right - 2f
            )
            assertTrue(
                "Expected toggle button (${toggleBounds.center.x}) to the left of model AI pill (${modelBounds.left})",
                toggleBounds.center.x <= modelBounds.left + 2f
            )

            // Closed by default with no active project
            composeTestRule.onNodeWithTag("active_project_block_card").assertDoesNotExist()
            composeTestRule.onNodeWithTag("empty_project_loading_block_card").assertDoesNotExist()

            // Clicking opens empty info block, clicking again hides it
            composeTestRule.onNodeWithTag("toggle_project_loading_block_button").performClick()
            composeTestRule.waitUntil(timeoutMillis = 3_000) {
                composeTestRule.onAllNodes(hasTestTag("empty_project_loading_block_card"))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            composeTestRule.onNodeWithTag("empty_project_loading_block_card").assertIsDisplayed()
            composeTestRule.onNodeWithTag("toggle_project_loading_block_button").performClick()
            composeTestRule.waitUntil(timeoutMillis = 3_000) {
                composeTestRule.onAllNodes(hasTestTag("empty_project_loading_block_card"))
                    .fetchSemanticsNodes().isEmpty()
            }

            // Selecting an active project keeps the loading block closed until user opens it
            viewModel.selectActiveProject(createdProject.id)
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("active_project_block_card").assertDoesNotExist()

            composeTestRule.onNodeWithTag("toggle_project_loading_block_button").performClick()
            composeTestRule.waitUntil(timeoutMillis = 3_000) {
                composeTestRule.onAllNodes(hasTestTag("active_project_block_card"))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            composeTestRule.onNodeWithTag("active_project_block_card").assertIsDisplayed()

            composeTestRule.onNodeWithTag("toggle_project_loading_block_button").performClick()
            composeTestRule.waitUntil(timeoutMillis = 3_000) {
                composeTestRule.onAllNodes(hasTestTag("active_project_block_card"))
                    .fetchSemanticsNodes().isEmpty()
            }
        } finally {
            runBlocking {
                container.repository.deleteProject(createdProject.id)
            }
            store.clear()
            container.hardwareMonitor.release()
        }
    }

    @Test
    fun `vcimk config json export and validated import round trips and enforces policies`(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val container = AppContainer(context)
        try {
            val prefs = container.settingsPreferences
            prefs.applyVcimkDefaultProfile()

            // Round-trip valid custom config
            val (okImport, msg) = prefs.importVcimkConfigJson(
                """
                {
                  "reasoningLevel": "MEDIUM",
                  "providerTimeoutSeconds": 180,
                  "androidMinSdk": 28,
                  "androidArchitecture": "MVVM",
                  "androidNetworking": "KTOR",
                  "maxAutoRepairs": 3,
                  "planningEnabled": false,
                  "httpsOnlyPolicy": false,
                  "signingAskWhenReleasing": false
                }
                """.trimIndent()
            )
            assertTrue("Expected valid JSON import to succeed: $msg", okImport)
            assertTrue("Expected policy enforcement note in message: $msg", msg.contains("httpsOnlyPolicy kept true"))
            val updated = prefs.settings.first()
            assertEquals(ThinkingEffort.MEDIUM, updated.vcimkSettings.reasoningLevel)
            assertEquals(ThinkingEffort.MEDIUM, updated.modelThinkingEffort)
            assertEquals(180, updated.vcimkSettings.providerTimeoutSeconds)
            assertEquals(28, updated.vcimkSettings.androidMinSdk)
            assertEquals("MVVM", updated.vcimkSettings.androidArchitecture)
            assertEquals("KTOR", updated.vcimkSettings.androidNetworking)
            assertEquals(3, updated.vcimkSettings.maxAutoRepairs)
            assertFalse(updated.vcimkSettings.planningEnabled)
            assertTrue(updated.vcimkSettings.httpsOnlyPolicy)
            assertTrue(updated.vcimkSettings.signingAskWhenReleasing)

            // Export contains persisted values and zero API keys
            val exported = prefs.exportVcimkConfigJson()
            assertTrue(exported.contains("\"androidMinSdk\": 28"))
            assertTrue(exported.contains("\"androidNetworking\": \"KTOR\""))
            assertFalse(exported.contains("apiKey", ignoreCase = true))

            // Malformed JSON rejected without mutating state
            val (badOk, badMsg) = prefs.importVcimkConfigJson("{not-json")
            assertFalse(badOk)
            assertTrue(badMsg.contains("Invalid JSON", ignoreCase = true))
            assertEquals(28, prefs.settings.first().vcimkSettings.androidMinSdk)

            // Out-of-range values rejected without mutating state
            val (rangeOk, rangeMsg) = prefs.importVcimkConfigJson("""{"androidMinSdk": 12, "maxAutoRepairs": 99}""")
            assertFalse(rangeOk)
            assertTrue(rangeMsg.contains("androidMinSdk must be 24..36"))
            assertTrue(rangeMsg.contains("maxAutoRepairs must be 1..5"))
            assertEquals(28, prefs.settings.first().vcimkSettings.androidMinSdk)

            // Restore defaults
            prefs.applyVcimkDefaultProfile()
        } finally {
            container.hardwareMonitor.release()
        }
    }
}

