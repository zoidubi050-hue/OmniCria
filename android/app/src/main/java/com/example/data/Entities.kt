package com.example.data

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation

object MessageRole {
    const val USER = "USER"
    const val MODEL = "MODEL"
}

object ArtifactType {
    const val TEXT = "TEXT"
    const val CANVAS = "CANVAS"
    const val IMAGE = "IMAGE"
    const val AUDIO = "AUDIO"
    const val PROJECT = "PROJECT"
}

object ProjectStatus {
    const val FORGING = "FORGING"
    const val COMPLETE = "COMPLETE"
    const val PARTIAL = "PARTIAL"
    const val ERROR = "ERROR"
}

@Entity(tableName = "sessions")
data class SessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val primaryModality: String = ArtifactType.TEXT,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "pending_generation_tasks")
data class PendingGenerationTaskEntity(
    @PrimaryKey val sessionId: Long,
    val prompt: String,
    val attachmentPath: String? = null,
    val attachmentsJson: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "messages",
    foreignKeys = [
        ForeignKey(
            entity = SessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("sessionId")],
)
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val sessionId: Long,
    val role: String,
    val content: String,
    val attachmentPath: String? = null,
    val attachmentsJson: String? = null,
    val errorMessage: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "artifacts",
    foreignKeys = [
        ForeignKey(
            entity = SessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = MessageEntity::class,
            parentColumns = ["id"],
            childColumns = ["messageId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("sessionId"), Index("messageId")],
)
data class ArtifactEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val sessionId: Long,
    val messageId: Long,
    val type: String,
    val title: String,
    val sourceCode: String? = null,
    val filePath: String? = null,
    val transcript: String? = null,
    val projectId: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
)

data class MessageWithArtifacts(
    @Embedded val message: MessageEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "messageId",
    )
    val artifacts: List<ArtifactEntity> = emptyList(),
    @Relation(
        parentColumn = "id",
        entityColumn = "messageId",
    )
    val reasoningTrace: ReasoningTraceEntity? = null,
)

data class SessionSummary(
    val session: SessionEntity,
    val modalities: Set<String>,
    val previewText: String,
)

@Entity(tableName = "api_keys")
data class ApiKeyEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val keyPrefix: String,
    val keyHashHex: String,
    val createdAt: Long = System.currentTimeMillis(),
    val lastUsedAt: Long? = null,
    val requestCount: Int = 0,
    val isRevoked: Boolean = false,
)

@Entity(tableName = "api_request_logs")
data class ApiRequestLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val method: String,
    val path: String,
    val statusCode: Int,
    val durationMs: Long,
    val keyPrefix: String?,
    val modality: String?,
    val createdAt: Long = System.currentTimeMillis(),
)

object MemoryCategory {
    const val FACT = "fato"
    const val PREFERENCE = "preferência"
    const val PROJECT = "projeto"
    const val DECISION = "decisão"
    const val CONSTRAINT = "restrição"
    const val GOAL = "objetivo"

    val ALL = listOf(FACT, PREFERENCE, PROJECT, DECISION, CONSTRAINT, GOAL)
}

@Entity(
    tableName = "reasoning_traces",
    foreignKeys = [
        ForeignKey(
            entity = MessageEntity::class,
            parentColumns = ["id"],
            childColumns = ["messageId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["messageId"], unique = true)],
)
data class ReasoningTraceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val messageId: Long,
    val depthLevel: String,
    val thinkingLevelUsed: String,
    val strategy: String,
    val toneAdaptation: String,
    val recalledMemoriesJson: String,
    val reviewFindingsJson: String,
    val improvementsJson: String,
    val reviewPasses: Int,
    val totalDurationMs: Long,
    val moeExpertsJson: String = "[]",
    val affectiveState: String = "",
    val theoryOfMindNote: String = "",
    val guardrailStatus: String = "",
    val epistemicConfidence: Int = 0,
    val userFeedback: Int = 0,
    val syntheticNote: String = "",
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "semantic_memories")
data class SemanticMemoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val category: String,
    val content: String,
    val keywords: String,
    val importance: Int = 3,
    val isPinned: Boolean = false,
    val sourceSessionId: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val lastRecalledAt: Long? = null,
)

@Entity(
    tableName = "episodic_memories",
    indices = [Index(value = ["sessionId"], unique = true)],
)
data class EpisodicMemoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val sessionId: Long,
    val sessionTitle: String,
    val summary: String,
    val topics: String,
    val keyDecisions: String,
    val sessionDate: Long,
    val messageCount: Int,
    val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "communication_profile")
data class CommunicationProfileEntity(
    @PrimaryKey val id: Int = 1,
    val toneSummary: String = "Natural, direto e claro, acompanhando o jeito de falar do usuário.",
    val formality: String = "Equilibrado",
    val technicalLevel: String = "Adaptativo",
    val lengthPreference: String = "Equilibrado",
    val primaryLanguage: String = "Português",
    val autoLearnEnabled: Boolean = true,
    val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "projects",
    foreignKeys = [
        ForeignKey(
            entity = SessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("sessionId")],
)
data class ProjectEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val sessionId: Long,
    val messageId: Long,
    val name: String,
    val projectType: String,
    val rootFolderName: String,
    val architectureOverview: String,
    val buildCommand: String,
    val auditSummary: String = "",
    val auditIssuesJson: String = "[]",
    val auditFixesJson: String = "[]",
    val totalFiles: Int = 0,
    val totalLines: Int = 0,
    val status: String = ProjectStatus.FORGING,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "project_files",
    foreignKeys = [
        ForeignKey(
            entity = ProjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["projectId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index("projectId"),
        Index(value = ["projectId", "relativePath"], unique = true),
    ],
)
data class ProjectFileEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val projectId: Long,
    val relativePath: String,
    val purpose: String,
    val language: String,
    val content: String,
    val lineCount: Int,
    val sizeBytes: Int,
    val wasRepaired: Boolean = false,
    val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "policy_feedback",
    indices = [Index("messageId"), Index("domainKey")],
)
data class PolicyFeedbackEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val messageId: Long,
    val domainKey: String,
    val reward: Int, // 1 = positive, -1 = negative
    val note: String = "",
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "adaptive_policies")
data class AdaptivePolicyEntity(
    @PrimaryKey val domainKey: String,
    val positiveCount: Int = 0,
    val negativeCount: Int = 0,
    val preferredDepth: String = "",
    val extraReviewPasses: Int = 0,
    val lessonsJson: String = "[]",
    val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "synthetic_runs",
    indices = [Index("projectId"), Index("messageId")],
)
data class SyntheticRunEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val projectId: Long? = null,
    val messageId: Long? = null,
    val targetLabel: String,
    val scenariosCount: Int,
    val passedCount: Int,
    val warningsJson: String = "[]",
    val summary: String,
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "tool_connectors")
data class ToolConnectorEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val category: String, // "WEBHOOK", "HOME_ASSISTANT", "REST_API", "IOT"
    val endpointUrl: String,
    val httpMethod: String = "POST",
    val authHeaderName: String = "",
    val authHeaderValue: String = "",
    val description: String = "",
    val defaultPayloadTemplate: String = "{}",
    val allowLocalNetwork: Boolean = false,
    val isEnabled: Boolean = true,
    val lastCalledAt: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
)
