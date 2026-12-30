package com.example.data

import android.graphics.Bitmap
import android.net.Uri
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import java.io.File

class OmniCriaRepository(
    private val dao: OmniCriaDao,
    val mediaStore: LocalMediaStore,
) {
    val sessionSummaries: Flow<List<SessionSummary>> = combine(
        dao.observeSessions(),
        dao.observeSessionArtifactTypes(),
        dao.observeLatestMessages(),
    ) { sessions, artifactTypes, latestMessages ->
        val typesBySession = artifactTypes.groupBy({ it.sessionId }, { it.type })
        val previewBySession = latestMessages.associateBy({ it.sessionId }, { it.content })
        sessions.map { session ->
            val types = typesBySession[session.id].orEmpty().toMutableSet()
            if (types.isEmpty()) types.add(ArtifactType.TEXT)
            val rawPreview = previewBySession[session.id].orEmpty()
                .replace(Regex("\\s+"), " ")
                .trim()
            SessionSummary(
                session = session,
                modalities = types,
                previewText = rawPreview.take(96),
            )
        }
    }

    fun observeMessages(sessionId: Long): Flow<List<MessageWithArtifacts>> =
        dao.observeMessagesWithArtifacts(sessionId)

    suspend fun getMessages(sessionId: Long): List<MessageEntity> =
        dao.getMessagesForSession(sessionId)

    suspend fun savePendingGenerationTask(
        sessionId: Long,
        prompt: String,
        attachmentPath: String?,
        attachmentsJson: String?,
    ) {
        val now = System.currentTimeMillis()
        dao.upsertPendingGenerationTask(
            PendingGenerationTaskEntity(
                sessionId = sessionId,
                prompt = prompt,
                attachmentPath = attachmentPath,
                attachmentsJson = attachmentsJson,
                createdAt = now,
                updatedAt = now,
            )
        )
    }

    suspend fun getPendingGenerationTasks(): List<PendingGenerationTaskEntity> =
        dao.getPendingGenerationTasks()

    suspend fun clearPendingGenerationTask(sessionId: Long) =
        dao.deletePendingGenerationTask(sessionId)

    suspend fun createSession(title: String): Long =
        dao.insertSession(
            SessionEntity(
                title = title.trim().ifEmpty { "Nova criação" }.take(64),
                primaryModality = ArtifactType.TEXT,
            )
        )

    suspend fun updateSessionTitle(sessionId: Long, title: String) {
        dao.updateSessionTitle(
            sessionId = sessionId,
            title = title.trim().ifEmpty { "Nova criação" }.take(64),
            updatedAt = System.currentTimeMillis(),
        )
    }

    suspend fun updateSessionModality(sessionId: Long, modality: String) {
        dao.updateSessionModality(sessionId, modality, System.currentTimeMillis())
    }

    suspend fun addUserMessage(
        sessionId: Long,
        content: String,
        attachmentPath: String?,
        attachmentsJson: String? = null,
    ): Long {
        val now = System.currentTimeMillis()
        val id = dao.insertMessage(
            MessageEntity(
                sessionId = sessionId,
                role = MessageRole.USER,
                content = content,
                attachmentPath = attachmentPath,
                attachmentsJson = attachmentsJson,
                createdAt = now,
            )
        )
        dao.touchSession(sessionId, now)
        return id
    }

    suspend fun addModelPlaceholder(sessionId: Long): Long {
        val now = System.currentTimeMillis()
        return dao.insertMessage(
            MessageEntity(
                sessionId = sessionId,
                role = MessageRole.MODEL,
                content = "",
                createdAt = now,
            )
        )
    }

    suspend fun updateMessage(messageId: Long, content: String, errorMessage: String? = null) {
        dao.updateMessage(messageId, content, errorMessage)
    }

    suspend fun saveArtifact(
        sessionId: Long,
        messageId: Long,
        type: String,
        title: String,
        sourceCode: String? = null,
        filePath: String? = null,
        transcript: String? = null,
        projectId: Long? = null,
    ): ArtifactEntity {
        val now = System.currentTimeMillis()
        val entity = ArtifactEntity(
            sessionId = sessionId,
            messageId = messageId,
            type = type,
            title = title.ifBlank { type },
            sourceCode = sourceCode,
            filePath = filePath,
            transcript = transcript,
            projectId = projectId,
            createdAt = now,
        )
        val id = dao.insertArtifact(entity)
        dao.updateSessionModality(sessionId, type, now)
        return entity.copy(id = id)
    }

    suspend fun updateArtifactSourceCode(artifactId: Long, sourceCode: String) =
        dao.updateArtifactSourceCode(artifactId, sourceCode)

    suspend fun getLatestArtifactForSession(sessionId: Long): ArtifactEntity? =
        dao.getArtifactsForSession(sessionId).maxByOrNull { it.createdAt }

    suspend fun getLatestCanvasArtifactForSession(sessionId: Long): ArtifactEntity? =
        dao.getArtifactsForSession(sessionId)
            .filter { it.type == ArtifactType.CANVAS && !it.sourceCode.isNullOrBlank() }
            .maxByOrNull { it.createdAt }

    suspend fun deleteSession(sessionId: Long) {
        val artifacts = dao.getArtifactsForSession(sessionId)
        val allMessages = dao.getMessagesForSession(sessionId)
        dao.deleteSessionById(sessionId)
        dao.deleteEpisodicMemoryBySession(sessionId)
        artifacts.forEach { mediaStore.deleteFileQuietly(it.filePath) }
        allMessages.forEach { msg ->
            mediaStore.deleteFileQuietly(msg.attachmentPath)
            AttachmentRecord.deserializeList(msg.attachmentsJson).forEach { rec ->
                mediaStore.deleteFileQuietly(rec.localThumbPath)
            }
        }
    }

    suspend fun saveUserAttachment(uri: Uri): String? = mediaStore.saveUserAttachment(uri)
    suspend fun saveGeneratedImage(bitmap: Bitmap): String = mediaStore.saveGeneratedImage(bitmap)
    suspend fun saveGeneratedAudio(bytes: ByteArray, mimeType: String): String =
        mediaStore.saveGeneratedAudio(bytes, mimeType)

    suspend fun loadBitmap(path: String): Bitmap? = mediaStore.loadBitmap(path)

    suspend fun createShareHtmlFile(title: String, html: String): File =
        mediaStore.writeTempHtmlForShare(title, html)

    val apiKeys: Flow<List<ApiKeyEntity>> = dao.observeApiKeys()
    val apiRequestLogs: Flow<List<ApiRequestLogEntity>> = dao.observeApiRequestLogs()

    suspend fun getActiveApiKeys(): List<ApiKeyEntity> = dao.getActiveApiKeys()
    suspend fun insertApiKey(apiKey: ApiKeyEntity): Long = dao.insertApiKey(apiKey)
    suspend fun revokeApiKey(id: Long) = dao.revokeApiKey(id)
    suspend fun deleteApiKey(id: Long) = dao.deleteApiKey(id)
    suspend fun recordApiKeyUsage(id: Long) = dao.recordApiKeyUsage(id, System.currentTimeMillis())

    suspend fun insertApiRequestLog(log: ApiRequestLogEntity) = dao.insertApiRequestLog(log)
    suspend fun clearApiRequestLogs() = dao.clearApiRequestLogs()

    suspend fun getSessionsSnapshot(): List<SessionEntity> = dao.getSessionsSnapshot()
    suspend fun getSessionById(sessionId: Long): SessionEntity? = dao.getSessionById(sessionId)
    suspend fun getArtifactsForMessage(messageId: Long): List<ArtifactEntity> =
        dao.getArtifactsForMessage(messageId)

    // Reasoning Traces
    suspend fun saveReasoningTrace(trace: ReasoningTraceEntity): Long =
        dao.insertReasoningTrace(trace)

    // Semantic Memories
    val semanticMemories: Flow<List<SemanticMemoryEntity>> = dao.observeSemanticMemories()
    suspend fun getAllSemanticMemories(): List<SemanticMemoryEntity> = dao.getAllSemanticMemories()
    suspend fun insertSemanticMemory(memory: SemanticMemoryEntity): Long = dao.insertSemanticMemory(memory)
    suspend fun updateSemanticMemory(id: Long, category: String, content: String, keywords: String, importance: Int) =
        dao.updateSemanticMemory(id, category, content, keywords, importance)
    suspend fun setSemanticMemoryPinned(id: Long, pinned: Boolean) = dao.setSemanticMemoryPinned(id, pinned)
    suspend fun markMemoriesRecalled(ids: List<Long>) {
        if (ids.isNotEmpty()) dao.markMemoriesRecalled(ids, System.currentTimeMillis())
    }
    suspend fun deleteSemanticMemory(id: Long) = dao.deleteSemanticMemory(id)

    // Episodic Memories
    val episodicMemories: Flow<List<EpisodicMemoryEntity>> = dao.observeEpisodicMemories()
    suspend fun getAllEpisodicMemories(): List<EpisodicMemoryEntity> = dao.getAllEpisodicMemories()
    suspend fun getEpisodicMemoryBySession(sessionId: Long): EpisodicMemoryEntity? =
        dao.getEpisodicMemoryBySession(sessionId)
    suspend fun upsertEpisodicMemory(memory: EpisodicMemoryEntity): Long = dao.upsertEpisodicMemory(memory)
    suspend fun deleteEpisodicMemory(id: Long) = dao.deleteEpisodicMemory(id)

    // Historical message search across months
    suspend fun getRecentMessagesAcrossOtherSessions(excludeSessionId: Long): List<MessageEntity> =
        dao.getRecentMessagesAcrossOtherSessions(excludeSessionId)

    // Communication Profile
    val communicationProfile: Flow<CommunicationProfileEntity?> = dao.observeCommunicationProfile()
    suspend fun getCommunicationProfile(): CommunicationProfileEntity =
        dao.getCommunicationProfile() ?: CommunicationProfileEntity()
    suspend fun saveCommunicationProfile(profile: CommunicationProfileEntity) =
        dao.upsertCommunicationProfile(profile)

    // Multi-File Projects (Project Forge)
    val allProjects: Flow<List<ProjectEntity>> = dao.observeAllProjects()
    fun observeProjectById(projectId: Long): Flow<ProjectEntity?> = dao.observeProjectById(projectId)
    suspend fun getProjectById(projectId: Long): ProjectEntity? = dao.getProjectById(projectId)
    suspend fun createProject(project: ProjectEntity): Long = dao.insertProject(project)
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
    ) = dao.updateProjectStats(
        projectId = projectId,
        name = name,
        overview = overview,
        buildCommand = buildCommand,
        auditSummary = auditSummary,
        auditIssuesJson = auditIssuesJson,
        auditFixesJson = auditFixesJson,
        totalFiles = totalFiles,
        totalLines = totalLines,
        status = status,
        updatedAt = System.currentTimeMillis(),
    )

    fun observeProjectFiles(projectId: Long): Flow<List<ProjectFileEntity>> =
        dao.observeProjectFiles(projectId)

    suspend fun getProjectFiles(projectId: Long): List<ProjectFileEntity> =
        dao.getProjectFiles(projectId)

    suspend fun saveProjectFile(
        projectId: Long,
        relativePath: String,
        purpose: String,
        language: String,
        content: String,
        wasRepaired: Boolean = false,
    ): ProjectFileEntity {
        val safePath = ProjectZipExporter.sanitizeRelativePath(relativePath)
        val existing = dao.getProjectFileByPath(projectId, safePath)
        val lineCount = if (content.isEmpty()) 0 else content.count { it == '\n' } + 1
        val sizeBytes = content.toByteArray(Charsets.UTF_8).size
        val now = System.currentTimeMillis()
        return if (existing != null) {
            dao.updateProjectFileContent(existing.id, content, lineCount, sizeBytes, wasRepaired, now)
            existing.copy(
                content = content,
                lineCount = lineCount,
                sizeBytes = sizeBytes,
                wasRepaired = wasRepaired,
                updatedAt = now,
            )
        } else {
            val entity = ProjectFileEntity(
                projectId = projectId,
                relativePath = safePath,
                purpose = purpose,
                language = language,
                content = content,
                lineCount = lineCount,
                sizeBytes = sizeBytes,
                wasRepaired = wasRepaired,
                updatedAt = now,
            )
            val id = dao.upsertProjectFile(entity)
            entity.copy(id = id)
        }
    }

    suspend fun refreshProjectTotals(projectId: Long, status: String? = null) {
        val project = dao.getProjectById(projectId) ?: return
        val files = dao.getProjectFiles(projectId)
        val totalLines = files.sumOf { it.lineCount }
        dao.updateProjectStats(
            projectId = project.id,
            name = project.name,
            overview = project.architectureOverview,
            buildCommand = project.buildCommand,
            auditSummary = project.auditSummary,
            auditIssuesJson = project.auditIssuesJson,
            auditFixesJson = project.auditFixesJson,
            totalFiles = files.size,
            totalLines = totalLines,
            status = status ?: project.status,
            updatedAt = System.currentTimeMillis(),
        )
    }

    suspend fun deleteProject(projectId: Long) = dao.deleteProjectById(projectId)

    // Reasoning trace lookup / feedback
    suspend fun getReasoningTraceForMessage(messageId: Long): ReasoningTraceEntity? =
        dao.getReasoningTraceForMessage(messageId)

    suspend fun updateReasoningTraceFeedback(messageId: Long, feedback: Int) =
        dao.updateReasoningTraceFeedback(messageId, feedback)

    // Adaptive Learning / RL Feedback
    val adaptivePolicies: Flow<List<AdaptivePolicyEntity>> = dao.observeAdaptivePolicies()
    val policyFeedback: Flow<List<PolicyFeedbackEntity>> = dao.observePolicyFeedback()

    suspend fun getAdaptivePolicy(domainKey: String): AdaptivePolicyEntity? =
        dao.getAdaptivePolicy(domainKey)

    suspend fun getAllAdaptivePolicies(): List<AdaptivePolicyEntity> =
        dao.getAllAdaptivePolicies()

    suspend fun upsertAdaptivePolicy(policy: AdaptivePolicyEntity) =
        dao.upsertAdaptivePolicy(policy)

    suspend fun recordPolicyFeedback(feedback: PolicyFeedbackEntity): Long =
        dao.insertPolicyFeedback(feedback)

    suspend fun getPolicyFeedbackForDomain(domainKey: String): List<PolicyFeedbackEntity> =
        dao.getPolicyFeedbackForDomain(domainKey)

    // Synthetic Simulation Runs
    val syntheticRuns: Flow<List<SyntheticRunEntity>> = dao.observeSyntheticRuns()

    suspend fun saveSyntheticRun(run: SyntheticRunEntity): Long =
        dao.insertSyntheticRun(run)

    suspend fun getSyntheticRunsForProject(projectId: Long): List<SyntheticRunEntity> =
        dao.getSyntheticRunsForProject(projectId)

    // External Tool / Webhook / IoT Connectors
    val toolConnectors: Flow<List<ToolConnectorEntity>> = dao.observeToolConnectors()

    suspend fun getEnabledToolConnectors(): List<ToolConnectorEntity> =
        dao.getEnabledToolConnectors()

    suspend fun getToolConnectorById(id: Long): ToolConnectorEntity? =
        dao.getToolConnectorById(id)

    suspend fun saveToolConnector(connector: ToolConnectorEntity): Long =
        dao.upsertToolConnector(connector)

    suspend fun markToolConnectorCalled(id: Long) =
        dao.markToolConnectorCalled(id, System.currentTimeMillis())

    suspend fun deleteToolConnector(id: Long) =
        dao.deleteToolConnector(id)
}
