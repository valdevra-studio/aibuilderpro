package com.valdevra.sdk.codegen

import com.valdevra.sdk.planner.ValdevraRequirementAnalyzer

/**
 * Zero-Token deterministic native Android Studio full-app generator.
 * Synthesizes a complete, compilable Kotlin + Jetpack Compose + Material 3 project
 * (with optional Room, Retrofit, WorkManager, and Compose Canvas analytics layers
 * inferred from the user prompt) locally in milliseconds using 0 LLM tokens.
 */
object ValdevraZeroTokenAppGenerator {

    data class GeneratedAppBundle(
        val projectName: String,
        val packageName: String,
        val architectureTier: String,
        val files: Map<String, String>,
        val inferredDependencies: List<String>,
        val inferredPermissions: List<String>,
        val featureModules: List<String>
    )

    fun generateFullApp(appName: String, prompt: String): GeneratedAppBundle {
        val cleanName = appName.trim().ifBlank { deriveAppName(prompt) }.take(30)
        val safeTitle = cleanName.replace("\"", "").replace("\\", "")
        val slug = cleanName.lowercase()
            .replace(Regex("""[^a-z0-9]"""), "")
            .take(18)
            .ifBlank { "zeroapp" }
            .let { if (it.first().isDigit()) "app$it" else it }
        val pkg = "com.app.$slug"
        val pkgDir = pkg.replace('.', '/')

        val lower = prompt.lowercase()
        val analysis = ValdevraRequirementAnalyzer.analyze(prompt.ifBlank { cleanName })

        val includeRoom = listOf(
            "save", "offline", "room", "note", "todo", "task", "habit",
            "expense", "budget", "journal", "database", "persist", "history", "inventory", "list"
        ).any { it in lower }
        val includeApi = listOf(
            "api", "rest", "sync", "cloud", "server", "retrofit", "fetch", "weather", "news", "backend"
        ).any { it in lower }
        val includeWorker = listOf(
            "background", "periodic", "sync", "worker", "workmanager", "reminder", "schedule"
        ).any { it in lower }
        val includeAnalytics = listOf(
            "chart", "graph", "analytics", "dashboard", "stats", "report", "spending", "metric"
        ).any { it in lower }
        val includeNotifications = listOf(
            "notify", "notification", "reminder", "alarm", "alert"
        ).any { it in lower }

        val features = buildList {
            add("Material 3 Compose UI")
            add("MVVM + StateFlow")
            add("Bottom Navigation")
            if (includeRoom) add("Room Offline Database")
            if (includeApi) add("Retrofit HTTPS API")
            if (includeWorker) add("WorkManager Sync")
            if (includeAnalytics) add("Compose Canvas Analytics")
            if (includeNotifications) add("Notification Permission")
        }

        val itemNoun = deriveItemNoun(lower)
        val itemNounPlural = if (itemNoun.endsWith("s")) itemNoun else "${itemNoun}s"

        val files = linkedMapOf<String, String>()

        // Theme files
        files["app/src/main/java/$pkgDir/ui/theme/Color.kt"] = """
            package $pkg.ui.theme

            import androidx.compose.ui.graphics.Color

            val BrandPrimary = Color(0xFF0E7C7B)
            val BrandOnPrimary = Color(0xFFFFFFFF)
            val BrandPrimaryContainer = Color(0xFF9DF2EE)
            val BrandSecondary = Color(0xFF4A6362)
            val BrandTertiary = Color(0xFF4B607C)
            val SurfaceLight = Color(0xFFF6FBFB)
            val SurfaceDark = Color(0xFF0E1515)
            val CardDark = Color(0xFF172121)
        """.trimIndent() + "\n"

        files["app/src/main/java/$pkgDir/ui/theme/Type.kt"] = """
            package $pkg.ui.theme

            import androidx.compose.material3.Typography
            import androidx.compose.ui.text.TextStyle
            import androidx.compose.ui.text.font.FontWeight
            import androidx.compose.ui.unit.sp

            val AppTypography = Typography(
                headlineMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 26.sp, lineHeight = 32.sp),
                titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 18.sp, lineHeight = 24.sp),
                titleSmall = TextStyle(fontWeight = FontWeight.Medium, fontSize = 15.sp, lineHeight = 20.sp),
                bodyMedium = TextStyle(fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp),
                bodySmall = TextStyle(fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 16.sp)
            )
        """.trimIndent() + "\n"

        files["app/src/main/java/$pkgDir/ui/theme/Theme.kt"] = """
            package $pkg.ui.theme

            import androidx.compose.foundation.isSystemInDarkTheme
            import androidx.compose.foundation.shape.RoundedCornerShape
            import androidx.compose.material3.MaterialTheme
            import androidx.compose.material3.Shapes
            import androidx.compose.material3.darkColorScheme
            import androidx.compose.material3.lightColorScheme
            import androidx.compose.runtime.Composable
            import androidx.compose.ui.unit.dp

            private val LightColors = lightColorScheme(
                primary = BrandPrimary,
                onPrimary = BrandOnPrimary,
                primaryContainer = BrandPrimaryContainer,
                secondary = BrandSecondary,
                tertiary = BrandTertiary,
                background = SurfaceLight,
                surface = SurfaceLight
            )

            private val DarkColors = darkColorScheme(
                primary = BrandPrimaryContainer,
                onPrimary = SurfaceDark,
                secondary = BrandSecondary,
                tertiary = BrandTertiary,
                background = SurfaceDark,
                surface = CardDark
            )

            private val AppShapes = Shapes(
                small = RoundedCornerShape(10.dp),
                medium = RoundedCornerShape(14.dp),
                large = RoundedCornerShape(20.dp)
            )

            @Composable
            fun AppTheme(
                darkTheme: Boolean = isSystemInDarkTheme(),
                content: @Composable () -> Unit
            ) {
                MaterialTheme(
                    colorScheme = if (darkTheme) DarkColors else LightColors,
                    typography = AppTypography,
                    shapes = AppShapes,
                    content = content
                )
            }
        """.trimIndent() + "\n"

        // Domain model & MVVM state/ViewModel
        files["app/src/main/java/$pkgDir/ui/state/AppUiState.kt"] = """
            package $pkg.ui.state

            import androidx.lifecycle.ViewModel
            ${if (includeRoom) "import androidx.lifecycle.ViewModelProvider\n            import androidx.lifecycle.viewModelScope\n            import $pkg.data.local.AppRecordRepository" else ""}
            import kotlinx.coroutines.flow.MutableStateFlow
            import kotlinx.coroutines.flow.StateFlow
            import kotlinx.coroutines.flow.asStateFlow
            import kotlinx.coroutines.flow.update
            ${if (includeRoom) "import kotlinx.coroutines.launch" else ""}
            import java.util.UUID

            enum class RecordFilter(val label: String) {
                ALL("All"),
                ACTIVE("Active"),
                DONE("Done")
            }

            data class AppRecord(
                val id: String = UUID.randomUUID().toString(),
                val title: String,
                val notes: String = "",
                val category: String = "General",
                val completed: Boolean = false,
                val updatedAtMs: Long = System.currentTimeMillis()
            )

            sealed interface ScreenState<out T> {
                data object Loading : ScreenState<Nothing>
                data class Ready<T>(val data: T) : ScreenState<T>
                data class Error(val message: String) : ScreenState<Nothing>
            }

            data class AppUiState(
                val records: List<AppRecord> = emptyList(),
                val searchQuery: String = "",
                val activeFilter: RecordFilter = RecordFilter.ALL,
                val darkThemeOverride: Boolean? = null,
                val statusMessage: String? = null
            ) {
                val visibleRecords: List<AppRecord>
                    get() = records.filter { rec ->
                        val matchesFilter = when (activeFilter) {
                            RecordFilter.ALL -> true
                            RecordFilter.ACTIVE -> !rec.completed
                            RecordFilter.DONE -> rec.completed
                        }
                        val q = searchQuery.trim()
                        val matchesQuery = q.isEmpty() ||
                            rec.title.contains(q, ignoreCase = true) ||
                            rec.notes.contains(q, ignoreCase = true) ||
                            rec.category.contains(q, ignoreCase = true)
                        matchesFilter && matchesQuery
                    }

                val completionRate: Float
                    get() = if (records.isEmpty()) 0f
                    else records.count { it.completed }.toFloat() / records.size.toFloat()
            }

            class AppViewModel(
                ${if (includeRoom) "private val repository: AppRecordRepository? = null" else ""}
            ) : ViewModel() {
                private val _uiState = MutableStateFlow(AppUiState())
                val uiState: StateFlow<AppUiState> = _uiState.asStateFlow()

                ${if (includeRoom) """init {
                    repository?.let { repo ->
                        viewModelScope.launch {
                            repo.observeRecords().collect { persisted ->
                                _uiState.update { it.copy(records = persisted) }
                            }
                        }
                    }
                }
                """ else ""}
                fun addRecord(title: String, notes: String = "", category: String = "General") {
                    val cleanTitle = title.trim()
                    if (cleanTitle.isEmpty()) return
                    val entry = AppRecord(
                        title = cleanTitle,
                        notes = notes.trim(),
                        category = category.trim().ifBlank { "General" }
                    )
                    _uiState.update { state ->
                        state.copy(
                            records = listOf(entry) + state.records,
                            statusMessage = "Added ${'$'}cleanTitle"
                        )
                    }
                    ${if (includeRoom) "repository?.let { repo -> viewModelScope.launch { repo.upsert(entry) } }" else ""}
                }

                fun toggleCompleted(recordId: String) {
                    var updatedEntry: AppRecord? = null
                    _uiState.update { state ->
                        state.copy(
                            records = state.records.map { rec ->
                                if (rec.id == recordId) {
                                    rec.copy(completed = !rec.completed, updatedAtMs = System.currentTimeMillis()).also { updatedEntry = it }
                                } else rec
                            }
                        )
                    }
                    ${if (includeRoom) "updatedEntry?.let { entry -> repository?.let { repo -> viewModelScope.launch { repo.upsert(entry) } } }" else ""}
                }

                fun updateRecord(recordId: String, title: String, notes: String, category: String) {
                    val cleanTitle = title.trim()
                    if (cleanTitle.isEmpty()) return
                    var updatedEntry: AppRecord? = null
                    _uiState.update { state ->
                        state.copy(
                            records = state.records.map { rec ->
                                if (rec.id == recordId) {
                                    rec.copy(
                                        title = cleanTitle,
                                        notes = notes.trim(),
                                        category = category.trim().ifBlank { "General" },
                                        updatedAtMs = System.currentTimeMillis()
                                    ).also { updatedEntry = it }
                                } else rec
                            },
                            statusMessage = "Updated ${'$'}cleanTitle"
                        )
                    }
                    ${if (includeRoom) "updatedEntry?.let { entry -> repository?.let { repo -> viewModelScope.launch { repo.upsert(entry) } } }" else ""}
                }

                fun deleteRecord(recordId: String) {
                    _uiState.update { state ->
                        state.copy(
                            records = state.records.filterNot { it.id == recordId },
                            statusMessage = "Removed $itemNoun"
                        )
                    }
                    ${if (includeRoom) "repository?.let { repo -> viewModelScope.launch { repo.deleteById(recordId) } }" else ""}
                }

                fun setSearchQuery(query: String) {
                    _uiState.update { it.copy(searchQuery = query) }
                }

                fun setFilter(filter: RecordFilter) {
                    _uiState.update { it.copy(activeFilter = filter) }
                }

                fun setDarkTheme(enabled: Boolean) {
                    _uiState.update { it.copy(darkThemeOverride = enabled) }
                }

                fun clearAll() {
                    _uiState.update { it.copy(records = emptyList(), statusMessage = "Cleared all $itemNounPlural") }
                    ${if (includeRoom) "repository?.let { repo -> viewModelScope.launch { repo.clearAll() } }" else ""}
                }

                fun clearStatusMessage() {
                    _uiState.update { it.copy(statusMessage = null) }
                }
                ${if (includeRoom) """
                companion object {
                    fun factory(repository: AppRecordRepository): ViewModelProvider.Factory =
                        object : ViewModelProvider.Factory {
                            @Suppress("UNCHECKED_CAST")
                            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                                return AppViewModel(repository) as T
                            }
                        }
                }""" else ""}
            }
        """.trimIndent() + "\n"

