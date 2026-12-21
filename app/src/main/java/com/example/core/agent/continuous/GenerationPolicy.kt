package com.example.core.agent.continuous

import java.util.UUID

/**
 * Module: generation-policy
 * Configurable autonomous safety & authorization guardrails.
 * Allows non-destructive generation while requiring explicit authorization for
 * protected file overwrites/deletions, unsafe dependencies, privileged commands,
 * restricted paths, secret exposure, and deployment/publish operations.
 */
sealed interface PolicyDecision {
    data object Allowed : PolicyDecision
    data class NeedsApproval(val request: PendingApprovalRequest) : PolicyDecision
    data class Denied(val reason: String) : PolicyDecision
}

object GenerationPolicyEngine {

    private val restrictedDirMarkers = listOf(
        "../",
        "/etc/",
        "/system/",
        "/root/",
        "/proc/",
        ".aibuilder_git",
        ".aibuilder_meta"
    )

    private val secretPatterns = listOf(
        Regex("""sk_live_[A-Za-z0-9]{12,}"""),
        Regex("""AIza[0-9A-Za-z\-_]{24,}"""),
        Regex("""xoxb-[0-9A-Za-z\-]{10,}"""),
        Regex("""-----BEGIN (?:RSA |EC )?PRIVATE KEY-----"""),
        Regex("""ghp_[A-Za-z0-9]{20,}""")
    )

    private val privilegedCommandRegex = Regex(
        """\b(sudo|rm\s+-rf|chmod\s+777|chown\s+root|curl\s+[^|]*\|\s*(?:sh|bash)|dd\s+if=|mkfs)\b""",
        RegexOption.IGNORE_CASE
    )

    private val deployOrPublishRegex = Regex(
        """\b(npm\s+publish|yarn\s+publish|pnpm\s+publish|twine\s+upload|cargo\s+publish|firebase\s+deploy|kubectl\s+apply|terraform\s+apply|fastlane\s+deploy)\b""",
        RegexOption.IGNORE_CASE
    )

    private val destructiveMigrationRegex = Regex(
        """\b(DROP\s+TABLE|DROP\s+DATABASE|TRUNCATE\s+TABLE|DELETE\s+FROM\s+\w+\s*;|fallbackToDestructiveMigration)\b""",
        RegexOption.IGNORE_CASE
    )

    fun operationKey(type: ApprovalOperationType, target: String): String =
        "${type.name}:${target.replace('\\', '/').trim().trimStart('/').lowercase()}"

    fun evaluateFileWrite(
        session: ContinuousGenerationSession,
        relativePath: String,
        newContent: String,
        fileAlreadyExistsOnDisk: Boolean,
        agentRole: AgentRole = AgentRole.CODER,
        taskId: String? = null
    ): PolicyDecision {
        val norm = relativePath.trim().trimStart('/')
        if (isRestrictedPath(norm)) {
            return PolicyDecision.Denied("Restricted directory access blocked for '$norm'.")
        }

        // Check secret exposure
        if (session.approvalPolicy.requireApprovalForSecretExposure &&
            secretPatterns.any { it.containsMatchIn(newContent) }
        ) {
            val opKey = operationKey(ApprovalOperationType.EXPOSE_SECRET, norm)
            if (opKey in session.rejectedOperationKeys) {
                return PolicyDecision.Denied("User rejected secret-bearing write to '$norm'.")
            }
            if (opKey !in session.approvedOperationKeys) {
                return PolicyDecision.NeedsApproval(
                    PendingApprovalRequest(
                        id = "apr_${UUID.randomUUID().toString().take(8)}",
                        sessionId = session.sessionId,
                        operationType = ApprovalOperationType.EXPOSE_SECRET,
                        targetPath = norm,
                        description = "File '$norm' appears to contain hardcoded credentials or private keys.",
                        rationale = "Exposing secrets in source files requires explicit authorization.",
                        agentRole = agentRole,
                        taskId = taskId,
                        proposedContent = newContent
                    )
                )
            }
        }

        // Check destructive migrations
        if (session.approvalPolicy.requireApprovalForDestructiveMigration &&
            destructiveMigrationRegex.containsMatchIn(newContent)
        ) {
            val opKey = operationKey(ApprovalOperationType.DESTRUCTIVE_MIGRATION, norm)
            if (opKey in session.rejectedOperationKeys) {
                return PolicyDecision.Denied("User rejected destructive migration in '$norm'.")
            }
            if (opKey !in session.approvedOperationKeys) {
                return PolicyDecision.NeedsApproval(
                    PendingApprovalRequest(
                        id = "apr_${UUID.randomUUID().toString().take(8)}",
                        sessionId = session.sessionId,
                        operationType = ApprovalOperationType.DESTRUCTIVE_MIGRATION,
                        targetPath = norm,
                        description = "Approve destructive database migration statement in '$norm'?",
                        rationale = "DROP/TRUNCATE or destructive schema reset can cause data loss.",
                        agentRole = agentRole,
                        taskId = taskId,
                        proposedContent = newContent
                    )
                )
            }
        }

        // Check protected existing file overwrite
        val isProtected = isProtectedPath(norm, session)
        if (fileAlreadyExistsOnDisk && isProtected && session.approvalPolicy.requireApprovalForProtectedOverwrite) {
            val opKey = operationKey(ApprovalOperationType.OVERWRITE_PROTECTED_FILE, norm)
            if (opKey in session.rejectedOperationKeys) {
                return PolicyDecision.Denied("Overwrite of protected existing file '$norm' was rejected.")
            }
            if (opKey !in session.approvedOperationKeys) {
                return PolicyDecision.NeedsApproval(
                    PendingApprovalRequest(
                        id = "apr_${UUID.randomUUID().toString().take(8)}",
                        sessionId = session.sessionId,
                        operationType = ApprovalOperationType.OVERWRITE_PROTECTED_FILE,
                        targetPath = norm,
                        description = "Authorize overwrite of protected file '$norm'?",
                        rationale = "Existing/protected workspace files cannot be silently overwritten without approval.",
                        agentRole = agentRole,
                        taskId = taskId,
                        proposedContent = newContent
                    )
                )
            }
        }

        return PolicyDecision.Allowed
    }

