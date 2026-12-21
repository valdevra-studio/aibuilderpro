package com.example.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        ProjectEntity::class,
        ChatMessageEntity::class,
        ApiEndpointEntity::class,
        EnvVariableEntity::class,
        GitCommitEntity::class,
        AuditLogEntity::class,
        UsageMetricEntity::class,
        GenerationSessionEntity::class,
        ValdevraAgentEntity::class,
        ValdevraWorkflowEntity::class,
        ValdevraMemoryEntity::class,
        ValdevraPluginStateEntity::class
    ],
    version = 3,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun projectDao(): ProjectDao
    abstract fun chatMessageDao(): ChatMessageDao
    abstract fun apiEndpointDao(): ApiEndpointDao
    abstract fun envVariableDao(): EnvVariableDao
    abstract fun gitCommitDao(): GitCommitDao
    abstract fun auditLogDao(): AuditLogDao
    abstract fun usageMetricDao(): UsageMetricDao
    abstract fun generationSessionDao(): GenerationSessionDao
    abstract fun valdevraAgentDao(): ValdevraAgentDao
    abstract fun valdevraWorkflowDao(): ValdevraWorkflowDao
    abstract fun valdevraMemoryDao(): ValdevraMemoryDao
    abstract fun valdevraPluginStateDao(): ValdevraPluginStateDao

    companion object {
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `valdevra_agents` (
                        `id` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `definitionJson` TEXT NOT NULL,
                        `latestEvaluationJson` TEXT,
                        `isBuiltIn` INTEGER NOT NULL,
                        `version` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `valdevra_workflows` (
                        `id` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `definitionJson` TEXT NOT NULL,
                        `lastReportJson` TEXT,
                        `isBuiltIn` INTEGER NOT NULL,
                        `version` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `valdevra_memory` (
                        `id` TEXT NOT NULL,
                        `scope` TEXT NOT NULL,
                        `ownerId` TEXT NOT NULL,
                        `memKey` TEXT NOT NULL,
                        `content` TEXT NOT NULL,
                        `provenance` TEXT NOT NULL,
                        `tagsJson` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        `expiresAt` INTEGER,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `valdevra_plugin_states` (
                        `pluginId` TEXT NOT NULL,
                        `enabled` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`pluginId`)
                    )
                    """.trimIndent()
                )
            }
        }

        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "ai_app_builder_pro.db"
                )
                    .addMigrations(MIGRATION_2_3)
                    .fallbackToDestructiveMigrationOnDowngrade(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
    }
}
