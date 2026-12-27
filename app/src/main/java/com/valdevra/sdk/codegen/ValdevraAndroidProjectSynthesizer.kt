package com.valdevra.sdk.codegen

import kotlinx.serialization.Serializable

@Serializable
data class SkeletonCompletionResult(
    val filesToWrite: Map<String, String>,
    val addedPaths: List<String>,
    val updatedPaths: List<String>,
    val inferredDependencies: List<String>,
    val detectedPackage: String,
    val inferredPermissions: List<String> = emptyList()
) {
    val totalChanges: Int get() = addedPaths.size + updatedPaths.size
}

/**
 * Deterministic Android Studio project synthesizer and completeness checker.
 * Fills missing Gradle, Manifest, resource, theme, entry-point, test, and documentation
 * files locally in <2ms with ZERO LLM tokens — dramatically boosting output quality and
 * build readiness when using free rate-limited APIs or compact on-device LiteRT-LM models.
 *
 * Existing user/AI-written files are preserved verbatim unless a safe additive update
 * (e.g., missing INTERNET permission or missing inferred Gradle dependency) is required.
 */
object ValdevraAndroidProjectSynthesizer {

    private val kotlinPkgRegex = Regex("""^\s*package\s+([A-Za-z][A-Za-z0-9_.]*)""", RegexOption.MULTILINE)
    private val activityClassRegex = Regex("""\bclass\s+([A-Za-z_][A-Za-z0-9_]*Activity)\b""")
    private val networkUsageRegex = Regex("""\b(Retrofit|retrofit2\.|OkHttpClient|okhttp3\.|HttpURLConnection|HttpClient\(|ktor\.client)\b|@(?:GET|POST|PUT|DELETE|PATCH)\s*\(""")
    private val permissionRules: List<Pair<Regex, String>> = listOf(
        networkUsageRegex to "android.permission.INTERNET",
        Regex("""\b(NotificationCompat|NotificationManagerCompat|NotificationChannel)\b""") to "android.permission.POST_NOTIFICATIONS",
        Regex("""\b(ProcessCameraProvider|CameraSelector|ImageCapture)\b|androidx\.camera\.""") to "android.permission.CAMERA",
        Regex("""\b(AudioRecord|MediaRecorder|SpeechRecognizer)\b""") to "android.permission.RECORD_AUDIO",
        Regex("""\b(FusedLocationProviderClient|LocationManager)\b""") to "android.permission.ACCESS_FINE_LOCATION",
        Regex("""\b(Vibrator|VibratorManager|VibrationEffect)\b""") to "android.permission.VIBRATE"
    )

    private data class DependencyRule(
        val id: String,
        val markerRegex: Regex,
        val gradleLine: String,
        val requiresPlugin: String? = null
    )

