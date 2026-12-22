package com.valdevra.sdk.patch

import com.valdevra.sdk.core.ValdevraResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import java.util.UUID

/**
 * Request describing an incremental, anchor-verified file patch that preserves unrelated code.
 */
@Serializable
data class PatchRequest(
    val relativePath: String,
    val originalContent: String,
    val targetSnippet: String,
    val replacementSnippet: String,
    val allowMultiple: Boolean = false,
    val description: String = "Incremental patch"
)

/**
 * Recorded snapshot enabling deterministic rollback of applied patches.
 */
@Serializable
data class PatchSnapshot(
    val id: String = "patch_${UUID.randomUUID().toString().take(8)}",
    val relativePath: String,
    val description: String,
    val previousContent: String,
    val newContent: String,
    val linesAdded: Int,
    val linesRemoved: Int,
    val diffPreview: String,
    val appliedAtMs: Long = System.currentTimeMillis()
)

@Serializable
data class PatchApplicationResult(
    val snapshot: PatchSnapshot,
    val updatedContent: String
)

/**
 * Native Kotlin Safe Patch Engine enforcing path hygiene, unique-anchor validation,
 * bounded diff generation, and rollback snapshots.
 */
class ValdevraSafePatchEngine(
    private val maxSnapshots: Int = 50
) {
    private val _snapshots = MutableStateFlow<List<PatchSnapshot>>(emptyList())
    val snapshots: StateFlow<List<PatchSnapshot>> = _snapshots.asStateFlow()

    fun validatePath(rawPath: String): ValdevraResult<String> {
        if (rawPath.contains('\u0000')) {
            return ValdevraResult.Failure("INVALID_PATH", "Target path contains null bytes.")
        }
        val normalized = rawPath.trim().replace('\\', '/').trimStart('/')
        if (normalized.isBlank() || normalized.endsWith('/')) {
            return ValdevraResult.Failure("INVALID_PATH", "Target path must refer to a file, not a blank or directory path.")
        }
        val segments = normalized.split('/')
        if (segments.any { it.isBlank() || it == ".." || it == "." }) {
            return ValdevraResult.Failure("PATH_TRAVERSAL_BLOCKED", "Path traversal or empty segments are not allowed: $rawPath")
        }
        val lower = normalized.lowercase()
        val fileName = segments.last().lowercase()
        val isProtected = fileName == "local.properties" ||
            fileName == "signing.properties" ||
            fileName == "secrets.properties" ||
            fileName == ".env" ||
            fileName.startsWith(".env.") ||
            fileName == "debug.keystore" ||
            fileName == "debug.keystore.base64" ||
            fileName == "google-services.json" ||
            fileName == "google_services.json" ||
            fileName.endsWith(".jks") ||
            fileName.endsWith(".keystore") ||
            fileName.endsWith(".p12") ||
            fileName.endsWith(".p8") ||
            fileName.endsWith(".pfx") ||
            fileName.endsWith(".pem") ||
            fileName.endsWith(".key") ||
            lower.startsWith(".git/")
        if (isProtected) {
            return ValdevraResult.Failure("PROTECTED_PATH_BLOCKED", "Refusing to patch protected/secret file: $normalized")
        }
        return ValdevraResult.Success(normalized)
    }

    fun applyPatch(request: PatchRequest): ValdevraResult<PatchApplicationResult> {
        val pathResult = validatePath(request.relativePath)
        if (pathResult is ValdevraResult.Failure) return pathResult
        val safePath = (pathResult as ValdevraResult.Success).value

        if (request.targetSnippet.isEmpty()) {
            return ValdevraResult.Failure("EMPTY_TARGET", "Patch target snippet cannot be empty.")
        }

        val occurrences = countOccurrences(request.originalContent, request.targetSnippet)
        if (occurrences == 0) {
            return ValdevraResult.Failure(
                code = "ANCHOR_NOT_FOUND",
                message = "Target snippet was not found in '$safePath'. Re-read the file before patching."
            )
        }
        if (occurrences > 1 && !request.allowMultiple) {
            return ValdevraResult.Failure(
                code = "AMBIGUOUS_ANCHOR",
                message = "Target snippet matched $occurrences locations in '$safePath'. Provide more context or set allowMultiple=true."
            )
        }

        val updated = if (request.allowMultiple) {
            request.originalContent.replace(request.targetSnippet, request.replacementSnippet)
        } else {
            request.originalContent.replaceFirst(request.targetSnippet, request.replacementSnippet)
        }

        val (added, removed, diff) = computeLineDiff(request.originalContent, updated)
        val snapshot = PatchSnapshot(
            relativePath = safePath,
            description = request.description.ifBlank { "Incremental patch" },
            previousContent = request.originalContent,
            newContent = updated,
            linesAdded = added,
            linesRemoved = removed,
            diffPreview = diff
        )
        _snapshots.update { (listOf(snapshot) + it).take(maxSnapshots) }
        return ValdevraResult.Success(PatchApplicationResult(snapshot = snapshot, updatedContent = updated))
    }

    /**
     * Atomically validates every patch request in a batch before applying any of them
     * or recording rollback snapshots.
     */
    fun applyBatchPatch(requests: List<PatchRequest>): ValdevraResult<List<PatchApplicationResult>> {
        if (requests.isEmpty()) {
            return ValdevraResult.Failure("EMPTY_BATCH", "Patch batch cannot be empty.")
        }
        val prepared = mutableListOf<PatchApplicationResult>()
        for (req in requests) {
            val pathResult = validatePath(req.relativePath)
            if (pathResult is ValdevraResult.Failure) return pathResult
            val safePath = (pathResult as ValdevraResult.Success).value
            if (req.targetSnippet.isEmpty()) {
                return ValdevraResult.Failure("EMPTY_TARGET", "Patch target snippet cannot be empty for '$safePath'.")
            }
            val occurrences = countOccurrences(req.originalContent, req.targetSnippet)
            if (occurrences == 0) {
                return ValdevraResult.Failure("ANCHOR_NOT_FOUND", "Target snippet not found in '$safePath'.")
            }
            if (occurrences > 1 && !req.allowMultiple) {
                return ValdevraResult.Failure("AMBIGUOUS_ANCHOR", "Target snippet matched $occurrences locations in '$safePath'.")
            }
            val updated = if (req.allowMultiple) {
                req.originalContent.replace(req.targetSnippet, req.replacementSnippet)
            } else {
                req.originalContent.replaceFirst(req.targetSnippet, req.replacementSnippet)
            }
            val (added, removed, diff) = computeLineDiff(req.originalContent, updated)
            val snapshot = PatchSnapshot(
                relativePath = safePath,
                description = req.description.ifBlank { "Batch incremental patch" },
                previousContent = req.originalContent,
                newContent = updated,
                linesAdded = added,
                linesRemoved = removed,
                diffPreview = diff
            )
            prepared.add(PatchApplicationResult(snapshot = snapshot, updatedContent = updated))
        }
        val newSnapshots = prepared.map { it.snapshot }.reversed()
        _snapshots.update { (newSnapshots + it).take(maxSnapshots) }
        return ValdevraResult.Success(prepared)
    }

    fun rollback(snapshotId: String): ValdevraResult<PatchSnapshot> {
        val snap = _snapshots.value.firstOrNull { it.id == snapshotId }
            ?: return ValdevraResult.Failure("SNAPSHOT_NOT_FOUND", "Patch snapshot '$snapshotId' not found.")
        return ValdevraResult.Success(snap)
    }

    fun clearHistory() {
        _snapshots.value = emptyList()
    }

    companion object {
        private fun countOccurrences(haystack: String, needle: String): Int {
            var count = 0
            var index = 0
            while (true) {
                val found = haystack.indexOf(needle, startIndex = index)
                if (found < 0) break
                count++
                index = found + needle.length
            }
            return count
        }

        /**
         * Prefix/suffix-trimmed bounded line-diff summary so insertions/deletions produce
         * accurate changed-line counts and concise previews without external dependencies.
         */
        fun computeLineDiff(before: String, after: String, maxLines: Int = 40): Triple<Int, Int, String> {
            val oldLines = before.lines()
            val newLines = after.lines()
            val minLen = minOf(oldLines.size, newLines.size)

            var prefix = 0
            while (prefix < minLen && oldLines[prefix] == newLines[prefix]) {
                prefix++
            }

            var suffix = 0
            while (suffix < (minLen - prefix) &&
                oldLines[oldLines.size - 1 - suffix] == newLines[newLines.size - 1 - suffix]
            ) {
                suffix++
            }

            val oldEnd = oldLines.size - suffix
            val newEnd = newLines.size - suffix
            val removed = (oldEnd - prefix).coerceAtLeast(0)
            val added = (newEnd - prefix).coerceAtLeast(0)

            val preview = mutableListOf<String>()
            if (prefix > 0 && (added > 0 || removed > 0)) {
                preview.add(" L$prefix: ${oldLines[prefix - 1]}")
            }
            for (i in prefix until oldEnd) {
                if (preview.size >= maxLines) break
                preview.add("-L${i + 1}: ${oldLines[i]}")
            }
            for (i in prefix until newEnd) {
                if (preview.size >= maxLines) break
                preview.add("+L${i + 1}: ${newLines[i]}")
            }
            if (suffix > 0 && (added > 0 || removed > 0) && preview.size < maxLines) {
                preview.add(" L${oldEnd + 1}: ${oldLines[oldEnd]}")
            }
            val omitted = (removed + added) - preview.count { it.startsWith("-") || it.startsWith("+") }
            if (omitted > 0) {
                preview.add("... ($omitted more changed line(s))")
            }
            return Triple(added, removed, preview.joinToString("\n"))
        }
    }
}
