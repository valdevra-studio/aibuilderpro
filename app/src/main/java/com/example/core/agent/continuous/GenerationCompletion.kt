package com.example.core.agent.continuous

import com.example.core.agent.ProCodeQualityValidator
import com.example.core.common.BuildDiagnostic
import com.example.core.common.DiagnosticSeverity
import com.example.core.common.FrameworkType
import com.example.core.storage.WorkspaceStorage

/**
 * Module: generation-completion
 * Evaluates actual workspace state, cross-file validation, dependencies, tests,
 * build status, and task completion against original requirements.
 * Never infers completion from file count or raw AI response status alone.
 */
object GenerationCompletionDetector {

    suspend fun evaluate(
        session: ContinuousGenerationSession,
        storage: WorkspaceStorage,
        diagnostics: List<BuildDiagnostic>,
        framework: FrameworkType,
        hasTestRunnerResult: Boolean = session.testsExecuted,
        testRunnerPassed: Boolean = session.testsPassed,
        buildSucceeded: Boolean = session.buildSucceeded,
        integrationPassed: Boolean = session.integrationPassed,
        missingRequirements: List<String> = emptyList()
    ): CompletionEvaluation {
        val existingPaths = if (session.projectId.isNotBlank()) {
            storage.listSourcePaths(session.projectId).map { it.trim().trimStart('/') }.toSet()
        } else {
            emptySet()
        }
        val qualityReport = if (session.projectId.isNotBlank()) {
            ProCodeQualityValidator.auditWorkspace(session.projectId, framework, storage, diagnostics)
        } else null

        val allDiagnostics = (diagnostics + (qualityReport?.extraDiagnostics ?: emptyList()))
            .distinctBy { "${it.filePath}:${it.line}:${it.rule}:${it.message}" }

        val criticalErrors = allDiagnostics.filter { it.severity == DiagnosticSeverity.ERROR }
        val unresolvedImports = allDiagnostics.filter {
            it.rule == "cross-file-import" || it.rule == "missing-manifest-activity"
        }
        val missingDeps = allDiagnostics.filter {
            it.rule == "missing-package-dep" || it.rule == "missing-requirements-dep" || it.rule == "manifest-completeness"
        }

        val plannedFileTasks = session.tasks.filter {
            it.kind in setOf(TaskKind.CONFIG, TaskKind.CORE, TaskKind.API, TaskKind.UI, TaskKind.TEST)
        }
        val missingFiles = plannedFileTasks
            .map { it.targetPath.trim().trimStart('/') }
            .filter { it.isNotBlank() && !it.startsWith("__") && it !in existingPaths }
            .distinct()

        val unfinishedTasks = session.tasks.filter {
            it.status == TaskStatus.PENDING || it.status == TaskStatus.RUNNING || it.status == TaskStatus.WAITING_APPROVAL
        }
        val failedOrBlockedTasks = session.tasks.filter {
            it.status == TaskStatus.FAILED || it.status == TaskStatus.BLOCKED
        }
        val pendingApprovals = session.pendingApprovals.filter { it.status == ApprovalDecisionStatus.PENDING }

        val allRequiredTasksHandled = unfinishedTasks.isEmpty() && failedOrBlockedTasks.isEmpty() && session.tasks.isNotEmpty()
        val requiredFilesExist = missingFiles.isEmpty() && existingPaths.isNotEmpty()
        val importsResolved = unresolvedImports.isEmpty()
        val dependenciesAvailable = missingDeps.isEmpty()
        val syntaxAndTypesValid = criticalErrors.isEmpty()
        val relevantTestsPresentAndPassed = (qualityReport?.hasTests != false) && (!hasTestRunnerResult || testRunnerPassed) &&
            failedOrBlockedTasks.none { it.kind == TaskKind.TEST }
        val noUnresolvedCritical = criticalErrors.isEmpty() && pendingApprovals.isEmpty() && failedOrBlockedTasks.isEmpty()

        val checks = CompletionVerificationChecks(
            allRequiredTasksHandled = allRequiredTasksHandled,
            requiredFilesExist = requiredFilesExist,
            importsResolved = importsResolved,
            dependenciesAvailable = dependenciesAvailable,
            syntaxAndTypesValid = syntaxAndTypesValid,
            relevantTestsPassed = relevantTestsPresentAndPassed,
            buildSucceeded = buildSucceeded && syntaxAndTypesValid,
            integrationPassed = integrationPassed && importsResolved,
            noUnresolvedCriticalFailures = noUnresolvedCritical
        )

        val combinedMissingFeatures = (missingFiles + missingRequirements).distinct()

        val incompleteReasons = buildList {
            if (existingPaths.isEmpty()) add("No generated source files exist in workspace.")
            if (missingFiles.isNotEmpty()) add("Missing required planned files: ${missingFiles.joinToString(", ")}")
            if (unfinishedTasks.isNotEmpty()) add("${unfinishedTasks.size} pending/incomplete task(s) remain.")
            if (failedOrBlockedTasks.isNotEmpty()) {
                add(
                    "${failedOrBlockedTasks.size} failed/blocked task(s): " +
                        failedOrBlockedTasks.take(4).joinToString { "${it.title} (${it.status.name})" }
                )
            }
            if (pendingApprovals.isNotEmpty()) add("${pendingApprovals.size} operation(s) awaiting user approval.")
            if (unresolvedImports.isNotEmpty()) add("${unresolvedImports.size} unresolved import or cross-file symbol reference(s).")
            if (missingDeps.isNotEmpty()) add("${missingDeps.size} missing or incomplete dependency declaration(s).")
            if (criticalErrors.isNotEmpty()) add("${criticalErrors.size} unresolved syntax/static error(s).")
            if (qualityReport?.hasTests == false && framework != FrameworkType.VANILLA_WEB) {
                add("Automated test suite is missing.")
            }
            if (hasTestRunnerResult && !testRunnerPassed) add("Automated test verification failed.")
            if (!buildSucceeded) add("Build/packaging verification did not complete cleanly.")
            missingRequirements.forEach { gap ->
                if (none { gap in it }) add("Quality gap: $gap")
            }
            if (session.stopReason != null) add("Stopped: ${session.stopReason}")
        }

        val classification = when {
            existingPaths.isEmpty() || (failedOrBlockedTasks.size == session.tasks.size && session.tasks.isNotEmpty()) ->
                CompletionClassification.FAILED
            pendingApprovals.isNotEmpty() ->
                CompletionClassification.BLOCKED
            criticalErrors.isEmpty() &&
                missingFiles.isEmpty() &&
                unfinishedTasks.isEmpty() &&
                failedOrBlockedTasks.isEmpty() &&
                importsResolved &&
                dependenciesAvailable &&
                relevantTestsPresentAndPassed &&
                buildSucceeded &&
                integrationPassed ->
                CompletionClassification.FULLY_COMPLETED
            criticalErrors.isEmpty() && unfinishedTasks.isEmpty() && missingFiles.isEmpty() && failedOrBlockedTasks.isEmpty() ->
                CompletionClassification.COMPLETED_WITH_LIMITATIONS
            failedOrBlockedTasks.isNotEmpty() && session.completedTaskIds.isEmpty() ->
                CompletionClassification.FAILED
            else ->
                CompletionClassification.PARTIALLY_COMPLETED
        }

        val checkScoreParts = listOf(
            checks.allRequiredTasksHandled,
            checks.requiredFilesExist,
            checks.importsResolved,
            checks.dependenciesAvailable,
            checks.syntaxAndTypesValid,
            checks.relevantTestsPassed,
            checks.buildSucceeded,
            checks.integrationPassed,
            checks.noUnresolvedCriticalFailures
        )
        val passedCount = checkScoreParts.count { it }
        val pct = if (session.tasks.isEmpty() && existingPaths.isEmpty()) 0 else {
            val taskRatio = if (session.tasks.isNotEmpty()) {
                session.completedTaskIds.size.toDouble() / session.tasks.size
            } else 1.0
            ((taskRatio * 55.0) + (passedCount.toDouble() / checkScoreParts.size) * 45.0)
                .toInt()
                .coerceIn(0, if (classification == CompletionClassification.FULLY_COMPLETED) 100 else 95)
        }

        val summaryReport = buildString {
            append("### Autonomous Completion Report\n")
            append("- **Status:** ${classification.label} ($pct% verified)\n")
            append("- **Project:** ${session.projectName.ifBlank { session.projectId }} (${framework.displayName})\n")
            append("- **Tasks:** ${session.completedTaskIds.size}/${session.tasks.size} completed")
            if (failedOrBlockedTasks.isNotEmpty()) append(", ${failedOrBlockedTasks.size} failed/blocked")
            append("\n")
            append("- **Workspace Files:** ${existingPaths.size} files")
            if (qualityReport != null) append(" · Quality ${qualityReport.score}/100 (${qualityReport.label})")
            append("\n")
            append("- **Repairs Applied:** ${session.repairCount} · **Tokens Used:** ${session.totalTokensUsed}\n")
            if (incompleteReasons.isNotEmpty()) {
                append("\n**Incomplete / Attention Needed:**\n")
                incompleteReasons.forEach { append("- $it\n") }
            } else {
                append("\nAll completion criteria verified cleanly.\n")
            }
        }

        return CompletionEvaluation(
            classification = classification,
            completionPercent = pct,
            allCriteriaSatisfied = classification == CompletionClassification.FULLY_COMPLETED,
            checks = checks,
            incompleteReasons = incompleteReasons,
            missingFeatures = combinedMissingFeatures,
            summaryReport = summaryReport
        )
    }
}