        // Optional Room layer
        if (includeRoom) {
            files["app/src/main/java/$pkgDir/data/local/AppRecordEntity.kt"] = """
                package $pkg.data.local

                import androidx.room.Entity
                import androidx.room.PrimaryKey

                @Entity(tableName = "app_records")
                data class AppRecordEntity(
                    @PrimaryKey val id: String,
                    val title: String,
                    val notes: String,
                    val category: String,
                    val completed: Boolean,
                    val updatedAtMs: Long
                )
            """.trimIndent() + "\n"

            files["app/src/main/java/$pkgDir/data/local/AppRecordDao.kt"] = """
                package $pkg.data.local

                import androidx.room.Dao
                import androidx.room.Insert
                import androidx.room.OnConflictStrategy
                import androidx.room.Query
                import kotlinx.coroutines.flow.Flow

                @Dao
                interface AppRecordDao {
                    @Query("SELECT * FROM app_records ORDER BY updatedAtMs DESC")
                    fun observeAll(): Flow<List<AppRecordEntity>>

                    @Insert(onConflict = OnConflictStrategy.REPLACE)
                    suspend fun upsert(entity: AppRecordEntity)

                    @Query("DELETE FROM app_records WHERE id = :id")
                    suspend fun deleteById(id: String)

                    @Query("DELETE FROM app_records")
                    suspend fun clearAll()
                }
            """.trimIndent() + "\n"

            files["app/src/main/java/$pkgDir/data/local/AppDatabase.kt"] = """
                package $pkg.data.local

                import androidx.room.Database
                import androidx.room.RoomDatabase

                @Database(entities = [AppRecordEntity::class], version = 1, exportSchema = false)
                abstract class AppDatabase : RoomDatabase() {
                    abstract fun recordDao(): AppRecordDao
                }
            """.trimIndent() + "\n"

            files["app/src/main/java/$pkgDir/data/local/AppRecordRepository.kt"] = """
                package $pkg.data.local

                import $pkg.ui.state.AppRecord
                import kotlinx.coroutines.flow.Flow
                import kotlinx.coroutines.flow.map

                class AppRecordRepository(private val dao: AppRecordDao) {
                    fun observeRecords(): Flow<List<AppRecord>> =
                        dao.observeAll().map { rows ->
                            rows.map { row ->
                                AppRecord(
                                    id = row.id,
                                    title = row.title,
                                    notes = row.notes,
                                    category = row.category,
                                    completed = row.completed,
                                    updatedAtMs = row.updatedAtMs
                                )
                            }
                        }

                    suspend fun upsert(record: AppRecord) {
                        dao.upsert(
                            AppRecordEntity(
                                id = record.id,
                                title = record.title,
                                notes = record.notes,
                                category = record.category,
                                completed = record.completed,
                                updatedAtMs = record.updatedAtMs
                            )
                        )
                    }

                    suspend fun deleteById(recordId: String) = dao.deleteById(recordId)

                    suspend fun clearAll() = dao.clearAll()
                }
            """.trimIndent() + "\n"
        }

