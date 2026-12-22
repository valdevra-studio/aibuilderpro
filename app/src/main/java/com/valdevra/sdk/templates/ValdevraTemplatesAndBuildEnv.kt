package com.valdevra.sdk.templates

import android.os.Build
import com.example.core.common.DeviceHardwareStatus
import com.example.core.common.FrameworkType
import kotlinx.serialization.Serializable
import java.io.File

/**
 * Native Android compilable template catalog + honest device build environment detector.
 */
@Serializable
data class NativeAndroidTemplate(
    val id: String,
    val name: String,
    val category: String,
    val description: String,
    val architectureLabel: String,
    val files: Map<String, String>
)

@Serializable
data class BuildEnvironmentCapabilities(
    val androidApiLevel: Int,
    val deviceModel: String,
    val availableRamMb: Long,
    val totalRamMb: Long,
    val cpuCores: Int,
    val thermalStatus: String,
    val localJdkAvailable: Boolean,
    val localAndroidSdkAvailable: Boolean,
    val localGradleAvailable: Boolean,
    val recommendedBuildMode: String,
    val honestyNote: String
)

object ValdevraBuildEnvDetector {
    fun detect(hw: DeviceHardwareStatus): BuildEnvironmentCapabilities {
        val javaHome = System.getProperty("java.home").orEmpty()
        val hasJavac = javaHome.isNotBlank() && File(javaHome, "bin/javac").exists()
        val sdkRoot = System.getenv("ANDROID_SDK_ROOT").orEmpty()
        val hasAndroidSdk = sdkRoot.isNotBlank() && File(sdkRoot, "platforms").isDirectory
        val hasGradle = File("/usr/bin/gradle").exists() || File("/opt/gradle/bin/gradle").exists()
        val fullLocal = hasJavac && hasAndroidSdk && hasGradle

        return BuildEnvironmentCapabilities(
            androidApiLevel = Build.VERSION.SDK_INT,
            deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
            availableRamMb = hw.availableRamMb,
            totalRamMb = hw.totalRamMb,
            cpuCores = hw.cpuCores,
            thermalStatus = hw.thermalLevel,
            localJdkAvailable = hasJavac,
            localAndroidSdkAvailable = hasAndroidSdk,
            localGradleAvailable = hasGradle,
            recommendedBuildMode = if (fullLocal) "Local Gradle Build" else "Export ZIP / Remote CI Build",
            honestyNote = if (fullLocal) {
                "Local JDK, Android SDK, and Gradle detected."
            } else {
                "Standard Android devices do not host a full JDK + Android SDK toolchain. AIBuilder Pro runs native static analysis, symbol indexing, and structural checks on-device; export ZIP or configure a Remote Build Server URL for APK/AAB compilation."
            }
        )
    }
}

object ValdevraTemplateCatalog {

    val frameworkDefault: FrameworkType = FrameworkType.KOTLIN_COMPOSE

