package com.example.feature.apimanager

import com.example.core.ai.providers.SharedHttpClient
import com.example.core.database.ApiEndpointEntity
import com.example.core.database.EnvVariableEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class ApiExecutionResult(
    val updatedEndpoint: ApiEndpointEntity,
    val responseHeaders: Map<String, String>,
    val resolvedUrl: String,
    val prettyJson: String?
)

enum class ClientSnippetLanguage(val label: String) {
    KOTLIN_OKHTTP("Kotlin OkHttp"),
    JS_FETCH("JS fetch"),
    PYTHON_HTTPX("Python httpx"),
    CURL("cURL")
}

sealed interface JsonInspectorNode {
    val keyLabel: String
    val depth: Int

    data class ObjectNode(
        override val keyLabel: String,
        override val depth: Int,
        val path: String,
        val childCount: Int,
        val isArray: Boolean
    ) : JsonInspectorNode

    data class LeafNode(
        override val keyLabel: String,
        override val depth: Int,
        val valueDisplay: String,
        val valueType: String
    ) : JsonInspectorNode
}

object ApiRequestEngine {

    private val placeholderRegex = Regex("""\{\{\s*([A-Za-z0-9_.-]+)\s*\}\}""")

    fun interpolate(template: String, envVars: List<EnvVariableEntity>, environment: String): String {
        if ("{{" !in template) return template
        val envMap = envVars
            .filter { it.environment.equals(environment, ignoreCase = true) }
            .associate { it.varKey to it.varValue }
        return placeholderRegex.replace(template) { match ->
            val key = match.groupValues[1]
            envMap[key] ?: match.value
        }
    }

    fun findUnresolvedVariables(template: String, envVars: List<EnvVariableEntity>, environment: String): List<String> {
        val defined = envVars
            .filter { it.environment.equals(environment, ignoreCase = true) }
            .map { it.varKey }
            .toSet()
        return placeholderRegex.findAll(template)
            .map { it.groupValues[1] }
            .filter { it !in defined }
            .distinct()
            .toList()
    }

    fun prettyFormatJson(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        return runCatching {
            when {
                trimmed.startsWith("{") -> JSONObject(trimmed).toString(2)
                trimmed.startsWith("[") -> JSONArray(trimmed).toString(2)
                else -> null
            }
        }.getOrNull()
    }

    fun flattenJsonForInspector(
        raw: String,
        collapsedPaths: Set<String> = emptySet()
    ): List<JsonInspectorNode> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return emptyList()
        val nodes = mutableListOf<JsonInspectorNode>()

        fun walk(key: String, value: Any?, depth: Int, path: String) {
            when (value) {
                is JSONObject -> {
                    nodes.add(JsonInspectorNode.ObjectNode(key, depth, path, value.length(), isArray = false))
                    if (path !in collapsedPaths) {
                        val keys = value.keys()
                        while (keys.hasNext()) {
                            val childKey = keys.next()
                            walk(childKey, value.opt(childKey), depth + 1, "$path.$childKey")
                        }
                    }
                }
                is JSONArray -> {
                    nodes.add(JsonInspectorNode.ObjectNode(key, depth, path, value.length(), isArray = true))
                    if (path !in collapsedPaths) {
                        for (i in 0 until value.length().coerceAtMost(80)) {
                            walk("[$i]", value.opt(i), depth + 1, "$path[$i]")
                        }
                    }
                }
                is Boolean -> nodes.add(JsonInspectorNode.LeafNode(key, depth, value.toString(), "bool"))
                is Number -> nodes.add(JsonInspectorNode.LeafNode(key, depth, value.toString(), "num"))
                JSONObject.NULL, null -> nodes.add(JsonInspectorNode.LeafNode(key, depth, "null", "null"))
                else -> nodes.add(JsonInspectorNode.LeafNode(key, depth, "\"$value\"", "str"))
            }
        }