        // Optional Retrofit API interface (HTTPS only, zero hardcoded secrets)
        if (includeApi) {
            files["app/src/main/java/$pkgDir/data/remote/RemoteApiService.kt"] = """
                package $pkg.data.remote

                import kotlinx.serialization.Serializable
                import retrofit2.http.Body
                import retrofit2.http.GET
                import retrofit2.http.POST

                @Serializable
                data class RemoteRecordDto(
                    val id: String,
                    val title: String,
                    val notes: String = "",
                    val category: String = "General",
                    val completed: Boolean = false,
                    val updatedAtMs: Long = 0L
                )

                interface RemoteApiService {
                    @GET("records")
                    suspend fun fetchRecords(): List<RemoteRecordDto>

                    @POST("records")
                    suspend fun pushRecord(@Body dto: RemoteRecordDto): RemoteRecordDto
                }
            """.trimIndent() + "\n"
        }

        // Optional WorkManager sync worker
        if (includeWorker) {
            files["app/src/main/java/$pkgDir/work/SyncWorker.kt"] = """
                package $pkg.work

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
            """.trimIndent() + "\n"
        }

        // HomeScreen.kt
        files["app/src/main/java/$pkgDir/ui/screens/HomeScreen.kt"] = """
            package $pkg.ui.screens

            import androidx.compose.foundation.clickable
            import androidx.compose.foundation.layout.Arrangement
            import androidx.compose.foundation.layout.Column
            import androidx.compose.foundation.layout.PaddingValues
            import androidx.compose.foundation.layout.Row
            import androidx.compose.foundation.layout.Spacer
            import androidx.compose.foundation.layout.fillMaxSize
            import androidx.compose.foundation.layout.fillMaxWidth
            import androidx.compose.foundation.layout.height
            import androidx.compose.foundation.layout.padding
            import androidx.compose.foundation.layout.width
            import androidx.compose.foundation.lazy.LazyColumn
            import androidx.compose.foundation.lazy.items
            import androidx.compose.material.icons.Icons
            import androidx.compose.material.icons.rounded.Add
            import androidx.compose.material.icons.rounded.CheckCircle
            import androidx.compose.material.icons.rounded.Delete
            import androidx.compose.material.icons.rounded.RadioButtonUnchecked
            import androidx.compose.material3.AlertDialog
            import androidx.compose.material3.Card
            import androidx.compose.material3.CardDefaults
            import androidx.compose.material3.ExperimentalMaterial3Api
            import androidx.compose.material3.FilterChip
            import androidx.compose.material3.FloatingActionButton
            import androidx.compose.material3.Icon
            import androidx.compose.material3.IconButton
            import androidx.compose.material3.MaterialTheme
            import androidx.compose.material3.OutlinedTextField
            import androidx.compose.material3.Scaffold
            import androidx.compose.material3.Text
            import androidx.compose.material3.TextButton
            import androidx.compose.material3.TopAppBar
            import androidx.compose.runtime.Composable
            import androidx.compose.runtime.getValue
            import androidx.compose.runtime.mutableStateOf
            import androidx.compose.runtime.remember
            import androidx.compose.runtime.setValue
            import androidx.compose.ui.Alignment
            import androidx.compose.ui.Modifier
            import androidx.compose.ui.platform.testTag
            import androidx.compose.ui.text.style.TextDecoration
            import androidx.compose.ui.text.style.TextOverflow
            import androidx.compose.ui.tooling.preview.Preview
            import androidx.compose.ui.unit.dp
            import $pkg.ui.state.AppRecord
            import $pkg.ui.state.AppUiState
            import $pkg.ui.state.RecordFilter
            import $pkg.ui.theme.AppTheme

            @OptIn(ExperimentalMaterial3Api::class)
            @Composable
            fun HomeScreen(
                state: AppUiState,
                onSearchChange: (String) -> Unit,
                onFilterChange: (RecordFilter) -> Unit,
                onAddRecord: (String, String, String) -> Unit,
                onToggleRecord: (String) -> Unit,
                onDeleteRecord: (String) -> Unit,
                onOpenDetail: (AppRecord) -> Unit
            ) {
                var showAddDialog by remember { mutableStateOf(false) }

                Scaffold(
                    topBar = {
                        TopAppBar(
                            title = { Text("$safeTitle") }
                        )
                    },
                    floatingActionButton = {
                        FloatingActionButton(
                            onClick = { showAddDialog = true },
                            modifier = Modifier.testTag("add_record_fab")
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = "Add $itemNoun")
                        }
                    }
                ) { padding ->
                    Column(
                        modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedTextField(
                            value = state.searchQuery,
                            onValueChange = onSearchChange,
                            label = { Text("Search $itemNounPlural") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("search_input")
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            RecordFilter.entries.forEach { filter ->
                                FilterChip(
                                    selected = state.activeFilter == filter,
                                    onClick = { onFilterChange(filter) },
                                    label = { Text(filter.label) },
                                    modifier = Modifier.testTag("filter_${'$'}{filter.name.lowercase()}")
                                )
                            }
                        }
                        val items = state.visibleRecords
                        if (items.isEmpty()) {
                            Column(
                                modifier = Modifier.fillMaxSize().padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                Text("No $itemNounPlural yet", style = MaterialTheme.typography.titleMedium)
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    "Tap + to add your first $itemNoun.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(bottom = 88.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                items(items, key = { it.id }) { rec ->
                                    Card(
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                                        modifier = Modifier.fillMaxWidth().clickable { onOpenDetail(rec) }
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            IconButton(onClick = { onToggleRecord(rec.id) }) {
                                                Icon(
                                                    if (rec.completed) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                                                    contentDescription = if (rec.completed) "Mark active" else "Mark done"
                                                )
                                            }
                                            Spacer(Modifier.width(4.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    rec.title,
                                                    style = MaterialTheme.typography.titleSmall,
                                                    textDecoration = if (rec.completed) TextDecoration.LineThrough else TextDecoration.None,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    rec.notes.ifBlank { rec.category },
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            IconButton(onClick = { onDeleteRecord(rec.id) }) {
                                                Icon(Icons.Rounded.Delete, contentDescription = "Delete $itemNoun")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (showAddDialog) {
                    var title by remember { mutableStateOf("") }
                    var notes by remember { mutableStateOf("") }
                    var category by remember { mutableStateOf("General") }
                    AlertDialog(
                        onDismissRequest = { showAddDialog = false },
                        title = { Text("New $itemNoun") },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = title,
                                    onValueChange = { title = it },
                                    label = { Text("Title") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                OutlinedTextField(
                                    value = notes,
                                    onValueChange = { notes = it },
                                    label = { Text("Notes") },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                OutlinedTextField(
                                    value = category,
                                    onValueChange = { category = it },
                                    label = { Text("Category") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    onAddRecord(title, notes, category)
                                    showAddDialog = false
                                },
                                enabled = title.isNotBlank()
                            ) {
                                Text("Save")
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showAddDialog = false }) { Text("Cancel") }
                        }
                    )
                }
            }

            @Preview(showBackground = true)
            @Composable
            private fun HomeScreenPreview() {
                AppTheme {
                    HomeScreen(
                        state = AppUiState(),
                        onSearchChange = {},
                        onFilterChange = {},
                        onAddRecord = { _, _, _ -> },
                        onToggleRecord = {},
                        onDeleteRecord = {},
                        onOpenDetail = {}
                    )
                }
            }
        """.trimIndent() + "\n"

