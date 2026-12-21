package com.valdevra.sdk.diagnostics

import kotlinx.serialization.Serializable

/**
 * Native Kotlin compiler error, Gradle failure, and Android stack trace analyzer
 * mapping raw logs to root-cause categories, file/line locations, and repair hints.
 */
@Serializable
enum class ErrorCategory(val label: String) {
    COMPILER_ERROR("Kotlin Compiler"),
    UNRESOLVED_REFERENCE("Unresolved Symbol"),
    GRADLE_DEPENDENCY("Gradle / Dependency"),
    NULL_POINTER("NullPointerException"),
    ROOM_SCHEMA("Room / SQLite"),
    PERMISSION_SECURITY("Security / Permission"),
    NETWORK_IO("Network / IO"),
    UNKNOWN("General Runtime")
}

@Serializable
data class ParsedDiagnostic(
    val category: ErrorCategory,
    val summary: String,
    val filePath: String? = null,
    val line: Int? = null,
    val column: Int? = null,
    val suggestedFix: String
)

object ValdevraErrorAnalyzer {

    private val kotlinCompilerRegex = Regex("""e:\s+(?:file://)?([^\s:]+\.kt):(\d+):(\d+)\s+(.+)""")
    private val stackFrameRegex = Regex("""at\s+[\w.$]+\(([\w.-]+\.(?:kt|java)):(\d+)\)""")
    private val causedByRegex = Regex("""Caused by:\s+([\w.$]+)(?::\s*(.*))?""")

    fun analyze(rawLog: String): List<ParsedDiagnostic> {
        if (rawLog.isBlank()) return emptyList()
        val results = mutableListOf<ParsedDiagnostic>()

        rawLog.lines().forEach { line ->
            val trimmed = line.trim()
            kotlinCompilerRegex.find(trimmed)?.let { m ->
                val path = m.groupValues[1]
                val lineNo = m.groupValues[2].toIntOrNull()
                val colNo = m.groupValues[3].toIntOrNull()
                val msg = m.groupValues[4].trim()
                val isUnresolved = "unresolved reference" in msg.lowercase()
                results.add(
                    ParsedDiagnostic(
                        category = if (isUnresolved) ErrorCategory.UNRESOLVED_REFERENCE else ErrorCategory.COMPILER_ERROR,
                        summary = msg,
                        filePath = path,
                        line = lineNo,
                        column = colNo,
                        suggestedFix = if (isUnresolved) {
                            "Verify import statements, package name, or Gradle dependency providing the symbol."
                        } else {
                            "Check parameter types, nullability, and syntax at line ${lineNo ?: 0}."
                        }
                    )
                )
            }
        }

        if (results.isEmpty()) {
            val causedBy = causedByRegex.find(rawLog)
            val firstFrame = stackFrameRegex.find(rawLog)
            val exName = causedBy?.groupValues?.getOrNull(1).orEmpty()
            val exMsg = causedBy?.groupValues?.getOrNull(2).orEmpty()
            val lower = rawLog.lowercase()

            val (category, fix) = when {
                "nullpointerexception" in lower -> ErrorCategory.NULL_POINTER to "Use safe calls (?.), Elvis defaults (?:), or verify lifecycle initialization before dereferencing."
                "securityexception" in lower || "permission denied" in lower -> ErrorCategory.PERMISSION_SECURITY to "Declare the permission in AndroidManifest.xml and request runtime permission in Compose before calling the API."
                "sqlite" in lower || "room" in lower || "schema" in lower -> ErrorCategory.ROOM_SCHEMA to "Bump Room database version and add a Migration or verify column/entity definitions."
                "could not resolve" in lower || "gradle" in lower -> ErrorCategory.GRADLE_DEPENDENCY to "Check library coordinates, repository declarations, and Kotlin/AGP version compatibility."
                "unknownhostexception" in lower || "sockettimeoutexception" in lower -> ErrorCategory.NETWORK_IO to "Check device connectivity, HTTPS endpoint URL, and add graceful offline retry/fallback."
                else -> ErrorCategory.UNKNOWN to "Inspect the top stack frame and verify preconditions and nullability."
            }

            if (causedBy != null || firstFrame != null || category != ErrorCategory.UNKNOWN) {
                val summary = if (exName.isNotBlank()) {
                    "$exName${if (exMsg.isNotBlank()) ": $exMsg" else ""}"
                } else {
                    rawLog.lines().firstOrNull { it.isNotBlank() }?.take(160).orEmpty()
                }
                results.add(
                    ParsedDiagnostic(
                        category = category,
                        summary = summary,
                        filePath = firstFrame?.groupValues?.getOrNull(1),
                        line = firstFrame?.groupValues?.getOrNull(2)?.toIntOrNull(),
                        suggestedFix = fix
                    )
                )
            }
        }

        return results.distinctBy { "${it.category}_${it.filePath}_${it.line}_${it.summary}" }
    }
}