        runCatching {
            when {
                trimmed.startsWith("{") -> walk("root", JSONObject(trimmed), 0, "$")
                trimmed.startsWith("[") -> walk("root", JSONArray(trimmed), 0, "$")
            }
        }
        return nodes
    }

    suspend fun execute(
        ep: ApiEndpointEntity,
        envVars: List<EnvVariableEntity>
    ): ApiExecutionResult = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        val resolvedUrl = interpolate(ep.url.trim(), envVars, ep.environment)
        val resolvedHeaders = interpolate(ep.headersJson, envVars, ep.environment)
        val resolvedBody = interpolate(ep.body, envVars, ep.environment)

        val missingUrl = findUnresolvedVariables(resolvedUrl, envVars, ep.environment)
        val missingAuth = if (ep.authType == "Bearer" && ep.authValue.isNotBlank()) {
            findUnresolvedVariables(ep.authValue, envVars, ep.environment)
        } else {
            emptyList()
        }
        val missing = (missingUrl + missingAuth).distinct()
        if (missing.isNotEmpty()) {
            val msg = "Missing environment variable(s) for ${ep.environment}: ${missing.joinToString(", ") { "{{$it}}" }}"
            return@withContext ApiExecutionResult(
                updatedEndpoint = ep.copy(lastStatusCode = 0, lastLatencyMs = 0, lastResponseBody = msg),
                responseHeaders = emptyMap(),
                resolvedUrl = resolvedUrl,
                prettyJson = null
            )
        }
        if (!resolvedUrl.startsWith("http://", ignoreCase = true) && !resolvedUrl.startsWith("https://", ignoreCase = true)) {
            val msg = "Invalid URL scheme: '$resolvedUrl'. Expected http:// or https://"
            return@withContext ApiExecutionResult(
                updatedEndpoint = ep.copy(lastStatusCode = 0, lastLatencyMs = 0, lastResponseBody = msg),
                responseHeaders = emptyMap(),
                resolvedUrl = resolvedUrl,
                prettyJson = null
            )
        }

        try {
            val builder = Request.Builder().url(resolvedUrl)
            runCatching {
                val hdrs = JSONObject(resolvedHeaders)
                hdrs.keys().forEach { k -> builder.header(k, hdrs.optString(k)) }
            }
            if (ep.authType == "Bearer" && ep.authValue.isNotBlank()) {
                val token = interpolate(ep.authValue, envVars, ep.environment)
                builder.header("Authorization", "Bearer $token")
            }
            val body = if (ep.method in listOf("POST", "PUT", "PATCH")) {
                resolvedBody.toRequestBody("application/json; charset=utf-8".toMediaType())
            } else null
            builder.method(ep.method, body)

            SharedHttpClient.client.newCall(builder.build()).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                val hdrMap = linkedMapOf<String, String>()
                for (i in 0 until resp.headers.size) {
                    hdrMap[resp.headers.name(i)] = resp.headers.value(i)
                }
                val updated = ep.copy(
                    lastStatusCode = resp.code,
                    lastLatencyMs = System.currentTimeMillis() - start,
                    lastResponseBody = text
                )
                ApiExecutionResult(
                    updatedEndpoint = updated,
                    responseHeaders = hdrMap,
                    resolvedUrl = resolvedUrl,
                    prettyJson = prettyFormatJson(text)
                )
            }
        } catch (e: Exception) {
            val updated = ep.copy(
                lastStatusCode = 0,
                lastLatencyMs = System.currentTimeMillis() - start,
                lastResponseBody = "Request error: ${e.localizedMessage}"
            )
            ApiExecutionResult(
                updatedEndpoint = updated,
                responseHeaders = emptyMap(),
                resolvedUrl = resolvedUrl,
                prettyJson = null
            )
        }
    }

    fun toCurlCommand(
        ep: ApiEndpointEntity,
        envVars: List<EnvVariableEntity>,
        interpolateValues: Boolean = false
    ): String {
        val url = if (interpolateValues) interpolate(ep.url, envVars, ep.environment) else ep.url
        val hdrsRaw = if (interpolateValues) interpolate(ep.headersJson, envVars, ep.environment) else ep.headersJson
        val body = if (interpolateValues) interpolate(ep.body, envVars, ep.environment) else ep.body
        val sb = StringBuilder("curl -X ${ep.method} \"$url\"")
        runCatching {
            val obj = JSONObject(hdrsRaw)
            obj.keys().forEach { k ->
                sb.append(" \\\n  -H \"$k: ${obj.optString(k)}\"")
            }
        }
        if (ep.authType == "Bearer" && ep.authValue.isNotBlank()) {
            val token = if (interpolateValues) interpolate(ep.authValue, envVars, ep.environment) else ep.authValue
            sb.append(" \\\n  -H \"Authorization: Bearer $token\"")
        }
        if (ep.method in listOf("POST", "PUT", "PATCH") && body.isNotBlank()) {
            sb.append(" \\\n  -d '${body.replace("'", "\\'")}'")
        }
        return sb.toString()
    }

    fun fromCurlCommand(curl: String, projectId: String, environment: String): ApiEndpointEntity? {
        val cleaned = curl.replace("\\\n", " ").replace("\\\r\n", " ").trim()
        if (!cleaned.lowercase().startsWith("curl")) return null

        val methodMatch = Regex("""(?:-X\s*|--request\s+)([A-Za-z]+)""").find(cleaned)
        var method = methodMatch?.groupValues?.getOrNull(1)?.uppercase()

        val explicitUrlMatch = Regex("""--url\s+(?:'([^']+)'|"([^"]+)"|([^\s]+))""").find(cleaned)
        val urlMatch = Regex("""https?://[^\s"']+|\{\{[^\s"']+\}\}[^\s"']*""").find(cleaned)
        val url = explicitUrlMatch?.let { it.groupValues[1].ifEmpty { it.groupValues[2].ifEmpty { it.groupValues[3] } } }
            ?: urlMatch?.value
            ?: return null

        val headersObj = JSONObject()
        Regex("""(?:-H|--header)\s+(?:'([^']+)'|"((?:\\.|[^"])+)")""").findAll(cleaned).forEach { m ->
            val rawHeader = m.groupValues[1].ifEmpty { m.groupValues[2] }
            val parts = rawHeader.split(":", limit = 2)
            if (parts.size == 2) {
                headersObj.put(parts[0].trim(), parts[1].trim())
            }
        }

        val dataMatch = Regex("""(?:-d|--data|--data-raw)\s+(?:'([^']*)'|"((?:\\.|[^"])*)"|([^\s]+))""").find(cleaned)
        val body = dataMatch?.let {
            when {
                it.groupValues[1].isNotEmpty() -> it.groupValues[1]
                it.groupValues[2].isNotEmpty() -> it.groupValues[2].replace("\\\"", "\"")
                else -> it.groupValues[3]
            }
        }.orEmpty()
        if (method == null) {
            method = if (body.isNotBlank()) "POST" else "GET"
        }

        return ApiEndpointEntity(
            id = UUID.randomUUID().toString().take(8),
            projectId = projectId,
            name = "$method ${url.substringAfter("://").substringAfter('/', "/").take(28)}",
            method = method,
            url = url,
            headersJson = headersObj.toString(2),
            body = body,
            environment = environment
        )
    }

    fun importOpenApiSpec(projectId: String, raw: String, env: String): List<ApiEndpointEntity> {
        return runCatching {
            val root = JSONObject(raw)
            val baseUrl = root.optJSONArray("servers")?.optJSONObject(0)?.optString("url") ?: "https://api.example.com"
            val paths = root.optJSONObject("paths") ?: return emptyList()
            val out = mutableListOf<ApiEndpointEntity>()
            paths.keys().forEach { pathKey ->
                val ops = paths.optJSONObject(pathKey) ?: return@forEach
                ops.keys().forEach { method ->
                    val opObj = ops.optJSONObject(method)
                    out.add(
                        ApiEndpointEntity(
                            id = UUID.randomUUID().toString().take(8),
                            projectId = projectId,
                            name = opObj?.optString("summary")?.ifBlank { "$method $pathKey" } ?: "$method $pathKey",
                            method = method.uppercase(),
                            url = "${baseUrl.trimEnd('/')}$pathKey",
                            environment = env
                        )
                    )
                }
            }
            out
        }.getOrDefault(emptyList())
    }

    fun generateClientSnippet(
        ep: ApiEndpointEntity,
        envVars: List<EnvVariableEntity>,
        language: ClientSnippetLanguage,
        interpolateValues: Boolean = false
    ): String {
        if (language == ClientSnippetLanguage.CURL) {
            return toCurlCommand(ep, envVars, interpolateValues)
        }
        val url = (if (interpolateValues) interpolate(ep.url, envVars, ep.environment) else ep.url)
            .replace("\"", "\\\"")
        val hdrsRaw = if (interpolateValues) interpolate(ep.headersJson, envVars, ep.environment) else ep.headersJson
        val body = if (interpolateValues) interpolate(ep.body, envVars, ep.environment) else ep.body
        val headerPairs = linkedMapOf<String, String>()
        runCatching {
            val obj = JSONObject(hdrsRaw)
            obj.keys().forEach { k -> headerPairs[k] = obj.optString(k) }
        }
        if (ep.authType == "Bearer" && ep.authValue.isNotBlank()) {
            val token = if (interpolateValues) interpolate(ep.authValue, envVars, ep.environment) else ep.authValue
            headerPairs["Authorization"] = "Bearer $token"
        }
        val hasBody = ep.method in listOf("POST", "PUT", "PATCH") && body.isNotBlank()

        return when (language) {
            ClientSnippetLanguage.KOTLIN_OKHTTP -> buildString {
                appendLine("val client = OkHttpClient()")
                if (hasBody) {
                    val escapedBody = body.replace("\"\"\"", "\\\"\\\"\\\"")
                    appendLine("val mediaType = \"application/json; charset=utf-8\".toMediaType()")
                    appendLine("val requestBody = \"\"\"$escapedBody\"\"\".toRequestBody(mediaType)")
                }
                appendLine("val request = Request.Builder()")
                appendLine("    .url(\"$url\")")
                headerPairs.forEach { (k, v) ->
                    appendLine("    .addHeader(\"${k.replace("\"", "\\\"")}\", \"${v.replace("\"", "\\\"")}\")")
                }
                appendLine("    .method(\"${ep.method}\", ${if (hasBody) "requestBody" else "null"})")
                appendLine("    .build()")
                append("val responseBody = client.newCall(request).execute().use { it.body?.string().orEmpty() }")
            }
            ClientSnippetLanguage.JS_FETCH -> buildString {
                appendLine("const response = await fetch(\"$url\", {")
                appendLine("  method: \"${ep.method}\",")
                if (headerPairs.isNotEmpty() || hasBody) {
                    appendLine("  headers: {")
                    if (hasBody && headerPairs.keys.none { it.equals("Content-Type", ignoreCase = true) }) {
                        appendLine("    \"Content-Type\": \"application/json\",")
                    }
                    headerPairs.entries.forEachIndexed { idx, (k, v) ->
                        val comma = if (idx < headerPairs.size - 1) "," else ""
                        appendLine("    \"${k.replace("\"", "\\\"")}\": \"${v.replace("\"", "\\\"")}\"$comma")
                    }
                    appendLine("  }${if (hasBody) "," else ""}")
                }
                if (hasBody) {
                    val escaped = body.replace("\\", "\\\\").replace("`", "\\`")
                    appendLine("  body: `$escaped`")
                }
                appendLine("});")
                append("const data = await response.json();")
            }
            ClientSnippetLanguage.PYTHON_HTTPX -> buildString {
                appendLine("import httpx")
                appendLine()
                if (headerPairs.isNotEmpty()) {
                    appendLine("headers = {")
                    headerPairs.forEach { (k, v) ->
                        appendLine("    \"${k.replace("\"", "\\\"")}\": \"${v.replace("\"", "\\\"")}\",")
                    }
                    appendLine("}")
                }
                append("response = httpx.${ep.method.lowercase()}(\n    \"$url\"")
                if (headerPairs.isNotEmpty()) append(",\n    headers=headers")
                if (hasBody) {
                    val safeBody = body.replace("\"\"\"", "\\\"\\\"\\\"")
                    append(",\n    content=\"\"\"$safeBody\"\"\"")
                }
                appendLine("\n)")
                append("print(response.status_code, response.text)")
            }
            ClientSnippetLanguage.CURL -> toCurlCommand(ep, envVars, interpolateValues)
        }
    }
}