        // DetailScreen.kt
        files["app/src/main/java/$pkgDir/ui/screens/DetailScreen.kt"] = """
            package $pkg.ui.screens

            import androidx.activity.compose.BackHandler
            import androidx.compose.foundation.layout.Arrangement
            import androidx.compose.foundation.layout.Column
            import androidx.compose.foundation.layout.Row
            import androidx.compose.foundation.layout.fillMaxSize
            import androidx.compose.foundation.layout.fillMaxWidth
            import androidx.compose.foundation.layout.padding
            import androidx.compose.material.icons.Icons
            import androidx.compose.material.icons.automirrored.rounded.ArrowBack
            import androidx.compose.material.icons.rounded.Delete
            import androidx.compose.material3.Button
            import androidx.compose.material3.ExperimentalMaterial3Api
            import androidx.compose.material3.Icon
            import androidx.compose.material3.IconButton
            import androidx.compose.material3.OutlinedTextField
            import androidx.compose.material3.Scaffold
            import androidx.compose.material3.Text
            import androidx.compose.material3.TopAppBar
            import androidx.compose.runtime.Composable
            import androidx.compose.runtime.getValue
            import androidx.compose.runtime.mutableStateOf
            import androidx.compose.runtime.remember
            import androidx.compose.runtime.setValue
            import androidx.compose.ui.Modifier
            import androidx.compose.ui.unit.dp
            import $pkg.ui.state.AppRecord

            @OptIn(ExperimentalMaterial3Api::class)
            @Composable
            fun DetailScreen(
                record: AppRecord,
                onSave: (String, String, String) -> Unit,
                onDelete: () -> Unit,
                onBack: () -> Unit
            ) {
                BackHandler(onBack = onBack)
                var title by remember(record.id) { mutableStateOf(record.title) }
                var notes by remember(record.id) { mutableStateOf(record.notes) }
                var category by remember(record.id) { mutableStateOf(record.category) }

                Scaffold(
                    topBar = {
                        TopAppBar(
                            title = { Text("Edit $itemNoun") },
                            navigationIcon = {
                                IconButton(onClick = onBack) {
                                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                                }
                            },
                            actions = {
                                IconButton(onClick = onDelete) {
                                    Icon(Icons.Rounded.Delete, contentDescription = "Delete $itemNoun")
                                }
                            }
                        )
                    }
                ) { padding ->
                    Column(
                        modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OutlinedTextField(
                            value = title,
                            onValueChange = { title = it },
                            label = { Text("Title") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = category,
                            onValueChange = { category = it },
                            label = { Text("Category") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = notes,
                            onValueChange = { notes = it },
                            label = { Text("Notes") },
                            minLines = 3,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            Button(
                                onClick = {
                                    onSave(title, notes, category)
                                    onBack()
                                },
                                enabled = title.isNotBlank()
                            ) {
                                Text("Save Changes")
                            }
                        }
                    }
                }
            }
        """.trimIndent() + "\n"

