package com.valdevra.sdk.diagnostics

import kotlinx.serialization.Serializable

/**
 * Native Kotlin/Java compiler error, Gradle failure, Jetpack Compose runtime error,
 * and Android Logcat stack trace analyzer mapping raw logs to root-cause categories,
 * file/line locations, related stack frames, and actionable repair hints.
 */
@Serializable
enum class ErrorCategory(val label: String) {
    COMPILER_ERROR("Kotlin Compiler"),
    UNRESOLVED_REFERENCE("Unresolved Symbol"),
    GRADLE_DEPENDENCY("Gradle / Dependency"),
    COMPOSE_RUNTIME("Jetpack Compose Runtime"),
    RESOURCE_MANIFEST("Resource / Manifest"),
    NULL_POINTER("NullPointerException"),
    ROOM_SCHEMA("Room / SQLite"),
    PERMISSION_SECURITY("Security / Permission"),
    NETWORK_IO("Network / IO"),
    OUT_OF_MEMORY("OutOfMemoryError"),
    STATE_OR_CAST("State / Type Cast"),
    UNKNOWN("General Runtime")
}

@Serializable
data class ParsedDiagnostic(
    val category: ErrorCategory,
    val summary: String,
    val filePath: String? = null,
    val line: Int? = null,
    val column: Int? = null,
    val suggestedFix: String,
    val relatedFiles: List<String> = emptyList(),
    val isFatal: Boolean = false
)

object ValdevraErrorAnalyzer {

    private val kotlinCompilerRegex = Regex("""(?:^|\s)e:\s+(?:file://)?([^\s:]+\.(?:kt|kts)):(\d+):(\d+)\s+(.+)""")
    private val javaCompilerRegex = Regex("""([^\s:]+\.java):(\d+):\s+error:\s+(.+)""")
    private val stackFrameRegex = Regex("""at\s+[\w.$]+\(([\w.-]+\.(?:kt|java)):(\d+)\)""")
    private val causedByRegex = Regex("""Caused by:\s+([\w.$]+)(?::\s*(.*))?""")
    private val fatalExceptionRegex = Regex("""FATAL EXCEPTION:\s*(\S+)?""")
    private val logcatErrorRegex = Regex("""^\d{2}-\d{2}\s+\d{2}:\d{2}:\d{2}\.\d+\s+\d+\s+\d+\s+E\s+([^\s:]+):\s+(.+)""")
    private val missingClassRegex = Regex("""([\w.$]*Exception|OutOfMemoryError|NoClassDefFoundError|NoSuchMethodError)(?::\s*([^\n]+))?""")

