package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface OmniCriaDao {

    @Query("SELECT * FROM sessions ORDER BY updatedAt DESC")
    fun observeSessions(): Flow<List<SessionEntity>>

    @Query("SELECT DISTINCT sessionId, type FROM artifacts")
    fun observeSessionArtifactTypes(): Flow<List<SessionArtifactTypeTuple>>

    @Query("SELECT sessionId, content FROM messages WHERE id IN (SELECT MAX(id) FROM messages GROUP BY sessionId)")
    fun observeLatestMessages(): Flow<List<SessionLatestMessageTuple>>

    @Transaction
    @Query("SELECT * FROM messages WHERE sessionId = :sessionId ORDER BY createdAt ASC, id ASC")
    fun observeMessagesWithArtifacts(sessionId: Long): Flow<List<MessageWithArtifacts>>

    @Query("SELECT * FROM messages WHERE sessionId = :sessionId ORDER BY createdAt ASC, id ASC")
    suspend fun getMessagesForSession(sessionId: Long): List<MessageEntity>

    @Query("SELECT * FROM artifacts WHERE sessionId = :sessionId")
    suspend fun getArtifactsForSession(sessionId: Long): List<ArtifactEntity>

    @Query("SELECT * FROM messages WHERE sessionId = :sessionId AND attachmentPath IS NOT NULL")
    suspend fun getMessagesWithAttachments(sessionId: Long): List<MessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSession(session: SessionEntity): Long

    @Query("UPDATE sessions SET title = :title, updatedAt = :updatedAt WHERE id = :sessionId")
    suspend fun updateSessionTitle(sessionId: Long, title: String, updatedAt: Long)

    @Query("UPDATE sessions SET primaryModality = :modality, updatedAt = :updatedAt WHERE id = :sessionId")
    suspend fun updateSessionModality(sessionId: Long, modality: String, updatedAt: Long)

    @Query("UPDATE sessions SET updatedAt = :updatedAt WHERE id = :sessionId")
    suspend fun touchSession(sessionId: Long, updatedAt: Long)

    @Query("DELETE FROM sessions WHERE id = :sessionId")
    suspend fun deleteSessionById(sessionId: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: MessageEntity): Long

    @Query("UPDATE messages SET content = :content, errorMessage = :errorMessage WHERE id = :messageId")
    suspend fun updateMessage(messageId: Long, content: String, errorMessage: String?)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertArtifact(artifact: ArtifactEntity): Long

    @Query("UPDATE artifacts SET sourceCode = :sourceCode WHERE id = :artifactId")
    suspend fun updateArtifactSourceCode(artifactId: Long, sourceCode: String)

    @Query("SELECT * FROM api_keys ORDER BY createdAt DESC")
    fun observeApiKeys(): Flow<List<ApiKeyEntity>>

    @Query("SELECT * FROM api_keys WHERE isRevoked = 0")
    suspend fun getActiveApiKeys(): List<ApiKeyEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertApiKey(apiKey: ApiKeyEntity): Long

    @Query("UPDATE api_keys SET isRevoked = 1 WHERE id = :id")
    suspend fun revokeApiKey(id: Long)

    @Query("DELETE FROM api_keys WHERE id = :id")
    suspend fun deleteApiKey(id: Long)

    @Query("UPDATE api_keys SET lastUsedAt = :usedAt, requestCount = requestCount + 1 WHERE id = :id")
    suspend fun recordApiKeyUsage(id: Long, usedAt: Long)

    @Query("SELECT * FROM api_request_logs ORDER BY createdAt DESC LIMIT 60")
    fun observeApiRequestLogs(): Flow<List<ApiRequestLogEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertApiRequestLog(log: ApiRequestLogEntity)

    @Query("DELETE FROM api_request_logs")
    suspend fun clearApiRequestLogs()

    @Query("SELECT * FROM sessions ORDER BY updatedAt DESC LIMIT 50")
    suspend fun getSessionsSnapshot(): List<SessionEntity>

    @Query("SELECT * FROM sessions WHERE id = :sessionId LIMIT 1")
    suspend fun getSessionById(sessionId: Long): SessionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPendingGenerationTask(task: PendingGenerationTaskEntity)

    @Query("SELECT * FROM pending_generation_tasks ORDER BY createdAt ASC")
    suspend fun getPendingGenerationTasks(): List<PendingGenerationTaskEntity>

    @Query("DELETE FROM pending_generation_tasks WHERE sessionId = :sessionId")
    suspend fun deletePendingGenerationTask(sessionId: Long)

    @Query("SELECT * FROM artifacts WHERE messageId = :messageId ORDER BY id ASC")
    suspend fun getArtifactsForMessage(messageId: Long): List<ArtifactEntity>

    // Reasoning Traces
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertReasoningTrace(trace: ReasoningTraceEntity): Long

    @Query("SELECT * FROM reasoning_traces WHERE messageId = :messageId LIMIT 1")
    suspend fun getReasoningTraceForMessage(messageId: Long): ReasoningTraceEntity?

    // Semantic Memory
    @Query("SELECT * FROM semantic_memories ORDER BY isPinned DESC, importance DESC, createdAt DESC")
    fun observeSemanticMemories(): Flow<List<SemanticMemoryEntity>>

    @Query("SELECT * FROM semantic_memories ORDER BY isPinned DESC, importance DESC, createdAt DESC")
    suspend fun getAllSemanticMemories(): List<SemanticMemoryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSemanticMemory(memory: SemanticMemoryEntity): Long

    @Query("UPDATE semantic_memories SET category = :category, content = :content, keywords = :keywords, importance = :importance WHERE id = :id")
    suspend fun updateSemanticMemory(id: Long, category: String, content: String, keywords: String, importance: Int)

    @Query("UPDATE semantic_memories SET isPinned = :pinned WHERE id = :id")
    suspend fun setSemanticMemoryPinned(id: Long, pinned: Boolean)

    @Query("UPDATE semantic_memories SET lastRecalledAt = :recalledAt WHERE id IN (:ids)")
    suspend fun markMemoriesRecalled(ids: List<Long>, recalledAt: Long)

    @Query("DELETE FROM semantic_memories WHERE id = :id")
    suspend fun deleteSemanticMemory(id: Long)

    // Episodic Memory
    @Query("SELECT * FROM episodic_memories ORDER BY sessionDate DESC")
    fun observeEpisodicMemories(): Flow<List<EpisodicMemoryEntity>>

    @Query("SELECT * FROM episodic_memories ORDER BY sessionDate DESC")
    suspend fun getAllEpisodicMemories(): List<EpisodicMemoryEntity>

    @Query("SELECT * FROM episodic_memories WHERE sessionId = :sessionId LIMIT 1")
    suspend fun getEpisodicMemoryBySession(sessionId: Long): EpisodicMemoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertEpisodicMemory(memory: EpisodicMemoryEntity): Long

    @Query("DELETE FROM episodic_memories WHERE id = :id")
    suspend fun deleteEpisodicMemory(id: Long)

    @Query("DELETE FROM episodic_memories WHERE sessionId = :sessionId")
    suspend fun deleteEpisodicMemoryBySession(sessionId: Long)

    // Historical message search across ALL sessions (months back)
    @Query("SELECT * FROM messages WHERE sessionId != :excludeSessionId AND errorMessage IS NULL AND content != '' ORDER BY createdAt DESC LIMIT 300")
    suspend fun getRecentMessagesAcrossOtherSessions(excludeSessionId: Long): List<MessageEntity>

    // Communication Profile
    @Query("SELECT * FROM communication_profile WHERE id = 1 LIMIT 1")
    fun observeCommunicationProfile(): Flow<CommunicationProfileEntity?>

    @Query("SELECT * FROM communication_profile WHERE id = 1 LIMIT 1")
    suspend fun getCommunicationProfile(): CommunicationProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCommunicationProfile(profile: CommunicationProfileEntity)

    // Multi-File Projects (Project Forge)
    @Query("SELECT * FROM projects ORDER BY updatedAt DESC")
    fun observeAllProjects(): Flow<List<ProjectEntity>>

    @Query("SELECT * FROM projects WHERE id = :projectId LIMIT 1")
    fun observeProjectById(projectId: Long): Flow<ProjectEntity?>

    @Query("SELECT * FROM projects WHERE id = :projectId LIMIT 1")
    suspend fun getProjectById(projectId: Long): ProjectEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertProject(project: ProjectEntity): Long

    @Query("UPDATE projects SET name = :name, architectureOverview = :overview, buildCommand = :buildCommand, auditSummary = :auditSummary, auditIssuesJson = :auditIssuesJson, auditFixesJson = :auditFixesJson, totalFiles = :totalFiles, totalLines = :totalLines, status = :status, updatedAt = :updatedAt WHERE id = :projectId")
    suspend fun updateProjectStats(
        projectId: Long,
        name: String,
        overview: String,
        buildCommand: String,
        auditSummary: String,
        auditIssuesJson: String,
        auditFixesJson: String,
        totalFiles: Int,
        totalLines: Int,
        status: String,
        updatedAt: Long,
    )

    @Query("DELETE FROM projects WHERE id = :projectId")
    suspend fun deleteProjectById(projectId: Long)

    @Query("SELECT * FROM project_files WHERE projectId = :projectId ORDER BY relativePath ASC")
    fun observeProjectFiles(projectId: Long): Flow<List<ProjectFileEntity>>

    @Query("SELECT * FROM project_files WHERE projectId = :projectId ORDER BY relativePath ASC")
    suspend fun getProjectFiles(projectId: Long): List<ProjectFileEntity>

    @Query("SELECT * FROM project_files WHERE projectId = :projectId AND relativePath = :path LIMIT 1")
    suspend fun getProjectFileByPath(projectId: Long, path: String): ProjectFileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProjectFile(file: ProjectFileEntity): Long

    @Query("UPDATE project_files SET content = :content, lineCount = :lineCount, sizeBytes = :sizeBytes, wasRepaired = :wasRepaired, updatedAt = :updatedAt WHERE id = :fileId")
    suspend fun updateProjectFileContent(
        fileId: Long,
        content: String,
        lineCount: Int,
        sizeBytes: Int,
        wasRepaired: Boolean,
        updatedAt: Long,
    )

    // Reasoning trace feedback update
    @Query("UPDATE reasoning_traces SET userFeedback = :feedback WHERE messageId = :messageId")
    suspend fun updateReasoningTraceFeedback(messageId: Long, feedback: Int)

    // Adaptive Learning / RL Feedback
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPolicyFeedback(feedback: PolicyFeedbackEntity): Long

    @Query("SELECT * FROM policy_feedback ORDER BY createdAt DESC LIMIT 100")
    fun observePolicyFeedback(): Flow<List<PolicyFeedbackEntity>>

    @Query("SELECT * FROM policy_feedback WHERE domainKey = :domainKey ORDER BY createdAt DESC LIMIT 40")
    suspend fun getPolicyFeedbackForDomain(domainKey: String): List<PolicyFeedbackEntity>

    @Query("SELECT * FROM adaptive_policies ORDER BY updatedAt DESC")
    fun observeAdaptivePolicies(): Flow<List<AdaptivePolicyEntity>>

    @Query("SELECT * FROM adaptive_policies WHERE domainKey = :domainKey LIMIT 1")
    suspend fun getAdaptivePolicy(domainKey: String): AdaptivePolicyEntity?

    @Query("SELECT * FROM adaptive_policies")
    suspend fun getAllAdaptivePolicies(): List<AdaptivePolicyEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAdaptivePolicy(policy: AdaptivePolicyEntity)

    // Synthetic Simulation Runs
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSyntheticRun(run: SyntheticRunEntity): Long

    @Query("SELECT * FROM synthetic_runs ORDER BY createdAt DESC LIMIT 30")
    fun observeSyntheticRuns(): Flow<List<SyntheticRunEntity>>

    @Query("SELECT * FROM synthetic_runs WHERE projectId = :projectId ORDER BY createdAt DESC LIMIT 10")
    suspend fun getSyntheticRunsForProject(projectId: Long): List<SyntheticRunEntity>

    // External Tool / Webhook / IoT Connectors
    @Query("SELECT * FROM tool_connectors ORDER BY isEnabled DESC, name ASC")
    fun observeToolConnectors(): Flow<List<ToolConnectorEntity>>

    @Query("SELECT * FROM tool_connectors WHERE isEnabled = 1 ORDER BY name ASC")
    suspend fun getEnabledToolConnectors(): List<ToolConnectorEntity>

    @Query("SELECT * FROM tool_connectors WHERE id = :id LIMIT 1")
    suspend fun getToolConnectorById(id: Long): ToolConnectorEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertToolConnector(connector: ToolConnectorEntity): Long

    @Query("UPDATE tool_connectors SET lastCalledAt = :calledAt WHERE id = :id")
    suspend fun markToolConnectorCalled(id: Long, calledAt: Long)

    @Query("DELETE FROM tool_connectors WHERE id = :id")
    suspend fun deleteToolConnector(id: Long)
}

data class SessionArtifactTypeTuple(
    val sessionId: Long,
    val type: String,
)

data class SessionLatestMessageTuple(
    val sessionId: Long,
    val content: String,
)