        // Optional AnalyticsScreen.kt using native Compose Canvas
        if (includeAnalytics) {
            files["app/src/main/java/$pkgDir/ui/screens/AnalyticsScreen.kt"] = """
                package $pkg.ui.screens

                import androidx.compose.foundation.Canvas
                import androidx.compose.foundation.layout.Arrangement
                import androidx.compose.foundation.layout.Column
                import androidx.compose.foundation.layout.fillMaxSize
                import androidx.compose.foundation.layout.fillMaxWidth
                import androidx.compose.foundation.layout.height
                import androidx.compose.foundation.layout.padding
                import androidx.compose.material3.Card
                import androidx.compose.material3.ExperimentalMaterial3Api
                import androidx.compose.material3.MaterialTheme
                import androidx.compose.material3.Scaffold
                import androidx.compose.material3.Text
                import androidx.compose.material3.TopAppBar
                import androidx.compose.runtime.Composable
                import androidx.compose.ui.Modifier
                import androidx.compose.ui.geometry.CornerRadius
                import androidx.compose.ui.geometry.Offset
                import androidx.compose.ui.geometry.Size
                import androidx.compose.ui.unit.dp
                import $pkg.ui.state.AppUiState

                @OptIn(ExperimentalMaterial3Api::class)
                @Composable
                fun AnalyticsScreen(state: AppUiState) {
                    val total = state.records.size
                    val done = state.records.count { it.completed }
                    val active = total - done
                    val primary = MaterialTheme.colorScheme.primary
                    val secondary = MaterialTheme.colorScheme.tertiary

                    Scaffold(
                        topBar = { TopAppBar(title = { Text("Analytics") }) }
                    ) { padding ->
                        Column(
                            modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Card(modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("Completion Overview", style = MaterialTheme.typography.titleMedium)
                                    Text("Total: ${'$'}total · Active: ${'$'}active · Done: ${'$'}done", style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                            Card(modifier = Modifier.fillMaxWidth()) {
                                Canvas(modifier = Modifier.fillMaxWidth().height(180.dp).padding(16.dp)) {
                                    val maxVal = maxOf(active, done, 1).toFloat()
                                    val barW = size.width * 0.28f
                                    val activeH = size.height * (active / maxVal)
                                    val doneH = size.height * (done / maxVal)
                                    drawRoundRect(
                                        color = secondary,
                                        topLeft = Offset(size.width * 0.14f, size.height - activeH),
                                        size = Size(barW, activeH.coerceAtLeast(6f)),
                                        cornerRadius = CornerRadius(12f, 12f)
                                    )
                                    drawRoundRect(
                                        color = primary,
                                        topLeft = Offset(size.width * 0.58f, size.height - doneH),
                                        size = Size(barW, doneH.coerceAtLeast(6f)),
                                        cornerRadius = CornerRadius(12f, 12f)
                                    )
                                }
                            }
                        }
                    }
                }
            """.trimIndent() + "\n"
        }