    fun analyze(rawLog: String): List<ParsedDiagnostic> {
        if (rawLog.isBlank()) return emptyList()
        val results = mutableListOf<ParsedDiagnostic>()
        val isFatalLog = fatalExceptionRegex.containsMatchIn(rawLog) ||
            "androidruntime" in rawLog.lowercase() && "exception" in rawLog.lowercase()

        val allStackFrames = stackFrameRegex.findAll(rawLog)
            .map { it.groupValues[1] to it.groupValues[2].toIntOrNull() }
            .toList()
        val uniqueRelatedFiles = allStackFrames.map { it.first }.distinct().take(12)

        rawLog.lines().forEach { line ->
            val trimmed = line.trim()
            kotlinCompilerRegex.find(trimmed)?.let { m ->
                val path = m.groupValues[1]
                val lineNo = m.groupValues[2].toIntOrNull()
                val colNo = m.groupValues[3].toIntOrNull()
                val msg = m.groupValues[4].trim()
                val lowerMsg = msg.lowercase()
                val isUnresolved = "unresolved reference" in lowerMsg
                val isCompose = "@composable" in lowerMsg || "composition" in lowerMsg
                val category = when {
                    isUnresolved -> ErrorCategory.UNRESOLVED_REFERENCE
                    isCompose -> ErrorCategory.COMPOSE_RUNTIME
                    else -> ErrorCategory.COMPILER_ERROR
                }
                val fix = when (category) {
                    ErrorCategory.UNRESOLVED_REFERENCE ->
                        "Verify import statements, package name, or Gradle dependency providing the symbol."
                    ErrorCategory.COMPOSE_RUNTIME ->
                        "Ensure @Composable functions are invoked only inside a @Composable scope or LaunchedEffect."
                    else ->
                        "Check parameter types, nullability, and syntax at line ${lineNo ?: 0}."
                }
                results.add(
                    ParsedDiagnostic(
                        category = category,
                        summary = msg,
                        filePath = path,
                        line = lineNo,
                        column = colNo,
                        suggestedFix = fix,
                        relatedFiles = uniqueRelatedFiles,
                        isFatal = false
                    )
                )
                return@forEach
            }

            javaCompilerRegex.find(trimmed)?.let { m ->
                val path = m.groupValues[1]
                val lineNo = m.groupValues[2].toIntOrNull()
                val msg = m.groupValues[3].trim()
                results.add(
                    ParsedDiagnostic(
                        category = ErrorCategory.COMPILER_ERROR,
                        summary = msg,
                        filePath = path,
                        line = lineNo,
                        suggestedFix = "Check Java symbol imports, method signatures, and syntax at line ${lineNo ?: 0}.",
                        relatedFiles = uniqueRelatedFiles,
                        isFatal = false
                    )
                )
            }
        }

        if (results.isEmpty()) {
            val causedBy = causedByRegex.find(rawLog)
            val fallbackEx = if (causedBy == null) missingClassRegex.find(rawLog) else null
            val firstFrame = allStackFrames.firstOrNull()
            val exName = causedBy?.groupValues?.getOrNull(1)
                ?: fallbackEx?.groupValues?.getOrNull(1).orEmpty()
            val exMsg = causedBy?.groupValues?.getOrNull(2)
                ?: fallbackEx?.groupValues?.getOrNull(2).orEmpty()
            val lower = rawLog.lowercase()

            val (category, fix) = classifyFailure(lower)

            val logcatSummary = rawLog.lines()
                .mapNotNull { logcatErrorRegex.find(it.trim()) }
                .firstOrNull()
                ?.let { "${it.groupValues[1]}: ${it.groupValues[2].trim()}" }

            if (causedBy != null || fallbackEx != null || firstFrame != null || logcatSummary != null || category != ErrorCategory.UNKNOWN) {
                val summary = when {
                    exName.isNotBlank() -> "$exName${if (exMsg.isNotBlank()) ": ${exMsg.trim()}" else ""}"
                    !logcatSummary.isNullOrBlank() -> logcatSummary
                    else -> rawLog.lines().firstOrNull { it.isNotBlank() }?.take(160).orEmpty()
                }
                results.add(
                    ParsedDiagnostic(
                        category = category,
                        summary = summary,
                        filePath = firstFrame?.first,
                        line = firstFrame?.second,
                        suggestedFix = fix,
                        relatedFiles = uniqueRelatedFiles,
                        isFatal = isFatalLog
                    )
                )
            }
        }

        return results.distinctBy { "${it.category}_${it.filePath}_${it.line}_${it.summary}" }
    }

    fun formatReportMarkdown(diagnostics: List<ParsedDiagnostic>): String = buildString {
        if (diagnostics.isEmpty()) {
            appendLine("No structured compiler, Gradle, or runtime diagnostics detected.")
            return@buildString
        }
        appendLine("## Diagnostics Summary (${diagnostics.size})")
        diagnostics.forEachIndexed { idx, d ->
            val loc = d.filePath?.let { path ->
                buildString {
                    append(path)
                    if (d.line != null) append(":${d.line}")
                    if (d.column != null) append(":${d.column}")
                }
            } ?: "unknown location"
            val fatalBadge = if (d.isFatal) " [FATAL]" else ""
            appendLine("${idx + 1}. **[${d.category.label}]$fatalBadge** `$loc` — ${d.summary}")
            appendLine("   - Fix: ${d.suggestedFix}")
            if (d.relatedFiles.size > 1) {
                appendLine("   - Related frames: ${d.relatedFiles.take(5).joinToString(", ")}")
            }
        }
    }.trim()