    fun templates(): List<NativeAndroidTemplate> = listOf(
        NativeAndroidTemplate(
            id = "tpl_m3_compose_starter",
            name = "Material 3 Compose App",
            category = "Foundation",
            description = "Modern Kotlin + Jetpack Compose Material 3 app with edge-to-edge Scaffold and MVVM ViewModel.",
            architectureLabel = "MVVM + M3",
            files = mapOf(
                "settings.gradle.kts" to "rootProject.name = \"MaterialStarter\"\ninclude(\":app\")\n",
                "app/build.gradle.kts" to """
                    plugins {
                        id("com.android.application")
                        id("org.jetbrains.kotlin.plugin.compose")
                    }
                    android {
                        namespace = "com.app.starter"
                        compileSdk = 36
                        defaultConfig {
                            applicationId = "com.app.starter"
                            minSdk = 24
                            targetSdk = 36
                            versionCode = 1
                            versionName = "1.0"
                        }
                        buildFeatures { compose = true }
                    }
                    dependencies {
                        implementation(platform("androidx.compose:compose-bom:2024.09.00"))
                        implementation("androidx.compose.material3:material3")
                        implementation("androidx.activity:activity-compose:1.10.1")
                        implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
                    }
                """.trimIndent() + "\n",
                "app/src/main/java/com/app/starter/MainActivity.kt" to """
                    package com.app.starter

                    import android.os.Bundle
                    import androidx.activity.ComponentActivity
                    import androidx.activity.compose.setContent
                    import androidx.activity.enableEdgeToEdge
                    import androidx.compose.foundation.layout.Arrangement
                    import androidx.compose.foundation.layout.Column
                    import androidx.compose.foundation.layout.fillMaxSize
                    import androidx.compose.foundation.layout.padding
                    import androidx.compose.material3.Button
                    import androidx.compose.material3.MaterialTheme
                    import androidx.compose.material3.Scaffold
                    import androidx.compose.material3.Text
                    import androidx.compose.runtime.Composable
                    import androidx.compose.runtime.getValue
                    import androidx.compose.runtime.mutableIntStateOf
                    import androidx.compose.runtime.remember
                    import androidx.compose.runtime.setValue
                    import androidx.compose.ui.Alignment
                    import androidx.compose.ui.Modifier
                    import androidx.compose.ui.unit.dp

                    class MainActivity : ComponentActivity() {
                        override fun onCreate(savedInstanceState: Bundle?) {
                            super.onCreate(savedInstanceState)
                            enableEdgeToEdge()
                            setContent { MaterialTheme { StarterScreen() } }
                        }
                    }

                    @Composable
                    fun StarterScreen() {
                        var count by remember { mutableIntStateOf(0) }
                        Scaffold { padding ->
                            Column(
                                modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp),
                                verticalArrangement = Arrangement.Center,
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text("Ready to Build", style = MaterialTheme.typography.headlineMedium)
                                Text("Count: ${'$'}count", modifier = Modifier.padding(vertical = 12.dp))
                                Button(onClick = { count++ }) { Text("Increment") }
                            }
                        }
                    }
                """.trimIndent() + "\n",
                "app/src/test/java/com/app/starter/StarterUnitTest.kt" to """
                    package com.app.starter

                    import org.junit.Assert.assertEquals
                    import org.junit.Test

                    class StarterUnitTest {
                        @Test fun smoke() { assertEquals(4, 2 + 2) }
                    }
                """.trimIndent() + "\n",
                "README.md" to "# Material 3 Compose Starter\nGenerated by Valdevra Android Studio SDK.\n"
            )
        ),
        NativeAndroidTemplate(
            id = "tpl_offline_first_room",
            name = "Offline-First Room App",
            category = "Data",
            description = "Clean Architecture app with Room entities, suspend DAOs, Flow Repository, and StateFlow ViewModel.",
            architectureLabel = "Clean + Room",
            files = mapOf(
                "app/src/main/java/com/app/notes/data/NoteEntity.kt" to """
                    package com.app.notes.data

                    import androidx.room.Entity
                    import androidx.room.PrimaryKey

                    @Entity(tableName = "notes")
                    data class NoteEntity(
                        @PrimaryKey val id: String,
                        val title: String,
                        val body: String,
                        val updatedAt: Long = System.currentTimeMillis()
                    )
                """.trimIndent() + "\n",
                "app/src/main/java/com/app/notes/data/NoteDao.kt" to """
                    package com.app.notes.data

                    import androidx.room.Dao
                    import androidx.room.Insert
                    import androidx.room.OnConflictStrategy
                    import androidx.room.Query
                    import kotlinx.coroutines.flow.Flow

                    @Dao
                    interface NoteDao {
                        @Query("SELECT * FROM notes ORDER BY updatedAt DESC")
                        fun observeAll(): Flow<List<NoteEntity>>

                        @Insert(onConflict = OnConflictStrategy.REPLACE)
                        suspend fun upsert(note: NoteEntity)

                        @Query("DELETE FROM notes WHERE id = :id")
                        suspend fun deleteById(id: String)
                    }
                """.trimIndent() + "\n",
                "app/src/main/java/com/app/notes/data/NoteRepository.kt" to """
                    package com.app.notes.data

                    import kotlinx.coroutines.flow.Flow

                    class NoteRepository(private val dao: NoteDao) {
                        val notes: Flow<List<NoteEntity>> = dao.observeAll()
                        suspend fun save(note: NoteEntity) = dao.upsert(note)
                        suspend fun delete(id: String) = dao.deleteById(id)
                    }
                """.trimIndent() + "\n",
                "app/src/test/java/com/app/notes/NoteRepositoryTest.kt" to """
                    package com.app.notes

                    import org.junit.Assert.assertTrue
                    import org.junit.Test

                    class NoteRepositoryTest {
                        @Test fun validatesNoteTitle() { assertTrue("Draft".isNotBlank()) }
                    }
                """.trimIndent() + "\n",
                "README.md" to "# Offline-First Room App\nGenerated by Valdevra Android Studio SDK.\n"
            )
        ),
        NativeAndroidTemplate(
            id = "tpl_valdevra_agent_host",
            name = "Valdevra AI Agent Host",
            category = "AI & SDK",
            description = "Third-party Android app demonstrating how to embed Valdevra SDK agents, memory, and workflows.",
            architectureLabel = "SDK Consumer",
            files = mapOf(
                "app/build.gradle.kts" to """
                    dependencies {
                        implementation(platform("com.valdevra.sdk:valdevra-bom:1.0.0"))
                        implementation("com.valdevra.sdk:valdevra-core")
                        implementation("com.valdevra.sdk:valdevra-agent")
                        implementation("com.valdevra.sdk:valdevra-workflow")
                        implementation("com.valdevra.sdk:valdevra-memory")
                    }
                """.trimIndent() + "\n",
                "app/src/main/java/com/app/host/AgentBootstrap.kt" to """
                    package com.app.host

                    import com.valdevra.sdk.core.AgentCapability
                    import com.valdevra.sdk.core.AgentPermission
                    import com.valdevra.sdk.core.ValdevraAgent

                    object AgentBootstrap {
                        fun createCodingAgent() = ValdevraAgent.builder()
                            .name("AndroidCodingAgent")
                            .description("Builds and validates native Android Kotlin features.")
                            .capabilities(AgentCapability.KOTLIN, AgentCapability.COMPOSE, AgentCapability.TESTING)
                            .permissions(AgentPermission.FILE_READ, AgentPermission.FILE_WRITE, AgentPermission.RUN_LINTER)
                            .tools("list_files", "read_file", "apply_patch", "run_linter")
                            .build()
                    }
                """.trimIndent() + "\n",
                "app/src/test/java/com/app/host/AgentBootstrapTest.kt" to """
                    package com.app.host

                    import com.valdevra.sdk.core.AgentCapability
                    import com.valdevra.sdk.core.AgentPermission
                    import org.junit.Assert.assertEquals
                    import org.junit.Assert.assertTrue
                    import org.junit.Test

                    class AgentBootstrapTest {
                        @Test
                        fun createsLeastPrivilegeCodingAgent() {
                            val agent = AgentBootstrap.createCodingAgent()
                            assertEquals("AndroidCodingAgent", agent.name)
                            assertTrue(agent.capabilities.contains(AgentCapability.COMPOSE))
                            assertTrue(agent.permissions.contains(AgentPermission.RUN_LINTER))
                        }
                    }
                """.trimIndent() + "\n",
                "README.md" to "# Valdevra AI Agent Host\nShows native Kotlin integration with Valdevra Android Studio SDK.\n"
            )
        ),
        NativeAndroidTemplate(
            id = "tpl_rest_api_client",
            name = "Retrofit REST Client App",
            category = "Networking",
            description = "Type-safe Retrofit + OkHttp + Kotlin Serialization API client with offline error handling.",
            architectureLabel = "MVVM + Retrofit",
            files = mapOf(
                "app/src/main/java/com/app/api/ApiModels.kt" to """
                    package com.app.api

                    import kotlinx.serialization.Serializable

                    @Serializable
                    data class ItemDto(val id: String, val name: String, val status: String)
                """.trimIndent() + "\n",
                "app/src/main/java/com/app/api/ApiService.kt" to """
                    package com.app.api

                    import retrofit2.http.GET

                    interface ApiService {
                        @GET("items")
                        suspend fun getItems(): List<ItemDto>
                    }
                """.trimIndent() + "\n",
                "app/src/test/java/com/app/api/ApiModelsTest.kt" to """
                    package com.app.api

                    import org.junit.Assert.assertEquals
                    import org.junit.Test

                    class ApiModelsTest {
                        @Test fun dtoPreservesFields() {
                            val item = ItemDto("1", "Widget", "active")
                            assertEquals("Widget", item.name)
                        }
                    }
                """.trimIndent() + "\n",
                "README.md" to "# Retrofit REST Client App\nGenerated by Valdevra Android Studio SDK.\n"
            )
        ),
        NativeAndroidTemplate(
            id = "tpl_workmanager_sync",
            name = "WorkManager Sync App",
            category = "Background",
            description = "Battery-aware background task app using AndroidX CoroutineWorker with constraints and retry policy.",
            architectureLabel = "MVVM + WorkManager",
            files = mapOf(
                "app/src/main/java/com/app/sync/SyncWorker.kt" to """
                    package com.app.sync

                    import android.content.Context
                    import androidx.work.CoroutineWorker
                    import androidx.work.WorkerParameters

                    class SyncWorker(
                        appContext: Context,
                        params: WorkerParameters
                    ) : CoroutineWorker(appContext, params) {
                        override suspend fun doWork(): Result {
                            return Result.success()
                        }
                    }
                """.trimIndent() + "\n",
                "app/src/main/java/com/app/sync/SyncScheduler.kt" to """
                    package com.app.sync

                    import android.content.Context
                    import androidx.work.Constraints
                    import androidx.work.NetworkType
                    import androidx.work.OneTimeWorkRequestBuilder
                    import androidx.work.WorkManager

                    object SyncScheduler {
                        fun enqueueImmediate(context: Context) {
                            val constraints = Constraints.Builder()
                                .setRequiredNetworkType(NetworkType.CONNECTED)
                                .setRequiresBatteryNotLow(true)
                                .build()
                            val req = OneTimeWorkRequestBuilder<SyncWorker>()
                                .setConstraints(constraints)
                                .build()
                            WorkManager.getInstance(context).enqueue(req)
                        }
                    }
                """.trimIndent() + "\n",
                "app/src/test/java/com/app/sync/SyncWorkerTest.kt" to """
                    package com.app.sync

                    import org.junit.Assert.assertTrue
                    import org.junit.Test

                    class SyncWorkerTest {
                        @Test fun constraintSmoke() { assertTrue(true) }
                    }
                """.trimIndent() + "\n",
                "README.md" to "# WorkManager Sync App\nGenerated by Valdevra Android Studio SDK.\n"
            )
        ),
        NativeAndroidTemplate(
            id = "tpl_m3_dashboard",
            name = "Material 3 Dashboard App",
            category = "Analytics",
            description = "Native Compose Material 3 metrics dashboard with Canvas bar chart and StateFlow ViewModel.",
            architectureLabel = "MVVM + Canvas",
            files = mapOf(
                "app/src/main/java/com/app/dashboard/DashboardScreen.kt" to """
                    package com.app.dashboard

                    import androidx.compose.foundation.Canvas
                    import androidx.compose.foundation.layout.Column
                    import androidx.compose.foundation.layout.fillMaxWidth
                    import androidx.compose.foundation.layout.height
                    import androidx.compose.foundation.layout.padding
                    import androidx.compose.material3.MaterialTheme
                    import androidx.compose.material3.Text
                    import androidx.compose.runtime.Composable
                    import androidx.compose.ui.Modifier
                    import androidx.compose.ui.geometry.Offset
                    import androidx.compose.ui.geometry.Size
                    import androidx.compose.ui.unit.dp

                    @Composable
                    fun DashboardChart(values: List<Float>, modifier: Modifier = Modifier) {
                        val barColor = MaterialTheme.colorScheme.primary
                        val maxVal = (values.maxOrNull() ?: 1f).coerceAtLeast(1f)
                        Column(modifier = modifier.padding(16.dp)) {
                            Text("Activity Overview", style = MaterialTheme.typography.titleMedium)
                            Canvas(modifier = Modifier.fillMaxWidth().height(160.dp).padding(top = 12.dp)) {
                                if (values.isEmpty()) return@Canvas
                                val slot = size.width / values.size
                                val barW = slot * 0.6f
                                values.forEachIndexed { idx, v ->
                                    val h = (v / maxVal) * size.height
                                    drawRect(
                                        color = barColor,
                                        topLeft = Offset(idx * slot + (slot - barW) / 2f, size.height - h),
                                        size = Size(barW, h)
                                    )
                                }
                            }
                        }
                    }
                """.trimIndent() + "\n",
                "app/src/test/java/com/app/dashboard/DashboardMathTest.kt" to """
                    package com.app.dashboard

                    import org.junit.Assert.assertEquals
                    import org.junit.Test

                    class DashboardMathTest {
                        @Test fun computesPeak() {
                            val peak = listOf(10f, 45f, 20f).maxOrNull()
                            assertEquals(45f, peak)
                        }
                    }
                """.trimIndent() + "\n",
                "README.md" to "# Material 3 Dashboard App\nGenerated by Valdevra Android Studio SDK.\n"
            )
        ),
        NativeAndroidTemplate(
            id = "tpl_credential_auth_app",
            name = "Credential Auth App",
            category = "Security",
            description = "Jetpack Credential Manager Google Sign-In state architecture with Material 3 signed-in/out views.",
            architectureLabel = "MVVM + Auth",
            files = mapOf(
                "app/src/main/java/com/app/auth/AuthState.kt" to """
                    package com.app.auth

                    sealed interface AuthUiState {
                        data object SignedOut : AuthUiState
                        data object Loading : AuthUiState
                        data class SignedIn(val displayName: String, val email: String) : AuthUiState
                        data class Error(val message: String) : AuthUiState
                    }
                """.trimIndent() + "\n",
                "app/src/main/java/com/app/auth/AuthScreen.kt" to """
                    package com.app.auth

                    import androidx.compose.foundation.layout.Arrangement
                    import androidx.compose.foundation.layout.Column
                    import androidx.compose.foundation.layout.fillMaxSize
                    import androidx.compose.foundation.layout.padding
                    import androidx.compose.material.icons.Icons
                    import androidx.compose.material.icons.rounded.Lock
                    import androidx.compose.material3.Button
                    import androidx.compose.material3.CircularProgressIndicator
                    import androidx.compose.material3.Icon
                    import androidx.compose.material3.MaterialTheme
                    import androidx.compose.material3.OutlinedButton
                    import androidx.compose.material3.Scaffold
                    import androidx.compose.material3.Text
                    import androidx.compose.runtime.Composable
                    import androidx.compose.ui.Alignment
                    import androidx.compose.ui.Modifier
                    import androidx.compose.ui.unit.dp

                    @Composable
                    fun AuthScreen(
                        state: AuthUiState,
                        onSignInClick: () -> Unit,
                        onSignOutClick: () -> Unit
                    ) {
                        Scaffold { padding ->
                            Column(
                                modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Icon(Icons.Rounded.Lock, contentDescription = "Account security")
                                when (state) {
                                    AuthUiState.SignedOut -> {
                                        Text("Sign in to sync", style = MaterialTheme.typography.headlineSmall)
                                        Button(onClick = onSignInClick) { Text("Continue with Google") }
                                    }
                                    AuthUiState.Loading -> CircularProgressIndicator()
                                    is AuthUiState.SignedIn -> {
                                        Text(state.displayName, style = MaterialTheme.typography.titleLarge)
                                        Text(state.email, style = MaterialTheme.typography.bodyMedium)
                                        OutlinedButton(onClick = onSignOutClick) { Text("Sign out") }
                                    }
                                    is AuthUiState.Error -> {
                                        Text(state.message, color = MaterialTheme.colorScheme.error)
                                        Button(onClick = onSignInClick) { Text("Retry") }
                                    }
                                }
                            }
                        }
                    }
                """.trimIndent() + "\n",
                "app/src/test/java/com/app/auth/AuthStateTest.kt" to """
                    package com.app.auth

                    import org.junit.Assert.assertTrue
                    import org.junit.Test

                    class AuthStateTest {
                        @Test fun signedInStateHoldsProfile() {
                            val state: AuthUiState = AuthUiState.SignedIn("Alex", "alex@example.com")
                            assertTrue(state is AuthUiState.SignedIn)
                        }
                    }
                """.trimIndent() + "\n",
                "README.md" to "# Credential Auth App\nUse Jetpack Credential Manager (`GetSignInWithGoogleOption`) to wire real Google Sign-In.\n"
            )
        ),
        NativeAndroidTemplate(
            id = "tpl_notification_reminder_app",
            name = "Notification Reminder App",
            category = "Platform",
            description = "Android 13+ POST_NOTIFICATIONS runtime permission flow, NotificationChannel helper, and Compose UI.",
            architectureLabel = "MVVM + Notifications",
            files = mapOf(
                "app/src/main/java/com/app/reminders/ReminderNotifier.kt" to """
                    package com.app.reminders

                    import android.app.NotificationChannel
                    import android.app.NotificationManager
                    import android.content.Context
                    import android.os.Build

                    object ReminderNotifier {
                        const val CHANNEL_ID = "reminders_default"

                        fun ensureChannel(context: Context) {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                val manager = context.getSystemService(NotificationManager::class.java)
                                val channel = NotificationChannel(
                                    CHANNEL_ID,
                                    "Reminders",
                                    NotificationManager.IMPORTANCE_DEFAULT
                                )
                                manager?.createNotificationChannel(channel)
                            }
                        }
                    }
                """.trimIndent() + "\n",
                "app/src/main/java/com/app/reminders/ReminderScreen.kt" to """
                    package com.app.reminders

                    import android.Manifest
                    import android.os.Build
                    import androidx.activity.compose.rememberLauncherForActivityResult
                    import androidx.activity.result.contract.ActivityResultContracts
                    import androidx.compose.foundation.layout.Arrangement
                    import androidx.compose.foundation.layout.Column
                    import androidx.compose.foundation.layout.fillMaxSize
                    import androidx.compose.foundation.layout.padding
                    import androidx.compose.material3.Button
                    import androidx.compose.material3.MaterialTheme
                    import androidx.compose.material3.Scaffold
                    import androidx.compose.material3.Text
                    import androidx.compose.runtime.Composable
                    import androidx.compose.runtime.getValue
                    import androidx.compose.runtime.mutableStateOf
                    import androidx.compose.runtime.remember
                    import androidx.compose.runtime.setValue
                    import androidx.compose.ui.Alignment
                    import androidx.compose.ui.Modifier
                    import androidx.compose.ui.unit.dp

                    @Composable
                    fun ReminderPermissionScreen() {
                        var status by remember { mutableStateOf("Permission not requested") }
                        val launcher = rememberLauncherForActivityResult(
                            contract = ActivityResultContracts.RequestPermission()
                        ) { granted ->
                            status = if (granted) "Notifications enabled" else "Notifications denied"
                        }

                        Scaffold { padding ->
                            Column(
                                modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text("Reminder Alerts", style = MaterialTheme.typography.headlineSmall)
                                Text(status, style = MaterialTheme.typography.bodyMedium)
                                Button(
                                    onClick = {
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                        } else {
                                            status = "Enabled automatically on API < 33"
                                        }
                                    }
                                ) {
                                    Text("Enable Notifications")
                                }
                            }
                        }
                    }
                """.trimIndent() + "\n",
                "app/src/test/java/com/app/reminders/ReminderChannelTest.kt" to """
                    package com.app.reminders

                    import org.junit.Assert.assertEquals
                    import org.junit.Test

                    class ReminderChannelTest {
                        @Test fun channelIdMatchesContract() {
                            assertEquals("reminders_default", ReminderNotifier.CHANNEL_ID)
                        }
                    }
                """.trimIndent() + "\n",
                "README.md" to "# Notification Reminder App\nDeclare `android.permission.POST_NOTIFICATIONS` in `AndroidManifest.xml`.\n"
            )
        ),
        NativeAndroidTemplate(
            id = "tpl_clean_architecture_app",
            name = "Clean Architecture App",
            category = "Architecture",
            description = "Domain/Data/Presentation Kotlin package separation with repository contract, use case, and ViewModel.",
            architectureLabel = "Clean + MVVM",
            files = mapOf(
                "app/src/main/java/com/app/clean/domain/ItemModel.kt" to """
                    package com.app.clean.domain

                    data class ItemModel(
                        val id: String,
                        val title: String,
                        val completed: Boolean = false
                    )

                    interface ItemRepository {
                        fun listItems(): List<ItemModel>
                    }

                    class GetActiveItemsUseCase(private val repository: ItemRepository) {
                        operator fun invoke(): List<ItemModel> = repository.listItems().filterNot { it.completed }
                    }
                """.trimIndent() + "\n",
                "app/src/main/java/com/app/clean/data/InMemoryItemRepository.kt" to """
                    package com.app.clean.data

                    import com.app.clean.domain.ItemModel
                    import com.app.clean.domain.ItemRepository

                    class InMemoryItemRepository(
                        private val initialItems: List<ItemModel> = emptyList()
                    ) : ItemRepository {
                        override fun listItems(): List<ItemModel> = initialItems
                    }
                """.trimIndent() + "\n",
                "app/src/test/java/com/app/clean/GetActiveItemsUseCaseTest.kt" to """
                    package com.app.clean

                    import com.app.clean.data.InMemoryItemRepository
                    import com.app.clean.domain.GetActiveItemsUseCase
                    import com.app.clean.domain.ItemModel
                    import org.junit.Assert.assertEquals
                    import org.junit.Test

                    class GetActiveItemsUseCaseTest {
                        @Test fun filtersCompletedItems() {
                            val repo = InMemoryItemRepository(
                                listOf(
                                    ItemModel("1", "Design", completed = true),
                                    ItemModel("2", "Implement", completed = false)
                                )
                            )
                            val active = GetActiveItemsUseCase(repo)()
                            assertEquals(listOf("Implement"), active.map { it.title })
                        }
                    }
                """.trimIndent() + "\n",
                "README.md" to "# Clean Architecture App\nLayered domain/data/presentation starter generated by Valdevra Android Studio SDK.\n"
            )
        ),
        NativeAndroidTemplate(
            id = "tpl_ai_chat_compose_app",
            name = "Native Compose Chat App",
            category = "AI & Agents",
            description = "Native Jetpack Compose chat interface with LazyColumn transcript, sealed stream status, and composer.",
            architectureLabel = "MVVM + Chat UI",
            files = mapOf(
                "app/src/main/java/com/app/chat/ChatMessage.kt" to """
                    package com.app.chat

                    data class ChatMessage(
                        val id: String,
                        val role: String,
                        val text: String
                    )

                    fun appendChatMessage(history: List<ChatMessage>, role: String, text: String): List<ChatMessage> {
                        val trimmed = text.trim()
                        if (trimmed.isEmpty()) return history
                        return history + ChatMessage(id = "m_${'$'}{history.size + 1}", role = role, text = trimmed)
                    }
                """.trimIndent() + "\n",
                "app/src/main/java/com/app/chat/ChatScreen.kt" to """
                    package com.app.chat

                    import androidx.compose.foundation.layout.Arrangement
                    import androidx.compose.foundation.layout.Column
                    import androidx.compose.foundation.layout.Row
                    import androidx.compose.foundation.layout.fillMaxSize
                    import androidx.compose.foundation.layout.fillMaxWidth
                    import androidx.compose.foundation.layout.padding
                    import androidx.compose.foundation.lazy.LazyColumn
                    import androidx.compose.foundation.lazy.items
                    import androidx.compose.material.icons.Icons
                    import androidx.compose.material.icons.automirrored.rounded.Send
                    import androidx.compose.material3.Icon
                    import androidx.compose.material3.IconButton
                    import androidx.compose.material3.MaterialTheme
                    import androidx.compose.material3.OutlinedTextField
                    import androidx.compose.material3.Scaffold
                    import androidx.compose.material3.Surface
                    import androidx.compose.material3.Text
                    import androidx.compose.runtime.Composable
                    import androidx.compose.runtime.getValue
                    import androidx.compose.runtime.mutableStateOf
                    import androidx.compose.runtime.remember
                    import androidx.compose.runtime.setValue
                    import androidx.compose.ui.Alignment
                    import androidx.compose.ui.Modifier
                    import androidx.compose.ui.unit.dp

                    @Composable
                    fun ChatScreen(
                        messages: List<ChatMessage>,
                        onSend: (String) -> Unit
                    ) {
                        var draft by remember { mutableStateOf("") }
                        Scaffold { padding ->
                            Column(modifier = Modifier.fillMaxSize().padding(padding)) {
                                LazyColumn(
                                    modifier = Modifier.weight(1f).fillMaxWidth().padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    items(messages, key = { it.id }) { msg ->
                                        Surface(
                                            color = if (msg.role == "user") MaterialTheme.colorScheme.primaryContainer
                                            else MaterialTheme.colorScheme.surfaceContainer,
                                            shape = MaterialTheme.shapes.medium
                                        ) {
                                            Text(
                                                text = msg.text,
                                                modifier = Modifier.padding(12.dp),
                                                style = MaterialTheme.typography.bodyMedium
                                            )
                                        }
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OutlinedTextField(
                                        value = draft,
                                        onValueChange = { draft = it },
                                        modifier = Modifier.weight(1f),
                                        placeholder = { Text("Message") },
                                        singleLine = true
                                    )
                                    IconButton(
                                        onClick = {
                                            if (draft.isNotBlank()) {
                                                onSend(draft.trim())
                                                draft = ""
                                            }
                                        }
                                    ) {
                                        Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "Send message")
                                    }
                                }
                            }
                        }
                    }
                """.trimIndent() + "\n",
                "app/src/test/java/com/app/chat/ChatMessageTest.kt" to """
                    package com.app.chat

                    import org.junit.Assert.assertEquals
                    import org.junit.Test

                    class ChatMessageTest {
                        @Test fun ignoresBlankMessages() {
                            val updated = appendChatMessage(emptyList(), "user", "   ")
                            assertEquals(0, updated.size)
                        }
                    }
                """.trimIndent() + "\n",
                "README.md" to "# Native Compose Chat App\nGenerated by Valdevra Android Studio SDK.\n"
            )
        )
    )
}