    private val inferredDepRules = listOf(
        DependencyRule(
            id = "compose-bom",
            markerRegex = Regex("""androidx\.compose\."""),
            gradleLine = """    implementation(platform("androidx.compose:compose-bom:2025.04.01"))"""
        ),
        DependencyRule(
            id = "compose-material3",
            markerRegex = Regex("""androidx\.compose\.material3\."""),
            gradleLine = """    implementation("androidx.compose.material3:material3")"""
        ),
        DependencyRule(
            id = "compose-ui",
            markerRegex = Regex("""androidx\.compose\.ui\.|@Composable"""),
            gradleLine = """    implementation("androidx.compose.ui:ui")"""
        ),
        DependencyRule(
            id = "compose-icons",
            markerRegex = Regex("""androidx\.compose\.material\.icons\."""),
            gradleLine = """    implementation("androidx.compose.material:material-icons-extended")"""
        ),
        DependencyRule(
            id = "activity-compose",
            markerRegex = Regex("""enableEdgeToEdge|setContent\s*\{|ComponentActivity"""),
            gradleLine = """    implementation("androidx.activity:activity-compose:1.10.1")"""
        ),
        DependencyRule(
            id = "lifecycle-viewmodel",
            markerRegex = Regex("""androidx\.lifecycle\.ViewModel|androidx\.lifecycle\.viewmodel\.compose\.|viewModelScope|collectAsStateWithLifecycle|\bviewModel\s*[<(]"""),
            gradleLine = """    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")"""
        ),
        DependencyRule(
            id = "lifecycle-runtime-compose",
            markerRegex = Regex("""collectAsStateWithLifecycle"""),
            gradleLine = """    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")"""
        ),
        DependencyRule(
            id = "navigation-compose",
            markerRegex = Regex("""androidx\.navigation\.compose\.|NavHost\s*\(|rememberNavController"""),
            gradleLine = """    implementation("androidx.navigation:navigation-compose:2.8.9")"""
        ),
        DependencyRule(
            id = "room-runtime",
            markerRegex = Regex("""androidx\.room\.|@Entity\b|@Dao\b|RoomDatabase"""),
            gradleLine = """    implementation("androidx.room:room-runtime:2.7.0")"""
        ),
        DependencyRule(
            id = "room-ktx",
            markerRegex = Regex("""androidx\.room\.|@Dao\b|RoomDatabase"""),
            gradleLine = """    implementation("androidx.room:room-ktx:2.7.0")"""
        ),
        DependencyRule(
            id = "room-compiler",
            markerRegex = Regex("""androidx\.room\.|@Entity\b|@Dao\b|RoomDatabase"""),
            gradleLine = """    ksp("androidx.room:room-compiler:2.7.0")""",
            requiresPlugin = "com.google.devtools.ksp"
        ),
        DependencyRule(
            id = "coroutines",
            markerRegex = Regex("""kotlinx\.coroutines\.|MutableStateFlow|StateFlow"""),
            gradleLine = """    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")"""
        ),
        DependencyRule(
            id = "serialization",
            markerRegex = Regex("""kotlinx\.serialization\.|@Serializable\b"""),
            gradleLine = """    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.0")""",
            requiresPlugin = "org.jetbrains.kotlin.plugin.serialization"
        ),
        DependencyRule(
            id = "retrofit",
            markerRegex = Regex("""retrofit2\.|@GET\(|@POST\("""),
            gradleLine = """    implementation("com.squareup.retrofit2:retrofit:2.11.0")"""
        ),
        DependencyRule(
            id = "okhttp",
            markerRegex = Regex("""okhttp3\.|OkHttpClient"""),
            gradleLine = """    implementation("com.squareup.okhttp3:okhttp:4.12.0")"""
        ),
        DependencyRule(
            id = "workmanager",
            markerRegex = Regex("""androidx\.work\.|CoroutineWorker"""),
            gradleLine = """    implementation("androidx.work:work-runtime-ktx:2.10.0")"""
        ),
        DependencyRule(
            id = "datastore",
            markerRegex = Regex("""androidx\.datastore\."""),
            gradleLine = """    implementation("androidx.datastore:datastore-preferences:1.1.4")"""
        ),
        DependencyRule(
            id = "coil",
            markerRegex = Regex("""coil\.compose\.|AsyncImage\b"""),
            gradleLine = """    implementation("io.coil-kt:coil-compose:2.7.0")"""
        ),
        DependencyRule(
            id = "junit",
            markerRegex = Regex("""org\.junit\.|@Test\b"""),
            gradleLine = """    testImplementation("junit:junit:4.13.2")"""
        )
    )

