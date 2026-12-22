package com.example.feature.preview

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Api
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material.icons.rounded.TabletAndroid
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.agent.ProCodeQualityValidator
import com.example.core.agent.ProQualityReport
import com.example.core.agent.continuous.ContinuousGenerationSession
import com.example.core.agent.continuous.ExecutionState
import com.example.core.ai.providers.SharedHttpClient
import com.example.core.common.BuildDiagnostic
import com.example.core.common.DiagnosticSeverity
import com.example.core.common.FrameworkType
import com.example.core.common.SettingsPreferences
import com.example.core.common.StudioSettings
import com.example.core.database.ApiEndpointEntity
import com.example.core.database.StudioRepository
import com.example.core.storage.BlueprintScreenNode
import com.example.core.storage.ProjectBlueprint
import com.example.core.storage.ProjectBlueprintParser
import com.example.core.storage.StaticAnalyzer
import com.example.core.storage.WorkspaceStorage
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.IndigoSpark
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.RoseError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.util.UUID

private val previewJson = Json { ignoreUnknownKeys = true }

enum class DevicePreset(val label: String, val maxWidthDp: Int) {
    PHONE("Phone", 380),
    FOLDABLE("Foldable", 640),
    FULL("Expanded", 1200)
}

@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PreviewScreen(
    projectId: String,
    repository: StudioRepository,
    storage: WorkspaceStorage,
    analyzer: StaticAnalyzer,
    blueprintParser: ProjectBlueprintParser,
    settingsPrefs: SettingsPreferences,
    embeddedInWorkspace: Boolean = false,
    onBack: () -> Unit,
    onOpenFileInEditor: (String, Int?) -> Unit = { _, _ -> },
    onTestEndpointInApi: (ApiEndpointEntity) -> Unit = {}
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val project by repository.observeProject(projectId).collectAsStateWithLifecycle(initialValue = null)
    val settings by settingsPrefs.settings.collectAsStateWithLifecycle(initialValue = StudioSettings())

    var devicePreset by remember { mutableStateOf(DevicePreset.PHONE) }
    var htmlPayload by remember { mutableStateOf<String?>(null) }
    var diagnostics by remember { mutableStateOf<List<BuildDiagnostic>>(emptyList()) }
    var qualityReport by remember { mutableStateOf<ProQualityReport?>(null) }
    var savedBuildReport by remember { mutableStateOf("") }
    var continuousCheckpoint by remember { mutableStateOf<ContinuousGenerationSession?>(null) }
    var blueprint by remember { mutableStateOf<ProjectBlueprint?>(null) }
    var selectedScreen by remember { mutableStateOf<BlueprintScreenNode?>(null) }
    var simulatedActionBanner by remember(projectId) { mutableStateOf<String?>(null) }
    var webModeTab by remember { mutableIntStateOf(0) } // 0=Live Web, 1=Routes & Checks
    var previewTab by remember { mutableIntStateOf(0) } // 0=Interactive UI/Routes, 1=Build & Checks
    var remoteBuildOutput by remember { mutableStateOf<String?>(null) }
    var isBuildingRemote by remember { mutableStateOf(false) }
    var refreshNonce by remember { mutableIntStateOf(0) }
    val consoleLogs = remember { mutableStateListOf<String>() }
    var jsReplInput by remember { mutableStateOf("") }
    var activeWebView by remember { mutableStateOf<WebView?>(null) }

    val framework = project?.let { FrameworkType.fromId(it.frameworkId) } ?: FrameworkType.KOTLIN_COMPOSE

    val exportZipLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val count = withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        storage.exportProjectZip(projectId, out)
                    } ?: 0
                }
                snackbarHostState.showSnackbar("Exported $count files for external build/CI.")
            }
        }
    }

    LaunchedEffect(projectId, refreshNonce, framework) {
        val sourceFiles = storage.listSourcePaths(projectId)
        val baseDiags = analyzer.analyzeProject(projectId)
        val qReport = ProCodeQualityValidator.auditWorkspace(projectId, framework, storage, baseDiags)
        qualityReport = qReport
        val combinedDiags = (baseDiags + qReport.extraDiagnostics)
            .distinctBy { "${it.filePath}:${it.line}:${it.rule}:${it.message}" }
        diagnostics = combinedDiags
        savedBuildReport = storage.readInternalMeta(projectId, "report.md")
        val rawCkpt = storage.readInternalMeta(projectId, "continuous_checkpoint.json")
        continuousCheckpoint = if (rawCkpt.isNotBlank()) {
            runCatching { previewJson.decodeFromString<ContinuousGenerationSession>(rawCkpt) }.getOrNull()
        } else null
        val errCount = combinedDiags.count { it.severity == DiagnosticSeverity.ERROR }
        val parsedBp = blueprintParser.parse(projectId, framework, errCount)
        blueprint = parsedBp
        if (selectedScreen == null || parsedBp.screens.none { it.name == selectedScreen?.name }) {
            selectedScreen = parsedBp.screens.firstOrNull()
        }

        if (framework.supportsLiveWebPreview) {
            val htmlPath = sourceFiles.firstOrNull { it.endsWith("index.html", ignoreCase = true) }
            if (htmlPath != null) {
                val html = storage.readFile(projectId, htmlPath)
                val cssFiles = sourceFiles
                    .filter { it.endsWith(".css", ignoreCase = true) }
                    .map { it to storage.readFile(projectId, it) }
                val jsFiles = sourceFiles
                    .filter { it.endsWith(".js", ignoreCase = true) || it.endsWith(".mjs", ignoreCase = true) }
                    .map { it to storage.readFile(projectId, it) }
                htmlPayload = WebPreviewBundler.bundleHtml(html, cssFiles, jsFiles)
            } else {
                htmlPayload = null
            }
        } else {
            htmlPayload = null
        }
    }

    Scaffold(
        contentWindowInsets = if (embeddedInWorkspace) WindowInsets(0, 0, 0, 0) else WindowInsets.navigationBars,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            if (!embeddedInWorkspace) {
                TopAppBar(
                    title = {
                        Column {
                            Text("Preview & Build", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = if (framework.supportsLiveWebPreview && htmlPayload != null) {
                                    "Interactive Web Runtime Preview"
                                } else {
                                    "Interactive UI & Route Blueprint"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = ElectricCyan
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                        }
                    },
                    actions = {
                        IconButton(onClick = { refreshNonce++ }) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Reload preview")
                        }
                        IconButton(onClick = { exportZipLauncher.launch("${project?.name ?: projectId}.zip") }) {
                            Icon(Icons.Rounded.Upload, contentDescription = "Export project")
                        }
                    }
                )
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                DevicePreset.entries.forEach { preset ->
                    FilterChip(
                        selected = devicePreset == preset,
                        onClick = { devicePreset = preset },
                        leadingIcon = {
                            Icon(
                                if (preset == DevicePreset.PHONE) Icons.Rounded.PhoneAndroid else Icons.Rounded.TabletAndroid,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp)
                            )
                        },
                        label = { Text(preset.label) }
                    )
                }
                Spacer(Modifier.weight(1f))
                if (embeddedInWorkspace) {
                    IconButton(onClick = { refreshNonce++ }) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Reload preview", modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = { exportZipLauncher.launch("${project?.name ?: projectId}.zip") }) {
                        Icon(Icons.Rounded.Upload, contentDescription = "Export project", modifier = Modifier.size(18.dp))
                    }
                }
            }

            val hasWebView = framework.supportsLiveWebPreview && htmlPayload != null
            if (hasWebView) {
                TabRow(selectedTabIndex = webModeTab) {
                    Tab(selected = webModeTab == 0, onClick = { webModeTab = 0 }, text = { Text("Live Web") })
                    Tab(selected = webModeTab == 1, onClick = { webModeTab = 1 }, text = { Text("Routes & Checks") })
                }
                Spacer(Modifier.height(6.dp))
            }

            if (hasWebView && webModeTab == 0) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.TopCenter
                ) {
                    Surface(
                        modifier = Modifier
                            .widthIn(max = devicePreset.maxWidthDp.dp)
                            .fillMaxSize(),
                        shape = MaterialTheme.shapes.medium,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        AndroidView(
                            factory = { ctx ->
                                WebView(ctx).apply {
                                    this.settings.javaScriptEnabled = true
                                    this.settings.allowFileAccess = false
                                    this.settings.allowContentAccess = false
                                    this.settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                    this.settings.cacheMode = WebSettings.LOAD_NO_CACHE
                                    webViewClient = object : WebViewClient() {
                                        override fun shouldOverrideUrlLoading(
                                            view: WebView?,
                                            request: WebResourceRequest?
                                        ): Boolean {
                                            val scheme = request?.url?.scheme?.lowercase().orEmpty()
                                            val host = request?.url?.host?.lowercase().orEmpty()
                                            // Keep preview sandboxed to its virtual origin; block local file/content/js schemes
                                            return scheme == "file" || scheme == "content" || scheme == "javascript" ||
                                                (scheme != "https" || host != "preview.local")
                                        }
                                    }
                                    webChromeClient = object : WebChromeClient() {
                                        override fun onConsoleMessage(msg: ConsoleMessage): Boolean {
                                            if (consoleLogs.size >= 200) consoleLogs.removeAt(0)
                                            consoleLogs.add("[${msg.messageLevel().name}] ${msg.message()} (L${msg.lineNumber()})")
                                            return true
                                        }
                                    }
                                    activeWebView = this
                                }
                            },
                            update = { webView ->
                                activeWebView = webView
                                val loadKey = "$projectId|$refreshNonce|${htmlPayload.hashCode()}"
                                if (webView.tag != loadKey) {
                                    webView.tag = loadKey
                                    webView.loadDataWithBaseURL(
                                        "https://preview.local/",
                                        htmlPayload.orEmpty(),
                                        "text/html",
                                        "UTF-8",
                                        null
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }

                // JS Console + Live REPL
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp, bottom = 4.dp),
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.background,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(modifier = Modifier.padding(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("JS Console (${consoleLogs.size})", style = MaterialTheme.typography.labelSmall, color = ElectricCyan, modifier = Modifier.weight(1f))
                            IconButton(onClick = { consoleLogs.clear() }) {
                                Icon(Icons.Rounded.DeleteSweep, contentDescription = "Clear console", modifier = Modifier.size(18.dp))
                            }
                        }
                        if (consoleLogs.isNotEmpty()) {
                            LazyColumn(modifier = Modifier.height(72.dp)) {
                                items(consoleLogs.takeLast(20)) { line ->
                                    Text(
                                        line,
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                        color = if ("ERROR" in line) RoseError else ElectricCyan
                                    )
                                }
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedTextField(
                                value = jsReplInput,
                                onValueChange = { jsReplInput = it },
                                placeholder = { Text("Run JS in preview (e.g. document.title)") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(onClick = {
                                val expr = jsReplInput.trim()
                                if (expr.isNotEmpty()) {
                                    activeWebView?.evaluateJavascript(expr) { res ->
                                        if (consoleLogs.size >= 200) consoleLogs.removeAt(0)
                                        consoleLogs.add("> $expr => ${res ?: "undefined"}")
                                    }
                                    jsReplInput = ""
                                }
                            }) {
                                Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "Run JS", tint = ElectricCyan)
                            }
                        }
                    }
                }
            } else {
                TabRow(selectedTabIndex = previewTab) {
                    Tab(selected = previewTab == 0, onClick = { previewTab = 0 }, text = { Text("Interactive UI & Routes") })
                    Tab(selected = previewTab == 1, onClick = { previewTab = 1 }, text = { Text("Build & Checks") })
                }
                Spacer(Modifier.height(8.dp))

                val bp = blueprint
                if (previewTab == 0 && bp != null) {
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (bp.screens.isNotEmpty()) {
                            item {
                                Text("Interactive Screen Simulator (${bp.screens.size})", style = MaterialTheme.typography.titleSmall)
                            }
                            item {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    bp.screens.forEach { scr ->
                                        InputChip(
                                            selected = selectedScreen?.name == scr.name && selectedScreen?.filePath == scr.filePath,
                                            onClick = { selectedScreen = scr },
                                            label = { Text(scr.name) }
                                        )
                                    }
                                }
                            }
                            selectedScreen?.let { scr ->
                                item {
                                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                                        Surface(
                                            modifier = Modifier.widthIn(max = devicePreset.maxWidthDp.dp).fillMaxWidth(),
                                            shape = MaterialTheme.shapes.large,
                                            color = MaterialTheme.colorScheme.surfaceContainer,
                                            border = BorderStroke(1.5.dp, ElectricCyan.copy(alpha = 0.6f))
                                        ) {
                                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    Icon(Icons.Rounded.Widgets, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(18.dp))
                                                    Spacer(Modifier.width(8.dp))
                                                    Column(modifier = Modifier.weight(1f)) {
                                                        Text(scr.name, style = MaterialTheme.typography.titleSmall)
                                                        Text("${scr.filePath}:${scr.line}", style = MaterialTheme.typography.labelSmall, color = ElectricCyan)
                                                    }
                                                    TextButton(onClick = { onOpenFileInEditor(scr.filePath, scr.line) }) {
                                                        Icon(Icons.Rounded.Code, contentDescription = null, modifier = Modifier.size(15.dp))
                                                        Spacer(Modifier.width(4.dp))
                                                        Text("Code")
                                                    }
                                                }
                                                if (scr.uiPrimitives.isNotEmpty()) {
                                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                        scr.uiPrimitives.forEach { prim ->
                                                            Surface(shape = MaterialTheme.shapes.extraSmall, color = IndigoSpark.copy(alpha = 0.15f)) {
                                                                Text(prim, style = MaterialTheme.typography.labelSmall, color = IndigoSpark, modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
                                                            }
                                                        }
                                                    }
                                                }
                                                if (scr.actions.isNotEmpty()) {
                                                    Text("Interactive Controls (tap to simulate):", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                        scr.actions.forEach { act ->
                                                            Surface(
                                                                shape = MaterialTheme.shapes.small,
                                                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                                                modifier = Modifier
                                                                    .minimumInteractiveComponentSize()
                                                                    .clickable {
                                                                    val targetScreen = bp.screens.firstOrNull {
                                                                        it.name.contains(act.replace(" ", ""), ignoreCase = true) ||
                                                                            act.contains(it.name.removeSuffix("Screen"), ignoreCase = true)
                                                                    }
                                                                    if (targetScreen != null && targetScreen.name != scr.name) {
                                                                        selectedScreen = targetScreen
                                                                        simulatedActionBanner = "Navigated via '$act' -> ${targetScreen.name}"
                                                                    } else {
                                                                        simulatedActionBanner = "Simulated interaction on '${scr.name}': $act"
                                                                    }
                                                                }
                                                            ) {
                                                                Text(act, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
                                                            }
                                                        }
                                                    }
                                                }
                                                simulatedActionBanner?.let { banner ->
                                                    Surface(
                                                        shape = MaterialTheme.shapes.small,
                                                        color = ElectricCyan.copy(alpha = 0.14f)
                                                    ) {
                                                        Text(
                                                            text = banner,
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = ElectricCyan,
                                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        if (bp.routes.isNotEmpty()) {
                            item {
                                Text("Navigation Routes (${bp.routes.size})", style = MaterialTheme.typography.titleSmall)
                            }
                            items(bp.routes) { rt ->
                                Surface(
                                    modifier = Modifier.fillMaxWidth().clickable { onOpenFileInEditor(rt.filePath, rt.line) },
                                    shape = MaterialTheme.shapes.small,
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                ) {
                                    Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Rounded.Route, contentDescription = null, tint = EmeraldSuccess, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(rt.routeName, style = MaterialTheme.typography.labelLarge)
                                            Text("${rt.path} · ${rt.filePath}:${rt.line}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                            }
                        }

                        if (bp.endpoints.isNotEmpty()) {
                            item {
                                Text("API Endpoints (${bp.endpoints.size})", style = MaterialTheme.typography.titleSmall)
                            }
                            items(bp.endpoints) { ep ->
                                Surface(
                                    shape = MaterialTheme.shapes.small,
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                ) {
                                    Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Surface(shape = MaterialTheme.shapes.extraSmall, color = ElectricCyan.copy(alpha = 0.15f)) {
                                            Text(ep.method, style = MaterialTheme.typography.labelSmall, color = ElectricCyan, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                                        }
                                        Spacer(Modifier.width(8.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(ep.path, style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFontFamily))
                                            Text("${ep.handler} · ${ep.filePath}:${ep.line}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        TextButton(onClick = {
                                            onTestEndpointInApi(
                                                ApiEndpointEntity(
                                                    id = UUID.randomUUID().toString().take(8),
                                                    projectId = projectId,
                                                    name = "${ep.method} ${ep.path}",
                                                    method = ep.method,
                                                    url = "{{BASE_URL}}${ep.path}",
                                                    environment = "Development"
                                                )
                                            )
                                        }) {
                                            Icon(Icons.Rounded.Api, contentDescription = null, modifier = Modifier.size(15.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("Test")
                                        }
                                    }
                                }
                            }
                        }

                        if (bp.models.isNotEmpty()) {
                            item {
                                Text("Data Models & Schemas (${bp.models.size})", style = MaterialTheme.typography.titleSmall)
                            }
                            item {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    bp.models.forEach { modelName ->
                                        Surface(
                                            shape = MaterialTheme.shapes.small,
                                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                        ) {
                                            Text(
                                                text = modelName,
                                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                                color = IndigoSpark,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (bp.screens.isEmpty() && bp.routes.isEmpty() && bp.endpoints.isEmpty() && bp.models.isEmpty()) {
                            item {
                                Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text("No UI screens or routes parsed yet", style = MaterialTheme.typography.titleSmall)
                                        Text(
                                            "Add @Composable screens, Navigation routes, Room/data models, or API interfaces to visualize interactive blueprints here.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        qualityReport?.let { qr ->
                            item {
                                val scoreColor = when {
                                    qr.score >= 90 -> EmeraldSuccess
                                    qr.score >= 75 -> ElectricCyan
                                    else -> AmberWarning
                                }
                                Surface(
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    border = BorderStroke(1.dp, scoreColor.copy(alpha = 0.55f)),
                                    modifier = Modifier.testTag("preview_quality_card")
                                ) {
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                text = "Pro Quality Readiness",
                                                style = MaterialTheme.typography.titleSmall,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Surface(
                                                shape = MaterialTheme.shapes.extraSmall,
                                                color = scoreColor.copy(alpha = 0.16f)
                                            ) {
                                                Text(
                                                    text = "${qr.score}/100 • ${qr.label}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = scoreColor,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                                )
                                            }
                                        }
                                        Text(
                                            text = "Tests: ${if (qr.hasTests) "Present" else "Missing"} · README: ${if (qr.hasReadme) "Present" else "Missing"}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        if (qr.missingEnvKeysInExample.isNotEmpty()) {
                                            Text(
                                                text = "Undocumented env keys: ${qr.missingEnvKeysInExample.joinToString(", ")}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = AmberWarning
                                            )
                                        }
                                        val hasFixable = ProCodeQualityValidator.hasAutoFixableDiagnostics(diagnostics, qr)
                                        if (hasFixable) {
                                            Spacer(Modifier.height(4.dp))
                                            OutlinedButton(
                                                onClick = {
                                                    scope.launch {
                                                        val fixed = ProCodeQualityValidator.autoFixDeterministicIssues(
                                                            projectId = projectId,
                                                            framework = framework,
                                                            storage = storage,
                                                            existingDiagnostics = diagnostics
                                                        )
                                                        refreshNonce++
                                                        snackbarHostState.showSnackbar(
                                                            if (fixed.isNotEmpty()) "Auto-fixed: ${fixed.joinToString()}"
                                                            else "All deterministic checks look clean."
                                                        )
                                                    }
                                                },
                                                modifier = Modifier.testTag("preview_autofix_button")
                                            ) {
                                                Text("Auto-Fix Structural Issues")
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        continuousCheckpoint?.let { sess ->
                            item {
                                val cColor = when (sess.state) {
                                    ExecutionState.COMPLETED -> EmeraldSuccess
                                    ExecutionState.FAILED -> RoseError
                                    ExecutionState.PAUSED, ExecutionState.WAITING_FOR_APPROVAL -> AmberWarning
                                    else -> ElectricCyan
                                }
                                Surface(
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    border = BorderStroke(1.dp, cColor.copy(alpha = 0.45f)),
                                    modifier = Modifier.testTag("preview_continuous_card")
                                ) {
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                text = "Autonomous Engine Status",
                                                style = MaterialTheme.typography.titleSmall,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Surface(
                                                shape = MaterialTheme.shapes.extraSmall,
                                                color = cColor.copy(alpha = 0.16f)
                                            ) {
                                                Text(
                                                    text = "${sess.state.name} · ckpt v${sess.checkpointVersion}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = cColor,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                                )
                                            }
                                        }
                                        Text(
                                            text = "Tasks: ${sess.completedTaskIds.size}/${sess.tasks.size} · Repairs: ${sess.repairCount} · Tokens: ${sess.totalTokensUsed}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        val statusDetail = sess.completionEvaluation?.let {
                                            "${it.classification.label} (${it.completionPercent}% verified)"
                                        } ?: sess.currentOperation
                                        Text(
                                            text = statusDetail,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = cColor
                                        )
                                    }
                                }
                            }
                        }

                        if (savedBuildReport.isNotBlank()) {
                            item {
                                Surface(
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                    modifier = Modifier.testTag("preview_report_card")
                                ) {
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text("Latest Build Report", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                            TextButton(
                                                onClick = {
                                                    clipboard.setText(AnnotatedString(savedBuildReport))
                                                    scope.launch { snackbarHostState.showSnackbar("Copied build report") }
                                                },
                                                modifier = Modifier
                                                    .minimumInteractiveComponentSize()
                                                    .testTag("preview_copy_report_button")
                                            ) {
                                                Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                                                Spacer(Modifier.width(4.dp))
                                                Text("Copy")
                                            }
                                        }
                                        Text(
                                            text = savedBuildReport.replace("**", ""),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }

                        bp?.readinessChecks?.let { checks ->
                            item {
                                Text("Architecture & Build Readiness", style = MaterialTheme.typography.titleSmall)
                            }
                            items(checks) { chk ->
                                Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                                    Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            if (chk.passed) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                                            contentDescription = null,
                                            tint = if (chk.passed) EmeraldSuccess else AmberWarning,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Column {
                                            Text(chk.label, style = MaterialTheme.typography.labelLarge)
                                            Text(chk.detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                            }
                        }

                        item {
                            Surface(
                                shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("${framework.displayName} Build Environment", style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        framework.localCompilationNote,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(
                                            onClick = {
                                                if (settings.remoteBuildServerUrl.isBlank()) {
                                                    scope.launch {
                                                        snackbarHostState.showSnackbar("Configure a Remote Build Server URL in Settings or export ZIP for Gradle/CI.")
                                                    }
                                                } else {
                                                    isBuildingRemote = true
                                                    scope.launch {
                                                        remoteBuildOutput = triggerRemoteBuild(
                                                            url = settings.remoteBuildServerUrl,
                                                            projectId = projectId,
                                                            storage = storage
                                                        )
                                                        isBuildingRemote = false
                                                    }
                                                }
                                            },
                                            enabled = !isBuildingRemote
                                        ) {
                                            Icon(Icons.Rounded.Build, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text(if (isBuildingRemote) "Building..." else "Remote Build")
                                        }
                                        OutlinedButton(onClick = {
                                            exportZipLauncher.launch("${project?.name ?: projectId}.zip")
                                        }) {
                                            Text("Export Build ZIP")
                                        }
                                    }
                                    remoteBuildOutput?.let { out ->
                                        Text(
                                            text = out,
                                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                            color = ElectricCyan
                                        )
                                    }
                                }
                            }
                        }

                        item {
                            val errCount = diagnostics.count { it.severity == DiagnosticSeverity.ERROR }
                            val warnCount = diagnostics.count { it.severity == DiagnosticSeverity.WARNING }
                            Surface(
                                shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.surfaceContainerLow
                            ) {
                                Column(modifier = Modifier.padding(14.dp)) {
                                    Text(
                                        text = "Static Verification: $errCount errors · $warnCount warnings",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = if (errCount == 0) EmeraldSuccess else RoseError
                                    )
                                    Spacer(Modifier.height(6.dp))
                                    if (diagnostics.isEmpty()) {
                                        Text("All ${bp?.totalFiles ?: 0} workspace files passed syntax & security checks.", style = MaterialTheme.typography.bodySmall)
                                    } else {
                                        diagnostics.take(15).forEach { d ->
                                            Text(
                                                text = "${d.severity.name}: ${d.filePath}:${d.line} — ${d.message}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (d.severity == DiagnosticSeverity.ERROR) RoseError else AmberWarning,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .minimumInteractiveComponentSize()
                                                    .clickable { onOpenFileInEditor(d.filePath, d.line) }
                                                    .padding(vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private suspend fun triggerRemoteBuild(
    url: String,
    projectId: String,
    storage: WorkspaceStorage
): String = withContext(Dispatchers.IO) {
    val trimmedUrl = url.trim()
    if (!trimmedUrl.startsWith("https://", ignoreCase = true)) {
        return@withContext "Refused: Remote build endpoint must use https:// to protect project archives."
    }
    runCatching {
        val baos = ByteArrayOutputStream()
        storage.exportProjectZip(projectId, baos)
        val body = baos.toByteArray().toRequestBody("application/zip".toMediaType())
        val req = Request.Builder().url(trimmedUrl).post(body).build()
        SharedHttpClient.client.newCall(req).execute().use { resp ->
            "HTTP ${resp.code}: ${resp.body?.string()?.take(500).orEmpty()}"
        }
    }.getOrElse { err ->
        "Remote build connection failed: ${err.localizedMessage}"
    }
}

internal object WebPreviewBundler {
    private val localCssLinkRegex = Regex(
        """<link\b[^>]*rel\s*=\s*["']stylesheet["'][^>]*href\s*=\s*["'](?!https?://|//)([^"']+)["'][^>]*/?>""",
        RegexOption.IGNORE_CASE
    )
    private val localCssLinkAltRegex = Regex(
        """<link\b[^>]*href\s*=\s*["'](?!https?://|//)([^"']+\.css)["'][^>]*rel\s*=\s*["']stylesheet["'][^>]*/?>""",
        RegexOption.IGNORE_CASE
    )
    private val localScriptTagRegex = Regex(
        """<script\b[^>]*src\s*=\s*["'](?!https?://|//)([^"']+)["'][^>]*>\s*</script>""",
        RegexOption.IGNORE_CASE
    )
    private val closingScriptRegex = Regex("""</script>""", RegexOption.IGNORE_CASE)
    private val closingStyleRegex = Regex("""</style>""", RegexOption.IGNORE_CASE)

    fun bundleHtml(
        rawHtml: String,
        cssFiles: List<Pair<String, String>>,
        jsFiles: List<Pair<String, String>>
    ): String {
        var html = rawHtml
            .replace(localCssLinkRegex, "")
            .replace(localCssLinkAltRegex, "")
            .replace(localScriptTagRegex, "")

        val errorBridge = """
            <script>
            (function(){
              window.addEventListener('error', function(e){ console.error('[RuntimeError] ' + (e.message || e)); });
              window.addEventListener('unhandledrejection', function(e){ console.error('[PromiseRejection] ' + (e.reason || e)); });
            })();
            </script>
        """.trimIndent() + "\n"

        val cssBlock = buildString {
            for ((path, content) in cssFiles.distinctBy { it.first }) {
                if (content.isNotBlank()) {
                    val safeCss = closingStyleRegex.replace(content, "<\\/style>")
                    append("<!-- ").append(path).append(" -->\n")
                    append("<style>\n").append(safeCss).append("\n</style>\n")
                }
            }
        }

        val sortedJs = jsFiles.distinctBy { it.first }.sortedBy { (path, _) ->
            val name = path.substringAfterLast('/').lowercase()
            when {
                name.startsWith("main") || name.startsWith("app") || name.startsWith("index") -> 2
                else -> 1
            }
        }
        val jsBlock = buildString {
            for ((path, content) in sortedJs) {
                if (content.isNotBlank()) {
                    val safeJs = closingScriptRegex.replace(content, "<\\/script>")
                    append("<!-- ").append(path).append(" -->\n")
                    append("<script>\n").append(safeJs).append("\n</script>\n")
                }
            }
        }

        html = if (html.contains("</head>", ignoreCase = true)) {
            html.replaceFirst(Regex("</head>", RegexOption.IGNORE_CASE), "$errorBridge$cssBlock</head>")
        } else {
            "$errorBridge$cssBlock$html"
        }
        html = if (html.contains("</body>", ignoreCase = true)) {
            html.replaceFirst(Regex("</body>", RegexOption.IGNORE_CASE), "$jsBlock</body>")
        } else {
            "$html$jsBlock"
        }
        return html
    }
}