    private fun classifyFailure(lower: String): Pair<ErrorCategory, String> = when {
        "outofmemoryerror" in lower || "failed to allocate" in lower ->
            ErrorCategory.OUT_OF_MEMORY to "Downsample bitmaps, paginate large lists with LazyColumn, and avoid retaining Activity references."
        "default firebaseapp is not initialized" in lower || "google-services.json" in lower ->
            ErrorCategory.RESOURCE_MANIFEST to "Provision Firebase and add app/google-services.json, or guard FirebaseApp.initializeApp(context) returning null before calling Firebase SDKs."
        "android:exported needs to be explicitly specified" in lower || ("targeting s+" in lower && "exported" in lower) ->
            ErrorCategory.RESOURCE_MANIFEST to "Add android:exported=\"true\" (or \"false\") to every activity, service, or receiver declaring an <intent-filter> in AndroidManifest.xml."
        "validatesigningrelease" in lower || ("keystore" in lower && ("password" in lower || "tampered" in lower || "not found" in lower)) || "signingconfig" in lower ->
            ErrorCategory.PERMISSION_SECURITY to "Verify release keystore path and signing password environment variables/CI secrets without committing credentials to the repository."
        "missing class" in lower && ("r8" in lower || "minify" in lower || "proguard" in lower) || "missing_rules.txt" in lower ->
            ErrorCategory.GRADLE_DEPENDENCY to "Add targeted -keep or -dontwarn rules for the missing class in app/proguard-rules.pro and verify transitive dependencies."
        "compositionlocal" in lower || "composable invocations" in lower || "not provided" in lower && "compose" in lower || "rememberobserver" in lower ->
            ErrorCategory.COMPOSE_RUNTIME to "Wrap the UI in the required CompositionLocalProvider / Theme and keep @Composable calls inside Compose scopes."
        "activitynotfoundexception" in lower || "resources\$notfoundexception" in lower || "inflateexception" in lower ->
            ErrorCategory.RESOURCE_MANIFEST to "Register the Activity in AndroidManifest.xml and verify drawable/string resource IDs exist."
        "nullpointerexception" in lower ->
            ErrorCategory.NULL_POINTER to "Use safe calls (?.), Elvis defaults (?:), or verify lifecycle initialization before dereferencing."
        "securityexception" in lower || "permission denied" in lower ->
            ErrorCategory.PERMISSION_SECURITY to "Declare the permission in AndroidManifest.xml and request runtime permission in Compose before calling the API."
        "duplicate class" in lower || "found in modules" in lower ->
            ErrorCategory.GRADLE_DEPENDENCY to "Exclude the conflicting transitive artifact or align dependency versions via your version catalog / BOM."
        "manifest merger failed" in lower ->
            ErrorCategory.RESOURCE_MANIFEST to "Inspect merged manifest conflicts and add tools:replace or align conflicting attribute values across libraries."
        "[ksp]" in lower || ("ksp" in lower && ("error" in lower || "failed" in lower)) || "annotation processor" in lower ->
            ErrorCategory.GRADLE_DEPENDENCY to "Ensure the KSP plugin version matches the Kotlin version in gradle/libs.versions.toml and review annotated Room/Serialization classes."
        "sqlite" in lower || "room" in lower || "schema" in lower || "cannot verify the data integrity" in lower ->
            ErrorCategory.ROOM_SCHEMA to "Bump Room database version and add a Migration or verify column/entity definitions."
        "could not resolve" in lower || "gradle" in lower || "incompatible" in lower && "kotlin" in lower ->
            ErrorCategory.GRADLE_DEPENDENCY to "Check library coordinates, repository declarations, and Kotlin/AGP version compatibility."
        "unknownhostexception" in lower || "sockettimeoutexception" in lower || "connectexception" in lower ->
            ErrorCategory.NETWORK_IO to "Check device connectivity, HTTPS endpoint URL, and add graceful offline retry/fallback."
        "classcastexception" in lower || "illegalstateexception" in lower || "indexoutofboundsexception" in lower ->
            ErrorCategory.STATE_OR_CAST to "Guard type casts with 'as?', validate collection bounds before indexing, and check state preconditions."
        else ->
            ErrorCategory.UNKNOWN to "Inspect the top stack frame and verify preconditions and nullability."
    }
}
