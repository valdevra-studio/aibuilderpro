package com.example.core.storage

import com.example.core.common.FrameworkType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class BlueprintScreenNode(
    val name: String,
    val filePath: String,
    val line: Int,
    val uiPrimitives: List<String>,
    val actions: List<String>
)

data class BlueprintRouteNode(
    val routeName: String,
    val path: String,
    val filePath: String,
    val line: Int
)

data class BlueprintEndpointNode(
    val method: String,
    val path: String,
    val handler: String,
    val filePath: String,
    val line: Int
)

data class ReadinessCheckItem(
    val label: String,
    val passed: Boolean,
    val detail: String
)

data class ProjectBlueprint(
    val framework: FrameworkType,
    val screens: List<BlueprintScreenNode>,
    val routes: List<BlueprintRouteNode>,
    val endpoints: List<BlueprintEndpointNode>,
    val models: List<String>,
    val readinessChecks: List<ReadinessCheckItem>,
    val totalFiles: Int
)

class ProjectBlueprintParser(private val storage: WorkspaceStorage) {

    private val composeScreenRegex = Regex("""@Composable[\s\S]{0,120}?fun\s+([A-Z][A-Za-z0-9_]*)\s*\(""")
    private val flutterWidgetRegex = Regex("""class\s+([A-Z][A-Za-z0-9_]*)\s+extends\s+(?:Stateless|Stateful)Widget""")
    private val reactCompRegex = Regex("""(?:export\s+(?:default\s+)?)?(?:function|const)\s+([A-Z][A-Za-z0-9_]*)""")
    private val serializableRouteRegex = Regex("""@Serializable\s+(?:object|data\s+class)\s+([A-Za-z0-9_]+)""")
    private val webRouteRegex = Regex("""(?:path\s*=\s*["']([^"']+)["']|GoRoute\(\s*path:\s*['"]([^'"]+)['"])""")
    private val fastApiEndpointRegex = Regex("""@(?:app|router)\.(get|post|put|patch|delete)\(\s*["']([^"']+)["']""")
    private val expressEndpointRegex = Regex("""(?:app|router)\.(get|post|put|patch|delete)\(\s*["']([^"']+)["']""")
    private val goHandleFuncRegex = Regex("""(?:HandleFunc|Handle)\(\s*["']([^"']+)["']\s*,\s*([A-Za-z0-9_.]+)""")
    private val goMethodRegex = Regex("""\.(GET|POST|PUT|PATCH|DELETE|Get|Post|Put|Patch|Delete)\(\s*["']([^"']+)["']""")
    private val rustAttrRegex = Regex("""#\[(get|post|put|patch|delete)\(\s*["']([^"']+)["']""")
    private val rustRouteRegex = Regex("""\.route\(\s*["']([^"']+)["']""")
    private val ktorRouteRegex = Regex("""\b(get|post|put|patch|delete)\(\s*["'](/[^"']*)["']\s*\)\s*\{""")
    private val laravelRouteRegex = Regex("""Route::(get|post|put|patch|delete)\(\s*["']([^"']+)["']""")
    private val dotnetRouteRegex = Regex("""\bMap(Get|Post|Put|Patch|Delete)\(\s*["']([^"']+)["']""")
    private val modelRegex = Regex("""(?:data\s+class|class|interface|type|struct)\s+([A-Z][A-Za-z0-9_]*)""")

