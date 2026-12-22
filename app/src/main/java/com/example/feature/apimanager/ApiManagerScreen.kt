package com.example.feature.apimanager

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.database.ApiEndpointEntity
import com.example.core.database.EnvVariableEntity
import com.example.core.database.StudioRepository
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
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ApiManagerScreen(
    projectId: String,
    repository: StudioRepository,
    storage: WorkspaceStorage? = null,
    pendingDraft: ApiEndpointEntity? = null,
    embeddedInWorkspace: Boolean = false,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val endpoints by repository.observeEndpoints(projectId).collectAsStateWithLifecycle(initialValue = emptyList())
    val envVars by repository.observeEnvVars(projectId).collectAsStateWithLifecycle(initialValue = emptyList())

    var selectedTab by remember { mutableIntStateOf(0) } // 0 = Endpoints, 1 = Environment
    var activeEnv by remember { mutableStateOf("Development") }
    var editingEndpoint by remember { mutableStateOf<ApiEndpointEntity?>(null) }
    var editingEnvVar by remember { mutableStateOf<EnvVariableEntity?>(null) }
    var deleteEndpointConfirm by remember { mutableStateOf<ApiEndpointEntity?>(null) }
    var showCurlImportDialog by remember { mutableStateOf(false) }

    LaunchedEffect(pendingDraft) {
        if (pendingDraft != null) {
            selectedTab = 0
            activeEnv = pendingDraft.environment
            editingEndpoint = pendingDraft
        }
    }

    val openApiPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val raw = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use {
                        it.bufferedReader().readText()
                    }.orEmpty()
                }
                val imported = ApiRequestEngine.importOpenApiSpec(projectId, raw, activeEnv)
                imported.forEach { repository.upsertEndpoint(it) }
                snackbarHostState.showSnackbar("Imported ${imported.size} endpoints from OpenAPI spec.")
            }
        }
    }

    Scaffold(
        contentWindowInsets = if (embeddedInWorkspace) WindowInsets(0, 0, 0, 0) else WindowInsets.navigationBars,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            if (!embeddedInWorkspace) {
                TopAppBar(
                    title = { Text("API & Backend Manager") },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                        }
                    },
                    actions = {
                        ApiManagerActions(
                            selectedTab = selectedTab,
                            onImportCurl = { showCurlImportDialog = true },
                            onImportOpenApi = { openApiPicker.launch(arrayOf("application/json", "*/*")) },
                            onAddEndpoint = {
                                editingEndpoint = ApiEndpointEntity(
                                    id = UUID.randomUUID().toString().take(8),
                                    projectId = projectId,
                                    name = "New Request",
                                    method = "GET",
                                    url = "https://httpbin.org/get",
                                    environment = activeEnv
                                )
                            },
                            onAddEnvVar = {
                                editingEnvVar = EnvVariableEntity(
                                    id = UUID.randomUUID().toString(),
                                    projectId = projectId,
                                    environment = activeEnv,
                                    varKey = "",
                                    varValue = "",
                                    isSecret = false
                                )
                            }
                        )
                    }
                )
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (embeddedInWorkspace) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "API & Env Studio (${activeEnv})",
                        style = MaterialTheme.typography.labelMedium,
                        color = ElectricCyan,
                        modifier = Modifier.weight(1f)
                    )
                    ApiManagerActions(
                        selectedTab = selectedTab,
                        onImportCurl = { showCurlImportDialog = true },
                        onImportOpenApi = { openApiPicker.launch(arrayOf("application/json", "*/*")) },
                        onAddEndpoint = {
                            editingEndpoint = ApiEndpointEntity(
                                id = UUID.randomUUID().toString().take(8),
                                projectId = projectId,
                                name = "New Request",
                                method = "GET",
                                url = "https://httpbin.org/get",
                                environment = activeEnv
                            )
                        },
                        onAddEnvVar = {
                            editingEnvVar = EnvVariableEntity(
                                id = UUID.randomUUID().toString(),
                                projectId = projectId,
                                environment = activeEnv,
                                varKey = "",
                                varValue = "",
                                isSecret = false
                            )
                        }
                    )
                }
            }

            TabRow(selectedTabIndex = selectedTab) {
                Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text("Endpoints (${endpoints.size})") })
                Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text("Environments (${envVars.size})") })
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf("Development", "Staging", "Production").forEach { env ->
                    FilterChip(
                        selected = activeEnv == env,
                        onClick = { activeEnv = env },
                        label = { Text(env) }
                    )
                }
            }

            if (selectedTab == 0) {
                val hasEndpointsInActiveEnv = endpoints.any { it.environment == activeEnv }
                val filteredEndpoints = if (hasEndpointsInActiveEnv) {
                    endpoints.filter { it.environment == activeEnv }
                } else {
                    endpoints
                }
                if (filteredEndpoints.isEmpty()) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("No API endpoints yet", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Tap + to add a request, paste a cURL command, or import an OpenAPI JSON file. Use {{VAR_NAME}} for environment variables.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (!hasEndpointsInActiveEnv) {
                            item {
                                Surface(
                                    shape = MaterialTheme.shapes.small,
                                    color = AmberWarning.copy(alpha = 0.12f),
                                    border = BorderStroke(1.dp, AmberWarning.copy(alpha = 0.45f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("api_env_fallback_banner")
                                ) {
                                    Text(
                                        text = "No endpoints saved specifically for $activeEnv yet — showing all ${endpoints.size} endpoint(s).",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = AmberWarning,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                    )
                                }
                            }
                        }
                        items(filteredEndpoints, key = { it.id }) { ep ->
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { editingEndpoint = ep },
                                shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Column(modifier = Modifier.padding(14.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Surface(
                                            shape = MaterialTheme.shapes.extraSmall,
                                            color = ElectricCyan.copy(alpha = 0.16f)
                                        ) {
                                            Text(
                                                text = ep.method,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = ElectricCyan,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                            )
                                        }
                                        Spacer(Modifier.width(8.dp))
                                        Text(ep.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                        ep.lastStatusCode?.let { code ->
                                            Text(
                                                text = "$code · ${ep.lastLatencyMs ?: 0}ms",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (code in 200..299) EmeraldSuccess else AmberWarning
                                            )
                                        }
                                        IconButton(onClick = {
                                            scope.launch {
                                                val clone = ep.copy(
                                                    id = UUID.randomUUID().toString().take(8),
                                                    name = "${ep.name} Copy",
                                                    environment = activeEnv,
                                                    lastStatusCode = null,
                                                    lastLatencyMs = null,
                                                    lastResponseBody = null
                                                )
                                                repository.upsertEndpoint(clone)
                                                snackbarHostState.showSnackbar("Duplicated to $activeEnv")
                                            }
                                        }) {
                                            Icon(Icons.Rounded.ContentCopy, contentDescription = "Duplicate endpoint", tint = ElectricCyan)
                                        }
                                        IconButton(onClick = { deleteEndpointConfirm = ep }) {
                                            Icon(Icons.Rounded.Delete, contentDescription = "Delete", tint = RoseError)
                                        }
                                    }
                                    Text(
                                        text = "${ep.environment} · ${ep.url}",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                val envList = envVars.filter { it.environment == activeEnv }
                LazyColumn(
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (storage != null) {
                        item {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${envList.size} variable(s) in $activeEnv",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                TextButton(onClick = {
                                    scope.launch {
                                        val dotEnv = storage.readFile(projectId, ".env")
                                        if (dotEnv.isBlank()) {
                                            snackbarHostState.showSnackbar("No .env file found in workspace.")
                                        } else {
                                            var importedCount = 0
                                            val existingKeys = envList.associateBy { it.varKey }
                                            dotEnv.lines().forEach { line ->
                                                val trimmed = line.trim()
                                                if (trimmed.isNotEmpty() && !trimmed.startsWith("#") && '=' in trimmed) {
                                                    val k = trimmed.substringBefore('=').trim()
                                                    val v = trimmed.substringAfter('=').trim().trim('"', '\'')
                                                    if (k.isNotEmpty()) {
                                                        val prev = existingKeys[k]
                                                        repository.upsertEnvVar(
                                                            EnvVariableEntity(
                                                                id = prev?.id ?: UUID.randomUUID().toString(),
                                                                projectId = projectId,
                                                                environment = activeEnv,
                                                                varKey = k,
                                                                varValue = v,
                                                                isSecret = prev?.isSecret ?: ("KEY" in k.uppercase() || "SECRET" in k.uppercase() || "TOKEN" in k.uppercase())
                                                            )
                                                        )
                                                        importedCount++
                                                    }
                                                }
                                            }
                                            snackbarHostState.showSnackbar("Imported $importedCount var(s) from .env into $activeEnv")
                                        }
                                    }
                                }) {
                                    Text("Import .env")
                                }
                            }
                        }
                    }
                    items(envList, key = { it.id }) { v ->
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier.clickable { editingEnvVar = v }
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (v.isSecret) {
                                    Icon(Icons.Rounded.Lock, contentDescription = "Secret", tint = AmberWarning, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("{{${v.varKey}}}", style = MaterialTheme.typography.labelLarge.copy(fontFamily = JetBrainsMonoFontFamily), color = ElectricCyan)
                                    Text(
                                        text = if (v.isSecret) "•••••••• (Protected)" else v.varValue,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(onClick = { scope.launch { repository.deleteEnvVar(v.id) } }) {
                                    Icon(Icons.Rounded.Delete, contentDescription = "Delete var", tint = RoseError)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    editingEndpoint?.let { ep ->
        EndpointTesterDialog(
            initial = ep,
            envVars = envVars,
            onDismiss = { editingEndpoint = null },
            onSave = { updated ->
                scope.launch {
                    repository.upsertEndpoint(updated)
                    editingEndpoint = null
                }
            },
            onCopyCurl = { candidate ->
                val curl = ApiRequestEngine.toCurlCommand(candidate, envVars, interpolateValues = false)
                clipboard.setText(AnnotatedString(curl))
                scope.launch { snackbarHostState.showSnackbar("Copied cURL command") }
            },
            onExecute = { candidate ->
                val result = ApiRequestEngine.execute(candidate, envVars)
                scope.launch { repository.upsertEndpoint(result.updatedEndpoint) }
                result
            }
        )
    }

    if (showCurlImportDialog) {
        var curlText by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCurlImportDialog = false },
            title = { Text("Import cURL Command") },
            text = {
                OutlinedTextField(
                    value = curlText,
                    onValueChange = { curlText = it },
                    placeholder = { Text("curl -X POST https://api.example.com/v1/items -H \"Authorization: Bearer {{TOKEN}}\" -d '{\"name\":\"demo\"}'") },
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val parsed = ApiRequestEngine.fromCurlCommand(curlText, projectId, activeEnv)
                    if (parsed != null) {
                        scope.launch {
                            repository.upsertEndpoint(parsed)
                            showCurlImportDialog = false
                            editingEndpoint = parsed
                            snackbarHostState.showSnackbar("Imported ${parsed.method} endpoint from cURL")
                        }
                    } else {
                        scope.launch { snackbarHostState.showSnackbar("Could not parse valid cURL URL") }
                    }
                }) { Text("Import") }
            },
            dismissButton = {
                TextButton(onClick = { showCurlImportDialog = false }) { Text("Cancel") }
            }
        )
    }

    editingEnvVar?.let { initialVar ->
        var key by remember(initialVar.id) { mutableStateOf(initialVar.varKey) }
        var value by remember(initialVar.id) { mutableStateOf(initialVar.varValue) }
        var isSecret by remember(initialVar.id) { mutableStateOf(initialVar.isSecret) }
        AlertDialog(
            onDismissRequest = { editingEnvVar = null },
            title = { Text(if (initialVar.varKey.isBlank()) "Add $activeEnv Variable" else "Edit ${initialVar.varKey}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = key, onValueChange = { key = it }, label = { Text("Key (e.g. BASE_URL)") }, singleLine = true)
                    OutlinedTextField(value = value, onValueChange = { value = it }, label = { Text("Value") }, singleLine = true)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Secret (mask & exclude from exports)", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        Switch(checked = isSecret, onCheckedChange = { isSecret = it })
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = key.isNotBlank(),
                    onClick = {
                        scope.launch {
                            repository.upsertEnvVar(
                                initialVar.copy(
                                    varKey = key.trim(),
                                    varValue = value,
                                    isSecret = isSecret
                                )
                            )
                            editingEnvVar = null
                        }
                    },
                    modifier = Modifier.testTag("save_env_var_button")
                ) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { editingEnvVar = null }) { Text("Cancel") } }
        )
    }

    deleteEndpointConfirm?.let { ep ->
        AlertDialog(
            onDismissRequest = { deleteEndpointConfirm = null },
            title = { Text("Delete endpoint?") },
            text = { Text("Remove '${ep.name}' (${ep.method} ${ep.url}) from ${ep.environment}?") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        repository.deleteEndpoint(ep.id)
                        deleteEndpointConfirm = null
                        snackbarHostState.showSnackbar("Deleted ${ep.name}")
                    }
                }) { Text("Delete", color = RoseError) }
            },
            dismissButton = {
                TextButton(onClick = { deleteEndpointConfirm = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun ApiManagerActions(
    selectedTab: Int,
    onImportCurl: () -> Unit,
    onImportOpenApi: () -> Unit,
    onAddEndpoint: () -> Unit,
    onAddEnvVar: () -> Unit
) {
    if (selectedTab == 0) {
        IconButton(onClick = onImportCurl, modifier = Modifier.testTag("import_curl_button")) {
            Icon(Icons.Rounded.Terminal, contentDescription = "Import cURL")
        }
        IconButton(onClick = onImportOpenApi) {
            Icon(Icons.Rounded.FileUpload, contentDescription = "Import OpenAPI JSON")
        }
        IconButton(onClick = onAddEndpoint, modifier = Modifier.testTag("add_api_endpoint_btn")) {
            Icon(Icons.Rounded.Add, contentDescription = "Add endpoint")
        }
    } else {
        IconButton(onClick = onAddEnvVar, modifier = Modifier.testTag("add_env_var_btn")) {
            Icon(Icons.Rounded.Add, contentDescription = "Add env var")
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EndpointTesterDialog(
    initial: ApiEndpointEntity,
    envVars: List<EnvVariableEntity>,
    onDismiss: () -> Unit,
    onSave: (ApiEndpointEntity) -> Unit,
    onCopyCurl: (ApiEndpointEntity) -> Unit,
    onExecute: suspend (ApiEndpointEntity) -> ApiExecutionResult
) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    var state by remember(initial.id) { mutableStateOf(initial) }
    var isRunning by remember { mutableStateOf(false) }
    var lastResult by remember(initial.id) { mutableStateOf<ApiExecutionResult?>(null) }
    var responseTab by remember { mutableIntStateOf(0) } // 0=JSON Tree, 1=Raw, 2=Headers
    var collapsedJsonPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showSnippetDialog by remember { mutableStateOf(false) }
    var snippetLanguage by remember { mutableStateOf(ClientSnippetLanguage.KOTLIN_OKHTTP) }

    val resolvedUrlPreview = remember(state.url, state.environment, envVars) {
        ApiRequestEngine.interpolate(state.url, envVars, state.environment)
    }
    val unresolvedVars = remember(state.url, state.headersJson, state.body, state.environment, envVars) {
        ApiRequestEngine.findUnresolvedVariables(
            "${state.url}\n${state.headersJson}\n${state.body}",
            envVars,
            state.environment
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Endpoint Studio (${state.environment})") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = state.name,
                    onValueChange = { state = state.copy(name = it) },
                    label = { Text("Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("Development", "Staging", "Production").forEach { env ->
                        InputChip(
                            selected = state.environment == env,
                            onClick = { state = state.copy(environment = env) },
                            label = { Text(env) }
                        )
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("GET", "POST", "PUT", "PATCH", "DELETE").forEach { m ->
                        InputChip(
                            selected = state.method == m,
                            onClick = { state = state.copy(method = m) },
                            label = { Text(m) }
                        )
                    }
                }
                OutlinedTextField(
                    value = state.url,
                    onValueChange = { state = state.copy(url = it) },
                    label = { Text("URL (supports {{VAR}})") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (resolvedUrlPreview != state.url) {
                    Text(
                        text = "Resolved: $resolvedUrlPreview",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                        color = ElectricCyan
                    )
                }
                if (unresolvedVars.isNotEmpty()) {
                    Text(
                        text = "Missing env vars: ${unresolvedVars.joinToString(", ")}",
                        style = MaterialTheme.typography.labelSmall,
                        color = AmberWarning
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("None", "Bearer").forEach { auth ->
                        InputChip(
                            selected = state.authType == auth,
                            onClick = { state = state.copy(authType = auth) },
                            label = { Text("Auth: $auth") }
                        )
                    }
                }
                if (state.authType == "Bearer") {
                    OutlinedTextField(
                        value = state.authValue,
                        onValueChange = { state = state.copy(authValue = it) },
                        label = { Text("Bearer Token or {{TOKEN}}") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                OutlinedTextField(
                    value = state.headersJson,
                    onValueChange = { state = state.copy(headersJson = it) },
                    label = { Text("Headers (JSON)") },
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
                if (state.method != "GET" && state.method != "DELETE") {
                    OutlinedTextField(
                        value = state.body,
                        onValueChange = { state = state.copy(body = it) },
                        label = { Text("Request Body") },
                        trailingIcon = {
                            val pretty = ApiRequestEngine.prettyFormatJson(state.body)
                            if (pretty != null && pretty != state.body) {
                                TextButton(onClick = { state = state.copy(body = pretty) }) {
                                    Text("Format")
                                }
                            }
                        },
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                OutlinedTextField(
                    value = state.mockResponse,
                    onValueChange = { state = state.copy(mockResponse = it) },
                    label = { Text("Mock Response JSON (optional)") },
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            isRunning = true
                            scope.launch {
                                val res = onExecute(state)
                                state = res.updatedEndpoint
                                lastResult = res
                                collapsedJsonPaths = emptySet()
                                isRunning = false
                            }
                        },
                        enabled = !isRunning && state.url.isNotBlank()
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (isRunning) "Sending..." else "Send")
                    }
                    OutlinedButton(onClick = { onCopyCurl(state) }) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Copy cURL")
                    }
                    OutlinedButton(
                        onClick = { showSnippetDialog = true },
                        modifier = Modifier.testTag("api_snippet_button")
                    ) {
                        Icon(Icons.Rounded.Code, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Snippet")
                    }
                    OutlinedButton(onClick = {
                        val mockBody = state.mockResponse.ifBlank { "{\"mock\": true, \"status\": \"ok\"}" }
                        val updated = state.copy(lastStatusCode = 200, lastLatencyMs = 1, lastResponseBody = mockBody)
                        state = updated
                        lastResult = ApiExecutionResult(
                            updatedEndpoint = updated,
                            responseHeaders = mapOf("content-type" to "application/json", "x-source" to "local-mock"),
                            resolvedUrl = resolvedUrlPreview,
                            prettyJson = ApiRequestEngine.prettyFormatJson(mockBody)
                        )
                    }) {
                        Text("Mock")
                    }
                }

                val respText = state.lastResponseBody
                if (respText != null) {
                    Text(
                        text = "Response (${state.lastStatusCode ?: "-"} · ${state.lastLatencyMs ?: 0}ms):",
                        style = MaterialTheme.typography.labelMedium,
                        color = if ((state.lastStatusCode ?: 0) in 200..299) EmeraldSuccess else AmberWarning
                    )
                    val jsonNodes = remember(respText, collapsedJsonPaths) {
                        ApiRequestEngine.flattenJsonForInspector(respText, collapsedJsonPaths)
                    }
                    val respHeaders = lastResult?.responseHeaders.orEmpty()

                    TabRow(selectedTabIndex = responseTab) {
                        Tab(selected = responseTab == 0, onClick = { responseTab = 0 }, text = { Text("JSON") })
                        Tab(selected = responseTab == 1, onClick = { responseTab = 1 }, text = { Text("Raw") })
                        Tab(selected = responseTab == 2, onClick = { responseTab = 2 }, text = { Text("Headers (${respHeaders.size})") })
                    }

                    Surface(
                        color = MaterialTheme.colorScheme.background,
                        shape = MaterialTheme.shapes.small
                    ) {
                        Column(modifier = Modifier.padding(8.dp)) {
                            when (responseTab) {
                                0 -> {
                                    if (jsonNodes.isEmpty()) {
                                        Text(
                                            text = respText.take(2500),
                                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily)
                                        )
                                    } else {
                                        jsonNodes.take(80).forEach { node ->
                                            when (node) {
                                                is JsonInspectorNode.ObjectNode -> {
                                                    val isCollapsed = node.path in collapsedJsonPaths
                                                    Row(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .clickable {
                                                                collapsedJsonPaths = if (isCollapsed) {
                                                                    collapsedJsonPaths - node.path
                                                                } else {
                                                                    collapsedJsonPaths + node.path
                                                                }
                                                            }
                                                            .padding(start = (node.depth * 10).dp, top = 2.dp, bottom = 2.dp),
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Icon(
                                                            if (isCollapsed) Icons.Rounded.ChevronRight else Icons.Rounded.ExpandMore,
                                                            contentDescription = null,
                                                            modifier = Modifier.size(14.dp),
                                                            tint = ElectricCyan
                                                        )
                                                        Text(
                                                            text = "${node.keyLabel}: ${if (node.isArray) "[${node.childCount}]" else "{${node.childCount}}"}",
                                                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                                            color = ElectricCyan
                                                        )
                                                    }
                                                }
                                                is JsonInspectorNode.LeafNode -> {
                                                    Row(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .padding(start = (node.depth * 10 + 16).dp, top = 1.dp, bottom = 1.dp)
                                                    ) {
                                                        Text(
                                                            text = "${node.keyLabel}: ",
                                                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                                            color = IndigoSpark
                                                        )
                                                        Text(
                                                            text = node.valueDisplay.take(180),
                                                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                                            color = when (node.valueType) {
                                                                "str" -> EmeraldSuccess
                                                                "num", "bool" -> AmberWarning
                                                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                                                            }
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                1 -> {
                                    Text(
                                        text = (lastResult?.prettyJson ?: ApiRequestEngine.prettyFormatJson(respText) ?: respText).take(3500),
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily)
                                    )
                                }
                                else -> {
                                    if (respHeaders.isEmpty()) {
                                        Text("Send a request to inspect HTTP response headers.", style = MaterialTheme.typography.labelSmall)
                                    } else {
                                        respHeaders.forEach { (k, v) ->
                                            Text(
                                                text = "$k: $v",
                                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                                color = ElectricCyan
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(state) }) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )

    if (showSnippetDialog) {
        val snippetCode = remember(state, envVars, snippetLanguage) {
            ApiRequestEngine.generateClientSnippet(state, envVars, snippetLanguage, interpolateValues = false)
        }
        AlertDialog(
            onDismissRequest = { showSnippetDialog = false },
            title = { Text("Client Code Snippet") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ClientSnippetLanguage.entries.forEach { lang ->
                            FilterChip(
                                selected = snippetLanguage == lang,
                                onClick = { snippetLanguage = lang },
                                label = { Text(lang.label) }
                            )
                        }
                    }
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.background,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Text(
                            text = snippetCode,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            color = ElectricCyan,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(snippetCode))
                        showSnippetDialog = false
                    },
                    modifier = Modifier.testTag("copy_api_snippet_button")
                ) { Text("Copy Code") }
            },
            dismissButton = {
                TextButton(onClick = { showSnippetDialog = false }) { Text("Close") }
            }
        )
    }
}