        // SettingsScreen.kt
        files["app/src/main/java/$pkgDir/ui/screens/SettingsScreen.kt"] = """
            package $pkg.ui.screens

            import androidx.compose.foundation.layout.Arrangement
            import androidx.compose.foundation.layout.Column
            import androidx.compose.foundation.layout.Row
            import androidx.compose.foundation.layout.fillMaxSize
            import androidx.compose.foundation.layout.fillMaxWidth
            import androidx.compose.foundation.layout.padding
            import androidx.compose.material3.Card
            import androidx.compose.material3.ExperimentalMaterial3Api
            import androidx.compose.material3.MaterialTheme
            import androidx.compose.material3.OutlinedButton
            import androidx.compose.material3.Scaffold
            import androidx.compose.material3.Switch
            import androidx.compose.material3.Text
            import androidx.compose.material3.TopAppBar
            import androidx.compose.runtime.Composable
            import androidx.compose.ui.Alignment
            import androidx.compose.ui.Modifier
            import androidx.compose.ui.unit.dp
            import $pkg.ui.state.AppUiState

            @OptIn(ExperimentalMaterial3Api::class)
            @Composable
            fun SettingsScreen(
                state: AppUiState,
                isDarkTheme: Boolean,
                onToggleDarkTheme: (Boolean) -> Unit,
                onClearAll: () -> Unit
            ) {
                Scaffold(
                    topBar = { TopAppBar(title = { Text("Settings") }) }
                ) { padding ->
                    Column(
                        modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(16.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text("Dark Theme", style = MaterialTheme.typography.titleSmall)
                                    Text("Override system appearance", style = MaterialTheme.typography.bodySmall)
                                }
                                Switch(checked = isDarkTheme, onCheckedChange = onToggleDarkTheme)
                            }
                        }
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("Storage", style = MaterialTheme.typography.titleSmall)
                                Text("${'$'}{state.records.size} stored $itemNounPlural", style = MaterialTheme.typography.bodySmall)
                                OutlinedButton(onClick = onClearAll, enabled = state.records.isNotEmpty()) {
                                    Text("Clear All Data")
                                }
                            }
                        }
                    }
                }
            }
        """.trimIndent() + "\n"

