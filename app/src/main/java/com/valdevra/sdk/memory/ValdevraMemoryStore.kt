package com.valdevra.sdk.memory

import com.valdevra.sdk.core.ValdevraResult
import com.valdevra.sdk.core.ValdevraSecurityPolicy
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import java.util.UUID

/**
 * Valdevra scoped memory system with provenance, expiration, deletion,
 * and automatic secret-leak rejection before persisting ordinary memory.
 */
@Serializable
enum class MemoryScope(val label: String) {
    AGENT("Agent Memory"),
    PROJECT("Project Memory"),
    SESSION("Session Memory"),
    TASK("Task Memory"),
    PREFERENCE("Approved Preference"),
    ARCHITECTURE("Architecture"),
    DECISION("Technical Decision"),
    KNOWN_ISSUE("Known Issue")
}

@Serializable
data class ValdevraMemoryEntry(
    val id: String = "mem_${UUID.randomUUID().toString().take(8)}",
    val scope: MemoryScope,
    val ownerId: String = "global", // projectId, agentId, sessionId, or "global"
    val key: String,
    val content: String,
    val provenance: String = "user",
    val tags: List<String> = emptyList(),
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val expiresAt: Long? = null
) {
    fun isExpired(nowMs: Long = System.currentTimeMillis()): Boolean =
        expiresAt != null && expiresAt <= nowMs
}

interface ValdevraMemoryBackend {
    suspend fun loadAll(): List<ValdevraMemoryEntry>
    suspend fun upsert(entry: ValdevraMemoryEntry)
    suspend fun deleteById(id: String)
    suspend fun deleteExpired(nowMs: Long)
}

class InMemoryValdevraMemoryBackend : ValdevraMemoryBackend {
    private val map = linkedMapOf<String, ValdevraMemoryEntry>()
    override suspend fun loadAll(): List<ValdevraMemoryEntry> = map.values.toList()
    override suspend fun upsert(entry: ValdevraMemoryEntry) {
        map[entry.id] = entry
    }
    override suspend fun deleteById(id: String) {
        map.remove(id)
    }
    override suspend fun deleteExpired(nowMs: Long) {
        val expiredIds = map.values.filter { it.isExpired(nowMs) }.map { it.id }
        expiredIds.forEach { map.remove(it) }
    }
}