    fun completeProjectSkeleton(
        projectName: String,
        existingFiles: Map<String, String>,
        minSdk: Int = 24
    ): SkeletonCompletionResult {
        val normalized = existingFiles.entries.associate { (k, v) ->
            k.replace('\\', '/').trim().trimStart('/') to v
        }
        val cleanName = projectName.trim().ifBlank { "AndroidApp" }
        val safeRootName = cleanName.replace(Regex("""[^A-Za-z0-9 _-]"""), "").trim().ifBlank { "AndroidApp" }
        val pkgSlug = cleanName.lowercase().replace(Regex("""[^a-z0-9]"""), "").take(18).ifBlank { "starter" }

        val detectedPkg = detectPrimaryPackage(normalized, fallback = "com.app.$pkgSlug")
        val pkgDir = detectedPkg.replace('.', '/')
        val allSourceText = normalized.entries
            .filter { (p, _) -> p.endsWith(".kt", true) || p.endsWith(".java", true) }
            .joinToString("\n") { it.value }

        val detectedActivity = detectMainActivity(normalized, detectedPkg) ?: "MainActivity"
        val usesCompose = allSourceText.contains("@Composable") ||
            allSourceText.contains("androidx.compose.") ||
            normalized.keys.any { it.endsWith("Screen.kt", true) || it.endsWith("Theme.kt", true) }
        val usesNetwork = networkUsageRegex.containsMatchIn(allSourceText)
        val inferredPermissions = permissionRules
            .filter { (regex, _) -> regex.containsMatchIn(allSourceText) }
            .map { it.second }
            .distinct()
        val matchedDeps = inferredDepRules.filter { it.markerRegex.containsMatchIn(allSourceText) }
        val inferredDepIds = matchedDeps.map { it.id }

        val filesToWrite = linkedMapOf<String, String>()
        val added = mutableListOf<String>()
        val updated = mutableListOf<String>()

        fun ensureFile(path: String, content: String) {
            if (!normalized.containsKey(path)) {
                filesToWrite[path] = content
                added.add(path)
            }
        }

        // 1. Root Gradle files for clean Android Studio import
        ensureFile(
            "settings.gradle.kts",
            """
            pluginManagement {
                repositories {
                    google()
                    mavenCentral()
                    gradlePluginPortal()
                }
            }
            dependencyResolutionManagement {
                repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
                repositories {
                    google()
                    mavenCentral()
                }
            }

            rootProject.name = "$safeRootName"
            include(":app")
            """.trimIndent() + "\n"
        )

        val rootGradlePath = "build.gradle.kts"
        val existingRootGradle = normalized[rootGradlePath]
        if (existingRootGradle.isNullOrBlank()) {
            filesToWrite[rootGradlePath] = buildString {
                appendLine("plugins {")
                appendLine("""    id("com.android.application") version "8.9.1" apply false""")
                appendLine("""    id("org.jetbrains.kotlin.android") version "2.1.20" apply false""")
                if (usesCompose) {
                    appendLine("""    id("org.jetbrains.kotlin.plugin.compose") version "2.1.20" apply false""")
                }
                if (matchedDeps.any { it.requiresPlugin == "org.jetbrains.kotlin.plugin.serialization" }) {
                    appendLine("""    id("org.jetbrains.kotlin.plugin.serialization") version "2.1.20" apply false""")
                }
                if (matchedDeps.any { it.requiresPlugin == "com.google.devtools.ksp" }) {
                    appendLine("""    id("com.google.devtools.ksp") version "2.1.20-1.0.32" apply false""")
                }
                appendLine("}")
            }
            if (existingRootGradle == null) added.add(rootGradlePath) else updated.add(rootGradlePath)
        } else {
            val patchedRoot = syncRootBuildGradlePlugins(existingRootGradle, usesCompose, matchedDeps)
            if (patchedRoot != existingRootGradle) {
                filesToWrite[rootGradlePath] = patchedRoot
                updated.add(rootGradlePath)
            }
        }

        ensureFile(
            "gradle.properties",
            """
            org.gradle.jvmargs=-Xmx2048m -Dfile.encoding=UTF-8
            android.useAndroidX=true
            kotlin.code.style=official
            android.nonTransitiveRClass=true
            """.trimIndent() + "\n"
        )

        ensureFile(
            "gradle/wrapper/gradle-wrapper.properties",
            """
            distributionBase=GRADLE_USER_HOME
            distributionPath=wrapper/dists
            distributionUrl=https\://services.gradle.org/distributions/gradle-8.11.1-bin.zip
            networkTimeout=10000
            validateDistributionUrl=true
            zipStoreBase=GRADLE_USER_HOME
            zipStorePath=wrapper/dists
            """.trimIndent() + "\n"
        )

        ensureFile(
            ".github/workflows/android-ci.yml",
            """
            name: Android CI
            on:
              push:
                branches: [main, master]
              pull_request:
            permissions:
              contents: read
            jobs:
              verify:
                runs-on: ubuntu-latest
                steps:
                  - uses: actions/checkout@v4
                  - name: Set up JDK 17
                    uses: actions/setup-java@v4
                    with:
                      distribution: temurin
                      java-version: '17'
                  - name: Set up Gradle
                    uses: gradle/actions/setup-gradle@v4
                    with:
                      gradle-version: '8.11.1'
                  - name: Run unit tests & build debug APK
                    run: gradle testDebugUnitTest assembleDebug --no-daemon
                  - name: Upload debug APK
                    if: success()
                    uses: actions/upload-artifact@v4
                    with:
                      name: debug-apk
                      path: app/build/outputs/apk/debug/*.apk
                  - name: Upload test reports
                    if: always()
                    uses: actions/upload-artifact@v4
                    with:
                      name: unit-test-reports
                      path: app/build/reports/tests/testDebugUnitTest/
            """.trimIndent() + "\n"
        )

        // 2. App module Gradle file (create or safely append missing inferred deps)
        val appGradlePath = "app/build.gradle.kts"
        val existingAppGradle = normalized[appGradlePath]
        if (existingAppGradle.isNullOrBlank()) {
            filesToWrite[appGradlePath] = generateAppBuildGradle(
                pkg = detectedPkg,
                usesCompose = usesCompose,
                matchedDeps = matchedDeps,
                minSdk = minSdk
            )
            if (existingAppGradle == null) added.add(appGradlePath) else updated.add(appGradlePath)
        } else {
            val patchedGradle = appendMissingDependencies(existingAppGradle, matchedDeps, usesCompose)
            if (patchedGradle != existingAppGradle) {
                filesToWrite[appGradlePath] = patchedGradle
                updated.add(appGradlePath)
            }
        }

        ensureFile(
            "app/proguard-rules.pro",
            "# Add project-specific ProGuard / R8 keep rules here.\n"
        )

        // 3. AndroidManifest.xml (create or safely add INTERNET / exported)
        val manifestPath = "app/src/main/AndroidManifest.xml"
        val existingManifest = normalized[manifestPath]
        val themeName = "Theme.${safeRootName.replace(Regex("""[^A-Za-z0-9]"""), "").ifBlank { "App" }}"
        if (existingManifest.isNullOrBlank()) {
            filesToWrite[manifestPath] = generateManifest(
                activityClass = detectedActivity,
                themeName = themeName,
                permissions = inferredPermissions.ifEmpty { if (usesNetwork) listOf("android.permission.INTERNET") else emptyList() }
            )
            if (existingManifest == null) added.add(manifestPath) else updated.add(manifestPath)
        } else {
            val patchedManifest = patchManifest(existingManifest, inferredPermissions)
            if (patchedManifest != existingManifest) {
                filesToWrite[manifestPath] = patchedManifest
                updated.add(manifestPath)
            }
        }

        // 4. Essential resources
        ensureFile(
            "app/src/main/res/values/strings.xml",
            """
            <resources>
                <string name="app_name">${escapeXml(cleanName.take(30))}</string>
            </resources>
            """.trimIndent() + "\n"
        )

        ensureFile(
            "app/src/main/res/values/themes.xml",
            """
            <resources>
                <style name="$themeName" parent="android:Theme.Material.Light.NoActionBar" />
            </resources>
            """.trimIndent() + "\n"
        )

        // 5. Minimal Compose Theme if missing and project has no theme file yet
        val hasTheme = normalized.keys.any { it.endsWith("Theme.kt", true) }
        if (usesCompose && !hasTheme) {
            ensureFile(
                "app/src/main/java/$pkgDir/ui/theme/Theme.kt",
                """
                package $detectedPkg.ui.theme

                import androidx.compose.foundation.isSystemInDarkTheme
                import androidx.compose.material3.MaterialTheme
                import androidx.compose.material3.darkColorScheme
                import androidx.compose.material3.lightColorScheme
                import androidx.compose.runtime.Composable

                private val LightColors = lightColorScheme()
                private val DarkColors = darkColorScheme()

                @Composable
                fun AppTheme(
                    darkTheme: Boolean = isSystemInDarkTheme(),
                    content: @Composable () -> Unit
                ) {
                    MaterialTheme(
                        colorScheme = if (darkTheme) DarkColors else LightColors,
                        content = content
                    )
                }
                """.trimIndent() + "\n"
            )
        }

        // 6. MainActivity entry point only if no Activity exists anywhere
        val hasAnyActivity = normalized.entries.any { (p, body) ->
            (p.endsWith(".kt", true) || p.endsWith(".java", true)) && activityClassRegex.containsMatchIn(body)
        }
        if (!hasAnyActivity) {
            val screenComposable = findFirstTopLevelScreen(normalized)
            val generatedThemeCreated = filesToWrite.containsKey("app/src/main/java/$pkgDir/ui/theme/Theme.kt")
            val detectedTheme = if (generatedThemeCreated) {
                "$detectedPkg.ui.theme" to "AppTheme"
            } else {
                findThemeComposable(normalized)
            }
            ensureFile(
                "app/src/main/java/$pkgDir/MainActivity.kt",
                generateMainActivity(
                    pkg = detectedPkg,
                    appTitle = cleanName,
                    themeEntry = detectedTheme,
                    screenEntry = screenComposable
                )
            )
        }

        // 7. Starter JUnit test if none exist
        val hasTest = normalized.keys.any {
            it.contains("/test/", ignoreCase = true) ||
                it.endsWith("Test.kt", true) ||
                it.endsWith("Test.java", true)
        }
        if (!hasTest) {
            ensureFile(
                "app/src/test/java/$pkgDir/AppSmokeTest.kt",
                """
                package $detectedPkg

                import org.junit.Assert.assertTrue
                import org.junit.Test

                class AppSmokeTest {
                    @Test
                    fun appNameIsConfigured() {
                        assertTrue("${cleanName.replace("\"", "")}".isNotBlank())
                    }
                }
                """.trimIndent() + "\n"
            )
        }

        // 8. .gitignore & README.md
        ensureFile(
            ".gitignore",
            """
            .gradle/
            build/
            local.properties
            *.apk
            *.aab
            .idea/
            *.iml
            .DS_Store
            """.trimIndent() + "\n"
        )

        ensureFile(
            "README.md",
            buildString {
                appendLine("# $cleanName")
                appendLine()
                appendLine("Native Android project generated and completed by Valdevra Android Studio SDK.")
                appendLine()
                appendLine("## Opening in Android Studio")
                appendLine("1. Export this project as a ZIP and extract it locally.")
                appendLine("2. Open the extracted folder in Android Studio.")
                appendLine("3. Allow Gradle sync to download dependencies, then click **Run**.")
                appendLine()
                appendLine("## Build Checks")
                appendLine("```bash")
                appendLine("./gradlew testDebugUnitTest assembleDebug")
                appendLine("```")
                if (inferredDepIds.isNotEmpty()) {
                    appendLine()
                    appendLine("## Detected Modules & Libraries")
                    appendLine(inferredDepIds.joinToString(", "))
                }
            }
        )

        return SkeletonCompletionResult(
            filesToWrite = filesToWrite,
            addedPaths = added,
            updatedPaths = updated,
            inferredDependencies = inferredDepIds,
            detectedPackage = detectedPkg,
            inferredPermissions = inferredPermissions
        )
    }

    private fun detectPrimaryPackage(files: Map<String, String>, fallback: String): String {
        val candidates = files.entries
            .filter { (p, _) -> p.endsWith(".kt", true) && !p.contains("/test/", true) }
            .mapNotNull { (_, body) -> kotlinPkgRegex.find(body)?.groupValues?.getOrNull(1) }
        if (candidates.isEmpty()) return fallback
        // Pick the shortest common root package (typically app root containing MainActivity)
        return candidates
            .minByOrNull { it.count { ch -> ch == '.' } }
            ?: fallback
    }

    private fun detectMainActivity(files: Map<String, String>, rootPackage: String): String? {
        val kotlinFiles = files.entries.filter { (p, _) -> p.endsWith(".kt", true) || p.endsWith(".java", true) }
        val preferred = kotlinFiles.firstOrNull { (p, body) ->
            p.endsWith("MainActivity.kt", true) || p.endsWith("MainActivity.java", true) ||
                body.contains("class MainActivity")
        }
        val match = preferred?.let { (_, body) -> "MainActivity" to (kotlinPkgRegex.find(body)?.groupValues?.getOrNull(1)) }
            ?: kotlinFiles.firstNotNullOfOrNull { (_, body) ->
                val cls = activityClassRegex.find(body)?.groupValues?.getOrNull(1) ?: return@firstNotNullOfOrNull null
                cls to kotlinPkgRegex.find(body)?.groupValues?.getOrNull(1)
            }
            ?: return null
        val (clsName, pkg) = match
        return when {
            pkg.isNullOrBlank() || pkg == rootPackage -> clsName
            pkg.startsWith("$rootPackage.") -> pkg.removePrefix("$rootPackage.") + ".$clsName"
            else -> "$pkg.$clsName"
        }
    }

    private fun findThemeComposable(files: Map<String, String>): Pair<String, String>? {
        val pattern = Regex("""@Composable\s+fun\s+([A-Z][A-Za-z0-9_]*Theme)\s*\(""")
        files.entries
            .filter { (p, _) -> p.endsWith("Theme.kt", true) && !p.contains("/test/", true) }
            .forEach { (_, body) ->
                val match = pattern.find(body) ?: return@forEach
                val pkg = kotlinPkgRegex.find(body)?.groupValues?.getOrNull(1) ?: return@forEach
                return pkg to match.groupValues[1]
            }
        return null
    }

    private fun findFirstTopLevelScreen(files: Map<String, String>): Pair<String, String>? {
        val pattern = Regex("""@Composable\s+fun\s+([A-Z][A-Za-z0-9_]*Screen)\s*\(\s*\)""")
        files.entries
            .filter { (p, _) -> p.endsWith(".kt", true) && !p.contains("/test/", true) }
            .forEach { (_, body) ->
                val match = pattern.find(body) ?: return@forEach
                val pkg = kotlinPkgRegex.find(body)?.groupValues?.getOrNull(1) ?: return@forEach
                return pkg to match.groupValues[1]
            }
        return null
    }

    private fun generateAppBuildGradle(
        pkg: String,
        usesCompose: Boolean,
        matchedDeps: List<DependencyRule>,
        minSdk: Int = 24
    ): String = buildString {
        appendLine("plugins {")
        appendLine("""    id("com.android.application")""")
        appendLine("""    id("org.jetbrains.kotlin.android")""")
        if (usesCompose) {
            appendLine("""    id("org.jetbrains.kotlin.plugin.compose")""")
        }
        if (matchedDeps.any { it.requiresPlugin == "org.jetbrains.kotlin.plugin.serialization" }) {
            appendLine("""    id("org.jetbrains.kotlin.plugin.serialization")""")
        }
        if (matchedDeps.any { it.requiresPlugin == "com.google.devtools.ksp" }) {
            appendLine("""    id("com.google.devtools.ksp")""")
        }
        appendLine("}")
        appendLine()
        appendLine("android {")
        appendLine("""    namespace = "$pkg"""")
        appendLine("    compileSdk = 36")
        appendLine()
        appendLine("    defaultConfig {")
        appendLine("""        applicationId = "$pkg"""")
        appendLine("        minSdk = ${minSdk.coerceIn(24, 36)}")
        appendLine("        targetSdk = 36")
        appendLine("        versionCode = 1")
        appendLine("""        versionName = "1.0"""")
        appendLine("    }")
        appendLine()
        appendLine("    compileOptions {")
        appendLine("        sourceCompatibility = JavaVersion.VERSION_17")
        appendLine("        targetCompatibility = JavaVersion.VERSION_17")
        appendLine("    }")
        appendLine("    kotlinOptions {")
        appendLine("""        jvmTarget = "17"""")
        appendLine("    }")
        if (usesCompose) {
            appendLine("    buildFeatures {")
            appendLine("        compose = true")
            appendLine("    }")
        }
        appendLine("}")
        appendLine()
        appendLine("dependencies {")
        val lines = linkedSetOf<String>()
        lines.add("""    implementation("androidx.core:core-ktx:1.15.0")""")
        if (usesCompose) {
            lines.add("""    implementation(platform("androidx.compose:compose-bom:2025.04.01"))""")
            lines.add("""    implementation("androidx.compose.ui:ui")""")
            lines.add("""    implementation("androidx.compose.ui:ui-tooling-preview")""")
            lines.add("""    implementation("androidx.compose.material3:material3")""")
            lines.add("""    implementation("androidx.activity:activity-compose:1.10.1")""")
            lines.add("""    debugImplementation("androidx.compose.ui:ui-tooling")""")
        }
        matchedDeps.forEach { lines.add(it.gradleLine) }
        lines.add("""    testImplementation("junit:junit:4.13.2")""")
        lines.forEach { appendLine(it) }
        appendLine("}")
    }

    private fun syncRootBuildGradlePlugins(
        existingRootGradle: String,
        usesCompose: Boolean,
        matchedDeps: List<DependencyRule>
    ): String {
        val required = buildList {
            if (usesCompose) add("org.jetbrains.kotlin.plugin.compose" to "2.1.20")
            if (matchedDeps.any { it.requiresPlugin == "org.jetbrains.kotlin.plugin.serialization" }) {
                add("org.jetbrains.kotlin.plugin.serialization" to "2.1.20")
            }
            if (matchedDeps.any { it.requiresPlugin == "com.google.devtools.ksp" }) {
                add("com.google.devtools.ksp" to "2.1.20-1.0.32")
            }
        }.filter { (id, _) -> !existingRootGradle.contains(id) }
        if (required.isEmpty()) return existingRootGradle

        val pluginsMatch = Regex("""\bplugins\s*\{""").find(existingRootGradle) ?: return existingRootGradle
        val openIdx = existingRootGradle.indexOf('{', pluginsMatch.range.first)
        val closeIdx = findMatchingBrace(existingRootGradle, openIdx)
        if (openIdx < 0 || closeIdx <= openIdx) return existingRootGradle

        val before = existingRootGradle.substring(0, closeIdx).trimEnd()
        val after = existingRootGradle.substring(closeIdx)
        return buildString {
            appendLine(before)
            required.forEach { (id, ver) ->
                appendLine("""    id("$id") version "$ver" apply false""")
            }
            append(after)
        }
    }

    private fun appendMissingDependencies(
        existingGradle: String,
        matchedDeps: List<DependencyRule>,
        usesCompose: Boolean
    ): String {
        var working = existingGradle
        val requiredPlugins = buildList {
            if (usesCompose) add("org.jetbrains.kotlin.plugin.compose")
            addAll(matchedDeps.mapNotNull { it.requiresPlugin })
        }.distinct()
        for (pluginId in requiredPlugins) {
            if (!working.contains(pluginId)) {
                val pluginsMatch = Regex("""\bplugins\s*\{""").find(working)
                val openIdx = if (pluginsMatch != null) working.indexOf('{', pluginsMatch.range.first) else -1
                val closeIdx = if (openIdx >= 0) findMatchingBrace(working, openIdx) else -1
                if (closeIdx > openIdx) {
                    val before = working.substring(0, closeIdx).trimEnd()
                    val after = working.substring(closeIdx)
                    working = "$before\n    id(\"$pluginId\")\n$after"
                }
            }
        }

        if (usesCompose && !Regex("""\bcompose\s*=\s*true\b""").containsMatchIn(working)) {
            val buildFeaturesMatch = Regex("""\bbuildFeatures\s*\{""").find(working)
            if (buildFeaturesMatch != null) {
                val bfOpen = working.indexOf('{', buildFeaturesMatch.range.first)
                val bfClose = findMatchingBrace(working, bfOpen)
                if (bfClose > bfOpen) {
                    val before = working.substring(0, bfClose).trimEnd()
                    val after = working.substring(bfClose)
                    working = "$before\n        compose = true\n    $after"
                }
            } else {
                val androidMatch = Regex("""\bandroid\s*\{""").find(working)
                val androidOpen = if (androidMatch != null) working.indexOf('{', androidMatch.range.first) else -1
                val androidClose = if (androidOpen >= 0) findMatchingBrace(working, androidOpen) else -1
                if (androidClose > androidOpen) {
                    val before = working.substring(0, androidClose).trimEnd()
                    val after = working.substring(androidClose)
                    working = "$before\n\n    buildFeatures {\n        compose = true\n    }\n$after"
                }
            }
        }

        val depBlockMatch = Regex("""\bdependencies\s*\{""").find(working) ?: return working
        val openBraceIdx = working.indexOf('{', depBlockMatch.range.first)
        val closeBraceIdx = findMatchingBrace(working, openBraceIdx)
        if (openBraceIdx < 0 || closeBraceIdx <= openBraceIdx) return working

        val depBlockBody = working.substring(openBraceIdx, closeBraceIdx + 1).lowercase()
        val missingLines = matchedDeps
            .filter { rule ->
                val coord = rule.gradleLine.substringAfter('"').substringBefore('"')
                val parts = coord.split(':')
                val groupArtifact = if (parts.size >= 2) "${parts[0]}:${parts[1]}".lowercase() else coord.lowercase()
                val artifact = parts.getOrNull(1)?.lowercase().orEmpty()
                groupArtifact.isNotBlank() && groupArtifact !in depBlockBody &&
                    !(artifact.length >= 6 && artifact in depBlockBody)
            }
            .map { it.gradleLine }
            .distinct()

        if (missingLines.isEmpty()) return working
        val beforeClose = working.substring(0, closeBraceIdx).trimEnd()
        val afterClose = working.substring(closeBraceIdx)
        return buildString {
            appendLine(beforeClose)
            missingLines.forEach { appendLine(it) }
            append(afterClose)
        }
    }

    private fun findMatchingBrace(source: String, openBraceIdx: Int): Int {
        if (openBraceIdx < 0 || openBraceIdx >= source.length || source[openBraceIdx] != '{') return -1
        var depth = 0
        var inString = false
        var inLineComment = false
        var inBlockComment = false
        var i = openBraceIdx
        while (i < source.length) {
            val ch = source[i]
            val next = source.getOrNull(i + 1)
            when {
                inLineComment -> if (ch == '\n') inLineComment = false
                inBlockComment -> if (ch == '*' && next == '/') {
                    inBlockComment = false
                    i++
                }
                inString -> if (ch == '\\') i++ else if (ch == '"') inString = false
                ch == '/' && next == '/' -> {
                    inLineComment = true
                    i++
                }
                ch == '/' && next == '*' -> {
                    inBlockComment = true
                    i++
                }
                ch == '"' -> inString = true
                ch == '{' -> depth++
                ch == '}' -> {
                    depth--
                    if (depth == 0) return i
                }
            }
            i++
        }
        return -1
    }

    private fun generateManifest(
        activityClass: String,
        themeName: String,
        permissions: List<String>
    ): String = buildString {
        appendLine("""<?xml version="1.0" encoding="utf-8"?>""")
        appendLine("""<manifest xmlns:android="http://schemas.android.com/apk/res/android">""")
        permissions.distinct().forEach { perm ->
            appendLine("""    <uses-permission android:name="$perm" />""")
        }
        if (permissions.isNotEmpty()) appendLine()
        appendLine("    <application")
        appendLine("""        android:allowBackup="false"""")
        appendLine("""        android:usesCleartextTraffic="false"""")
        appendLine("""        android:label="@string/app_name"""")
        appendLine("""        android:supportsRtl="true"""")
        appendLine("""        android:theme="@style/$themeName">""")
        val manifestName = if (activityClass.contains(".") && activityClass.substringBeforeLast('.').count { it == '.' } >= 1) {
            activityClass
        } else {
            ".$activityClass"
        }
        appendLine("        <activity")
        appendLine("""            android:name="$manifestName"""")
        appendLine("""            android:exported="true">""")
        appendLine("            <intent-filter>")
        appendLine("""                <action android:name="android.intent.action.MAIN" />""")
        appendLine("""                <category android:name="android.intent.category.LAUNCHER" />""")
        appendLine("            </intent-filter>")
        appendLine("        </activity>")
        appendLine("    </application>")
        appendLine("</manifest>")
    }

    private fun patchManifest(existing: String, permissions: List<String>): String {
        var updated = existing
        val missingPerms = permissions.distinct().filter { perm -> !updated.contains(perm) }
        if (missingPerms.isNotEmpty() && updated.contains("<application", ignoreCase = true)) {
            val block = missingPerms.joinToString("\n") { """    <uses-permission android:name="$it" />""" }
            updated = updated.replaceFirst(
                Regex("""<application\b""", RegexOption.IGNORE_CASE),
                "$block\n\n    <application"
            )
        }
        if (updated.contains("<activity", ignoreCase = true)) {
            val activityRegex = Regex("""<activity\b([\s\S]*?)(/?>)""", RegexOption.IGNORE_CASE)
            var first = true
            updated = activityRegex.replace(updated) { m ->
                val wasFirst = first
                first = false
                if (m.groupValues[1].contains("android:exported", ignoreCase = true)) m.value
                else """<activity android:exported="${if (wasFirst) "true" else "false"}"${m.groupValues[1]}${m.groupValues[2]}"""
            }
        }
        return updated
    }

    private fun generateMainActivity(
        pkg: String,
        appTitle: String,
        themeEntry: Pair<String, String>?,
        screenEntry: Pair<String, String>?
    ): String = buildString {
        appendLine("package $pkg")
        appendLine()
        val imports = linkedSetOf(
            "android.os.Bundle",
            "androidx.activity.ComponentActivity",
            "androidx.activity.compose.setContent",
            "androidx.activity.enableEdgeToEdge"
        )
        if (screenEntry != null) {
            if (screenEntry.first != pkg) {
                imports.add("${screenEntry.first}.${screenEntry.second}")
            }
        } else {
            imports.add("androidx.compose.foundation.layout.Arrangement")
            imports.add("androidx.compose.foundation.layout.Column")
            imports.add("androidx.compose.foundation.layout.fillMaxSize")
            imports.add("androidx.compose.foundation.layout.padding")
            imports.add("androidx.compose.material3.MaterialTheme")
            imports.add("androidx.compose.material3.Scaffold")
            imports.add("androidx.compose.material3.Text")
            imports.add("androidx.compose.ui.Alignment")
            imports.add("androidx.compose.ui.Modifier")
            imports.add("androidx.compose.ui.unit.dp")
        }
        if (themeEntry != null) {
            if (themeEntry.first != pkg) {
                imports.add("${themeEntry.first}.${themeEntry.second}")
            }
        } else {
            imports.add("androidx.compose.material3.MaterialTheme")
        }
        imports.sorted().forEach { appendLine("import $it") }
        appendLine()
        appendLine("class MainActivity : ComponentActivity() {")
        appendLine("    override fun onCreate(savedInstanceState: Bundle?) {")
        appendLine("        super.onCreate(savedInstanceState)")
        appendLine("        enableEdgeToEdge()")
        appendLine("        setContent {")
        val themeWrapper = themeEntry?.second ?: "MaterialTheme"
        appendLine("            $themeWrapper {")
        if (screenEntry != null) {
            appendLine("                ${screenEntry.second}()")
        } else {
            appendLine("                Scaffold { innerPadding ->")
            appendLine("                    Column(")
            appendLine("                        modifier = Modifier.fillMaxSize().padding(innerPadding).padding(24.dp),")
            appendLine("                        verticalArrangement = Arrangement.Center,")
            appendLine("                        horizontalAlignment = Alignment.CenterHorizontally")
            appendLine("                    ) {")
            appendLine("""                        Text("${appTitle.replace("\"", "")}", style = MaterialTheme.typography.headlineMedium)""")
            appendLine("                    }")
            appendLine("                }")
        }
        appendLine("            }")
        appendLine("        }")
        appendLine("    }")
        appendLine("}")
    }

    private fun escapeXml(input: String): String = input
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")
}
