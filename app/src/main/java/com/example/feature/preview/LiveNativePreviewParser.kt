package com.example.feature.preview

import androidx.compose.ui.graphics.Color
import com.example.core.storage.WorkspaceStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class LivePreviewElementKind {
    HEADING,
    TEXT_BODY,
    TEXT_FIELD,
    BUTTON,
    OUTLINED_BUTTON,
    CHIP,
    SWITCH_ITEM,
    CHECKBOX_ITEM,
    CARD_ITEM,
    STAT_BADGE,
    FAB
}

data class LivePreviewElement(
    val id: String,
    val kind: LivePreviewElementKind,
    val label: String,
    val subtitle: String? = null
)

data class LivePreviewScreen(
    val name: String,
    val title: String,
    val filePath: String,
    val line: Int,
    val elements: List<LivePreviewElement>,
    val hasSearchField: Boolean = false,
    val hasLazyList: Boolean = false,
    val hasFab: Boolean = false,
    val fabLabel: String? = null
)

data class LivePreviewNavTab(
    val label: String,
    val targetScreenName: String
)

data class LivePreviewAppModel(
    val projectId: String,
    val appName: String,
    val packageName: String,
    val primaryColor: Color?,
    val secondaryColor: Color?,
    val surfaceTintColor: Color?,
    val prefersDark: Boolean,
    val screens: List<LivePreviewScreen>,
    val navTabs: List<LivePreviewNavTab>,
    val totalFiles: Int,
    val errorCount: Int,
    val snapshotSignature: String,
    val hasWebIndex: Boolean = false,
    val webHtmlPayload: String? = null
) {
    val isEmpty: Boolean get() = screens.isEmpty() && !hasWebIndex
}

/**
 * Parses actual native Android Kotlin/Compose source files and XML resources from a project
 * workspace into an interactive Material 3 preview model that can render live on-device.
 * Pure Kotlin parser — never executes untrusted code or fabricates fake APK runtime results.
 */
object LiveNativePreviewParser {

    private val appNameXmlRegex = Regex("""<string\s+name="app_name"\s*>([^<]+)</string>""")
    private val packageRegex = Regex("""^\s*package\s+([A-Za-z0-9_.]+)""", RegexOption.MULTILINE)
    private val colorDefRegex = Regex(
        """val\s+([A-Za-z0-9_]+)\s*=\s*Color\(\s*0x([0-9A-Fa-f]{6,8})\s*\)"""
    )
    private val primaryColorCallRegex = Regex(
        """primary\s*=\s*(?:Color\(\s*0x([0-9A-Fa-f]{6,8})\s*\)|([A-Za-z0-9_]+))"""
    )
    private val secondaryColorCallRegex = Regex(
        """secondary\s*=\s*(?:Color\(\s*0x([0-9A-Fa-f]{6,8})\s*\)|([A-Za-z0-9_]+))"""
    )
    private val composableDeclRegex = Regex(
        """@Composable\s+(?:private\s+|internal\s+|public\s+)?fun\s+([A-Z][A-Za-z0-9_]*)\s*\("""
    )
    private val navTabRegex = Regex(
        """NavigationBarItem\s*\([\s\S]{0,280}?label\s*=\s*\{\s*Text\(\s*"([^"]{1,24})"\s*\)"""
    )
    private val topBarTitleRegex = Regex(
        """(?:TopAppBar|CenterAlignedTopAppBar|LargeTopAppBar)\s*\([\s\S]{0,240}?title\s*=\s*\{\s*(?:Column[^{]*\{[\s\S]{0,120}?)?Text\(\s*"([^"]{1,40})""""
    )

