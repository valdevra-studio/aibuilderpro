package com.example.core.tools

import com.example.core.common.BuildDiagnostic
import com.example.core.common.DiagnosticSeverity
import com.example.core.common.FrameworkType
import com.example.core.database.StudioRepository
import com.example.core.storage.ProjectIndexer
import com.example.core.storage.StaticAnalyzer
import com.example.core.storage.WorkspaceStorage
import org.json.JSONObject

sealed interface ToolExecutionResult {
    val summary: String
    val success: Boolean

    data class Ok(override val summary: String, val payload: String = "") : ToolExecutionResult {
        override val success = true
    }

    data class NeedsApproval(
        val actionId: String,
        val toolName: String,
        val targetPath: String,
        val previewDiff: String,
        override val summary: String
    ) : ToolExecutionResult {
        override val success = false
    }

    data class Error(override val summary: String) : ToolExecutionResult {
        override val success = false
    }
}

class AgentToolExecutor(
    private val repository: StudioRepository,
    private val storage: WorkspaceStorage,
    private val analyzer: StaticAnalyzer,
    private val indexer: ProjectIndexer
) {
    @Volatile
    private var valdevra: com.valdevra.sdk.Valdevra? = null

    fun attachValdevra(sdk: com.valdevra.sdk.Valdevra) {
        valdevra = sdk
    }

    private fun validatePathIfSdkAttached(path: String): String? {
        val check = valdevra?.safePatchEngine?.validatePath(path)
        return if (check is com.valdevra.sdk.core.ValdevraResult.Failure) check.message else null
    }

    suspend fun execute(
        projectId: String,
        toolName: String,
        args: JSONObject,
        requireApprovalForDestructive: Boolean = true
    ): ToolExecutionResult {
        return try {
            when (toolName) {
                "list_files" -> {
                    val files = storage.listSourcePaths(projectId)
                    repository.logAudit(projectId, toolName, "/", "${files.size} files listed", "OK")
                    ToolExecutionResult.Ok(
                        summary = "Listed ${files.size} files",
                        payload = files.joinToString("\n")
                    )
                }

                "read_file" -> {
                    val path = args.getString("path")
                    val content = storage.readFile(projectId, path)
                    repository.logAudit(projectId, toolName, path, "Read ${content.length} chars", "OK")
                    ToolExecutionResult.Ok("Read $path (${content.length} chars)", content)
                }

                "write_file", "create_file", "update_file" -> {
                    val path = args.getString("path")
                    validatePathIfSdkAttached(path)?.let { blocked ->
                        repository.logAudit(projectId, toolName, path, blocked, "DENIED")
                        return ToolExecutionResult.Error(blocked)
                    }
                    val rawContent = args.getString("content")
                    val repaired = valdevra?.autoRepairFileContent(path, rawContent)
                    val content = repaired?.content?.takeIf { it.isNotBlank() } ?: rawContent
                    val outcome = storage.writeFile(projectId, path, content, saveHistorySnapshot = true)
                    valdevra?.artifactRegistry?.registerContent(
                        projectId = projectId,
                        path = path,
                        kind = if (path.contains("/test/", ignoreCase = true) || path.endsWith("Test.kt", true)) {
                            com.valdevra.sdk.artifacts.ArtifactKind.TEST
                        } else {
                            com.valdevra.sdk.artifacts.ArtifactKind.SOURCE
                        },
                        content = content,
                        origin = "AgentToolExecutor/$toolName",
                        summary = if (repaired?.wasRepaired == true) "Auto-repaired: ${repaired.appliedFixes.joinToString()}" else "Written by tool"
                    )
                    val verb = if (outcome.created) "Created" else "Updated"
                    repository.logAudit(projectId, toolName, path, "$verb (${outcome.charsWritten} chars)", "OK")
                    ToolExecutionResult.Ok("$verb $path (${outcome.charsWritten} chars)")
                }

                "delete_file" -> {
                    val path = args.getString("path")
                    validatePathIfSdkAttached(path)?.let { blocked ->
                        repository.logAudit(projectId, toolName, path, blocked, "DENIED")
                        return ToolExecutionResult.Error(blocked)
                    }
                    if (requireApprovalForDestructive) {
                        val oldContent = storage.readFile(projectId, path, maxChars = 1200)
                        repository.logAudit(projectId, toolName, path, "Awaiting user approval", "PENDING")
                        return ToolExecutionResult.NeedsApproval(
                            actionId = "${toolName}_${System.currentTimeMillis()}",
                            toolName = toolName,
                            targetPath = path,
                            previewDiff = oldContent.lines().take(20).joinToString("\n") { "- $it" },
                            summary = "Delete $path requires approval"
                        )
                    }
                    val deleted = storage.deletePath(projectId, path)
                    repository.logAudit(projectId, toolName, path, "Deleted=$deleted", if (deleted) "OK" else "ERROR")
                    if (deleted) ToolExecutionResult.Ok("Deleted $path")
                    else ToolExecutionResult.Error("Could not delete $path")
                }

                "rename_file", "move_file" -> {
                    val oldPath = args.getString("oldPath")
                    val newPath = args.getString("newPath")
                    validatePathIfSdkAttached(oldPath)?.let { blocked ->
                        return ToolExecutionResult.Error(blocked)
                    }
                    validatePathIfSdkAttached(newPath)?.let { blocked ->
                        return ToolExecutionResult.Error(blocked)
                    }
                    val ok = storage.renameOrMove(projectId, oldPath, newPath)
                    repository.logAudit(projectId, toolName, "$oldPath -> $newPath", "Moved=$ok", if (ok) "OK" else "ERROR")
                    if (ok) ToolExecutionResult.Ok("Moved $oldPath to $newPath")
                    else ToolExecutionResult.Error("Failed to move $oldPath")
                }

                "search_code" -> {
                    val query = args.getString("query")
                    val hits = storage.searchInsideFiles(projectId, query)
                    repository.logAudit(projectId, toolName, query, "${hits.size} matches", "OK")
                    ToolExecutionResult.Ok(
                        summary = "Found ${hits.size} matches for '$query'",
                        payload = hits.joinToString("\n") { "${it.relativePath}:${it.lineNumber}: ${it.linePreview}" }
                    )
                }

                "replace_code", "apply_patch" -> {
                    val path = args.getString("path")
                    val target = args.getString("target")
                    val replacement = args.getString("replacement")
                    val allowMultiple = args.optBoolean("allowMultiple", false)
                    val sdk = valdevra
                    if (sdk != null) {
                        val res = sdk.applySafePatch(
                            projectId = projectId,
                            relativePath = path,
                            targetSnippet = target,
                            replacementSnippet = replacement,
                            allowMultiple = allowMultiple,
                            description = "Applied via $toolName"
                        )
                        return when (res) {
                            is com.valdevra.sdk.core.ValdevraResult.Success -> {
                                repository.logAudit(projectId, toolName, path, "Applied safe patch", "OK")
                                ToolExecutionResult.Ok("Patched $path (+${res.value.snapshot.linesAdded}/-${res.value.snapshot.linesRemoved})")
                            }
                            is com.valdevra.sdk.core.ValdevraResult.Failure -> {
                                repository.logAudit(projectId, toolName, path, res.message, "ERROR")
                                ToolExecutionResult.Error(res.message)
                            }
                        }
                    }
                    val current = storage.readFile(projectId, path)
                    if (target !in current) {
                        return ToolExecutionResult.Error("Target snippet not found in $path")
                    }
                    val updated = if (allowMultiple) current.replace(target, replacement) else current.replaceFirst(target, replacement)
                    storage.writeFile(projectId, path, updated, saveHistorySnapshot = true)
                    repository.logAudit(projectId, toolName, path, "Applied patch", "OK")
                    ToolExecutionResult.Ok("Patched $path")
                }

                "run_linter" -> {
                    val diags = analyzer.analyzeProject(projectId)
                    val errors = diags.count { it.severity == DiagnosticSeverity.ERROR }
                    val warnings = diags.count { it.severity == DiagnosticSeverity.WARNING }
                    repository.logAudit(projectId, toolName, "/", "$errors errors, $warnings warnings", "OK")
                    ToolExecutionResult.Ok(
                        summary = "Static check: $errors errors, $warnings warnings",
                        payload = diags.joinToString("\n") { "${it.severity.name}: ${it.filePath}:${it.line} - ${it.message}" }
                    )
                }

                "security_audit" -> {
                    val files = storage.listSourcePaths(projectId).take(120).associateWith {
                        storage.readFile(projectId, it, maxChars = 40_000)
                    }
                    val report = com.valdevra.sdk.security.ValdevraSecurityAuditor.auditFiles(files)
                    repository.logAudit(projectId, toolName, "/", "${report.findings.size} findings (passed=${report.passed})", "OK")
                    ToolExecutionResult.Ok(
                        summary = "Security audit: ${if (report.passed) "PASSED" else "ISSUES FOUND"} (${report.criticalCount} critical, ${report.highCount} high)",
                        payload = report.findings.take(40).joinToString("\n") { "[${it.severity}] ${it.filePath}:${it.line} — ${it.message}" }
                    )
                }

                "quality_gate" -> {
                    val sdk = valdevra ?: return ToolExecutionResult.Error("Valdevra SDK not attached for quality_gate")
                    val report = sdk.runQualityGate(projectId)
                    repository.logAudit(projectId, toolName, "/", "${report.passedCount}/${report.checks.size} checks passed", "OK")
                    ToolExecutionResult.Ok(
                        summary = "Quality Gate: ${if (report.gatePassed) "PASSED" else "FAILED"} (${report.passedCount}/${report.checks.size})",
                        payload = report.toMarkdown()
                    )
                }

                "inspect_project" -> {
                    val project = repository.getProject(projectId)
                    val symbols = indexer.extractSymbols(projectId)
                    val paths = storage.listSourcePaths(projectId)
                    val framework = project?.let { FrameworkType.fromId(it.frameworkId) }
                    ToolExecutionResult.Ok(
                        summary = "${project?.name ?: projectId}: ${paths.size} files, ${symbols.size} symbols (${framework?.displayName ?: "Unknown"})",
                        payload = paths.take(50).joinToString("\n")
                    )
                }

                "inspect_dependencies" -> {
                    val deps = inspectDependencies(projectId)
                    repository.logAudit(projectId, toolName, "/", "${deps.size} dependency entries", "OK")
                    ToolExecutionResult.Ok(
                        summary = "Inspected ${deps.size} dependency declaration(s)",
                        payload = deps.joinToString("\n")
                    )
                }

                "search_files" -> {
                    val query = args.optString("query").trim()
                    val files = storage.listSourcePaths(projectId)
                        .let { list -> if (query.isBlank()) list else list.filter { it.contains(query, ignoreCase = true) } }
                    repository.logAudit(projectId, toolName, query.ifBlank { "/" }, "${files.size} matching paths", "OK")
                    ToolExecutionResult.Ok(
                        summary = "Matched ${files.size} file(s)",
                        payload = files.joinToString("\n")
                    )
                }

                "search_symbols" -> {
                    val query = args.optString("query").trim()
                    val hits = indexer.findSymbolDefinitions(projectId, query)
                    repository.logAudit(projectId, toolName, query.ifBlank { "*" }, "${hits.size} symbols", "OK")
                    ToolExecutionResult.Ok(
                        summary = "Found ${hits.size} symbol(s)" + if (query.isNotBlank()) " matching '$query'" else "",
                        payload = hits.take(60).joinToString("\n") { "${it.kind} ${it.name} — ${it.filePath}:${it.line}" }
                    )
                }

                "create_backup", "export_project" -> {
                    val project = repository.getProject(projectId)
                    val backup = storage.createInternalBackup(projectId, project?.name ?: projectId)
                    repository.logAudit(projectId, toolName, backup.name, "Created ZIP archive (${backup.length()} bytes)", "OK")
                    ToolExecutionResult.Ok(
                        summary = "Archive created: ${backup.name} (${backup.length()} bytes)",
                        payload = backup.absolutePath
                    )
                }

                else -> ToolExecutionResult.Error("Unknown tool: $toolName")
            }
        } catch (se: SecurityException) {
            repository.logAudit(projectId, toolName, args.optString("path"), se.message ?: "Denied", "DENIED")
            ToolExecutionResult.Error(se.message ?: "Permission denied")
        } catch (e: Exception) {
            repository.logAudit(projectId, toolName, args.optString("path"), e.message ?: "Error", "ERROR")
            ToolExecutionResult.Error(e.localizedMessage ?: "Tool execution failed")
        }
    }

    suspend fun inspectDependencies(projectId: String): List<String> {
        val paths = storage.listSourcePaths(projectId)
        val deps = mutableListOf<String>()
        for (p in paths) {
            val lower = p.lowercase()
            if (lower.endsWith("build.gradle.kts") || lower.endsWith("build.gradle") ||
                lower.endsWith("package.json") || lower.endsWith("requirements.txt") ||
                lower.endsWith("pyproject.toml") || lower.endsWith("cargo.toml") ||
                lower.endsWith("pubspec.yaml") || lower.endsWith("go.mod") ||
                lower.endsWith("composer.json") || lower.endsWith(".csproj")
            ) {
                val content = storage.readFile(projectId, p, maxChars = 12_000)
                content.lines()
                    .filter { line ->
                        "implementation" in line || "api(" in line || "dependencies" in line ||
                            "\": \"" in line || "==" in line || ">=" in line ||
                            "PackageReference" in line || "require " in line || "\tgithub.com/" in line
                    }
                    .take(25)
                    .forEach { deps.add("$p -> ${it.trim()}") }
            }
        }
        return deps
    }

    suspend fun runStaticValidation(projectId: String): List<BuildDiagnostic> =
        analyzer.analyzeProject(projectId)
}
