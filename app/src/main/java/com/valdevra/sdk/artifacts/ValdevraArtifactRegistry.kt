package com.valdevra.sdk.artifacts

import com.valdevra.sdk.core.ValdevraSecurityPolicy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import java.security.MessageDigest
import java.util.UUID

@Serializable
enum class ArtifactKind(val label: String) {
    SOURCE("Source File"),
    TEST("Test Suite"),
    REPORT("Verification Report"),
    BUILD_BUNDLE("Build Bundle"),
    EXPORT_ZIP("Export Archive"),
    TEMPLATE("Scaffolded Template")
}

/**
 * Lightweight artifact metadata record. Large generated payloads remain on disk/storage;
 * only provenance, size, and SHA-256 digest are tracked here.
 */
@Serializable
data class ArtifactRecord(
    val id: String = "art_${UUID.randomUUID().toString().take(8)}",
    val projectId: String,
    val path: String,
    val kind: ArtifactKind,
    val sizeBytes: Long,
    val sha256: String,
    val origin: String,
    val summary: String = "",
    val createdAtMs: Long = System.currentTimeMillis()
)

class ValdevraArtifactRegistry(
    private val securityPolicy: ValdevraSecurityPolicy = ValdevraSecurityPolicy(),
    private val maxRecords: Int = 200
) {
    private val _artifacts = MutableStateFlow<List<ArtifactRecord>>(emptyList())
    val artifacts: StateFlow<List<ArtifactRecord>> = _artifacts.asStateFlow()

    fun registerContent(
        projectId: String,
        path: String,
        kind: ArtifactKind,
        content: String,
        origin: String,
        summary: String = ""
    ): ArtifactRecord {
        val bytes = content.toByteArray(Charsets.UTF_8)
        val record = ArtifactRecord(
            projectId = projectId,
            path = path.trim().replace('\\', '/').trimStart('/'),
            kind = kind,
            sizeBytes = bytes.size.toLong(),
            sha256 = sha256Hex(bytes),
            origin = securityPolicy.redactSecrets(origin),
            summary = securityPolicy.redactSecrets(summary.take(240))
        )
        _artifacts.update { (listOf(record) + it).take(maxRecords) }
        return record
    }

    fun registerBinaryMetadata(
        projectId: String,
        path: String,
        kind: ArtifactKind,
        sizeBytes: Long,
        sha256: String,
        origin: String,
        summary: String = ""
    ): ArtifactRecord {
        val record = ArtifactRecord(
            projectId = projectId,
            path = path.trim().replace('\\', '/').trimStart('/'),
            kind = kind,
            sizeBytes = sizeBytes.coerceAtLeast(0L),
            sha256 = sha256.trim().lowercase(),
            origin = securityPolicy.redactSecrets(origin),
            summary = securityPolicy.redactSecrets(summary.take(240))
        )
        _artifacts.update { (listOf(record) + it).take(maxRecords) }
        return record
    }

    fun forProject(projectId: String): List<ArtifactRecord> =
        _artifacts.value.filter { it.projectId == projectId }

    fun clear() {
        _artifacts.value = emptyList()
    }

    fun exportManifestMarkdown(projectId: String? = null): String {
        val list = if (projectId != null) forProject(projectId) else _artifacts.value
        return buildString {
            appendLine("# Valdevra Artifact Manifest")
            appendLine()
            if (list.isEmpty()) {
                appendLine("_No artifacts registered yet._")
            } else {
                appendLine("| Kind | Path | Bytes | SHA-256 (short) | Origin |")
                appendLine("| --- | --- | ---: | --- | --- |")
                list.forEach { a ->
                    appendLine("| ${a.kind.label} | `${a.path}` | ${a.sizeBytes} | `${a.sha256.take(12)}` | ${a.origin} |")
                }
            }
        }
    }

    companion object {
        fun sha256Hex(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            return buildString(digest.size * 2) {
                for (b in digest) {
                    append(((b.toInt() ushr 4) and 0xF).toString(16))
                    append((b.toInt() and 0xF).toString(16))
                }
            }
        }
    }
}
