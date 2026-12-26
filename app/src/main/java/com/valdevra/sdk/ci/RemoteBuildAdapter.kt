package com.valdevra.sdk.ci

import com.valdevra.sdk.core.ValdevraResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Honest provenance label describing where a build or verification result originated.
 */
@Serializable
enum class BuildOrigin(val displayName: String) {
    LOCAL_STATIC_CHECK("Local Static Analysis"),
    DEVICE_GRADLE("On-Device Gradle"),
    REMOTE_CI("Remote CI / Build Server"),
    EXPORTED_BUNDLE("Exported Project Bundle"),
    NOT_CONFIGURED("Remote Build Not Configured")
}

@Serializable
data class RemoteBuildRequest(
    val projectId: String,
    val projectName: String,
    val buildType: String = "debug",
    val branch: String = "main",
    val commitRef: String? = null,
    val metadata: Map<String, String> = emptyMap()
)

@Serializable
data class RemoteBuildResponse(
    val jobId: String,
    val status: String,
    val origin: BuildOrigin = BuildOrigin.REMOTE_CI,
    val artifactUrl: String? = null,
    val message: String = "",
    val startedAtMs: Long = System.currentTimeMillis()
)

/**
 * Clean contract for delegating full APK/AAB builds to an external CI/remote build service.
 * Implementations must report failures honestly and never simulate build success.
 */
interface RemoteBuildAdapter {
    val origin: BuildOrigin
    val isConfigured: Boolean
    suspend fun triggerBuild(request: RemoteBuildRequest): ValdevraResult<RemoteBuildResponse>
}

/**
 * Default adapter used when no external CI/remote build endpoint has been configured.
 */
class UnconfiguredRemoteBuildAdapter : RemoteBuildAdapter {
    override val origin: BuildOrigin = BuildOrigin.NOT_CONFIGURED
    override val isConfigured: Boolean = false

    override suspend fun triggerBuild(request: RemoteBuildRequest): ValdevraResult<RemoteBuildResponse> =
        ValdevraResult.Failure(
            code = "REMOTE_BUILD_NOT_CONFIGURED",
            message = "No remote CI build endpoint is configured for '${request.projectName}'. " +
                "Export the project archive to Android Studio / Gradle or configure an HTTPS CI webhook.",
            recoverable = true
        )
}

/**
 * Dynamic adapter that resolves the current endpoint URL on each call (e.g., from DataStore settings).
 * Falls back honestly to [UnconfiguredRemoteBuildAdapter] when blank and enforces HTTPS via [WebhookRemoteBuildAdapter].
 */
class DynamicRemoteBuildAdapter(
    private val urlProvider: suspend () -> String,
    private val cachedUrlProvider: () -> String = { "" }
) : RemoteBuildAdapter {
    override val origin: BuildOrigin
        get() {
            val url = cachedUrlProvider().trim()
            return if (url.startsWith("https://", ignoreCase = true)) {
                BuildOrigin.REMOTE_CI
            } else {
                BuildOrigin.NOT_CONFIGURED
            }
        }

    override val isConfigured: Boolean
        get() = cachedUrlProvider().trim().startsWith("https://", ignoreCase = true)

    override suspend fun triggerBuild(request: RemoteBuildRequest): ValdevraResult<RemoteBuildResponse> {
        val currentUrl = urlProvider().trim()
        return if (currentUrl.isBlank()) {
            UnconfiguredRemoteBuildAdapter().triggerBuild(request)
        } else {
            WebhookRemoteBuildAdapter(endpointUrl = currentUrl).triggerBuild(request)
        }
    }
}

/**
 * HTTPS-only OkHttp webhook adapter for dispatching builds to a user-provided CI/remote runner.
 */
class WebhookRemoteBuildAdapter(
    private val endpointUrl: String,
    private val bearerToken: String? = null,
    private val client: OkHttpClient = defaultHttpClient()
) : RemoteBuildAdapter {

    override val origin: BuildOrigin = BuildOrigin.REMOTE_CI

    private val trimmedUrl: String = endpointUrl.trim()

    override val isConfigured: Boolean =
        trimmedUrl.startsWith("https://", ignoreCase = true)

    override suspend fun triggerBuild(request: RemoteBuildRequest): ValdevraResult<RemoteBuildResponse> {
        if (trimmedUrl.isBlank()) {
            return ValdevraResult.Failure(
                code = "REMOTE_BUILD_NOT_CONFIGURED",
                message = "Remote build endpoint URL is blank.",
                recoverable = true
            )
        }
        if (!trimmedUrl.startsWith("https://", ignoreCase = true)) {
            return ValdevraResult.Failure(
                code = "INSECURE_BUILD_ENDPOINT",
                message = "Refusing to send build request over non-HTTPS endpoint. Use an https:// URL.",
                recoverable = true
            )
        }

        val payloadJson = json.encodeToString(request)
        val httpRequest = Request.Builder()
            .url(trimmedUrl)
            .post(payloadJson.toRequestBody(JSON_MEDIA_TYPE))
            .apply {
                val token = bearerToken?.trim().orEmpty()
                if (token.isNotEmpty()) {
                    header("Authorization", "Bearer $token")
                }
            }
            .build()

        return withContext(Dispatchers.IO) {
            try {
                client.newCall(httpRequest).execute().use { response ->
                    val bodyText = response.body?.string().orEmpty().take(4_000)
                    if (response.code in 300..399) {
                        return@withContext ValdevraResult.Failure(
                            code = "REMOTE_BUILD_REDIRECT_${response.code}",
                            message = "Refusing to follow redirect (HTTP ${response.code}) from remote build endpoint; configure the final https:// URL directly.",
                            recoverable = true
                        )
                    }
                    if (!response.isSuccessful) {
                        return@withContext ValdevraResult.Failure(
                            code = "REMOTE_BUILD_HTTP_${response.code}",
                            message = bodyText.ifBlank { "Remote build server returned HTTP ${response.code}." },
                            recoverable = response.code >= 500
                        )
                    }
                    val parsed = runCatching {
                        json.decodeFromString<RemoteBuildResponse>(bodyText)
                    }.getOrNull()
                    if (parsed != null) {
                        ValdevraResult.Success(parsed.copy(origin = BuildOrigin.REMOTE_CI))
                    } else {
                        ValdevraResult.Success(
                            RemoteBuildResponse(
                                jobId = "remote_${System.currentTimeMillis()}",
                                status = "ACCEPTED",
                                origin = BuildOrigin.REMOTE_CI,
                                message = bodyText.ifBlank { "Remote build request accepted (HTTP ${response.code})." }
                            )
                        )
                    }
                }
            } catch (io: IOException) {
                ValdevraResult.Failure(
                    code = "REMOTE_BUILD_NETWORK_ERROR",
                    message = io.message ?: "Network error contacting remote build endpoint.",
                    causeClass = io::class.simpleName,
                    recoverable = true
                )
            }
        }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        private fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }
}
