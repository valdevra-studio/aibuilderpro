package com.example.core.agent

import com.valdevra.sdk.codegen.ZeroTokenAction
import com.valdevra.sdk.codegen.ZeroTokenRunReport
import com.valdevra.sdk.testing.QualityGateReport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImprovementSummaryBuilderTest {

    @Test
    fun `detects improvement intents vs pure questions`() {
        assertTrue(ImprovementSummaryBuilder.isLikelyImprovementIntent("improve the UI and add dark mode"))
        assertTrue(ImprovementSummaryBuilder.isLikelyImprovementIntent("fix the button alignment"))
        assertTrue(ImprovementSummaryBuilder.isLikelyImprovementIntent("add search and filter to the list"))
        assertTrue(ImprovementSummaryBuilder.isLikelyImprovementIntent("make it faster and cleaner"))
        assertFalse(ImprovementSummaryBuilder.isLikelyImprovementIntent("what is MVVM?"))
        assertFalse(ImprovementSummaryBuilder.isLikelyImprovementIntent("how does StateFlow work?"))
        assertFalse(ImprovementSummaryBuilder.isLikelyImprovementIntent("explain MainActivity.kt"))
    }

    @Test
    fun `computes added modified and deleted file deltas accurately`() {
        val before = mapOf(
            "app/Main.kt" to "line1\nline2\nline3",
            "app/Old.kt" to "obsolete1\nobsolete2"
        )
        val after = mapOf(
            "app/Main.kt" to "line1\nline2_updated\nline3\nline4",
            "app/NewScreen.kt" to "a\nb\nc"
        )

        val stats = ImprovementSummaryBuilder.computeFileChanges(
            beforeFiles = before,
            afterFiles = after,
            touchedPaths = listOf("app/Main.kt", "app/NewScreen.kt"),
            deletedPaths = listOf("app/Old.kt")
        ).associateBy { it.path }

        assertEquals(3, stats.size)
        val main = stats.getValue("app/Main.kt")
        assertEquals(ImprovementChangeKind.MODIFIED, main.kind)
        assertEquals(2, main.linesAdded)
        assertEquals(1, main.linesRemoved)

        val added = stats.getValue("app/NewScreen.kt")
        assertEquals(ImprovementChangeKind.ADDED, added.kind)
        assertEquals(3, added.linesAdded)

        val deleted = stats.getValue("app/Old.kt")
        assertEquals(ImprovementChangeKind.DELETED, deleted.kind)
        assertEquals(2, deleted.linesRemoved)
    }

    @Test
    fun `formats detailed verified AI improvement report`() {
        val report = ImprovementSummaryBuilder.buildAiImprovementReport(
            fileChanges = listOf(
                FileChangeStat("app/ui/HomeScreen.kt", ImprovementChangeKind.MODIFIED, 18, 4),
                FileChangeStat("app/ui/SearchBar.kt", ImprovementChangeKind.ADDED, 42, 0)
            ),
            beforeQuality = 72,
            afterQuality = 91,
            beforeErrors = 2,
            afterErrors = 0,
            beforeWarnings = 5,
            afterWarnings = 1,
            autoRepairs = 2,
            syncedEnvCount = 0,
            syncedEndpoints = 1,
            loopPasses = 2,
            usedAutoRetry = true
        )

        assertTrue("Verified Improvement Report" in report)
        assertTrue("72 → **91/100** (+19)" in report)
        assertTrue("2 → **0**" in report)
        assertTrue("5 → **1**" in report)
        assertTrue("HomeScreen.kt" in report)
        assertTrue("SearchBar.kt" in report)
        assertTrue("Automatically applied concrete file edits" in report)
    }

    @Test
    fun `formats detailed local zero token improvement report`() {
        val gateBefore = QualityGateReport(
            projectId = "p1",
            checks = emptyList(),
            passedCount = 4,
            totalCount = 6,
            gatePassed = false
        )
        val gateAfter = QualityGateReport(
            projectId = "p1",
            checks = emptyList(),
            passedCount = 6,
            totalCount = 6,
            gatePassed = true
        )
        val repair = ZeroTokenRunReport(
            action = ZeroTokenAction.REPAIR_APP,
            projectId = "p1",
            projectName = "Habit Pulse",
            addedPaths = emptyList(),
            updatedPaths = listOf("app/src/main/AndroidManifest.xml"),
            repairedFiles = mapOf("app/src/main/AndroidManifest.xml" to listOf("Added android:exported")),
            inferredDependencies = emptyList(),
            inferredPermissions = emptyList(),
            improvementsApplied = emptyList(),
            productionHardening = listOf("Removed cleartext traffic flag"),
            steps = emptyList(),
            qualityGateBefore = gateBefore,
            qualityGateAfter = gateAfter,
            securityPassed = true,
            securityFindingsCount = 0,
            durationMs = 120L
        )
        val improve = ZeroTokenRunReport(
            action = ZeroTokenAction.IMPROVE_APP,
            projectId = "p1",
            projectName = "Habit Pulse",
            addedPaths = listOf("app/src/test/java/MainTest.kt"),
            updatedPaths = listOf("app/src/main/java/MainActivity.kt"),
            repairedFiles = emptyMap(),
            inferredDependencies = listOf("androidx.compose.material3"),
            inferredPermissions = emptyList(),
            improvementsApplied = listOf("Enabled edge-to-edge in 1 Activity file(s)"),
            productionHardening = emptyList(),
            steps = emptyList(),
            qualityGateBefore = gateBefore,
            qualityGateAfter = gateAfter,
            securityPassed = true,
            securityFindingsCount = 0,
            durationMs = 150L
        )

        val msg = ImprovementSummaryBuilder.buildLocalZeroTokenImprovementReport(
            projectName = "Habit Pulse",
            userPrompt = "improve my app",
            repairReport = repair,
            improveReport = improve
        )

        assertTrue("Verified Local Improvement Report" in msg)
        assertTrue("4/6 → **6/6**" in msg)
        assertTrue("Enabled edge-to-edge" in msg)
        assertTrue("Added android:exported" in msg)
        assertTrue("Removed cleartext traffic flag" in msg)
        assertTrue("MainTest.kt" in msg)
    }
}