class ValdevraMemoryStore(
    private val backend: ValdevraMemoryBackend = InMemoryValdevraMemoryBackend(),
    private val securityPolicy: ValdevraSecurityPolicy = ValdevraSecurityPolicy()
) {
    private val _entries = MutableStateFlow<List<ValdevraMemoryEntry>>(emptyList())
    val entries: Flow<List<ValdevraMemoryEntry>> = _entries.asStateFlow()

    suspend fun hydrate() {
        val now = System.currentTimeMillis()
        backend.deleteExpired(now)
        _entries.value = backend.loadAll()
            .filterNot { it.isExpired(now) }
            .sortedByDescending { it.updatedAt }
    }

    suspend fun remember(
        scope: MemoryScope,
        ownerId: String,
        key: String,
        content: String,
        provenance: String = "agent",
        tags: List<String> = emptyList(),
        ttlMs: Long? = null
    ): ValdevraResult<ValdevraMemoryEntry> {
        val cleanKey = key.trim()
        val cleanContent = content.trim()
        val cleanOwnerId = ownerId.trim().ifBlank { "global" }
        if (cleanKey.isBlank() || cleanContent.isBlank()) {
            return ValdevraResult.Failure("INVALID_MEMORY", "Memory key and content cannot be empty.")
        }
        if (securityPolicy.blockSecretStorageInMemory &&
            (securityPolicy.containsPotentialSecret(cleanContent) || securityPolicy.containsPotentialSecret(cleanKey))
        ) {
            return ValdevraResult.Failure(
                "SECRET_BLOCKED",
                "Secrets, API keys, and private keys cannot be stored in ordinary memory. Use Android Keystore Vault."
            )
        }
        val now = System.currentTimeMillis()
        val existing = _entries.value.firstOrNull {
            it.scope == scope && it.ownerId == cleanOwnerId && it.key.equals(cleanKey, ignoreCase = true)
        }
        val entry = ValdevraMemoryEntry(
            id = existing?.id ?: "mem_${UUID.randomUUID().toString().take(8)}",
            scope = scope,
            ownerId = cleanOwnerId,
            key = cleanKey,
            content = cleanContent,
            provenance = provenance.ifBlank { "user" },
            tags = tags.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
            createdAt = existing?.createdAt ?: now,
            updatedAt = now,
            expiresAt = ttlMs?.takeIf { it > 0L }?.let { now + it }
        )
        backend.upsert(entry)
        _entries.update { list ->
            (listOf(entry) + list.filterNot { it.id == entry.id }).sortedByDescending { it.updatedAt }
        }
        return ValdevraResult.Success(entry)
    }

    fun search(
        query: String = "",
        scope: MemoryScope? = null,
        ownerId: String? = null
    ): Flow<List<ValdevraMemoryEntry>> = entries.map { list ->
        val now = System.currentTimeMillis()
        val q = query.trim().lowercase()
        list.filter { e ->
            !e.isExpired(now) &&
                (scope == null || e.scope == scope) &&
                (ownerId == null || e.ownerId == ownerId || e.ownerId == "global") &&
                (q.isBlank() ||
                    q in e.key.lowercase() ||
                    q in e.content.lowercase() ||
                    e.tags.any { q in it.lowercase() })
        }
    }

    suspend fun retrieveContextSummary(
        projectId: String? = null,
        agentId: String? = null,
        maxChars: Int = 2_400
    ): String {
        val now = System.currentTimeMillis()
        val relevant = _entries.value.filter { entry ->
            !entry.isExpired(now) && (
                entry.ownerId == "global" ||
                    (projectId != null && entry.ownerId == projectId) ||
                    (agentId != null && entry.ownerId == agentId)
                )
        }.sortedByDescending { it.updatedAt }
        if (relevant.isEmpty()) return ""
        val sb = StringBuilder()
        for (entry in relevant) {
            val line = "- [${entry.scope.label}] ${entry.key}: ${entry.content}\n"
            if (sb.length + line.length > maxChars) break
            sb.append(line)
        }
        return sb.toString().trim()
    }

    /**
     * Ranks active scoped memories against a natural-language query using token overlap
     * across key (3x), tags (2x), and content (1x), plus scope affinity and recency tie-breaking.
     */
    fun retrieveRelevantContext(
        query: String,
        projectId: String? = null,
        agentId: String? = null,
        maxChars: Int = 2_400
    ): String {
        val now = System.currentTimeMillis()
        val queryTokens = query.lowercase()
            .split(Regex("[^a-z0-9_]+"))
            .filter { it.length >= 2 }
            .toSet()

        val candidates = _entries.value.filter { entry ->
            !entry.isExpired(now) && (
                entry.ownerId == "global" ||
                    (projectId != null && entry.ownerId == projectId) ||
                    (agentId != null && entry.ownerId == agentId)
                )
        }
        if (candidates.isEmpty()) return ""

        val ranked = candidates.map { entry ->
            val keyLower = entry.key.lowercase()
            val contentLower = entry.content.lowercase()
            val tagsLower = entry.tags.map { it.lowercase() }
            var score = 0
            if (queryTokens.isNotEmpty()) {
                queryTokens.forEach { tok ->
                    if (tok in keyLower) score += 3
                    if (tagsLower.any { tok in it }) score += 2
                    if (tok in contentLower) score += 1
                }
            }
            if (projectId != null && entry.ownerId == projectId) score += 2
            if (agentId != null && entry.ownerId == agentId) score += 1
            entry to score
        }.sortedWith(
            compareByDescending<Pair<ValdevraMemoryEntry, Int>> { it.second }
                .thenByDescending { it.first.updatedAt }
        )

        val sb = StringBuilder()
        for ((entry, score) in ranked) {
            // Skip zero-match entries when a specific query was supplied and we already have matches
            if (queryTokens.isNotEmpty() && score <= 2 && sb.isNotEmpty() && ranked.first().second > 2) continue
            val line = "- [${entry.scope.label}] ${entry.key}: ${entry.content}\n"
            if (sb.length + line.length > maxChars) break
            sb.append(line)
        }
        return sb.toString().trim()
    }

    suspend fun clearScope(scope: MemoryScope, ownerId: String? = null): Int {
        val toRemove = _entries.value.filter { e ->
            e.scope == scope && (ownerId == null || e.ownerId == ownerId)
        }
        toRemove.forEach { backend.deleteById(it.id) }
        val removedIds = toRemove.map { it.id }.toSet()
        _entries.update { list -> list.filterNot { it.id in removedIds } }
        return removedIds.size
    }

    suspend fun forget(id: String) {
        backend.deleteById(id)
        _entries.update { it.filterNot { e -> e.id == id } }
    }

    suspend fun pruneExpired(): Int {
        val now = System.currentTimeMillis()
        val expiredCount = _entries.value.count { it.isExpired(now) }
        backend.deleteExpired(now)
        _entries.update { it.filterNot { e -> e.isExpired(now) } }
        return expiredCount
    }

    fun exportMarkdownReport(ownerIdFilter: String? = null): String {
        val now = System.currentTimeMillis()
        val active = _entries.value
            .filter { !it.isExpired(now) && (ownerIdFilter == null || it.ownerId == ownerIdFilter || it.ownerId == "global") }
            .sortedWith(compareBy<ValdevraMemoryEntry> { it.scope.ordinal }.thenByDescending { it.updatedAt })
        return buildString {
            appendLine("# Valdevra Scoped Memory Snapshot")
            appendLine()
            appendLine("- **Entries:** ${active.size}")
            if (ownerIdFilter != null) appendLine("- **Owner Filter:** `$ownerIdFilter` (+ `global`)")
            appendLine()
            if (active.isEmpty()) {
                appendLine("_No active memory entries._")
            } else {
                active.groupBy { it.scope }.forEach { (scope, items) ->
                    appendLine("## ${scope.label} (${items.size})")
                    items.forEach { e ->
                        val safeKey = securityPolicy.redactSecrets(e.key)
                        val safeContent = securityPolicy.redactSecrets(e.content.replace('\n', ' '))
                        val tagStr = if (e.tags.isNotEmpty()) " [${e.tags.joinToString()}]" else ""
                        appendLine("- **$safeKey** (`${e.ownerId}` · via `${e.provenance}`$tagStr): $safeContent")
                    }
                    appendLine()
                }
            }
        }.trim()
    }
}
