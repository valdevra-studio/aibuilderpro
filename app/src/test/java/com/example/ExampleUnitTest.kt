package com.example

import com.example.core.agent.ProjectScaffolder
import com.example.core.common.FrameworkType
import com.example.core.database.ApiEndpointEntity
import com.example.core.database.EnvVariableEntity
import com.example.core.storage.IndexedSymbol
import com.example.feature.apimanager.ApiRequestEngine
import com.example.feature.codeeditor.CodeLanguage
import com.example.feature.codeeditor.CodeSyntaxEngine
import com.example.feature.codeeditor.computeLineDiff
import com.example.feature.codeeditor.extractGeneratedCode
import com.example.feature.preview.WebPreviewBundler
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {
    @Test
    fun `scaffolder parses file blocks and infers framework`() {
        val raw = """
            Here are the files:
            <file path="src/main.py">
            print("hello")
            </file>
            <file path="README.md">
            # Demo
            </file>
        """.trimIndent()
        val parsed = ProjectScaffolder.parseFileBlocks(raw)
        assertEquals(2, parsed.size)
        assertEquals("src/main.py", parsed[0].first)
        assertEquals("print(\"hello\")", parsed[0].second)
        assertEquals(FrameworkType.KOTLIN_COMPOSE, FrameworkType.inferFromPrompt("Build a FastAPI backend"))
        assertEquals(FrameworkType.KOTLIN_COMPOSE, FrameworkType.inferFromPrompt("Build a React web dashboard"))
        assertEquals(FrameworkType.ANDROID_JAVA, FrameworkType.inferFromPrompt("Build an Android app with Java and XML layouts"))
        assertEquals(FrameworkType.KOTLIN_COMPOSE, FrameworkType.inferFromPrompt("Build an e-commerce Android app"))
        assertEquals(FrameworkType.KOTLIN_COMPOSE, FrameworkType.coerceToAndroid(FrameworkType.PYTHON_FASTAPI))
    }

    @Test
    fun `scaffolder recovers truncated file blocks and parses markdown fallback`() {
        val truncated = """
            <file path="src/A.kt">
            val a = 1
            </file>
            <file path="./src/B.kt">
            fun partial() { return 2 }
        """.trimIndent()
        val recovered = ProjectScaffolder.parseFileBlocks(truncated)
        assertEquals(2, recovered.size)
        assertEquals("src/A.kt", recovered[0].first)
        assertEquals("src/B.kt", recovered[1].first)
        assertTrue(recovered[1].second.contains("partial()"))

        val mdOnly = """
            ### app/routes.py
            ```python
            def ping():
                return {"ok": True}
            ```
        """.trimIndent()
        val mdParsed = ProjectScaffolder.parseFileBlocks(mdOnly)
        assertEquals(1, mdParsed.size)
        assertEquals("app/routes.py", mdParsed[0].first)
        assertTrue(mdParsed[0].second.contains("def ping():"))

        assertTrue(ProjectScaffolder.defaultGitIgnore(FrameworkType.REACT).contains("node_modules/"))
        assertTrue(ProjectScaffolder.defaultGitIgnore(FrameworkType.KOTLIN_COMPOSE).contains(".gradle/"))
    }

    @Test
    fun `code syntax engine formats kotlin braces and suggests completions`() {
        val messy = """
            fun greet() {
            println("hi {not_a_brace}")
            }
        """.trimIndent()
        val formatted = CodeSyntaxEngine.formatCode(messy, CodeLanguage.KOTLIN)
        val lines = formatted.lines()
        assertEquals("fun greet() {", lines[0])
        assertEquals("    println(\"hi {not_a_brace}\")", lines[1])
        assertEquals("}", lines[2])

        val completions = CodeSyntaxEngine.suggestCompletions(
            prefix = "Scaf",
            language = CodeLanguage.KOTLIN,
            currentBuffer = "fun Home() {}",
            projectSymbols = listOf(IndexedSymbol("ScaffoldState", "class", "Ui.kt", 4))
        )
        assertTrue("ScaffoldState" in completions)
        assertTrue("Scaffold" in completions)
    }

    @Test
    fun `code syntax engine ignores braces in comments and formats xml markup`() {
        val commented = """
            fun demo() { // comment with {
            /* block comment with { */
            val x = 1
            }
        """.trimIndent()
        val fmtKt = CodeSyntaxEngine.formatCode(commented, CodeLanguage.KOTLIN).lines()
        assertEquals("    val x = 1", fmtKt[2])
        assertEquals("}", fmtKt[3])

        val xml = """
            <LinearLayout>
            <TextView />
            </LinearLayout>
        """.trimIndent()
        val fmtXml = CodeSyntaxEngine.formatCode(xml, CodeLanguage.XML).lines()
        assertEquals("<LinearLayout>", fmtXml[0])
        assertEquals("  <TextView />", fmtXml[1])
        assertEquals("</LinearLayout>", fmtXml[2])
    }

    @Test
    fun `api request engine interpolates env variables and flags unresolved keys`() {
        val envVars = listOf(
            EnvVariableEntity(id = "1", projectId = "p1", varKey = "BASE_URL", varValue = "https://api.example.com", environment = "Development"),
            EnvVariableEntity(id = "2", projectId = "p1", varKey = "API_TOKEN", varValue = "tok_live_123", environment = "Development"),
            EnvVariableEntity(id = "3", projectId = "p1", varKey = "BASE_URL", varValue = "https://staging.example.com", environment = "Staging")
        )
        val template = "{{BASE_URL}}/v1/users?token={{API_TOKEN}}&org={{MISSING_ORG}}"
        val resolved = ApiRequestEngine.interpolate(template, envVars, "Development")
        assertEquals("https://api.example.com/v1/users?token=tok_live_123&org={{MISSING_ORG}}", resolved)

        val unresolved = ApiRequestEngine.findUnresolvedVariables(template, envVars, "Development")
        assertEquals(listOf("MISSING_ORG"), unresolved)

        val stagingResolved = ApiRequestEngine.interpolate("{{BASE_URL}}/health", envVars, "Staging")
        assertEquals("https://staging.example.com/health", stagingResolved)
    }

    @Test
    fun `web preview bundler strips local links, preserves cdn links, and orders scripts`() {
        val html = """
            <!DOCTYPE html>
            <html>
            <head>
              <link rel="stylesheet" href="https://cdn.example.com/reset.css" />
              <link rel="stylesheet" href="styles/main.css" />
            </head>
            <body>
              <div id="root"></div>
              <script src="scripts/app.js"></script>
              <script src="https://cdn.example.com/sdk.js"></script>
            </body>
            </html>
        """.trimIndent()
        val bundled = WebPreviewBundler.bundleHtml(
            rawHtml = html,
            cssFiles = listOf("styles/main.css" to "body { color: #fff; }"),
            jsFiles = listOf(
                "scripts/app.js" to "console.log('entry');",
                "scripts/utils.js" to "window.helper = () => 1;"
            )
        )
        assertTrue(bundled.contains("https://cdn.example.com/reset.css"))
        assertTrue(bundled.contains("https://cdn.example.com/sdk.js"))
        assertFalse(bundled.contains("""href="styles/main.css""""))
        assertFalse(bundled.contains("""src="scripts/app.js""""))
        assertTrue(bundled.contains("body { color: #fff; }"))
        assertTrue(bundled.indexOf("scripts/utils.js") < bundled.indexOf("scripts/app.js"))
        assertTrue(bundled.contains("unhandledrejection"))
    }

    @Test
    fun `ai editor assist extracts patches and computes line diffs`() {
        val xmlPatch = """
            Sure, fixed it:
            <file path="Main.kt">
            fun main() { println("fixed") }
            </file>
        """.trimIndent()
        val extracted = extractGeneratedCode(xmlPatch)
        assertNotNull(extracted)
        assertEquals("""fun main() { println("fixed") }""", extracted)

        val diff = computeLineDiff("val a = 1\nval b = 2", "val a = 1\nval b = 3\nval c = 4")
        assertTrue(diff.any { it.prefix == '-' && it.text == "val b = 2" })
        assertTrue(diff.any { it.prefix == '+' && it.text == "val b = 3" })
        assertTrue(diff.any { it.prefix == '+' && it.text == "val c = 4" })
    }

    @Test
    fun `framework inference always returns native Android stacks`() {
        assertEquals(FrameworkType.KOTLIN_COMPOSE, FrameworkType.inferFromPrompt("Build a SvelteKit dashboard"))
        assertEquals(FrameworkType.KOTLIN_COMPOSE, FrameworkType.inferFromPrompt("Create a Nuxt marketing site"))
        assertEquals(FrameworkType.KOTLIN_COMPOSE, FrameworkType.inferFromPrompt("Build a SolidJS reactive app"))
        assertEquals(FrameworkType.KOTLIN_COMPOSE, FrameworkType.inferFromPrompt("Create an Astro blog"))
        assertEquals(FrameworkType.KOTLIN_COMPOSE, FrameworkType.inferFromPrompt("Build a Fastify JSON service"))
        assertEquals(FrameworkType.KOTLIN_COMPOSE, FrameworkType.inferFromPrompt("Create a C# .NET Web API"))
        assertEquals(FrameworkType.KOTLIN_COMPOSE, FrameworkType.inferFromPrompt("Build a C++ CLI parser"))
        assertEquals(FrameworkType.KOTLIN_COMPOSE, FrameworkType.inferFromPrompt("Create a SwiftUI notes app"))
        assertEquals(FrameworkType.ANDROID_JAVA, FrameworkType.inferFromPrompt("Build an Android app with XML views"))
    }

    @Test
    fun `dynamic framework template guidance adapts per framework and prompt without limiting AI`() {
        for (framework in FrameworkType.entries) {
            val hint = ProjectScaffolder.dynamicTemplateGuidanceFor(framework)
            assertTrue("Missing framework name for ${framework.id}", hint.contains(framework.displayName))
            assertTrue("Missing non-limiting rule for ${framework.id}", hint.contains("NON-LIMITING RULE"))
            assertTrue("Missing flexibility guidance for ${framework.id}", hint.contains("Do NOT treat it as a constraint"))
        }

        val enriched = ProjectScaffolder.dynamicTemplateGuidanceFor(
            FrameworkType.PYTHON_FASTAPI,
            "Build an offline-first analytics dashboard API with JWT auth, Postgres database, WebSocket live updates, and Stripe billing"
        )
        assertTrue(enriched.contains("app/main.py"))
        assertTrue(enriched.contains("auth/session layer"))
        assertTrue(enriched.contains("persistence/repository layer"))
        assertTrue(enriched.contains("typed API client/service layer"))
        assertTrue(enriched.contains("chart/metric visualization"))
        assertTrue(enriched.contains("streaming/realtime"))
        assertTrue(enriched.contains("offline caching"))
        assertTrue(enriched.contains("cart/pricing domain logic"))

        val (_, androidCi) = ProjectScaffolder.ciWorkflowFile(FrameworkType.KOTLIN_COMPOSE, "DemoApp")
        assertTrue(androidCi.contains("java-version: '21'"))
        assertTrue(androidCi.contains("contents: read"))
        assertTrue(androidCi.contains("testDebugUnitTest"))
        assertFalse(androidCi.contains("java-version: '17'"))
    }

    @Test
    fun `api request engine fails fast when bearer auth references unresolved env var`() = runBlocking {
        val ep = ApiEndpointEntity(
            id = "ep_1",
            projectId = "p1",
            name = "Protected Endpoint",
            method = "GET",
            url = "https://api.example.com/profile",
            authType = "Bearer",
            authValue = "{{MISSING_TOKEN}}",
            environment = "Production"
        )
        val result = ApiRequestEngine.execute(ep, emptyList())
        assertEquals(0, result.updatedEndpoint.lastStatusCode)
        val body = result.updatedEndpoint.lastResponseBody.orEmpty()
        assertTrue(body.contains("Missing environment variable(s)"))
        assertTrue(body.contains("{{MISSING_TOKEN}}"))
    }

    @Test
    fun `android app idea catalog produces endless unique Android and API batches`() {
        val collected = com.example.feature.chat.AndroidAppIdeaCatalog.initialBatch.toMutableList()
        repeat(10) {
            val next = com.example.feature.chat.AndroidAppIdeaCatalog.nextCuratedBatch(
                existingTitles = collected.map { it.title }.toSet(),
                existingCount = collected.size,
                count = com.example.feature.chat.AndroidAppIdeaCatalog.BATCH_SIZE
            )
            assertEquals(com.example.feature.chat.AndroidAppIdeaCatalog.BATCH_SIZE, next.size)
            collected.addAll(next)
        }
        assertEquals(44, collected.size)
        assertEquals("All idea IDs must be unique", collected.size, collected.map { it.id }.toSet().size)
        assertEquals("All idea titles must be unique", collected.size, collected.map { it.title.lowercase() }.toSet().size)
        assertTrue(collected.all { it.apiTag.isNotBlank() })
        assertTrue(collected.all { "android" in it.fullPrompt.lowercase() && "kotlin" in it.fullPrompt.lowercase() })
    }

    @Test
    fun `android app idea catalog parses AI JSON batches deduplicates and enforces Android`() {
        val raw = """
            ```json
            {
              "ideas": [
                {
                  "title": "E-Commerce Android App",
                  "api": "Fake Store API",
                  "prompt": "Duplicate title should be skipped cleanly with enough description length."
                },
                {
                  "title": "Solar Flare Monitor",
                  "api": "NASA DONKI API",
                  "prompt": "Track solar storms and aurora forecasts using https://api.nasa.gov/DONKI/ with Room offline alerts."
                }
              ]
            }
            ```
        """.trimIndent()
        val parsed = com.example.feature.chat.AndroidAppIdeaCatalog.parseAiIdeasJson(
            raw = raw,
            existingTitles = setOf("E-Commerce Android App"),
            seedIndex = 2
        )
        assertEquals(1, parsed.size)
        val idea = parsed.first()
        assertEquals("Solar Flare Monitor", idea.title)
        assertEquals("NASA DONKI API", idea.apiTag)
        assertTrue(idea.isAiGenerated)
        assertTrue("Prompt should enforce native Android & Kotlin", "android" in idea.fullPrompt.lowercase() && "kotlin" in idea.fullPrompt.lowercase())
    }

    @Test
    fun `estimateGenerationPercent stays bounded and monotonically increases`() {
        val zero = com.example.core.ai.estimateGenerationPercent(
            estimatedTokens = 0,
            maxTokens = 2048,
            jsonMode = false,
            taskTag = "chat"
        )
        val early = com.example.core.ai.estimateGenerationPercent(
            estimatedTokens = 80,
            maxTokens = 2048,
            jsonMode = false,
            taskTag = "chat"
        )
        val mid = com.example.core.ai.estimateGenerationPercent(
            estimatedTokens = 600,
            maxTokens = 2048,
            jsonMode = false,
            taskTag = "chat"
        )
        val late = com.example.core.ai.estimateGenerationPercent(
            estimatedTokens = 4000,
            maxTokens = 2048,
            jsonMode = false,
            taskTag = "chat"
        )
        val jsonMid = com.example.core.ai.estimateGenerationPercent(
            estimatedTokens = 600,
            maxTokens = 2048,
            jsonMode = true,
            taskTag = "code_gen"
        )
        assertTrue("Expected zero/start in 1..10, got $zero", zero in 1..10)
        assertTrue("Expected monotonic increase: $zero <= $early <= $mid <= $late", zero <= early && early <= mid && mid <= late)
        assertTrue("Streaming estimate must cap below 100 before completion, got $late", late in 1..98)
        assertTrue("JSON estimate must stay bounded, got $jsonMid", jsonMid in 1..98)
    }

    @Test
    fun `liteRt presets and defaults target fast accurate native Android agent coding`() {
        val best = com.example.core.common.LiteRtSettings.BEST_AGENT_CODING
        assertEquals(com.example.core.common.OfflineBackendType.AUTO, best.backend)
        assertEquals(4096, best.contextLength)
        assertEquals(2048, best.maxOutputTokens)
        assertEquals(0.15f, best.temperature, 0.001f)
        assertEquals(0.90f, best.topP, 0.001f)
        assertEquals(16, best.topK)
        assertTrue(best.prefillPrefaceOnInit)
        assertTrue(best.responseFormatJson)
        assertTrue(best.autoLoadLastModel)
        assertTrue(best.fastCodeMode)
        assertFalse(best.enableThinking)

        assertEquals(
            com.example.core.common.AiProviderType.LITERT_OFFLINE,
            com.example.core.common.AiProviderType.fromId("unknown_or_empty")
        )
        assertTrue(com.example.core.common.LiteRtSettings.LOW_RAM_SAFE.contextLength <= best.contextLength)
        assertTrue(com.example.core.common.LiteRtSettings.DEEP_REASONING.enableThinking)
        assertTrue(com.example.core.common.LiteRtSettings.ULTRA_FAST.maxOutputTokens <= best.maxOutputTokens)
    }
}
