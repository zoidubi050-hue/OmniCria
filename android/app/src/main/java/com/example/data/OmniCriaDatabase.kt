package com.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        SessionEntity::class,
        MessageEntity::class,
        ArtifactEntity::class,
        ApiKeyEntity::class,
        ApiRequestLogEntity::class,
        ReasoningTraceEntity::class,
        SemanticMemoryEntity::class,
        EpisodicMemoryEntity::class,
        CommunicationProfileEntity::class,
        ProjectEntity::class,
        ProjectFileEntity::class,
        PolicyFeedbackEntity::class,
        AdaptivePolicyEntity::class,
        SyntheticRunEntity::class,
        ToolConnectorEntity::class,
        PendingGenerationTaskEntity::class,
    ],
    version = 7,
    exportSchema = false,
)
abstract class OmniCriaDatabase : RoomDatabase() {
    abstract fun omniCriaDao(): OmniCriaDao

    companion object {
        @Volatile
        private var instance: OmniCriaDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `api_keys` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `name` TEXT NOT NULL,
                        `keyPrefix` TEXT NOT NULL,
                        `keyHashHex` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `lastUsedAt` INTEGER,
                        `requestCount` INTEGER NOT NULL,
                        `isRevoked` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `api_request_logs` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `method` TEXT NOT NULL,
                        `path` TEXT NOT NULL,
                        `statusCode` INTEGER NOT NULL,
                        `durationMs` INTEGER NOT NULL,
                        `keyPrefix` TEXT,
                        `modality` TEXT,
                        `createdAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `reasoning_traces` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `messageId` INTEGER NOT NULL,
                        `depthLevel` TEXT NOT NULL,
                        `thinkingLevelUsed` TEXT NOT NULL,
                        `strategy` TEXT NOT NULL,
                        `toneAdaptation` TEXT NOT NULL,
                        `recalledMemoriesJson` TEXT NOT NULL,
                        `reviewFindingsJson` TEXT NOT NULL,
                        `improvementsJson` TEXT NOT NULL,
                        `reviewPasses` INTEGER NOT NULL,
                        `totalDurationMs` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        FOREIGN KEY(`messageId`) REFERENCES `messages`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_reasoning_traces_messageId` ON `reasoning_traces` (`messageId`)"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `semantic_memories` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `category` TEXT NOT NULL,
                        `content` TEXT NOT NULL,
                        `keywords` TEXT NOT NULL,
                        `importance` INTEGER NOT NULL,
                        `isPinned` INTEGER NOT NULL,
                        `sourceSessionId` INTEGER,
                        `createdAt` INTEGER NOT NULL,
                        `lastRecalledAt` INTEGER
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `episodic_memories` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `sessionId` INTEGER NOT NULL,
                        `sessionTitle` TEXT NOT NULL,
                        `summary` TEXT NOT NULL,
                        `topics` TEXT NOT NULL,
                        `keyDecisions` TEXT NOT NULL,
                        `sessionDate` INTEGER NOT NULL,
                        `messageCount` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_episodic_memories_sessionId` ON `episodic_memories` (`sessionId`)"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `communication_profile` (
                        `id` INTEGER NOT NULL PRIMARY KEY,
                        `toneSummary` TEXT NOT NULL,
                        `formality` TEXT NOT NULL,
                        `technicalLevel` TEXT NOT NULL,
                        `lengthPreference` TEXT NOT NULL,
                        `primaryLanguage` TEXT NOT NULL,
                        `autoLearnEnabled` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `messages` ADD COLUMN `attachmentsJson` TEXT")
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `artifacts` ADD COLUMN `projectId` INTEGER")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `projects` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `sessionId` INTEGER NOT NULL,
                        `messageId` INTEGER NOT NULL,
                        `name` TEXT NOT NULL,
                        `projectType` TEXT NOT NULL,
                        `rootFolderName` TEXT NOT NULL,
                        `architectureOverview` TEXT NOT NULL,
                        `buildCommand` TEXT NOT NULL,
                        `auditSummary` TEXT NOT NULL,
                        `auditIssuesJson` TEXT NOT NULL,
                        `auditFixesJson` TEXT NOT NULL,
                        `totalFiles` INTEGER NOT NULL,
                        `totalLines` INTEGER NOT NULL,
                        `status` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        FOREIGN KEY(`sessionId`) REFERENCES `sessions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_projects_sessionId` ON `projects` (`sessionId`)")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `project_files` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `projectId` INTEGER NOT NULL,
                        `relativePath` TEXT NOT NULL,
                        `purpose` TEXT NOT NULL,
                        `language` TEXT NOT NULL,
                        `content` TEXT NOT NULL,
                        `lineCount` INTEGER NOT NULL,
                        `sizeBytes` INTEGER NOT NULL,
                        `wasRepaired` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        FOREIGN KEY(`projectId`) REFERENCES `projects`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_project_files_projectId` ON `project_files` (`projectId`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_project_files_projectId_relativePath` ON `project_files` (`projectId`, `relativePath`)")
            }
        }

        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `reasoning_traces` ADD COLUMN `moeExpertsJson` TEXT NOT NULL DEFAULT '[]'")
                db.execSQL("ALTER TABLE `reasoning_traces` ADD COLUMN `affectiveState` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `reasoning_traces` ADD COLUMN `theoryOfMindNote` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `reasoning_traces` ADD COLUMN `guardrailStatus` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `reasoning_traces` ADD COLUMN `epistemicConfidence` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `reasoning_traces` ADD COLUMN `userFeedback` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `reasoning_traces` ADD COLUMN `syntheticNote` TEXT NOT NULL DEFAULT ''")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `policy_feedback` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `messageId` INTEGER NOT NULL,
                        `domainKey` TEXT NOT NULL,
                        `reward` INTEGER NOT NULL,
                        `note` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_policy_feedback_messageId` ON `policy_feedback` (`messageId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_policy_feedback_domainKey` ON `policy_feedback` (`domainKey`)")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `adaptive_policies` (
                        `domainKey` TEXT NOT NULL PRIMARY KEY,
                        `positiveCount` INTEGER NOT NULL,
                        `negativeCount` INTEGER NOT NULL,
                        `preferredDepth` TEXT NOT NULL,
                        `extraReviewPasses` INTEGER NOT NULL,
                        `lessonsJson` TEXT NOT NULL,
                        `updatedAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `synthetic_runs` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `projectId` INTEGER,
                        `messageId` INTEGER,
                        `targetLabel` TEXT NOT NULL,
                        `scenariosCount` INTEGER NOT NULL,
                        `passedCount` INTEGER NOT NULL,
                        `warningsJson` TEXT NOT NULL,
                        `summary` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_synthetic_runs_projectId` ON `synthetic_runs` (`projectId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_synthetic_runs_messageId` ON `synthetic_runs` (`messageId`)")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `tool_connectors` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `name` TEXT NOT NULL,
                        `category` TEXT NOT NULL,
                        `endpointUrl` TEXT NOT NULL,
                        `httpMethod` TEXT NOT NULL,
                        `authHeaderName` TEXT NOT NULL,
                        `authHeaderValue` TEXT NOT NULL,
                        `description` TEXT NOT NULL,
                        `defaultPayloadTemplate` TEXT NOT NULL,
                        `allowLocalNetwork` INTEGER NOT NULL,
                        `isEnabled` INTEGER NOT NULL,
                        `lastCalledAt` INTEGER,
                        `createdAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS pending_generation_tasks (
                        sessionId INTEGER NOT NULL,
                        prompt TEXT NOT NULL,
                        attachmentPath TEXT,
                        attachmentsJson TEXT,
                        createdAt INTEGER NOT NULL,
                        updatedAt INTEGER NOT NULL,
                        PRIMARY KEY(sessionId)
                    )
                    """.trimIndent()
                )
            }
        }

        fun getInstance(context: Context): OmniCriaDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    OmniCriaDatabase::class.java,
                    "omnicria_local.db",
                )
                    .addMigrations(
                        MIGRATION_1_2,
                        MIGRATION_2_3,
                        MIGRATION_3_4,
                        MIGRATION_4_5,
                        MIGRATION_5_6,
                        MIGRATION_6_7,
                    )
                    .build()
                    .also { instance = it }
            }
    }
}