    fun evaluateFileDelete(
        session: ContinuousGenerationSession,
        relativePath: String,
        agentRole: AgentRole = AgentRole.CODER,
        taskId: String? = null
    ): PolicyDecision {
        val norm = relativePath.trim().trimStart('/')
        if (isRestrictedPath(norm)) {
            return PolicyDecision.Denied("Restricted directory delete blocked for '$norm'.")
        }
        val isProtected = isProtectedPath(norm, session)
        if (isProtected && session.approvalPolicy.requireApprovalForProtectedDelete) {
            val opKey = operationKey(ApprovalOperationType.DELETE_PROTECTED_FILE, norm)
            if (opKey in session.rejectedOperationKeys) {
                return PolicyDecision.Denied("Deletion of protected file '$norm' was rejected.")
            }
            if (opKey !in session.approvedOperationKeys) {
                return PolicyDecision.NeedsApproval(
                    PendingApprovalRequest(
                        id = "apr_${UUID.randomUUID().toString().take(8)}",
                        sessionId = session.sessionId,
                        operationType = ApprovalOperationType.DELETE_PROTECTED_FILE,
                        targetPath = norm,
                        description = "Authorize deleting protected file '$norm'?",
                        rationale = "Deleting protected files requires explicit user approval.",
                        agentRole = agentRole,
                        taskId = taskId
                    )
                )
            }
        }
        return PolicyDecision.Allowed
    }

    fun evaluateDependencyInstall(
        session: ContinuousGenerationSession,
        dependencyName: String,
        agentRole: AgentRole = AgentRole.INTEGRATOR,
        taskId: String? = null
    ): PolicyDecision {
        if (!session.approvalPolicy.requireApprovalForUnsafeDependencies) return PolicyDecision.Allowed
        val lower = dependencyName.trim().lowercase()
        val isUnsafe = session.approvalPolicy.unsafeDependencyPatterns.any { pat ->
            pat.isNotBlank() && pat.lowercase() in lower
        }
        if (!isUnsafe) return PolicyDecision.Allowed

        val opKey = operationKey(ApprovalOperationType.UNSAFE_DEPENDENCY, dependencyName)
        if (opKey in session.rejectedOperationKeys) {
            return PolicyDecision.Denied("Potentially unsafe dependency '$dependencyName' was rejected.")
        }
        if (opKey in session.approvedOperationKeys) {
            return PolicyDecision.Allowed
        }
        return PolicyDecision.NeedsApproval(
            PendingApprovalRequest(
                id = "apr_${UUID.randomUUID().toString().take(8)}",
                sessionId = session.sessionId,
                operationType = ApprovalOperationType.UNSAFE_DEPENDENCY,
                targetPath = dependencyName,
                description = "Authorize installing flagged dependency '$dependencyName'?",
                rationale = "Dependency matched unsafe package policy rule.",
                agentRole = agentRole,
                taskId = taskId
            )
        )
    }