        // MainActivity.kt with bottom navigation bar
        val analyticsTabDecl = if (includeAnalytics) {
            """            NavigationBarItem(
                selected = tab == 1,
                onClick = { tab = 1 },
                icon = { Icon(Icons.Rounded.BarChart, contentDescription = "Analytics") },
                label = { Text("Analytics") }
            )
            """
        } else ""
        val settingsTabIndex = if (includeAnalytics) 2 else 1
        val analyticsWhenBranch = if (includeAnalytics) {
            "                        1 -> AnalyticsScreen(state = state)\n"
        } else ""

        files["app/src/main/java/$pkgDir/MainActivity.kt"] = """
            package $pkg

            import android.os.Bundle
            import androidx.activity.ComponentActivity
            import androidx.activity.compose.setContent
            import androidx.activity.enableEdgeToEdge
            import androidx.compose.foundation.isSystemInDarkTheme
            import androidx.compose.foundation.layout.Box
            import androidx.compose.foundation.layout.fillMaxSize
            import androidx.compose.foundation.layout.padding
            import androidx.compose.material.icons.Icons
            ${if (includeAnalytics) "import androidx.compose.material.icons.rounded.BarChart" else ""}
            import androidx.compose.material.icons.rounded.Home
            import androidx.compose.material.icons.rounded.Settings
            import androidx.compose.material3.Icon
            import androidx.compose.material3.NavigationBar
            import androidx.compose.material3.NavigationBarItem
            import androidx.compose.material3.Scaffold
            import androidx.compose.material3.SnackbarHost
            import androidx.compose.material3.SnackbarHostState
            import androidx.compose.material3.Text
            import androidx.compose.runtime.LaunchedEffect
            import androidx.compose.runtime.collectAsState
            import androidx.compose.runtime.getValue
            import androidx.compose.runtime.mutableIntStateOf
            import androidx.compose.runtime.mutableStateOf
            import androidx.compose.runtime.remember
            import androidx.compose.runtime.setValue
            import androidx.compose.ui.Modifier
            import androidx.lifecycle.viewmodel.compose.viewModel
            ${if (includeRoom) "import androidx.room.Room\n            import $pkg.data.local.AppDatabase\n            import $pkg.data.local.AppRecordRepository" else ""}
            ${if (includeAnalytics) "import $pkg.ui.screens.AnalyticsScreen" else ""}
            import $pkg.ui.screens.DetailScreen
            import $pkg.ui.screens.HomeScreen
            import $pkg.ui.screens.SettingsScreen
            import $pkg.ui.state.AppViewModel
            import $pkg.ui.theme.AppTheme

            class MainActivity : ComponentActivity() {
                override fun onCreate(savedInstanceState: Bundle?) {
                    super.onCreate(savedInstanceState)
                    enableEdgeToEdge()
                    ${if (includeRoom) """val database = Room.databaseBuilder(
                        applicationContext,
                        AppDatabase::class.java,
                        "$slug.db"
                    ).build()
                    val recordRepository = AppRecordRepository(database.recordDao())""" else ""}
                    setContent {
                        val vm: AppViewModel = ${if (includeRoom) "viewModel(factory = AppViewModel.factory(recordRepository))" else "viewModel()"}
                        val state by vm.uiState.collectAsState()
                        val systemDark = isSystemInDarkTheme()
                        val darkTheme = state.darkThemeOverride ?: systemDark
                        var tab by remember { mutableIntStateOf(0) }
                        var editingRecordId by remember { mutableStateOf<String?>(null) }
                        val snackbarHostState = remember { SnackbarHostState() }

                        LaunchedEffect(state.statusMessage) {
                            state.statusMessage?.let {
                                snackbarHostState.showSnackbar(it)
                                vm.clearStatusMessage()
                            }
                        }

                        AppTheme(darkTheme = darkTheme) {
                            val selectedRecord = state.records.firstOrNull { it.id == editingRecordId }
                            if (selectedRecord != null) {
                                DetailScreen(
                                    record = selectedRecord,
                                    onSave = { title, notes, category ->
                                        vm.updateRecord(selectedRecord.id, title, notes, category)
                                    },
                                    onDelete = {
                                        vm.deleteRecord(selectedRecord.id)
                                        editingRecordId = null
                                    },
                                    onBack = { editingRecordId = null }
                                )
                            } else {
                                Scaffold(
                                    snackbarHost = { SnackbarHost(snackbarHostState) },
                                    bottomBar = {
                                        NavigationBar {
                                            NavigationBarItem(
                                                selected = tab == 0,
                                                onClick = { tab = 0 },
                                                icon = { Icon(Icons.Rounded.Home, contentDescription = "Home") },
                                                label = { Text("Home") }
                                            )
            $analyticsTabDecl                                            NavigationBarItem(
                                                selected = tab == $settingsTabIndex,
                                                onClick = { tab = $settingsTabIndex },
                                                icon = { Icon(Icons.Rounded.Settings, contentDescription = "Settings") },
                                                label = { Text("Settings") }
                                            )
                                        }
                                    }
                                ) { innerPadding ->
                                    Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
                                        when (tab) {
                                            0 -> HomeScreen(
                                                state = state,
                                                onSearchChange = vm::setSearchQuery,
                                                onFilterChange = vm::setFilter,
                                                onAddRecord = vm::addRecord,
                                                onToggleRecord = vm::toggleCompleted,
                                                onDeleteRecord = vm::deleteRecord,
                                                onOpenDetail = { editingRecordId = it.id }
                                            )
            $analyticsWhenBranch                                            else -> SettingsScreen(
                                                state = state,
                                                isDarkTheme = darkTheme,
                                                onToggleDarkTheme = vm::setDarkTheme,
                                                onClearAll = vm::clearAll
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        """.trimIndent().replace(Regex("""\n{3,}"""), "\n\n") + "\n"