    suspend fun parse(projectId: String, framework: FrameworkType, diagnosticErrorCount: Int): ProjectBlueprint =
        withContext(Dispatchers.IO) {
            val paths = storage.listSourcePaths(projectId)
            val screens = mutableListOf<BlueprintScreenNode>()
            val routes = mutableListOf<BlueprintRouteNode>()
            val endpoints = mutableListOf<BlueprintEndpointNode>()
            val models = mutableSetOf<String>()

            for (path in paths.take(80)) {
                val ext = path.substringAfterLast('.', "").lowercase()
                if (ext !in setOf("kt", "java", "dart", "ts", "tsx", "js", "jsx", "vue", "svelte", "py", "go", "rs", "php", "cs")) continue
                val content = storage.readFile(projectId, path, maxChars = 40_000)
                if (content.isBlank()) continue

                when (ext) {
                    "kt" -> {
                        composeScreenRegex.findAll(content).forEach { m ->
                            val name = m.groupValues[1]
                            val line = content.substring(0, m.range.first).count { it == '\n' } + 1
                            val bodyWindow = content.substring(m.range.first, (m.range.first + 1800).coerceAtMost(content.length))
                            val primitives = detectUiPrimitives(bodyWindow)
                            val actions = detectInteractiveLabels(bodyWindow)
                            screens.add(BlueprintScreenNode(name, path, line, primitives, actions))
                        }
                        serializableRouteRegex.findAll(content).forEach { m ->
                            val rName = m.groupValues[1]
                            val line = content.substring(0, m.range.first).count { it == '\n' } + 1
                            routes.add(BlueprintRouteNode(rName, "/${rName.lowercase()}", path, line))
                        }
                        ktorRouteRegex.findAll(content).forEach { m ->
                            val line = content.substring(0, m.range.first).count { it == '\n' } + 1
                            endpoints.add(
                                BlueprintEndpointNode(
                                    method = m.groupValues[1].uppercase(),
                                    path = m.groupValues[2],
                                    handler = path.substringAfterLast('/'),
                                    filePath = path,
                                    line = line
                                )
                            )
                        }
                    }
                    "dart" -> {
                        flutterWidgetRegex.findAll(content).forEach { m ->
                            val name = m.groupValues[1]
                            val line = content.substring(0, m.range.first).count { it == '\n' } + 1
                            val bodyWindow = content.substring(m.range.first, (m.range.first + 1800).coerceAtMost(content.length))
                            screens.add(
                                BlueprintScreenNode(
                                    name = name,
                                    filePath = path,
                                    line = line,
                                    uiPrimitives = detectUiPrimitives(bodyWindow),
                                    actions = detectInteractiveLabels(bodyWindow)
                                )
                            )
                        }
                    }
                    "vue", "svelte" -> {
                        val compName = path.substringAfterLast('/').substringBeforeLast('.')
                        val snippet = content.take(2500)
                        screens.add(
                            BlueprintScreenNode(
                                name = compName,
                                filePath = path,
                                line = 1,
                                uiPrimitives = detectUiPrimitives(snippet),
                                actions = detectInteractiveLabels(snippet)
                            )
                        )
                    }
                    "ts", "tsx", "js", "jsx" -> {
                        reactCompRegex.findAll(content).forEach { m ->
                            val name = m.groupValues[1]
                            val line = content.substring(0, m.range.first).count { it == '\n' } + 1
                            val bodyWindow = content.substring(m.range.first, (m.range.first + 1500).coerceAtMost(content.length))
                            if ("return" in bodyWindow || "<" in bodyWindow) {
                                screens.add(
                                    BlueprintScreenNode(
                                        name = name,
                                        filePath = path,
                                        line = line,
                                        uiPrimitives = detectUiPrimitives(bodyWindow),
                                        actions = detectInteractiveLabels(bodyWindow)
                                    )
                                )
                            }
                        }
                        expressEndpointRegex.findAll(content).forEach { m ->
                            val line = content.substring(0, m.range.first).count { it == '\n' } + 1
                            endpoints.add(
                                BlueprintEndpointNode(
                                    method = m.groupValues[1].uppercase(),
                                    path = m.groupValues[2],
                                    handler = path.substringAfterLast('/'),
                                    filePath = path,
                                    line = line
                                )
                            )
                        }
                    }
                    "py" -> {
                        fastApiEndpointRegex.findAll(content).forEach { m ->
                            val line = content.substring(0, m.range.first).count { it == '\n' } + 1
                            val after = content.substring(m.range.last, (m.range.last + 140).coerceAtMost(content.length))
                            val fnName = Regex("""def\s+([A-Za-z0-9_]+)""").find(after)?.groupValues?.getOrNull(1) ?: "handler"
                            endpoints.add(
                                BlueprintEndpointNode(
                                    method = m.groupValues[1].uppercase(),
                                    path = m.groupValues[2],
                                    handler = fnName,
                                    filePath = path,
                                    line = line
                                )
                            )
                        }
                    }
                    "go" -> {
                        goHandleFuncRegex.findAll(content).forEach { m ->
                            val line = content.substring(0, m.range.first).count { it == '\n' } + 1
                            endpoints.add(
                                BlueprintEndpointNode(
                                    method = "ANY",
                                    path = m.groupValues[1],
                                    handler = m.groupValues[2],
                                    filePath = path,
                                    line = line
                                )
                            )
                        }
                        goMethodRegex.findAll(content).forEach { m ->
                            val line = content.substring(0, m.range.first).count { it == '\n' } + 1
                            endpoints.add(
                                BlueprintEndpointNode(
                                    method = m.groupValues[1].uppercase(),
                                    path = m.groupValues[2],
                                    handler = path.substringAfterLast('/'),
                                    filePath = path,
                                    line = line
                                )
                            )
                        }
                    }
                    "rs" -> {
                        rustAttrRegex.findAll(content).forEach { m ->
                            val line = content.substring(0, m.range.first).count { it == '\n' } + 1
                            val after = content.substring(m.range.last, (m.range.last + 160).coerceAtMost(content.length))
                            val fnName = Regex("""fn\s+([A-Za-z0-9_]+)""").find(after)?.groupValues?.getOrNull(1) ?: "handler"
                            endpoints.add(
                                BlueprintEndpointNode(
                                    method = m.groupValues[1].uppercase(),
                                    path = m.groupValues[2],
                                    handler = fnName,
                                    filePath = path,
                                    line = line
                                )
                            )
                        }
                        rustRouteRegex.findAll(content).forEach { m ->
                            val line = content.substring(0, m.range.first).count { it == '\n' } + 1
                            endpoints.add(
                                BlueprintEndpointNode(
                                    method = "ROUTE",
                                    path = m.groupValues[1],
                                    handler = path.substringAfterLast('/'),
                                    filePath = path,
                                    line = line
                                )
                            )
                        }
                    }
                    "php" -> {
                        laravelRouteRegex.findAll(content).forEach { m ->
                            val line = content.substring(0, m.range.first).count { it == '\n' } + 1
                            endpoints.add(
                                BlueprintEndpointNode(
                                    method = m.groupValues[1].uppercase(),
                                    path = m.groupValues[2],
                                    handler = path.substringAfterLast('/'),
                                    filePath = path,
                                    line = line
                                )
                            )
                        }
                    }
                    "cs" -> {
                        dotnetRouteRegex.findAll(content).forEach { m ->
                            val line = content.substring(0, m.range.first).count { it == '\n' } + 1
                            endpoints.add(
                                BlueprintEndpointNode(
                                    method = m.groupValues[1].uppercase(),
                                    path = m.groupValues[2],
                                    handler = path.substringAfterLast('/'),
                                    filePath = path,
                                    line = line
                                )
                            )
                        }
                    }
                }

                webRouteRegex.findAll(content).forEach { m ->
                    val routePath = m.groupValues[1].ifBlank { m.groupValues[2] }
                    if (routePath.isNotBlank()) {
                        val line = content.substring(0, m.range.first).count { it == '\n' } + 1
                        routes.add(BlueprintRouteNode(routePath, routePath, path, line))
                    }
                }

                modelRegex.findAll(content).forEach { m ->
                    val name = m.groupValues[1]
                    if (name.length in 3..40) models.add(name)
                }
            }

            val hasBuildManifest = paths.any {
                val lower = it.lowercase()
                lower.endsWith("build.gradle.kts") || lower.endsWith("build.gradle") ||
                    lower.endsWith("package.json") || lower.endsWith("requirements.txt") ||
                    lower.endsWith("pyproject.toml") || lower.endsWith("pubspec.yaml") ||
                    lower.endsWith("cargo.toml") || lower.endsWith("go.mod") ||
                    lower.endsWith("composer.json") || lower.endsWith(".csproj") ||
                    lower.endsWith("index.html")
            }
            val hasEntryPoint = paths.any {
                val lower = it.lowercase()
                "main" in lower || "app" in lower || "index." in lower || "server" in lower
            }
            val hasCiWorkflow = paths.any { ".github/workflows/" in it }

            val checks = listOf(
                ReadinessCheckItem(
                    label = "Build Manifest / Config",
                    passed = hasBuildManifest,
                    detail = if (hasBuildManifest) "Manifest present for ${framework.packageManager.command}" else "No package/build manifest detected yet"
                ),
                ReadinessCheckItem(
                    label = "Application Entry Point",
                    passed = hasEntryPoint,
                    detail = if (hasEntryPoint) "Entry module located in workspace" else "Add a Main/App/Index entry file"
                ),
                ReadinessCheckItem(
                    label = "Static Syntax & Security",
                    passed = diagnosticErrorCount == 0,
                    detail = if (diagnosticErrorCount == 0) "0 errors across ${paths.size} files" else "$diagnosticErrorCount error(s) need attention"
                ),
                ReadinessCheckItem(
                    label = "CI / Export Pipeline",
                    passed = hasCiWorkflow,
                    detail = if (hasCiWorkflow) "GitHub Actions workflow configured" else "Export ZIP or add CI workflow"
                )
            )

            ProjectBlueprint(
                framework = framework,
                screens = screens.distinctBy { "${it.name}:${it.filePath}" },
                routes = routes.distinctBy { "${it.path}:${it.filePath}" },
                endpoints = endpoints.distinctBy { "${it.method}:${it.path}" },
                models = models.take(20),
                readinessChecks = checks,
                totalFiles = paths.size
            )
        }

    private fun detectUiPrimitives(snippet: String): List<String> {
        val primitives = listOf(
            "Scaffold", "TopAppBar", "LazyColumn", "LazyRow", "Column", "Row",
            "Card", "Surface", "TextField", "OutlinedTextField", "Button",
            "NavigationBar", "ModalBottomSheet", "WebView", "ListView", "AppBar", "Form"
        )
        return primitives.filter { it in snippet }.take(6)
    }

    private fun detectInteractiveLabels(snippet: String): List<String> {
        val labelRegex = Regex("""(?:Text|label|title)\s*(?:\(|=)\s*["']([^"'\n]{2,28})["']""")
        return labelRegex.findAll(snippet).map { it.groupValues[1] }.distinct().take(5).toList()
    }
}