    fun evaluateCommand(
        session: ContinuousGenerationSession,
        command: String,
        agentRole: AgentRole = AgentRole.INTEGRATOR,
        taskId: String? = null
    ): PolicyDecision {
        val trimmed = command.trim()
        val normalizedCmd = trimmed.replace('\\', '/')
        if (restrictedDirMarkers.any { it != ".aibuilder_git" && normalizedCmd.contains(it, ignoreCase = true) }) {
            return PolicyDecision.Denied("Command accesses restricted system directory.")
        }
        if (session.approvalPolicy.requireApprovalForPrivilegedCommands &&
            privilegedCommandRegex.containsMatchIn(trimmed)
        ) {
            val opKey = operationKey(ApprovalOperationType.PRIVILEGED_COMMAND, trimmed)
            if (opKey in session.rejectedOperationKeys) {
                return PolicyDecision.Denied("Privileged command rejected: $trimmed")
            }
            if (opKey !in session.approvedOperationKeys) {
                return PolicyDecision.NeedsApproval(
                    PendingApprovalRequest(
                        id = "apr_${UUID.randomUUID().toString().take(8)}",
                        sessionId = session.sessionId,
                        operationType = ApprovalOperationType.PRIVILEGED_COMMAND,
                        targetPath = trimmed,
                        description = "Authorize privileged command: $trimmed",
                        rationale = "Privileged shell operations require explicit user authorization.",
                        agentRole = agentRole,
                        taskId = taskId
                    )
                )
            }
        }
        if (session.approvalPolicy.requireApprovalForDeployOrPublish &&
            deployOrPublishRegex.containsMatchIn(trimmed)
        ) {
            val type = if ("publish" in trimmed.lowercase()) {
                ApprovalOperationType.PUBLISH_NPM_PACKAGE
            } else {
                ApprovalOperationType.DEPLOY_APPLICATION
            }
            val opKey = operationKey(type, trimmed)
            if (opKey in session.rejectedOperationKeys) {
                return PolicyDecision.Denied("Deployment/publish operation rejected: $trimmed")
            }
            if (opKey !in session.approvedOperationKeys) {
                return PolicyDecision.NeedsApproval(
                    PendingApprovalRequest(
                        id = "apr_${UUID.randomUUID().toString().take(8)}",
                        sessionId = session.sessionId,
                        operationType = type,
                        targetPath = trimmed,
                        description = "Authorize deployment/publish command: $trimmed",
                        rationale = "Publishing packages or deploying applications externally requires explicit approval.",
                        agentRole = agentRole,
                        taskId = taskId
                    )
                )
            }
        }
        return PolicyDecision.Allowed
    }

    private fun isRestrictedPath(path: String): Boolean {
        val norm = path.replace('\\', '/').trim()
        val stripped = norm.trimStart('/').lowercase()
        return norm.isBlank() ||
            norm.startsWith("/") ||
            norm.contains("..") ||
            stripped == ".aibuilder_meta" ||
            stripped == ".aibuilder_git" ||
            restrictedDirMarkers.any { marker ->
                val m = marker.lowercase()
                norm.lowercase().contains(m) && (
                    m.endsWith("/") ||
                        stripped == m ||
                        stripped.startsWith("$m/") ||
                        norm.lowercase().contains("/$m/") ||
                        norm.lowercase().endsWith("/$m")
                    )
            }
    }

    private fun isProtectedPath(path: String, session: ContinuousGenerationSession): Boolean {
        val norm = path.replace('\\', '/').trim().trimStart('/').lowercase()
        if (session.protectedFilePaths.any { it.replace('\\', '/').trim().trimStart('/').lowercase() == norm }) return true
        if (session.approvalPolicy.protectedPaths.any { it.replace('\\', '/').trim().trimStart('/').lowercase() == norm }) return true
        return session.approvalPolicy.protectedPatterns.any { pat ->
            val p = pat.replace('\\', '/').trim().lowercase()
            when {
                p.startsWith("*.") -> norm.endsWith(p.removePrefix("*"))
                p.endsWith("/") -> p in norm
                else -> norm == p || norm.endsWith("/$p")
            }
        }
    }
}