        // Unit tests
        files["app/src/test/java/$pkgDir/AppViewModelTest.kt"] = """
            package $pkg

            import $pkg.ui.state.AppViewModel
            import $pkg.ui.state.RecordFilter
            import org.junit.Assert.assertEquals
            import org.junit.Assert.assertTrue
            import org.junit.Test

            class AppViewModelTest {
                @Test
                fun addToggleFilterAndDeleteRecord() {
                    val vm = AppViewModel()
                    vm.addRecord("First Item", "Notes", "Work")
                    assertEquals(1, vm.uiState.value.records.size)

                    val id = vm.uiState.value.records.first().id
                    vm.toggleCompleted(id)
                    assertTrue(vm.uiState.value.records.first().completed)

                    vm.setFilter(RecordFilter.DONE)
                    assertEquals(1, vm.uiState.value.visibleRecords.size)

                    vm.deleteRecord(id)
                    assertTrue(vm.uiState.value.records.isEmpty())
                }
            }
        """.trimIndent() + "\n"

        // Synthesize Gradle, Manifest, Resources, ProGuard, .gitignore, README
        val skeleton = ValdevraAndroidProjectSynthesizer.completeProjectSkeleton(cleanName, files)
        skeleton.filesToWrite.forEach { (path, content) -> files[path] = content }

        // If prompt mentions notifications, ensure POST_NOTIFICATIONS is declared
        val manifestPath = "app/src/main/AndroidManifest.xml"
        val currentManifest = files[manifestPath].orEmpty()
        val extraPerms = buildList {
            if (includeNotifications && !currentManifest.contains("POST_NOTIFICATIONS")) {
                add("android.permission.POST_NOTIFICATIONS")
            }
        }
        val finalPermissions = (skeleton.inferredPermissions + extraPerms).distinct()
        if (extraPerms.isNotEmpty() && currentManifest.contains("<application")) {
            val block = extraPerms.joinToString("\n") { """    <uses-permission android:name="$it" />""" }
            files[manifestPath] = currentManifest.replaceFirst(
                Regex("""<application\b"""),
                "$block\n\n    <application"
            )
        }

        // Harden generated project immediately so it starts production-ready (7/7 Quality Gate)
        val hardened = ValdevraZeroTokenEngine.makeProductionReady(cleanName, files)
        val mergedFiles = linkedMapOf<String, String>()
        mergedFiles.putAll(files)
        mergedFiles.putAll(hardened.filesToWrite)

        return GeneratedAppBundle(
            projectName = cleanName,
            packageName = pkg,
            architectureTier = analysis.architectureTier.label,
            files = mergedFiles,
            inferredDependencies = skeleton.inferredDependencies,
            inferredPermissions = finalPermissions,
            featureModules = features
        )
    }

    private fun deriveAppName(prompt: String): String {
        val cleaned = prompt
            .replace(Regex("""^(?:build|create|make|generate)\s+(?:a|an|me)?\s*""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\b(?:app|application|android|project)\b""", RegexOption.IGNORE_CASE), "")
            .trim()
        val words = cleaned.split(Regex("""\s+"""))
            .map { it.replace(Regex("""[^A-Za-z0-9]"""), "") }
            .filter { it.length >= 2 }
            .take(3)
        return if (words.isEmpty()) "ZeroTokenApp"
        else words.joinToString(" ") { it.replaceFirstChar { ch -> ch.uppercase() } }.take(30)
    }

    private fun deriveItemNoun(lowerPrompt: String): String = when {
        "note" in lowerPrompt -> "note"
        "task" in lowerPrompt || "todo" in lowerPrompt -> "task"
        "habit" in lowerPrompt -> "habit"
        "expense" in lowerPrompt || "budget" in lowerPrompt -> "expense"
        "journal" in lowerPrompt || "diary" in lowerPrompt -> "entry"
        "recipe" in lowerPrompt -> "recipe"
        "workout" in lowerPrompt || "fitness" in lowerPrompt -> "workout"
        "book" in lowerPrompt -> "book"
        "contact" in lowerPrompt -> "contact"
        else -> "item"
    }
}