    // Ordered UI extraction regexes used inside a composable body slice
    private val tokenUiRegex = Regex(
        """(FloatingActionButton|ExtendedFloatingActionButton|OutlinedButton|FilledTonalButton|TextButton|Button|FilterChip|InputChip|AssistChip|OutlinedTextField|TextField|Switch|Checkbox|Card|ElevatedCard|Surface|Text)\s*\(([\s\S]{0,220}?)\)"""
    )
    private val firstStringLiteralRegex = Regex(""""([^"\n\\]{1,64})"""")
    private val labelPropRegex = Regex("""(?:label|placeholder)\s*=\s*\{\s*Text\(\s*"([^"\n\\]{1,48})"""")

    suspend fun computeWorkspaceSignature(storage: WorkspaceStorage, projectId: String): String =
        withContext(Dispatchers.IO) {
            val baseDir = storage.getProjectDir(projectId)
            val baseCanonical = runCatching { baseDir.canonicalPath }.getOrNull() ?: return@withContext ""
            val paths = storage.listSourcePaths(projectId)
            val sb = StringBuilder()
            sb.append(paths.size).append('|')
            paths.take(120).forEach { rel ->
                runCatching {
                    val f = java.io.File(baseDir, rel)
                    if (f.canonicalPath.startsWith(baseCanonical)) {
                        sb.append(rel.hashCode()).append(':').append(f.length()).append(':').append(f.lastModified()).append(';')
                    }
                }
            }
            sb.toString()
        }

    suspend fun parseFromStorage(
        storage: WorkspaceStorage,
        projectId: String,
        fallbackProjectName: String,
        errorCount: Int = 0
    ): LivePreviewAppModel = withContext(Dispatchers.IO) {
        val paths = storage.listSourcePaths(projectId)
        val signature = computeWorkspaceSignature(storage, projectId)
        val files = buildMap<String, String> {
            paths.take(120).forEach { rel ->
                val lower = rel.lowercase()
                val relevant = lower.endsWith(".kt") ||
                    lower.endsWith("strings.xml") ||
                    lower.endsWith("index.html") ||
                    lower.endsWith(".css") ||
                    lower.endsWith(".js")
                if (relevant) {
                    runCatching { storage.readFile(projectId, rel, maxChars = 48_000) }
                        .getOrNull()
                        ?.let { if (it.isNotBlank()) put(rel, it) }
                }
            }
        }
        parseFiles(
            projectId = projectId,
            files = files,
            fallbackProjectName = fallbackProjectName,
            totalFiles = paths.size,
            errorCount = errorCount,
            snapshotSignature = signature
        )
    }

    fun parseFiles(
        projectId: String,
        files: Map<String, String>,
        fallbackProjectName: String,
        totalFiles: Int = files.size,
        errorCount: Int = 0,
        snapshotSignature: String = files.entries.joinToString(";") { "${it.key}:${it.value.length}" }
    ): LivePreviewAppModel {
        val appName = files.entries
            .firstOrNull { it.key.endsWith("strings.xml", ignoreCase = true) }
            ?.let { appNameXmlRegex.find(it.value)?.groupValues?.getOrNull(1)?.trim() }
            ?.takeIf { it.isNotBlank() }
            ?: fallbackProjectName.ifBlank { "Android App" }

        val ktFiles = files.entries.filter { (path, _) ->
            path.endsWith(".kt", ignoreCase = true) && !path.contains("/test/", ignoreCase = true)
        }

        val packageName = ktFiles
            .mapNotNull { packageRegex.find(it.value)?.groupValues?.getOrNull(1) }
            .firstOrNull()
            .orEmpty()

        // Extract colors from Theme.kt / Color.kt / any Kotlin file
        val namedColors = mutableMapOf<String, Color>()
        var primaryColor: Color? = null
        var secondaryColor: Color? = null
        var prefersDark = false
        for ((path, content) in ktFiles) {
            if ("darkColorScheme" in content && ("isSystemInDarkTheme() = true" in content || "darkTheme = true" in content || path.contains("Theme", ignoreCase = true))) {
                prefersDark = true
            }
            colorDefRegex.findAll(content).forEach { m ->
                parseHexColor(m.groupValues[2])?.let { namedColors[m.groupValues[1]] = it }
            }
        }
        for ((_, content) in ktFiles) {
            if (primaryColor == null) {
                primaryColorCallRegex.find(content)?.let { m ->
                    val hex = m.groupValues[1]
                    val ref = m.groupValues[2]
                    primaryColor = if (hex.isNotBlank()) parseHexColor(hex) else namedColors[ref]
                }
            }
            if (secondaryColor == null) {
                secondaryColorCallRegex.find(content)?.let { m ->
                    val hex = m.groupValues[1]
                    val ref = m.groupValues[2]
                    secondaryColor = if (hex.isNotBlank()) parseHexColor(hex) else namedColors[ref]
                }
            }
        }
        if (primaryColor == null) {
            primaryColor = namedColors.entries.firstOrNull {
                "primary" in it.key.lowercase() || "brand" in it.key.lowercase() || "accent" in it.key.lowercase()
            }?.value ?: namedColors.values.firstOrNull()
        }

        // Extract composable screens
        val screens = mutableListOf<LivePreviewScreen>()
        val navTabs = mutableListOf<LivePreviewNavTab>()

        for ((path, content) in ktFiles) {
            navTabRegex.findAll(content).forEach { m ->
                val tabLabel = m.groupValues[1].trim()
                if (tabLabel.isNotBlank() && navTabs.none { it.label.equals(tabLabel, ignoreCase = true) }) {
                    navTabs.add(LivePreviewNavTab(label = tabLabel, targetScreenName = ""))
                }
            }

            val decls = composableDeclRegex.findAll(content).toList()
            decls.forEachIndexed { idx, match ->
                val name = match.groupValues[1]
                val isPreviewHelper = name.endsWith("Preview")
                val isThemeOrComponent = name.endsWith("Theme") || name.endsWith("ColorScheme")
                if (isThemeOrComponent || isPreviewHelper) return@forEachIndexed

                val looksLikeScreen = name.endsWith("Screen") ||
                    name.endsWith("Page") ||
                    name.endsWith("Dashboard") ||
                    name.endsWith("View") ||
                    name.endsWith("App") ||
                    name.endsWith("Home")
                if (!looksLikeScreen) return@forEachIndexed

                val line = content.substring(0, match.range.first).count { it == '\n' } + 1
                val nextStart = decls.getOrNull(idx + 1)?.range?.first ?: content.length
                val sliceEnd = nextStart.coerceAtMost(match.range.first + 5_500)
                val body = content.substring(match.range.first, sliceEnd)

                // Skip pure root NavHost wrappers when dedicated screens exist
                val isOnlyNavWrapper = name.endsWith("App") && "NavHost(" in body && ktFiles.any {
                    it.value.contains("Screen(") && it.key != path
                }
                if (isOnlyNavWrapper) return@forEachIndexed

                val title = topBarTitleRegex.find(body)?.groupValues?.getOrNull(1)?.trim()
                    ?: humanizeScreenName(name)
                val elements = extractElements(body)
                val hasSearch = "search" in body.lowercase() && ("TextField" in body || "SearchBar" in body)
                val hasLazyList = "LazyColumn(" in body || "LazyRow(" in body || "LazyVerticalGrid(" in body
                val hasFab = "FloatingActionButton(" in body || "ExtendedFloatingActionButton(" in body
                val fabLabel = if (hasFab) {
                    Regex("""ExtendedFloatingActionButton[\s\S]{0,180}?Text\(\s*"([^"]{1,24})"""").find(body)?.groupValues?.getOrNull(1)
                        ?: Regex("""contentDescription\s*=\s*"([^"]{1,24})"""").find(body.substringAfter("FloatingActionButton", ""))?.groupValues?.getOrNull(1)
                        ?: "Add"
                } else null

                screens.add(
                    LivePreviewScreen(
                        name = name,
                        title = title,
                        filePath = path,
                        line = line,
                        elements = elements,
                        hasSearchField = hasSearch,
                        hasLazyList = hasLazyList,
                        hasFab = hasFab,
                        fabLabel = fabLabel
                    )
                )
            }
        }

        // If no *Screen composable was found, fall back to the first substantial composable
        if (screens.isEmpty()) {
            for ((path, content) in ktFiles) {
                val match = composableDeclRegex.find(content) ?: continue
                val name = match.groupValues[1]
                if (name.endsWith("Theme")) continue
                val line = content.substring(0, match.range.first).count { it == '\n' } + 1
                val body = content.substring(match.range.first, (match.range.first + 4_500).coerceAtMost(content.length))
                screens.add(
                    LivePreviewScreen(
                        name = name,
                        title = humanizeScreenName(name),
                        filePath = path,
                        line = line,
                        elements = extractElements(body),
                        hasLazyList = "LazyColumn(" in body
                    )
                )
                break
            }
        }

        val uniqueScreens = screens.distinctBy { it.name }.sortedByDescending {
            when {
                it.name.contains("Home", ignoreCase = true) || it.name.contains("Main", ignoreCase = true) -> 3
                it.name.endsWith("Screen") -> 2
                else -> 1
            }
        }

        // Match navigation bar tabs to screens
        val resolvedTabs = when {
            navTabs.isNotEmpty() -> navTabs.take(5).mapIndexed { idx, tab ->
                val matched = uniqueScreens.firstOrNull { scr ->
                    val cleaned = scr.name.removeSuffix("Screen").removeSuffix("Page")
                    cleaned.contains(tab.label, ignoreCase = true) || tab.label.contains(cleaned, ignoreCase = true)
                } ?: uniqueScreens.getOrNull(idx % uniqueScreens.size.coerceAtLeast(1))
                tab.copy(targetScreenName = matched?.name.orEmpty())
            }
            uniqueScreens.size in 2..5 -> uniqueScreens.map { scr ->
                LivePreviewNavTab(
                    label = humanizeScreenName(scr.name).take(12),
                    targetScreenName = scr.name
                )
            }
            else -> emptyList()
        }

        val indexEntry = files.entries.firstOrNull { it.key.endsWith("index.html", ignoreCase = true) }
        val webPayload = if (indexEntry != null) {
            val css = files.entries.filter { it.key.endsWith(".css", ignoreCase = true) }.map { it.key to it.value }
            val js = files.entries.filter { it.key.endsWith(".js", ignoreCase = true) }.map { it.key to it.value }
            WebPreviewBundler.bundleHtml(indexEntry.value, css, js)
        } else null

        return LivePreviewAppModel(
            projectId = projectId,
            appName = appName,
            packageName = packageName,
            primaryColor = primaryColor,
            secondaryColor = secondaryColor,
            surfaceTintColor = primaryColor?.copy(alpha = 0.08f),
            prefersDark = prefersDark,
            screens = uniqueScreens,
            navTabs = resolvedTabs,
            totalFiles = totalFiles,
            errorCount = errorCount,
            snapshotSignature = snapshotSignature,
            hasWebIndex = webPayload != null,
            webHtmlPayload = webPayload
        )
    }

    private fun extractElements(body: String): List<LivePreviewElement> {
        val result = mutableListOf<LivePreviewElement>()
        val seenKeys = mutableSetOf<String>()
        var idx = 0

        tokenUiRegex.findAll(body).forEach { m ->
            if (result.size >= 24) return@forEach
            val widget = m.groupValues[1]
            val args = m.groupValues[2]
            val after = body.substring(m.range.last, (m.range.last + 140).coerceAtMost(body.length))

            val label = when (widget) {
                "OutlinedTextField", "TextField" ->
                    labelPropRegex.find(args)?.groupValues?.getOrNull(1)
                        ?: firstStringLiteralRegex.find(args)?.groupValues?.getOrNull(1)
                        ?: "Input"
                "Button", "OutlinedButton", "FilledTonalButton", "TextButton" ->
                    firstStringLiteralRegex.find(after.take(110))?.groupValues?.getOrNull(1)
                        ?: firstStringLiteralRegex.find(args)?.groupValues?.getOrNull(1)
                        ?: widget
                "FilterChip", "InputChip", "AssistChip" ->
                    labelPropRegex.find(args)?.groupValues?.getOrNull(1)
                        ?: firstStringLiteralRegex.find(args)?.groupValues?.getOrNull(1)
                "FloatingActionButton", "ExtendedFloatingActionButton" ->
                    firstStringLiteralRegex.find(after.take(110))?.groupValues?.getOrNull(1)
                        ?: "Action"
                "Switch", "Checkbox" ->
                    firstStringLiteralRegex.find(body.substring((m.range.first - 140).coerceAtLeast(0), m.range.first))?.groupValues?.getOrNull(1)
                        ?: firstStringLiteralRegex.find(after.take(90))?.groupValues?.getOrNull(1)
                        ?: if (widget == "Switch") "Toggle option" else "Check option"
                "Card", "ElevatedCard" ->
                    firstStringLiteralRegex.find(after.take(160))?.groupValues?.getOrNull(1)
                else ->
                    firstStringLiteralRegex.find(args)?.groupValues?.getOrNull(1)
            }?.trim()?.takeIf { it.length in 2..64 && !it.startsWith("$") && !it.contains("{") } ?: return@forEach

            val kind = when (widget) {
                "OutlinedTextField", "TextField" -> LivePreviewElementKind.TEXT_FIELD
                "Button", "FilledTonalButton" -> LivePreviewElementKind.BUTTON
                "OutlinedButton", "TextButton" -> LivePreviewElementKind.OUTLINED_BUTTON
                "FilterChip", "InputChip", "AssistChip" -> LivePreviewElementKind.CHIP
                "Switch" -> LivePreviewElementKind.SWITCH_ITEM
                "Checkbox" -> LivePreviewElementKind.CHECKBOX_ITEM
                "FloatingActionButton", "ExtendedFloatingActionButton" -> LivePreviewElementKind.FAB
                "Card", "ElevatedCard" -> LivePreviewElementKind.CARD_ITEM
                "Text" -> when {
                    "headline" in after.take(90).lowercase() || "titleLarge" in after.take(90) -> LivePreviewElementKind.HEADING
                    "display" in after.take(90).lowercase() -> LivePreviewElementKind.STAT_BADGE
                    else -> LivePreviewElementKind.TEXT_BODY
                }
                else -> return@forEach
            }

            if (kind == LivePreviewElementKind.FAB) return@forEach // Rendered as real Scaffold FAB

            val dedupeKey = "${kind.name}:${label.lowercase()}"
            if (seenKeys.add(dedupeKey)) {
                result.add(
                    LivePreviewElement(
                        id = "el_${idx++}",
                        kind = kind,
                        label = label
                    )
                )
            }
        }
        return result
    }

    private fun parseHexColor(rawHex: String): Color? {
        val hex = rawHex.trim()
        val value = hex.toLongOrNull(16) ?: return null
        val argb = when (hex.length) {
            6 -> 0xFF000000L or value
            8 -> value
            else -> return null
        }
        return Color(argb.toInt())
    }

    private fun humanizeScreenName(raw: String): String {
        val cleaned = raw
            .removeSuffix("Screen")
            .removeSuffix("Page")
            .removeSuffix("Composable")
            .ifBlank { raw }
        return cleaned.replace(Regex("([a-z])([A-Z])"), "$1 $2").trim()
    }
}
