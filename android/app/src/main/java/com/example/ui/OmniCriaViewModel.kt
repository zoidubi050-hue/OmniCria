package com.example.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.AdaptiveLearningEngine
import com.example.ai.AndroidActionHub
import com.example.ai.AiProviderPreferences
import com.example.ai.CreationMode
import com.example.ai.CustomAiClient
import com.example.ai.CustomAiConfig
import com.example.ai.CustomConnectionTestResult
import com.example.ai.DeepResearchEngine
import com.example.ai.DynamicPlan
import com.example.ai.GuardrailVerdict
import com.example.ai.LiveCardSnapshot
import com.example.ai.LiveDataHub
import com.example.ai.MAX_REPAIRS_PER_AUDIT
import com.example.ai.MapPlaceSnapshot
import com.example.ai.MoeDispatchPlan
import com.example.ai.MoeOrchestrator
import com.example.ai.OmniCriaAiEngine
import com.example.ai.PendingAndroidAction
import com.example.ai.PendingToolProposal
import com.example.ai.PlannedFile
import com.example.ai.ProceduralAudioEngine
import com.example.ai.ProductionDirector
import com.example.ai.ProductionTargetKind
import com.example.ai.ProjectBlueprint
import com.example.ai.ProjectComplexityTier
import com.example.ai.ProjectForgeEngine
import com.example.ai.ReasoningDepth
import com.example.ai.ResilientAiErrors
import com.example.ai.SafetyGuardrailEngine
import com.example.ai.SentinelCodeGuardian
import com.example.ai.SentinelFinding
import com.example.ai.SentinelProductContract
import com.example.ai.ToolConnectorEngine
import com.example.api.ApiKeyManager
import com.example.api.ApiServerState
import com.example.api.ApiTestClient
import com.example.api.ApiTestResult
import com.example.api.OmniCriaApiServer
import com.example.audio.AudioPlaybackController
import com.example.audio.AudioPlaybackState
import com.example.audio.VoicePreferencesStore
import com.example.audio.VoiceSettings
import com.example.background.OmniCriaTaskCoordinator
import com.example.diagnostics.StartupDiagnostics
import com.example.data.AdaptivePolicyEntity
import com.example.data.ApiKeyEntity
import com.example.data.ApiRequestLogEntity
import com.example.data.ArtifactEntity
import com.example.data.ArtifactType
import com.example.data.AttachFileResult
import com.example.data.AttachmentRecord
import com.example.data.CommunicationProfileEntity
import com.example.data.EpisodicMemoryEntity
import com.example.data.LargeFileStore
import com.example.data.LocalMediaStore
import com.example.data.MAX_ATTACHMENTS_PER_MESSAGE
import com.example.data.MessageEntity
import com.example.data.MessageRole
import com.example.data.MessageWithArtifacts
import com.example.data.OmniCriaDatabase
import com.example.data.OmniCriaRepository
import com.example.data.ProjectEntity
import com.example.data.ProjectFileEntity
import com.example.data.ProjectStatus
import com.example.data.ProjectZipExporter
import com.example.data.ReasoningTraceEntity
import com.example.data.SaveFileResult
import com.example.data.SemanticMemoryEntity
import com.example.data.SessionSummary
import com.example.data.SyntheticRunEntity
import com.example.data.ToolConnectorEntity
import com.example.data.ZipEntryItem
import com.example.data.formatFileSize
import com.example.memory.MemoryEngine
import com.example.memory.RecalledMemoryContext
import com.example.memory.RecalledMemoryItem
import com.example.ui.components.FileViewerTab
import com.example.ui.components.FileViewerUiState
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.content
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext

private const val TAG = "OmniCriaViewModel"
private const val MAX_PROJECT_FILES_IN_MEMORY = 128
private const val MAX_PROJECT_TOTAL_CHARS_IN_MEMORY = 14_000_000L
private const val MAX_PROJECT_FILE_CHARS = 120_000
private const val MIN_PROJECT_HEAP_HEADROOM_BYTES = 24L * 1024L * 1024L
private const val MAX_PROJECT_AUDIT_ROUNDS = 3

enum class HistoryFilter(val modalityKey: String?) {
    ALL(null),
    CANVAS(ArtifactType.CANVAS),
    PROJECT(ArtifactType.PROJECT),
    IMAGE(ArtifactType.IMAGE),
    AUDIO(ArtifactType.AUDIO),
    TEXT(ArtifactType.TEXT),
}

enum class InspectorTab {
    LIVE,
    CODE,
}

sealed interface GenerationStatus {
    data object Idle : GenerationStatus
    data object ReadingFiles : GenerationStatus
    data object RecallingMemory : GenerationStatus
    data object Interpreting : GenerationStatus
    data class Researching(
        val phaseLabel: String,
        val sitesVisited: Int,
        val targetSites: Int,
        val uniqueDomains: Int,
    ) : GenerationStatus
    data class Planning(val label: String) : GenerationStatus
    data class StreamingText(val messageId: Long, val text: String) : GenerationStatus
    data class BuildingCanvas(
        val title: String,
        val generatedChars: Int,
        val phaseLabel: String = "",
    ) : GenerationStatus
    data class ForgingProject(
        val phaseLabel: String,
        val projectId: Long? = null,
        val projectName: String = "",
        val currentFilePath: String = "",
        val completedFiles: Int = 0,
        val totalFiles: Int = 0,
        val generatedChars: Int = 0,
    ) : GenerationStatus
    data class SynthesizingImage(val title: String) : GenerationStatus
    data class SynthesizingAudio(val title: String) : GenerationStatus
    data class Reviewing(val pass: Int, val maxPasses: Int) : GenerationStatus
    data object Refining : GenerationStatus
    data class Error(
        val message: String,
        val retryPrompt: String,
        val retryAttachmentPath: String?,
        val retryAttachments: List<AttachmentRecord> = emptyList(),
    ) : GenerationStatus
}

data class StudioUiState(
    val activeSessionId: Long? = null,
    val promptText: String = "",
    val pendingAttachmentPath: String? = null,
    val pendingAttachments: List<AttachmentRecord> = emptyList(),
    val activeArtifact: ArtifactEntity? = null,
    val activeWorkbenchProjectId: Long? = null,
    val isInspectorSheetOpen: Boolean = false,
    val isCanvasFullscreen: Boolean = false,
    val isApiHubOpen: Boolean = false,
    val isMemoryHubOpen: Boolean = false,
    val inspectorTab: InspectorTab = InspectorTab.LIVE,
    val searchQuery: String = "",
    val historyFilter: HistoryFilter = HistoryFilter.ALL,
    val generationStatus: GenerationStatus = GenerationStatus.Idle,
    val isRepairingCanvas: Boolean = false,
)

@OptIn(ExperimentalCoroutinesApi::class)
class OmniCriaViewModel(application: Application) : AndroidViewModel(application) {

    private val database = OmniCriaDatabase.getInstance(application)
    private val mediaStore = LocalMediaStore(application)
    private val largeFileStore = LargeFileStore(application, mediaStore)
    private val repository = OmniCriaRepository(database.omniCriaDao(), mediaStore)
    private val memoryEngine = MemoryEngine(repository)
    private val aiProviderPrefs = AiProviderPreferences(application)
    private val customAiClient = CustomAiClient()
    private val aiEngine = OmniCriaAiEngine(
        customAiConfigProvider = aiProviderPrefs::currentConfig,
        customAiClient = customAiClient,
    )
    private val productionDirector = ProductionDirector(
        customAiConfigProvider = aiProviderPrefs::currentConfig,
        customAiClient = customAiClient,
    )
    private val sentinelCodeGuardian = SentinelCodeGuardian(
        customAiConfigProvider = aiProviderPrefs::currentConfig,
        customAiClient = customAiClient,
    )
    private val safetyGuardrailEngine = SafetyGuardrailEngine()
    private val projectForgeEngine = ProjectForgeEngine(
        customAiConfigProvider = aiProviderPrefs::currentConfig,
        customAiClient = customAiClient,
        sentinelGuardian = sentinelCodeGuardian,
        safetyGuardrail = safetyGuardrailEngine,
    )
    private val deepResearchEngine = DeepResearchEngine(
        customAiConfigProvider = aiProviderPrefs::currentConfig,
        customAiClient = customAiClient,
    )
    private val moeOrchestrator = MoeOrchestrator()
    private val adaptiveLearningEngine = AdaptiveLearningEngine(repository)
    private val toolConnectorEngine = ToolConnectorEngine()
    private val proceduralAudioEngine = ProceduralAudioEngine()
    private val liveDataHub = LiveDataHub()
    private val voicePreferences = VoicePreferencesStore(application)
    val voiceSettings: StateFlow<VoiceSettings> = voicePreferences.settings
    private var voiceSynthJob: Job? = null
    private val audioController = AudioPlaybackController(application, viewModelScope)
    private val apiServer = OmniCriaApiServer(
        repository = repository,
        aiEngine = aiEngine,
        memoryEngine = memoryEngine,
        projectForgeEngine = projectForgeEngine,
        productionDirector = productionDirector,
        sentinelGuardian = sentinelCodeGuardian,
    )
    private val apiTestClient = ApiTestClient()

    val toolConnectors: StateFlow<List<ToolConnectorEntity>> = repository.toolConnectors
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList(),
        )

    val adaptivePolicies: StateFlow<List<AdaptivePolicyEntity>> = repository.adaptivePolicies
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList(),
        )

    val syntheticRuns: StateFlow<List<SyntheticRunEntity>> = repository.syntheticRuns
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList(),
        )

    private val _pendingToolProposal = MutableStateFlow<PendingToolProposal?>(null)
    val pendingToolProposal: StateFlow<PendingToolProposal?> = _pendingToolProposal.asStateFlow()

    private val _pendingAndroidAction = MutableStateFlow<PendingAndroidAction?>(null)
    val pendingAndroidAction: StateFlow<PendingAndroidAction?> = _pendingAndroidAction.asStateFlow()

    private val _isExecutingTool = MutableStateFlow(false)
    val isExecutingTool: StateFlow<Boolean> = _isExecutingTool.asStateFlow()

    private val _isPerceptionBusy = MutableStateFlow(false)
    val isPerceptionBusy: StateFlow<Boolean> = _isPerceptionBusy.asStateFlow()

    val customAiConfig: StateFlow<CustomAiConfig> = aiProviderPrefs.config

    private val _customAiTestResult = MutableStateFlow<CustomConnectionTestResult?>(null)
    val customAiTestResult: StateFlow<CustomConnectionTestResult?> = _customAiTestResult.asStateFlow()

    private val _isTestingCustomAi = MutableStateFlow(false)
    val isTestingCustomAi: StateFlow<Boolean> = _isTestingCustomAi.asStateFlow()

    val apiServerState: StateFlow<ApiServerState> = apiServer.state

    val apiKeys: StateFlow<List<ApiKeyEntity>> = repository.apiKeys
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList(),
        )

    val apiRequestLogs: StateFlow<List<ApiRequestLogEntity>> = repository.apiRequestLogs
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList(),
        )

    val semanticMemories: StateFlow<List<SemanticMemoryEntity>> = repository.semanticMemories
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList(),
        )

    val episodicMemories: StateFlow<List<EpisodicMemoryEntity>> = repository.episodicMemories
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList(),
        )

    val communicationProfile: StateFlow<CommunicationProfileEntity> = repository.communicationProfile
        .map { it ?: CommunicationProfileEntity() }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = CommunicationProfileEntity(),
        )

    private val _newlyCreatedKeyPlaintext = MutableStateFlow<String?>(null)
    val newlyCreatedKeyPlaintext: StateFlow<String?> = _newlyCreatedKeyPlaintext.asStateFlow()

    private val _apiTestResult = MutableStateFlow<ApiTestResult?>(null)
    val apiTestResult: StateFlow<ApiTestResult?> = _apiTestResult.asStateFlow()

    private val _isTestingApi = MutableStateFlow(false)
    val isTestingApi: StateFlow<Boolean> = _isTestingApi.asStateFlow()

    private val _studioState = MutableStateFlow(StudioUiState())
    val studioState: StateFlow<StudioUiState> = _studioState.asStateFlow()

    val audioState: StateFlow<AudioPlaybackState> = audioController.state

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val events: SharedFlow<String> = _events.asSharedFlow()

    private val _workbenchBusyLabel = OmniCriaTaskCoordinator.workbenchBusyLabel
    val workbenchBusyLabel: StateFlow<String?> = _workbenchBusyLabel.asStateFlow()

    private val _activeSessionId = MutableStateFlow<Long?>(null)
    private val _sessionGenerationStatuses = OmniCriaTaskCoordinator.sessionStatuses
    val sessionGenerationStatuses: StateFlow<Map<Long, GenerationStatus>> = _sessionGenerationStatuses.asStateFlow()
    private val generationJobsBySession = OmniCriaTaskCoordinator.generationJobsBySession
    private var pendingNewSessionJob: Job? = null
    private var pendingNewSessionToken: Long? = null
    private var sessionNavigationToken: Long = 0L
    private var workbenchJob: Job?
        get() = OmniCriaTaskCoordinator.workbenchJob
        set(value) { OmniCriaTaskCoordinator.workbenchJob = value }
    private val sessionTitlesById = ConcurrentHashMap<Long, String>()

    val allProjectsMap: StateFlow<Map<Long, ProjectEntity>> = repository.allProjects
        .map { list -> list.associateBy { it.id } }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyMap(),
        )

    val activeProject: StateFlow<ProjectEntity?> = _studioState
        .map { it.activeWorkbenchProjectId }
        .flatMapLatest { pid ->
            if (pid == null) flowOf(null) else repository.observeProjectById(pid)
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = null,
        )

    val activeProjectFiles: StateFlow<List<ProjectFileEntity>> = _studioState
        .map { it.activeWorkbenchProjectId }
        .flatMapLatest { pid ->
            if (pid == null) flowOf(emptyList()) else repository.observeProjectFiles(pid)
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList(),
        )

    init {
        OmniCriaTaskCoordinator.init(application)
        viewModelScope.launch(Dispatchers.IO) {
            try {
                apiServer.start()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                // The embedded developer API is optional. A port/network failure must not
                // take down the Studio UI or its ViewModel during startup.
                Log.e(TAG, "Embedded API server failed to start; Studio remains available.", error)
                StartupDiagnostics.recordNonFatal("embedded_api_server_start", error)
            }
        }
    }

    val messages: StateFlow<List<MessageWithArtifacts>> = _activeSessionId
        .flatMapLatest { sessionId ->
            if (sessionId == null) flowOf(emptyList())
            else repository.observeMessages(sessionId)
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList(),
        )

    val allSessions: StateFlow<List<SessionSummary>> = repository.sessionSummaries
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList(),
        )

    val filteredSessions: StateFlow<List<SessionSummary>> = combine(
        repository.sessionSummaries,
        _studioState,
    ) { summaries, state ->
        val query = state.searchQuery.trim().lowercase()
        val filterKey = state.historyFilter.modalityKey
        summaries.filter { summary ->
            val matchesFilter = filterKey == null || summary.modalities.contains(filterKey)
            val matchesQuery = query.isEmpty() ||
                summary.session.title.lowercase().contains(query) ||
                summary.previewText.lowercase().contains(query)
            matchesFilter && matchesQuery
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList(),
    )

    /**
     * Requeue unfinished requests after Android reclaims the application process.
     * The original user message and empty model placeholder are reused by retry logic.
     */
    private suspend fun resumePendingGenerationTasks() {
        val pending = runCatching { repository.getPendingGenerationTasks() }
            .onFailure {
                Log.e(TAG, "Unable to load pending generation tasks", it)
                StartupDiagnostics.recordNonFatal("load_pending_generation_tasks", it)
            }
            .getOrDefault(emptyList())

        for (task in pending) {
            if (generationJobsBySession[task.sessionId]?.isActive == true) continue

            try {
                val session = repository.getSessionById(task.sessionId)
                if (session == null) {
                    repository.clearPendingGenerationTask(task.sessionId)
                    continue
                }

                val attachments = AttachmentRecord.deserializeList(task.attachmentsJson)
                sessionTitlesById[task.sessionId] = session.title
                _sessionGenerationStatuses.update { it - task.sessionId }
                _activeSessionId.value = task.sessionId
                _studioState.update {
                    it.copy(
                        activeSessionId = task.sessionId,
                        generationStatus = GenerationStatus.Idle,
                        promptText = "",
                    )
                }

                Log.i(TAG, "Resuming interrupted generation")
                submitPrompt(
                    overridePrompt = task.prompt,
                    overrideAttachmentPath = task.attachmentPath,
                    overrideAttachments = attachments,
                    isRetry = true,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                // One stale or malformed task must not cancel recovery or crash the Studio.
                Log.e(TAG, "Unable to restore a pending generation task", error)
                StartupDiagnostics.recordNonFatal("restore_pending_generation_task", error)
                _events.tryEmit(
                    "Uma tarefa interrompida não pôde ser restaurada. O conteúdo pendente foi preservado.",
                )
            }
        }
    }

    // This init block is deliberately after every state-flow property initializer.
    init {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            resumePendingGenerationTasks()
        }
    }

    fun onPromptChanged(text: String) {
        _studioState.value = _studioState.value.copy(promptText = text)
    }

    fun onSearchQueryChanged(query: String) {
        _studioState.value = _studioState.value.copy(searchQuery = query)
    }

    fun onHistoryFilterSelected(filter: HistoryFilter) {
        _studioState.value = _studioState.value.copy(historyFilter = filter)
    }

    fun onInspectorTabSelected(tab: InspectorTab) {
        _studioState.value = _studioState.value.copy(inspectorTab = tab)
    }

    fun openArtifact(
        artifact: ArtifactEntity,
        openFullscreen: Boolean = false,
        openSheet: Boolean = !openFullscreen,
    ) {
        _studioState.value = _studioState.value.copy(
            activeArtifact = artifact,
            inspectorTab = InspectorTab.LIVE,
            isInspectorSheetOpen = openSheet && !openFullscreen,
            isCanvasFullscreen = openFullscreen,
        )
    }

    fun closeInspectorSheet() {
        _studioState.value = _studioState.value.copy(isInspectorSheetOpen = false)
    }

    fun enterFullscreen() {
        if (_studioState.value.activeArtifact != null) {
            _studioState.value = _studioState.value.copy(
                isCanvasFullscreen = true,
                isInspectorSheetOpen = false,
            )
        }
    }

    fun exitFullscreen() {
        _studioState.value = _studioState.value.copy(isCanvasFullscreen = false)
    }

    fun dismissError() {
        val sid = _activeSessionId.value
        if (sid != null) {
            val current = _sessionGenerationStatuses.value[sid]
            if (current is GenerationStatus.Error) {
                setSessionStatus(sid, GenerationStatus.Idle)
            }
        } else if (_studioState.value.generationStatus is GenerationStatus.Error) {
            _studioState.update { it.copy(generationStatus = GenerationStatus.Idle) }
        }
    }

    fun attachImage(uri: Uri) {
        attachFiles(listOf(uri), isFromOpenDocument = false)
    }

    fun attachFile(uri: Uri, isFromOpenDocument: Boolean = true) {
        attachFiles(listOf(uri), isFromOpenDocument = isFromOpenDocument)
    }

    fun attachFiles(uris: List<Uri>, isFromOpenDocument: Boolean = true) {
        if (uris.isEmpty()) return
        val existing = _studioState.value.pendingAttachments
        val existingUriSet = existing.map { it.uriString }.toSet()
        val remainingSlots = (MAX_ATTACHMENTS_PER_MESSAGE - existing.size).coerceAtLeast(0)
        if (remainingSlots == 0) {
            _events.tryEmit("Limite de $MAX_ATTACHMENTS_PER_MESSAGE arquivos por mensagem atingido.")
            return
        }
        val uniqueNew = uris.distinctBy { it.toString() }.filterNot { it.toString() in existingUriSet }
        if (uniqueNew.isEmpty()) {
            _events.tryEmit("Estes arquivos já estão anexados.")
            return
        }
        val toProcess = uniqueNew.take(remainingSlots)
        val overflowCount = uniqueNew.size - toProcess.size
        viewModelScope.launch {
            val added = mutableListOf<AttachmentRecord>()
            var lastError: String? = null
            for (uri in toProcess) {
                when (val res = largeFileStore.registerPickedFile(uri, isFromOpenDocument)) {
                    is AttachFileResult.Success -> added.add(res.record)
                    is AttachFileResult.Error -> lastError = res.message
                }
            }
            if (added.isNotEmpty()) {
                val merged = _studioState.value.pendingAttachments + added
                _studioState.value = _studioState.value.copy(pendingAttachments = merged)
                when {
                    overflowCount > 0 -> _events.tryEmit(
                        "${added.size} anexado(s). Limite de $MAX_ATTACHMENTS_PER_MESSAGE atingido ($overflowCount ignorado(s))."
                    )
                    added.size > 1 -> _events.tryEmit("${added.size} arquivos anexados (${merged.size}/$MAX_ATTACHMENTS_PER_MESSAGE).")
                    added.first().sizeBytes > 15L * 1024L * 1024L -> {
                        val rec = added.first()
                        _events.tryEmit("Anexado: ${rec.displayName} (${rec.sizeFormatted}) · ${rec.strategyNote}")
                    }
                }
            } else if (lastError != null) {
                _events.tryEmit(lastError)
            }
        }
    }

    fun removePendingAttachment(id: String) {
        val target = _studioState.value.pendingAttachments.firstOrNull { it.id == id }
        val remaining = _studioState.value.pendingAttachments.filterNot { it.id == id }
        _studioState.value = _studioState.value.copy(pendingAttachments = remaining)
        if (target?.localThumbPath != null) {
            viewModelScope.launch {
                mediaStore.deleteFileQuietly(target.localThumbPath)
            }
        }
    }

    fun clearPendingAttachment() {
        val currentPath = _studioState.value.pendingAttachmentPath
        val currentList = _studioState.value.pendingAttachments
        _studioState.value = _studioState.value.copy(
            pendingAttachmentPath = null,
            pendingAttachments = emptyList(),
        )
        viewModelScope.launch {
            mediaStore.deleteFileQuietly(currentPath)
            currentList.forEach { mediaStore.deleteFileQuietly(it.localThumbPath) }
        }
    }

    private fun setSessionStatus(
        sessionId: Long,
        status: GenerationStatus,
        updateCoordinator: Boolean = true,
    ) {
        _sessionGenerationStatuses.update { current ->
            if (status is GenerationStatus.Idle) current - sessionId
            else current + (sessionId to status)
        }
        if (_activeSessionId.value == sessionId) {
            _studioState.update { it.copy(generationStatus = status) }
        }
        if (updateCoordinator) {
            OmniCriaTaskCoordinator.updateFromGenerationStatus(
                sessionId = sessionId,
                status = status,
                sessionTitle = sessionTitlesById[sessionId],
                onCancel = { stopGenerationForSession(sessionId) },
            )
        }
    }

    private fun updateWorkbenchBusy(label: String?, taskTitle: String = "Projeto OmniCria") {
        _workbenchBusyLabel.value = label
        if (label.isNullOrBlank()) {
            OmniCriaTaskCoordinator.finishTask("workbench")
        } else {
            OmniCriaTaskCoordinator.updateTask(
                taskId = "workbench",
                title = taskTitle.take(44),
                detail = label,
                onCancel = {
                    workbenchJob?.cancel()
                    workbenchJob = null
                    _workbenchBusyLabel.value = null
                },
            )
        }
    }

    private fun setActiveArtifactIfViewing(
        sessionId: Long,
        artifact: ArtifactEntity,
        inspectorTab: InspectorTab? = null,
    ) {
        if (_activeSessionId.value == sessionId) {
            _studioState.update { state ->
                state.copy(
                    activeArtifact = artifact,
                    inspectorTab = inspectorTab ?: state.inspectorTab,
                )
            }
        }
    }

    private fun currentGenerationStatusForActiveView(): GenerationStatus {
        val sid = _activeSessionId.value
        return if (sid != null) {
            _sessionGenerationStatuses.value[sid] ?: GenerationStatus.Idle
        } else {
            if (pendingNewSessionJob?.isActive == true && pendingNewSessionToken == sessionNavigationToken) {
                _studioState.value.generationStatus
            } else {
                GenerationStatus.Idle
            }
        }
    }

    fun startNewSession() {
        sessionNavigationToken++
        _activeSessionId.value = null
        _studioState.update {
            it.copy(
                activeSessionId = null,
                activeArtifact = null,
                isInspectorSheetOpen = false,
                isCanvasFullscreen = false,
                pendingAttachmentPath = null,
                pendingAttachments = emptyList(),
                promptText = "",
                generationStatus = GenerationStatus.Idle,
            )
        }
    }

    fun selectSession(sessionId: Long) {
        sessionNavigationToken++
        _activeSessionId.value = sessionId
        val restoredStatus = _sessionGenerationStatuses.value[sessionId] ?: GenerationStatus.Idle
        _studioState.update {
            it.copy(
                activeSessionId = sessionId,
                activeArtifact = null,
                isInspectorSheetOpen = false,
                isCanvasFullscreen = false,
                generationStatus = restoredStatus,
            )
        }
        viewModelScope.launch {
            val latestArtifact = repository.getLatestArtifactForSession(sessionId)
            if (latestArtifact != null && _activeSessionId.value == sessionId) {
                _studioState.update { it.copy(activeArtifact = latestArtifact) }
            }
        }
    }

    fun deleteSession(sessionId: Long) {
        stopGenerationForSession(sessionId)
        viewModelScope.launch {
            if (_activeSessionId.value == sessionId) {
                startNewSession()
            }
            _sessionGenerationStatuses.update { it - sessionId }
            repository.deleteSession(sessionId)
        }
    }

    fun stopGeneration() {
        val sid = _activeSessionId.value
        if (sid != null) {
            stopGenerationForSession(sid)
        } else {
            if (pendingNewSessionToken == sessionNavigationToken) {
                pendingNewSessionJob?.cancel()
                pendingNewSessionJob = null
                pendingNewSessionToken = null
            }
            _studioState.update { it.copy(generationStatus = GenerationStatus.Idle) }
        }
    }

    private fun stopGenerationForSession(sessionId: Long) {
        generationJobsBySession.remove(sessionId)?.cancel()
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            repository.clearPendingGenerationTask(sessionId)
        }
        setSessionStatus(sessionId, GenerationStatus.Idle)
    }

    fun retryLastFailedPrompt() {
        val err = currentGenerationStatusForActiveView() as? GenerationStatus.Error ?: return
        submitPrompt(
            overridePrompt = err.retryPrompt,
            overrideAttachmentPath = err.retryAttachmentPath,
            overrideAttachments = err.retryAttachments,
            isRetry = true,
        )
    }

    private fun buildSanitizedChatHistory(messages: List<MessageEntity>): List<Content> {
        val merged = mutableListOf<Pair<String, StringBuilder>>()
        for (msg in messages) {
            val text = msg.content.trim()
            if (text.isEmpty() || msg.errorMessage != null) continue
            val role = if (msg.role == MessageRole.USER) "user" else "model"
            val last = merged.lastOrNull()
            if (last != null && last.first == role) {
                last.second.append("\n\n").append(text)
            } else {
                merged.add(role to StringBuilder(text))
            }
        }
        while (merged.isNotEmpty() && merged.first().first != "user") {
            merged.removeAt(0)
        }
        while (merged.isNotEmpty() && merged.last().first == "user") {
            merged.removeAt(merged.lastIndex)
        }
        return merged.map { (role, sb) ->
            content(role) { text(sb.toString()) }
        }
    }

    fun submitPrompt(
        overridePrompt: String? = null,
        overrideAttachmentPath: String? = null,
        overrideAttachments: List<AttachmentRecord>? = null,
        isRetry: Boolean = false,
    ) {
        val currentState = _studioState.value
        val prompt = (overridePrompt ?: currentState.promptText).trim()
        val attachmentPath = overrideAttachmentPath ?: currentState.pendingAttachmentPath
        val attachments = overrideAttachments ?: currentState.pendingAttachments
        if (prompt.isEmpty() && attachmentPath == null && attachments.isEmpty()) return
        val activeStatus = currentGenerationStatusForActiveView()
        if (activeStatus !is GenerationStatus.Idle &&
            activeStatus !is GenerationStatus.Error
        ) {
            return
        }

        val effectivePrompt = prompt.ifEmpty {
            if (attachments.isNotEmpty()) "Analise o(s) arquivo(s) anexado(s)." else "Analise esta imagem."
        }
        val initialStatus = if (attachments.isNotEmpty()) GenerationStatus.ReadingFiles else GenerationStatus.RecallingMemory
        val originSessionId = _activeSessionId.value
        val originNavToken = sessionNavigationToken

        _studioState.update { state ->
            state.copy(
                promptText = if (overridePrompt == null) "" else state.promptText,
                pendingAttachmentPath = if (overrideAttachmentPath == null) null else state.pendingAttachmentPath,
                pendingAttachments = if (overrideAttachments == null) emptyList() else state.pendingAttachments,
                generationStatus = initialStatus,
            )
        }
        if (originSessionId != null) {
            setSessionStatus(originSessionId, initialStatus)
        }

        val launchedJob = OmniCriaTaskCoordinator.backgroundScope.launch {
            val currentJob = coroutineContext[Job]
            val startNs = System.nanoTime()
            var sessionId = originSessionId
            var assignedSessionId: Long? = originSessionId
            var sessionDisplayTitle = effectivePrompt.take(48)
            var modelMessageId: Long? = null
            var lastStreamedText = ""
            try {
                val isNewSession = sessionId == null
                if (sessionId == null) {
                    val createdId = repository.createSession(effectivePrompt.take(48))
                    sessionId = createdId
                    assignedSessionId = createdId
                    if (pendingNewSessionJob === currentJob) {
                        pendingNewSessionJob = null
                        pendingNewSessionToken = null
                    }
                    if (currentJob != null) {
                        generationJobsBySession[createdId] = currentJob
                    }
                    sessionTitlesById[createdId] = sessionDisplayTitle
                    setSessionStatus(createdId, initialStatus)
                    if (sessionNavigationToken == originNavToken) {
                        _activeSessionId.value = createdId
                        _studioState.update { it.copy(activeSessionId = createdId, generationStatus = initialStatus) }
                    }
                } else if (currentJob != null) {
                    sessionTitlesById.putIfAbsent(sessionId, sessionDisplayTitle)
                    generationJobsBySession[sessionId] = currentJob
                }

                // Persist user message before inference (zero-copy metadata JSON for up to 1 TB files).
                // On retry, avoid duplicating the last USER message and reuse the failed empty MODEL placeholder.
                val serializedAttachments = AttachmentRecord.serializeList(attachments)

                // Durable request checkpoint before any attachment parsing or AI inference.
                // If Android kills this process, the next launch can requeue the exact same prompt.
                repository.savePendingGenerationTask(
                    sessionId = sessionId,
                    prompt = effectivePrompt,
                    attachmentPath = attachmentPath,
                    attachmentsJson = serializedAttachments,
                )
                val historyBase: List<MessageEntity> = if (isRetry) {
                    val currentMessages = repository.getMessages(sessionId)
                    val lastMsg = currentMessages.lastOrNull()
                    val secondLast = currentMessages.getOrNull(currentMessages.size - 2)
                    val userMatches: (MessageEntity?) -> Boolean = { msg ->
                        msg != null &&
                            msg.role == MessageRole.USER &&
                            msg.content == effectivePrompt &&
                            msg.attachmentPath == attachmentPath &&
                            msg.attachmentsJson == serializedAttachments
                    }
                    when {
                        lastMsg != null &&
                            lastMsg.role == MessageRole.MODEL &&
                            userMatches(secondLast) -> {
                            modelMessageId = lastMsg.id
                            repository.updateMessage(lastMsg.id, "", null)
                            currentMessages.dropLast(2)
                        }
                        userMatches(lastMsg) -> {
                            currentMessages.dropLast(1)
                        }
                        else -> {
                            repository.addUserMessage(
                                sessionId = sessionId,
                                content = effectivePrompt,
                                attachmentPath = attachmentPath,
                                attachmentsJson = serializedAttachments,
                            )
                            currentMessages
                        }
                    }
                } else {
                    repository.addUserMessage(
                        sessionId = sessionId,
                        content = effectivePrompt,
                        attachmentPath = attachmentPath,
                        attachmentsJson = serializedAttachments,
                    )
                    repository.getMessages(sessionId).dropLast(1)
                }

                val existingHistoryEntities = historyBase
                    .filter { it.content.isNotBlank() && it.errorMessage == null }
                    .takeLast(24)

                val chatHistory = buildSanitizedChatHistory(existingHistoryEntities.takeLast(18))

                val recentSummary = existingHistoryEntities.takeLast(4).joinToString(" | ") {
                    "${if (it.role == MessageRole.USER) "U" else "IA"}: ${it.content.take(120)}"
                }
                val conversationContext = existingHistoryEntities.joinToString("\n\n") { msg ->
                    val roleLabel = if (msg.role == MessageRole.USER) "Usuário" else "Assistente"
                    "$roleLabel: ${msg.content.take(1_500)}"
                }.takeLast(22_000)

                val currentCanvasArtifact = repository.getLatestCanvasArtifactForSession(sessionId)
                val latestProjectId = repository.getLatestArtifactForSession(sessionId)?.projectId
                val activeProjectSummary = latestProjectId?.let { pid ->
                    repository.getProjectById(pid)?.let { p ->
                        "${p.name} (${p.projectType}, ${p.totalFiles} arquivos)"
                    }
                }.orEmpty()

                // Stream-read bounded samples, ZIP directories, metadata hashes, or inline media (zero OOM)
                val preparedAttachments = if (attachments.isNotEmpty()) {
                    setSessionStatus(sessionId, GenerationStatus.ReadingFiles)
                    largeFileStore.prepareForInference(attachments, effectivePrompt)
                } else emptyList()

                val legacyBitmap = attachmentPath?.let { repository.loadBitmap(it) }
                val attachedBitmaps = buildList {
                    if (legacyBitmap != null) add(legacyBitmap)
                    preparedAttachments.mapNotNullTo(this) { it.bitmap }
                }
                val primaryBitmap = attachedBitmaps.firstOrNull()
                val extraBitmaps = if (attachedBitmaps.size > 1) attachedBitmaps.drop(1) else emptyList()
                val inlineParts = preparedAttachments.mapNotNull { item ->
                    val bytes = item.inlineBytes
                    val mime = item.inlineMimeType
                    if (bytes != null && !mime.isNullOrBlank()) bytes to mime else null
                }
                val filesContextBlock = preparedAttachments
                    .mapNotNull { it.textContext.takeIf(String::isNotBlank) }
                    .joinToString("\n\n---\n\n")

                if (modelMessageId == null) {
                    modelMessageId = repository.addModelPlaceholder(sessionId)
                }

                // Step 0: Real-time Safety Guardrail check (pre-input)
                val enabledConnectors = repository.getEnabledToolConnectors()
                val inputGuardrail = safetyGuardrailEngine.evaluateInput(
                    prompt = effectivePrompt,
                    hasExternalTools = enabledConnectors.isNotEmpty(),
                )
                if (inputGuardrail.verdict == GuardrailVerdict.BLOCK) {
                    repository.updateMessage(modelMessageId, inputGuardrail.safeMessage)
                    val totalMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)
                    repository.saveReasoningTrace(
                        ReasoningTraceEntity(
                            messageId = modelMessageId,
                            depthLevel = "Segurança",
                            thinkingLevelUsed = "LOCAL",
                            strategy = "Bloqueio preventivo em tempo real.",
                            toneAdaptation = "Firme, calmo e objetivo.",
                            recalledMemoriesJson = "[]",
                            reviewFindingsJson = serializeStringList(listOf(inputGuardrail.reason)),
                            improvementsJson = "[]",
                            reviewPasses = 1,
                            totalDurationMs = totalMs,
                            moeExpertsJson = "[\"Guardrails\"]",
                            affectiveState = "neutra",
                            theoryOfMindNote = "Priorizando segurança e integridade do usuário.",
                            guardrailStatus = safetyGuardrailEngine.compactLabel(inputGuardrail),
                            epistemicConfidence = 95,
                        )
                    )
                    repository.clearPendingGenerationTask(sessionId)
                    setSessionStatus(sessionId, GenerationStatus.Idle)
                    return@launch
                }

                // Step 1: Hyper-advanced long-term hybrid vector memory recall
                setSessionStatus(sessionId, GenerationStatus.RecallingMemory)
                val memoryContext = memoryEngine.recallRelevantContext(
                    query = effectivePrompt,
                    currentSessionId = sessionId,
                )

                // Step 2: Strategic zero-list planning & adaptive depth selection
                setSessionStatus(sessionId, GenerationStatus.Interpreting)
                val plan = aiEngine.planCreation(
                    userPrompt = effectivePrompt,
                    attachedBitmap = primaryBitmap,
                    hasExistingCanvas = currentCanvasArtifact != null,
                    recentSummary = recentSummary,
                    memoryContextBlock = memoryContext.formattedPromptBlock,
                    attachedFilesContext = filesContextBlock,
                    conversationContext = conversationContext,
                    activeProjectSummary = activeProjectSummary,
                )

                if (isNewSession && plan.sessionTitle.isNotBlank()) {
                    sessionDisplayTitle = plan.sessionTitle
                    sessionTitlesById[sessionId] = sessionDisplayTitle
                    repository.updateSessionTitle(sessionId, plan.sessionTitle)
                }

                // Step 2b: MoE Orchestrator + Multimodal Affective Fusion + Theory of Mind + Adaptive RL Policy
                val perceptionToneHint = Regex("""\[Tom percebido:\s*([^\]]+)\]""", RegexOption.IGNORE_CASE)
                    .find(effectivePrompt)?.groupValues?.getOrNull(1)?.trim()
                val effectiveMode = if (!plan.requiresCreation) CreationMode.TEXT else plan.mode
                val moePlan = moeOrchestrator.route(
                    prompt = effectivePrompt,
                    activeModeName = effectiveMode.name,
                    hasImages = attachedBitmaps.isNotEmpty(),
                    hasAudio = inlineParts.any { it.second.startsWith("audio/", ignoreCase = true) },
                    enabledConnectors = enabledConnectors,
                    isResearchEnabled = plan.needsDeepResearch,
                    wantsProjectOrCode = effectiveMode == CreationMode.PROJECT || effectiveMode == CreationMode.CANVAS,
                    perceptionToneHint = perceptionToneHint,
                )
                val (safeFilesContext, neutralizedFileLines) = safetyGuardrailEngine.sanitizeExternalContext(filesContextBlock)
                val policyDirective = adaptiveLearningEngine.getPolicyDirective(moePlan.domainKey)
                val extraPolicyPasses = adaptiveLearningEngine.getEffectiveExtraReviewPasses(moePlan.domainKey) +
                    if (moePlan.recommendedDepthBoost) 1 else 0

                // Never execute external webhooks/IoT silently: queue a manual confirmation dialog
                val matchedConnector = moePlan.suggestedConnector
                if (matchedConnector != null) {
                    _pendingToolProposal.value = PendingToolProposal(
                        connector = matchedConnector,
                        method = matchedConnector.httpMethod,
                        targetUrl = matchedConnector.endpointUrl,
                        payloadJson = moePlan.suggestedPayloadJson,
                        summary = moePlan.suggestedActionSummary,
                    )
                }

                setSessionStatus(sessionId, GenerationStatus.Planning(plan.depth.labelPt))

                val turnCtx = GenerationTurnContext(
                    sessionId = sessionId,
                    isNewSession = isNewSession,
                    modelMessageId = modelMessageId,
                    effectivePrompt = effectivePrompt,
                    plan = plan,
                    memoryContext = memoryContext,
                    filesContextBlock = safeFilesContext,
                    primaryBitmap = primaryBitmap,
                    extraBitmaps = extraBitmaps,
                    inlineParts = inlineParts,
                    chatHistory = chatHistory,
                    currentCanvasArtifact = currentCanvasArtifact,
                    strategyTrace = plan.strategy,
                    sessionDisplayTitle = sessionDisplayTitle,
                    onStreamedText = { partial -> lastStreamedText = partial },
                    moePlan = moePlan,
                    guardrailStatus = safetyGuardrailEngine.compactLabel(inputGuardrail) +
                        if (neutralizedFileLines > 0) " · $neutralizedFileLines trecho(s) externo(s) neutralizado(s)" else "",
                    policyDirective = policyDirective,
                    extraPolicyReviewPasses = extraPolicyPasses,
                )

                // Step 3: Execute dynamically chosen creation mode(s) in modular suspend functions
                when (effectiveMode) {
                    CreationMode.TEXT -> executeTextMode(turnCtx)
                    CreationMode.CANVAS -> executeCanvasMode(turnCtx)
                    CreationMode.PROJECT -> executeProjectMode(turnCtx)
                    CreationMode.IMAGE -> executeImageMode(turnCtx)
                    CreationMode.AUDIO -> executeAudioMode(turnCtx)
                    CreationMode.CANVAS_AND_AUDIO -> executeCanvasAndAudioMode(turnCtx)
                }
                sessionDisplayTitle = turnCtx.sessionDisplayTitle

                // Step 3b: Output safety guardrail pass (redacts leaked credentials/secrets)
                val finalMessageSnapshot = lastStreamedText
                if (finalMessageSnapshot.isNotBlank()) {
                    val outputCheck = safetyGuardrailEngine.evaluateOutput(finalMessageSnapshot)
                    if (outputCheck.verdict == GuardrailVerdict.BLOCK) {
                        repository.updateMessage(modelMessageId, outputCheck.safeMessage)
                        turnCtx.guardrailStatus = safetyGuardrailEngine.compactLabel(outputCheck)
                    } else if (outputCheck.verdict == GuardrailVerdict.WARN_SANITIZED) {
                        repository.updateMessage(modelMessageId, outputCheck.sanitizedText)
                        turnCtx.guardrailStatus = safetyGuardrailEngine.compactLabel(outputCheck)
                        turnCtx.improvements.add(outputCheck.reason)
                    }
                }

                // Persist structured reasoning, MoE, Affective/ToM, Guardrail & XAI trace
                val totalDurationMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)
                val thinkingUsed = when (plan.depth) {
                    ReasoningDepth.DIRECT -> "LOW"
                    ReasoningDepth.BALANCED -> "MEDIUM"
                    ReasoningDepth.DEEP -> "HIGH"
                }
                repository.saveReasoningTrace(
                    ReasoningTraceEntity(
                        messageId = modelMessageId,
                        depthLevel = plan.depth.labelPt,
                        thinkingLevelUsed = thinkingUsed,
                        strategy = turnCtx.strategyTrace,
                        toneAdaptation = "${plan.toneAdaptation} · Postura afetiva (${moePlan.affective.state}): ${moePlan.affective.responsePosture}",
                        recalledMemoriesJson = serializeRecalledMemories(memoryContext.items),
                        reviewFindingsJson = serializeStringList(turnCtx.reviewFindings.distinct().take(8)),
                        improvementsJson = serializeStringList(turnCtx.improvements.distinct().take(6)),
                        reviewPasses = turnCtx.reviewPasses,
                        totalDurationMs = totalDurationMs,
                        moeExpertsJson = moePlan.expertsJson(),
                        affectiveState = "${moePlan.affective.state} (${moePlan.affective.confidence}%)",
                        theoryOfMindNote = moePlan.affective.theoryOfMindNote,
                        guardrailStatus = turnCtx.guardrailStatus,
                        epistemicConfidence = plan.intentConfidence.coerceIn(0, 100),
                        syntheticNote = turnCtx.syntheticSummary,
                    )
                )

                repository.clearPendingGenerationTask(sessionId)
                setSessionStatus(sessionId, GenerationStatus.Idle)
                sessionTitlesById.remove(sessionId)
                if (_activeSessionId.value != sessionId) {
                    _events.tryEmit("Concluído em \"$sessionDisplayTitle\".")
                }
                OmniCriaTaskCoordinator.notifyTaskCompletedIfBackground(
                    title = "Concluído: $sessionDisplayTitle",
                    body = "Toque para abrir o resultado no OmniCria.",
                )

                // Step 4: Non-blocking background consolidation into long-term memory
                val currentSessionId = sessionId
                OmniCriaTaskCoordinator.backgroundScope.launch {
                    consolidateSessionMemory(currentSessionId)
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Generation timed out", e)
                val msg = "A geração excedeu o tempo limite. Tente novamente."
                if (modelMessageId != null) {
                    repository.updateMessage(modelMessageId, lastStreamedText, msg)
                }
                val finalSid = assignedSessionId
                if (finalSid != null) {
                    repository.clearPendingGenerationTask(finalSid)
                    setSessionStatus(
                        finalSid,
                        GenerationStatus.Error(msg, effectivePrompt, attachmentPath, attachments),
                    )
                    if (_activeSessionId.value != finalSid) {
                        _events.tryEmit("Não foi possível concluir em \"$sessionDisplayTitle\".")
                    }
                    OmniCriaTaskCoordinator.notifyTaskCompletedIfBackground(
                        title = "Tempo esgotado: $sessionDisplayTitle",
                        body = msg,
                    )
                } else if (sessionNavigationToken == originNavToken) {
                    _studioState.update {
                        it.copy(
                            generationStatus = GenerationStatus.Error(
                                msg,
                                effectivePrompt,
                                attachmentPath,
                                attachments,
                            )
                        )
                    }
                }
            } catch (e: CancellationException) {
                withContext(NonCancellable) {
                    val mid = modelMessageId
                    if (mid != null) {
                        if (lastStreamedText.isNotBlank()) {
                            repository.updateMessage(mid, lastStreamedText)
                        } else if (repository.getArtifactsForMessage(mid).isEmpty()) {
                            repository.updateMessage(mid, "Geração interrompida.")
                        }
                    }
                    val finalSid = assignedSessionId
                    if (finalSid != null) {
                        repository.clearPendingGenerationTask(finalSid)
                        setSessionStatus(finalSid, GenerationStatus.Idle)
                    } else if (sessionNavigationToken == originNavToken) {
                        _studioState.update { it.copy(generationStatus = GenerationStatus.Idle) }
                    }
                }
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Generation failed", e)
                val msg = ResilientAiErrors.toUserFriendlyError(
                    e = e,
                    usingCustomApi = aiProviderPrefs.currentConfig().isCustomActive,
                )
                if (modelMessageId != null) {
                    repository.updateMessage(modelMessageId, lastStreamedText, msg)
                }
                val finalSid = assignedSessionId
                if (finalSid != null) {
                    repository.clearPendingGenerationTask(finalSid)
                    setSessionStatus(
                        finalSid,
                        GenerationStatus.Error(msg, effectivePrompt, attachmentPath, attachments),
                    )
                    if (_activeSessionId.value != finalSid) {
                        _events.tryEmit("Não foi possível concluir em \"$sessionDisplayTitle\".")
                    }
                    OmniCriaTaskCoordinator.notifyTaskCompletedIfBackground(
                        title = "Erro em: $sessionDisplayTitle",
                        body = msg,
                    )
                } else if (sessionNavigationToken == originNavToken) {
                    _studioState.update {
                        it.copy(
                            generationStatus = GenerationStatus.Error(
                                msg,
                                effectivePrompt,
                                attachmentPath,
                                attachments,
                            )
                        )
                    }
                }
            } finally {
                val finalSid = assignedSessionId
                if (finalSid != null && generationJobsBySession[finalSid] === currentJob) {
                    generationJobsBySession.remove(finalSid)
                }
                if (pendingNewSessionJob === currentJob) {
                    pendingNewSessionJob = null
                    pendingNewSessionToken = null
                }
            }
        }
        if (originSessionId == null && launchedJob.isActive && !generationJobsBySession.containsValue(launchedJob)) {
            pendingNewSessionJob = launchedJob
            pendingNewSessionToken = originNavToken
        }
    }

    private class GenerationTurnContext(
        val sessionId: Long,
        val isNewSession: Boolean,
        val modelMessageId: Long,
        val effectivePrompt: String,
        val plan: DynamicPlan,
        val memoryContext: RecalledMemoryContext,
        val filesContextBlock: String,
        val primaryBitmap: Bitmap?,
        val extraBitmaps: List<Bitmap>,
        val inlineParts: List<Pair<ByteArray, String>>,
        val chatHistory: List<Content>,
        val currentCanvasArtifact: ArtifactEntity?,
        var strategyTrace: String,
        var sessionDisplayTitle: String,
        val onStreamedText: (String) -> Unit,
        val reviewFindings: MutableList<String> = mutableListOf(),
        val improvements: MutableList<String> = mutableListOf(),
        var reviewPasses: Int = 0,
        var lastPersistedAtMs: Long = 0L,
        var lastPersistedLen: Int = 0,
        var lastUiEmitAtMs: Long = 0L,
        var lastProgressEmitAtMs: Long = 0L,
        var researchDossierBlock: String = "",
        var researchSourcesCount: Int = 0,
        var sentinelContract: SentinelProductContract? = null,
        var sentinelBlockingRemaining: List<SentinelFinding> = emptyList(),
        var sentinelWarnings: List<SentinelFinding> = emptyList(),
        var sentinelAutoFixedCount: Int = 0,
        val moePlan: MoeDispatchPlan? = null,
        var guardrailStatus: String = "Seguro",
        val policyDirective: String = "",
        val extraPolicyReviewPasses: Int = 0,
        var syntheticSummary: String = "",
    ) {
        val effectiveDirective: String
            get() = plan.synthesizedDirective.ifBlank { effectivePrompt }
    }

    private suspend fun emitStreamDelta(ctx: GenerationTurnContext, partial: String) {
        ctx.onStreamedText(partial)
        val now = System.currentTimeMillis()
        val isFirstUiEmit = ctx.lastUiEmitAtMs == 0L
        if (isFirstUiEmit || now - ctx.lastUiEmitAtMs >= 90L) {
            ctx.lastUiEmitAtMs = now
            setSessionStatus(
                ctx.sessionId,
                GenerationStatus.StreamingText(
                    messageId = ctx.modelMessageId,
                    text = partial,
                ),
                updateCoordinator = isFirstUiEmit,
            )
        }
        if (now - ctx.lastPersistedAtMs >= 900L || partial.length - ctx.lastPersistedLen >= 600) {
            ctx.lastPersistedAtMs = now
            ctx.lastPersistedLen = partial.length
            repository.updateMessage(ctx.modelMessageId, partial)
        }
    }

    private fun emitProgressThrottled(ctx: GenerationTurnContext, status: GenerationStatus) {
        val now = System.currentTimeMillis()
        if (now - ctx.lastProgressEmitAtMs < 250L) return
        ctx.lastProgressEmitAtMs = now
        setSessionStatus(ctx.sessionId, status, updateCoordinator = false)
    }

    private suspend fun maybeRunDeepResearch(ctx: GenerationTurnContext) {
        if (!ctx.plan.needsDeepResearch || ctx.researchDossierBlock.isNotBlank()) return
        val goal = ctx.plan.researchGoal.ifBlank { ctx.effectiveDirective }
        try {
            val report = deepResearchEngine.conductDeepResearch(
                goal = goal,
                targetSites = 100,
                onProgress = { progress ->
                    setSessionStatus(
                        ctx.sessionId,
                        GenerationStatus.Researching(
                            phaseLabel = progress.phaseLabel,
                            sitesVisited = progress.sitesVisited,
                            targetSites = progress.targetSites,
                            uniqueDomains = progress.uniqueDomains,
                        ),
                    )
                },
            )
            if (report.totalSourcesCount > 0) {
                val (safeDossier, neutralizedResearchLines) = safetyGuardrailEngine.sanitizeExternalContext(report.toPromptBlock())
                ctx.researchDossierBlock = safeDossier
                ctx.researchSourcesCount = report.totalSourcesCount
                ctx.improvements.add(
                    "Pesquisa profunda concluída em ${report.totalSourcesCount} fontes reais (${report.uniqueDomainsCount} domínios)."
                )
                if (neutralizedResearchLines > 0) {
                    ctx.improvements.add("Guardrail neutralizou $neutralizedResearchLines instrução(ões) suspeita(s) em páginas externas.")
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Deep research skipped due to error; proceeding with available knowledge", e)
        }
    }

    private suspend fun executeTextMode(ctx: GenerationTurnContext) {
        maybeRunDeepResearch(ctx)

        var preReasoningNotes = ""
        if (ctx.researchDossierBlock.isNotBlank() || ctx.plan.depth == ReasoningDepth.DEEP) {
            setSessionStatus(
                ctx.sessionId,
                GenerationStatus.Planning("Raciocinando em profundidade antes de responder…"),
            )
            preReasoningNotes = try {
                aiEngine.deepReasonBeforeAnswer(
                    userPrompt = ctx.effectiveDirective,
                    pragmaticIntent = ctx.plan.pragmaticIntent,
                    memoryContextBlock = ctx.memoryContext.formattedPromptBlock,
                    attachedFilesContext = ctx.filesContextBlock,
                    researchDossierBlock = ctx.researchDossierBlock,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Pre-answer deep reasoning skipped", e)
                ""
            }
            if (preReasoningNotes.isNotBlank()) {
                ctx.improvements.add("Raciocínio profundo multi-ângulo aplicado antes da redação.")
            }
        }

        var sentinelDiagnosisBlock = ""
        if (sentinelCodeGuardian.looksLikeDebuggingPrompt(ctx.effectivePrompt)) {
            setSessionStatus(
                ctx.sessionId,
                GenerationStatus.Planning("Sentinel: diagnosticando causa raiz com múltiplas hipóteses…"),
            )
            val diagnosis = try {
                sentinelCodeGuardian.diagnoseRootCause(
                    errorReport = ctx.effectivePrompt,
                    relevantCodeContext = ctx.filesContextBlock,
                    userPrompt = ctx.effectiveDirective,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Text-mode root-cause diagnosis skipped", e)
                null
            }
            sentinelDiagnosisBlock = diagnosis?.toPromptBlock().orEmpty()
            if (sentinelDiagnosisBlock.isNotBlank()) {
                ctx.improvements.add("Sentinel aplicou diagnóstico multi-hipótese antes de corrigir.")
            }
        }

        val liveBundle = try {
            liveDataHub.gatherRelevantLiveContext(ctx.effectivePrompt)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "LiveDataHub fetch skipped", e)
            com.example.ai.LiveContextBundle()
        }

        val enrichedMemoryBlock = buildString {
            append(ctx.memoryContext.formattedPromptBlock)
            if (liveBundle.promptBlock.isNotBlank()) {
                appendLine()
                appendLine()
                append(liveBundle.promptBlock)
            }
            val moeBlock = ctx.moePlan?.let { moeOrchestrator.formatContextBlock(it) }.orEmpty()
            if (moeBlock.isNotBlank()) {
                appendLine()
                appendLine()
                append(moeBlock)
            }
            if (ctx.policyDirective.isNotBlank()) {
                appendLine()
                appendLine()
                append(ctx.policyDirective)
            }
        }.trim()

        var currentDraft = aiEngine.streamTextReply(
            history = ctx.chatHistory,
            userPrompt = ctx.effectivePrompt,
            attachedBitmap = ctx.primaryBitmap,
            depth = ctx.plan.depth,
            strategy = ctx.plan.strategy,
            toneAdaptation = ctx.plan.toneAdaptation,
            memoryContextBlock = enrichedMemoryBlock,
            attachedFilesContext = ctx.filesContextBlock,
            extraBitmaps = ctx.extraBitmaps,
            inlineParts = ctx.inlineParts,
            pragmaticIntent = ctx.plan.pragmaticIntent,
            researchDossierBlock = ctx.researchDossierBlock,
            preReasoningNotes = preReasoningNotes,
            isExplainingProject = ctx.plan.isExplainingProject,
            sentinelDiagnosisBlock = sentinelDiagnosisBlock,
            onDelta = { partial -> emitStreamDelta(ctx, partial) },
        )
        ctx.onStreamedText(currentDraft)
        repository.updateMessage(ctx.modelMessageId, currentDraft)

        val maxPasses = (ctx.plan.depth.maxReviewPasses + ctx.extraPolicyReviewPasses).coerceAtMost(7)
        for (pass in 1..maxPasses) {
            setSessionStatus(ctx.sessionId, GenerationStatus.Reviewing(pass, maxPasses))
            val critique = try {
                aiEngine.reviewDraft(
                    userPrompt = ctx.effectivePrompt,
                    draft = currentDraft,
                    modality = ArtifactType.TEXT,
                    memoryContextBlock = ctx.memoryContext.formattedPromptBlock,
                    toneAdaptation = ctx.plan.toneAdaptation,
                    passNumber = pass,
                    attachedFilesContext = ctx.filesContextBlock,
                    researchDossierBlock = ctx.researchDossierBlock,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Self-review pass $pass skipped due to error", e)
                break
            }
            ctx.reviewPasses++
            ctx.reviewFindings.addAll(critique.findings)

            val shouldRefine = (critique.needsRevision ||
                (ctx.plan.depth == ReasoningDepth.DEEP && critique.qualityScore < 9)) &&
                critique.revisionInstructions.isNotBlank()

            if (shouldRefine) {
                setSessionStatus(ctx.sessionId, GenerationStatus.Refining)
                val refined = try {
                    aiEngine.refineTextDraft(
                        userPrompt = ctx.effectivePrompt,
                        currentDraft = currentDraft,
                        revisionInstructions = critique.revisionInstructions,
                        toneAdaptation = ctx.plan.toneAdaptation,
                        memoryContextBlock = ctx.memoryContext.formattedPromptBlock,
                        depth = ctx.plan.depth,
                        researchDossierBlock = ctx.researchDossierBlock,
                        onDelta = { partial -> emitStreamDelta(ctx, partial) },
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Refinement pass $pass failed, keeping current draft", e)
                    currentDraft
                }
                if (refined != currentDraft) {
                    currentDraft = refined
                    ctx.onStreamedText(currentDraft)
                    repository.updateMessage(ctx.modelMessageId, currentDraft)
                    ctx.improvements.add(
                        critique.summaryImprovement.ifBlank {
                            "Refinamento aplicado na autorrevisão #$pass."
                        }
                    )
                } else {
                    break
                }
            } else {
                if (critique.summaryImprovement.isNotBlank()) {
                    ctx.improvements.add(critique.summaryImprovement)
                }
                break
            }
        }
        // Escudo Sentinel deterministic check + active-learning review card for code replies
        val codeBlocks = sentinelCodeGuardian.extractFencedCodeBlocks(currentDraft)
        if (codeBlocks.isNotEmpty() && !ctx.plan.isExplainingProject) {
            val initialBlocking = codeBlocks.flatMap { (name, code) ->
                sentinelCodeGuardian.scanSingleSnippet(name, code).blockingFindings
            }
            var blockFindings = initialBlocking
            var warnFindings = codeBlocks.flatMap { (name, code) ->
                sentinelCodeGuardian.scanSingleSnippet(name, code).warnings
            }
            var fixedHere = 0
            if (blockFindings.isNotEmpty()) {
                setSessionStatus(ctx.sessionId, GenerationStatus.Refining)
                val fixInstructions = buildString {
                    appendLine("Corrija obrigatoriamente estes problemas sem inventar recursos extras:")
                    blockFindings.forEach { appendLine("- ${it.toCompactLine()} | ${it.fixGuidance}") }
                }
                val healed = try {
                    aiEngine.refineTextDraft(
                        userPrompt = ctx.effectivePrompt,
                        currentDraft = currentDraft,
                        revisionInstructions = fixInstructions,
                        toneAdaptation = ctx.plan.toneAdaptation,
                        memoryContextBlock = ctx.memoryContext.formattedPromptBlock,
                        depth = ctx.plan.depth,
                        researchDossierBlock = ctx.researchDossierBlock,
                        onDelta = { partial -> emitStreamDelta(ctx, partial) },
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Sentinel text self-heal skipped", e)
                    currentDraft
                }
                if (healed != currentDraft) {
                    currentDraft = healed
                    val reBlocks = sentinelCodeGuardian.extractFencedCodeBlocks(currentDraft)
                    blockFindings = reBlocks.flatMap { (name, code) ->
                        sentinelCodeGuardian.scanSingleSnippet(name, code).blockingFindings
                    }
                    warnFindings = reBlocks.flatMap { (name, code) ->
                        sentinelCodeGuardian.scanSingleSnippet(name, code).warnings
                    }
                    fixedHere = (initialBlocking.size - blockFindings.size).coerceAtLeast(0)
                    ctx.sentinelAutoFixedCount += fixedHere
                    ctx.improvements.add("Escudo Sentinel corrigiu falha(s) antes da entrega.")
                }
            }
            currentDraft += sentinelCodeGuardian.buildActiveReviewCard(
                contract = null,
                blockingRemaining = blockFindings,
                warnings = warnFindings,
                filesChecked = codeBlocks.size,
                blockingAutoFixed = fixedHere,
            )
        }
        // Deterministic cognitive integrity gate: strip fabricated citations/sycophancy & block fake execution claims
        val hadCodeCard = codeBlocks.isNotEmpty() && !ctx.plan.isExplainingProject
        var integrityReport = com.example.ai.CognitiveIntegrityGuard.auditAndSanitize(
            reply = currentDraft,
            researchDossierBlock = ctx.researchDossierBlock,
            hasExecutionOccurred = false,
            stripOpener = true,
        )
        currentDraft = integrityReport.cleanedText
        if (integrityReport.requiresRevision) {
            setSessionStatus(ctx.sessionId, GenerationStatus.Refining)
            val integrityInstructions = integrityReport.issues.joinToString("\n") {
                "- ${it.message} Correção: ${it.fixGuidance}"
            }
            val repaired = try {
                aiEngine.refineTextDraft(
                    userPrompt = ctx.effectivePrompt,
                    currentDraft = currentDraft,
                    revisionInstructions = integrityInstructions,
                    toneAdaptation = ctx.plan.toneAdaptation,
                    memoryContextBlock = ctx.memoryContext.formattedPromptBlock,
                    depth = ctx.plan.depth,
                    researchDossierBlock = ctx.researchDossierBlock,
                    onDelta = { partial -> emitStreamDelta(ctx, partial) },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Cognitive integrity refinement skipped", e)
                currentDraft
            }
            if (repaired != currentDraft) {
                integrityReport = com.example.ai.CognitiveIntegrityGuard.auditAndSanitize(
                    reply = repaired,
                    researchDossierBlock = ctx.researchDossierBlock,
                    hasExecutionOccurred = false,
                    stripOpener = true,
                )
                currentDraft = integrityReport.cleanedText
                ctx.improvements.add("Auditoria cognitiva corrigiu excesso de certeza, bajulação ou alegação não verificada.")
            }
        }
        if (integrityReport.strippedUnverifiedUrls > 0) {
            ctx.improvements.add("${integrityReport.strippedUnverifiedUrls} link(s) não confirmado(s) removido(s) automaticamente.")
        }
        currentDraft += com.example.ai.CognitiveIntegrityGuard.buildEpistemicCheckNote(
            isDeepOrExplanatory = ctx.plan.depth == ReasoningDepth.DEEP || ctx.plan.isExplainingProject,
            hadResearchDossier = ctx.researchDossierBlock.isNotBlank(),
            strippedUnverifiedUrls = integrityReport.strippedUnverifiedUrls,
            hadCodeReviewCard = hadCodeCard,
        )
        if (ctx.moePlan?.runSyntheticCheck == true || ctx.plan.depth == ReasoningDepth.DEEP) {
            val simReport = adaptiveLearningEngine.simulateResponseChecks(
                prompt = ctx.effectivePrompt,
                responseText = currentDraft,
                messageId = ctx.modelMessageId,
                hasResearchDossier = ctx.researchDossierBlock.isNotBlank(),
            )
            ctx.syntheticSummary = simReport.summary
            ctx.improvements.add(simReport.summary)
        }
        val verifiedCardBlocks = buildVerifiedLiveCardBlocks(liveBundle.liveCards, liveBundle.mapPlaces)
        if (verifiedCardBlocks.isNotBlank()) {
            currentDraft = "$currentDraft\n\n$verifiedCardBlocks"
            ctx.improvements.add("Dados reais verificados em APIs públicas anexados em cartões interativos.")
        }
        ctx.onStreamedText(currentDraft)
        repository.updateMessage(ctx.modelMessageId, currentDraft)
    }

    private fun buildVerifiedLiveCardBlocks(
        liveCards: List<LiveCardSnapshot>,
        mapPlaces: List<MapPlaceSnapshot>,
    ): String = buildString {
        liveCards.forEach { card ->
            val metricsArr = JSONArray().apply {
                card.metrics.forEach { m ->
                    put(
                        JSONObject()
                            .put("label", m.label)
                            .put("value", m.value)
                            .put("delta", m.delta)
                    )
                }
            }
            val obj = JSONObject()
                .put("category", card.category)
                .put("title", card.title)
                .put("subtitle", card.subtitle)
                .put("primaryValue", card.primaryValue)
                .put("source", card.source)
                .put("sourceUrl", card.sourceUrl)
                .put("metrics", metricsArr)
            appendLine("```live")
            appendLine(obj.toString())
            appendLine("```")
            appendLine()
        }
        mapPlaces.take(2).forEach { place ->
            val obj = JSONObject()
                .put("title", place.title)
                .put("address", place.address)
                .put("category", place.category)
                .put("lat", place.latitude)
                .put("lon", place.longitude)
            appendLine("```map")
            appendLine(obj.toString())
            appendLine("```")
            appendLine()
        }
    }.trim()

    private suspend fun buildAndRefineCanvasHtml(ctx: GenerationTurnContext): Pair<String, String> {
        maybeRunDeepResearch(ctx)
        setSessionStatus(
            ctx.sessionId,
            GenerationStatus.BuildingCanvas(
                title = ctx.plan.artifactTitle,
                generatedChars = 0,
                phaseLabel = "Projetando visão e sistemas avançados…",
            ),
        )
        val vision = try {
            productionDirector.expandVision(
                userPrompt = ctx.effectiveDirective,
                targetKind = ProductionTargetKind.LIVE_CANVAS,
                memoryContext = ctx.memoryContext.formattedPromptBlock,
                attachedFilesContext = ctx.filesContextBlock,
                hasExistingArtifact = ctx.currentCanvasArtifact != null,
                designHint = ctx.plan.mediaPrompt,
                researchDossierBlock = ctx.researchDossierBlock,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Director vision expansion skipped for Canvas", e)
            null
        }
        val canvasTitle = vision?.elevatedTitle?.ifBlank { ctx.plan.artifactTitle } ?: ctx.plan.artifactTitle
        val visionBlock = vision?.toPromptBlock().orEmpty()
        if (vision != null && vision.northStarVision.isNotBlank()) {
            ctx.strategyTrace = vision.toCompactSummary()
            ctx.improvements.add("Visão flagship planejada: ${vision.elevatedTitle}")
        }

        setSessionStatus(
            ctx.sessionId,
            GenerationStatus.BuildingCanvas(
                title = canvasTitle,
                generatedChars = 0,
                phaseLabel = "Sentinel: mapeando regras de negócio e suposições…",
            ),
        )
        ctx.sentinelContract = try {
            sentinelCodeGuardian.buildProductContract(
                userPrompt = ctx.effectiveDirective,
                targetKind = "Experiência interativa HTML5 no Canvas",
                existingSummary = ctx.currentCanvasArtifact?.title.orEmpty(),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Sentinel contract skipped for Canvas", e)
            null
        }
        val sentinelContractBlock = ctx.sentinelContract?.toPromptBlock().orEmpty()

        setSessionStatus(
            ctx.sessionId,
            GenerationStatus.BuildingCanvas(
                title = canvasTitle,
                generatedChars = 0,
                phaseLabel = "Construindo primeira versão completa…",
            ),
        )
        var currentHtml = aiEngine.generateCanvasHtml(
            userPrompt = ctx.effectiveDirective,
            designIntent = ctx.plan.mediaPrompt,
            existingHtml = ctx.currentCanvasArtifact?.sourceCode,
            revisionInstructions = null,
            attachedBitmap = ctx.primaryBitmap,
            attachedFilesContext = ctx.filesContextBlock,
            extraBitmaps = ctx.extraBitmaps,
            productionVisionBlock = visionBlock,
            researchDossierBlock = ctx.researchDossierBlock,
            sentinelContractBlock = sentinelContractBlock,
            onProgressChars = { count ->
                emitProgressThrottled(
                    ctx,
                    GenerationStatus.BuildingCanvas(
                        title = canvasTitle,
                        generatedChars = count,
                        phaseLabel = "Construindo primeira versão completa…",
                    ),
                )
            },
        )

        setSessionStatus(
            ctx.sessionId,
            GenerationStatus.BuildingCanvas(
                title = canvasTitle,
                generatedChars = currentHtml.length,
                phaseLabel = "Aprofundando mecânicas, direção de arte e acabamento…",
            ),
        )
        val deepenedHtml = try {
            aiEngine.deepenCanvasCraft(
                userPrompt = ctx.effectiveDirective,
                currentHtml = currentHtml,
                productionVisionBlock = visionBlock,
                onProgressChars = { count ->
                    emitProgressThrottled(
                        ctx,
                        GenerationStatus.BuildingCanvas(
                            title = canvasTitle,
                            generatedChars = count,
                            phaseLabel = "Aprofundando mecânicas, direção de arte e acabamento…",
                        ),
                    )
                },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Canvas deepening pass skipped", e)
            currentHtml
        }
        if (deepenedHtml != currentHtml) {
            currentHtml = deepenedHtml
            ctx.improvements.add("Aprofundamento de sistemas, visual e áudio aplicado.")
        }

        val maxPasses = 7
        var staticPassUsed = 0
        for (pass in 1..maxPasses) {
            val sentinelCanvasScan = sentinelCodeGuardian.scanSingleSnippet("index.html", currentHtml)
            val staticCanvasIssues = (aiEngine.validateCanvasHtml(currentHtml) +
                sentinelCanvasScan.blockingFindings.map { "${it.toCompactLine()} | ${it.fixGuidance}" }).distinct()
            if (staticCanvasIssues.isNotEmpty() && staticPassUsed < 3) {
                staticPassUsed++
                val diagnosisBlock = if (staticPassUsed >= 2) {
                    runCatching {
                        sentinelCodeGuardian.diagnoseRootCause(
                            errorReport = staticCanvasIssues.joinToString("\n"),
                            relevantCodeContext = currentHtml.take(14_000),
                            userPrompt = ctx.effectiveDirective,
                        ).toPromptBlock()
                    }.onFailure { if (it is CancellationException) throw it }.getOrDefault("")
                } else ""
                setSessionStatus(
                    ctx.sessionId,
                    GenerationStatus.BuildingCanvas(
                        title = canvasTitle,
                        generatedChars = currentHtml.length,
                        phaseLabel = "Sentinel: depurando causa raiz e corrigindo ${staticCanvasIssues.size} bloqueio(s)…",
                    ),
                )
                val repairedHtml = try {
                    aiEngine.repairCanvasIssues(
                        userPrompt = ctx.effectiveDirective,
                        currentHtml = currentHtml,
                        issuesReport = staticCanvasIssues.joinToString("\n") { "- $it" },
                        rootCauseDiagnosisBlock = diagnosisBlock,
                        onProgressChars = { count ->
                            emitProgressThrottled(
                                ctx,
                                GenerationStatus.BuildingCanvas(
                                    title = canvasTitle,
                                    generatedChars = count,
                                    phaseLabel = "Verificação #$pass: corrigindo problemas técnicos…",
                                ),
                            )
                        },
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Canvas static self-repair skipped on pass $pass", e)
                    currentHtml
                }
                if (repairedHtml != currentHtml) {
                    currentHtml = repairedHtml
                    ctx.reviewFindings.addAll(staticCanvasIssues)
                    ctx.improvements.add("Verificação Sentinel #$pass corrigiu ${staticCanvasIssues.size} alerta(s).")
                }
            }

            setSessionStatus(ctx.sessionId, GenerationStatus.Reviewing(pass, maxPasses))
            val critique = try {
                aiEngine.reviewDraft(
                    userPrompt = ctx.effectiveDirective,
                    draft = currentHtml,
                    modality = "HTML5 WEB/APP/CANVAS",
                    memoryContextBlock = ctx.memoryContext.formattedPromptBlock,
                    toneAdaptation = ctx.plan.toneAdaptation,
                    passNumber = pass,
                    attachedFilesContext = ctx.filesContextBlock,
                    productionVisionBlock = visionBlock,
                    researchDossierBlock = ctx.researchDossierBlock,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Canvas review pass $pass skipped", e)
                break
            }
            ctx.reviewPasses++
            ctx.reviewFindings.addAll(critique.findings)

            val sentinelAfterReview = sentinelCodeGuardian.scanSingleSnippet("index.html", currentHtml)
            val remainingStaticAfterReview = (aiEngine.validateCanvasHtml(currentHtml) +
                sentinelAfterReview.blockingFindings.map { it.toCompactLine() }).distinct()
            val isCertifiedClean = remainingStaticAfterReview.isEmpty() &&
                !sentinelAfterReview.hasBlocking &&
                !critique.needsRevision &&
                critique.qualityScore >= 9

            if (isCertifiedClean) {
                if (critique.summaryImprovement.isNotBlank()) {
                    ctx.improvements.add(critique.summaryImprovement)
                } else {
                    ctx.improvements.add("Verificação final aprovada sem bloqueios críticos (nota ${critique.qualityScore}/10).")
                }
                break
            }

            val combinedInstructions = buildString {
                if (remainingStaticAfterReview.isNotEmpty()) {
                    appendLine("Erros técnicos estáticos obrigatórios de corrigir:")
                    remainingStaticAfterReview.forEach { appendLine("- $it") }
                    appendLine()
                }
                if (critique.revisionInstructions.isNotBlank()) {
                    append(critique.revisionInstructions)
                } else if (critique.findings.isNotEmpty()) {
                    appendLine("Corrija todos os pontos encontrados:")
                    critique.findings.forEach { appendLine("- $it") }
                }
            }.trim()

            if (combinedInstructions.isNotBlank()) {
                setSessionStatus(ctx.sessionId, GenerationStatus.Refining)
                val refinedHtml = try {
                    aiEngine.generateCanvasHtml(
                        userPrompt = ctx.effectiveDirective,
                        designIntent = ctx.plan.mediaPrompt,
                        existingHtml = currentHtml,
                        revisionInstructions = combinedInstructions,
                        attachedBitmap = ctx.primaryBitmap,
                        attachedFilesContext = ctx.filesContextBlock,
                        extraBitmaps = ctx.extraBitmaps,
                        productionVisionBlock = visionBlock,
                        researchDossierBlock = ctx.researchDossierBlock,
                        onProgressChars = { count ->
                            emitProgressThrottled(
                                ctx,
                                GenerationStatus.BuildingCanvas(
                                    title = "$canvasTitle (verificação #$pass)",
                                    generatedChars = count,
                                    phaseLabel = "Corrigindo e refinando até ficar impecável…",
                                ),
                            )
                        },
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Canvas refinement pass $pass failed", e)
                    currentHtml
                }
                if (refinedHtml != currentHtml) {
                    currentHtml = refinedHtml
                    ctx.improvements.add(
                        critique.summaryImprovement.ifBlank {
                            "Refinamento aplicado na verificação #$pass."
                        }
                    )
                } else {
                    break
                }
            } else {
                break
            }
        }
        val finalCanvasScan = sentinelCodeGuardian.scanSingleSnippet("index.html", currentHtml)
        ctx.sentinelBlockingRemaining = finalCanvasScan.blockingFindings
        ctx.sentinelWarnings = finalCanvasScan.warnings
        return canvasTitle to currentHtml
    }

    private suspend fun executeCanvasMode(ctx: GenerationTurnContext) {
        val (canvasTitle, currentHtml) = buildAndRefineCanvasHtml(ctx)
        val artifact = repository.saveArtifact(
            sessionId = ctx.sessionId,
            messageId = ctx.modelMessageId,
            type = ArtifactType.CANVAS,
            title = canvasTitle,
            sourceCode = currentHtml,
        )
        val baseSummary = if (ctx.sentinelBlockingRemaining.isEmpty()) {
            "Prontinho, sem pressa e sem stress: subi a experiência interativa **$canvasTitle** no Canvas. Só tocar pra testar, fuçar o código ou pedir a próxima loucura."
        } else {
            "Subi **$canvasTitle** no Canvas como **entrega parcial**: o Escudo Sentinel ainda encontrou ponto(s) para ajustar antes de considerar 100% liberado."
        }
        val summary = baseSummary + sentinelCodeGuardian.buildActiveReviewCard(
            contract = ctx.sentinelContract,
            blockingRemaining = ctx.sentinelBlockingRemaining,
            warnings = ctx.sentinelWarnings,
            filesChecked = 1,
            blockingAutoFixed = ctx.sentinelAutoFixedCount,
        )
        repository.updateMessage(ctx.modelMessageId, summary)
        setActiveArtifactIfViewing(ctx.sessionId, artifact, InspectorTab.LIVE)
    }

    private suspend fun executeCanvasAndAudioMode(ctx: GenerationTurnContext) {
        val (canvasTitle, currentHtml) = buildAndRefineCanvasHtml(ctx)
        val canvasArtifact = repository.saveArtifact(
            sessionId = ctx.sessionId,
            messageId = ctx.modelMessageId,
            type = ArtifactType.CANVAS,
            title = canvasTitle,
            sourceCode = currentHtml,
        )
        setActiveArtifactIfViewing(ctx.sessionId, canvasArtifact, InspectorTab.LIVE)

        var audioNotice = ""
        val script = ctx.plan.narrationScript.trim()
        if (script.isNotEmpty()) {
            setSessionStatus(ctx.sessionId, GenerationStatus.SynthesizingAudio(ctx.plan.artifactTitle))
            try {
                val synthesized = aiEngine.synthesizeAudio(
                    scriptText = script,
                    voiceSettings = voicePreferences.currentSettings(),
                )
                val audioPath = repository.saveGeneratedAudio(
                    bytes = synthesized.bytes,
                    mimeType = synthesized.mimeType,
                )
                repository.saveArtifact(
                    sessionId = ctx.sessionId,
                    messageId = ctx.modelMessageId,
                    type = ArtifactType.AUDIO,
                    title = "Narração · ${ctx.plan.artifactTitle}",
                    filePath = audioPath,
                    transcript = script,
                )
                audioNotice = " A narração em áudio acompanha a cena logo abaixo."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Companion audio synthesis failed", e)
                audioNotice = "\n\n*(Aviso: não foi possível gerar a narração em áudio: ${e.localizedMessage ?: "erro desconhecido"}.)*"
            }
        }
        val summary = "Criei a cena interativa **${ctx.plan.artifactTitle}** no Canvas.$audioNotice" +
            sentinelCodeGuardian.buildActiveReviewCard(
                contract = ctx.sentinelContract,
                blockingRemaining = ctx.sentinelBlockingRemaining,
                warnings = ctx.sentinelWarnings,
            )
        repository.updateMessage(ctx.modelMessageId, summary)
    }

    private suspend fun executeImageMode(ctx: GenerationTurnContext) {
        var effectiveImagePrompt = ctx.plan.mediaPrompt
        if (ctx.plan.depth.maxReviewPasses > 0) {
            setSessionStatus(ctx.sessionId, GenerationStatus.Reviewing(1, 1))
            try {
                val critique = aiEngine.reviewDraft(
                    userPrompt = ctx.effectivePrompt,
                    draft = effectiveImagePrompt,
                    modality = "PROMPT DE IMAGEM",
                    memoryContextBlock = ctx.memoryContext.formattedPromptBlock,
                    toneAdaptation = ctx.plan.toneAdaptation,
                    passNumber = 1,
                )
                ctx.reviewPasses++
                ctx.reviewFindings.addAll(critique.findings)
                if (critique.needsRevision && critique.revisionInstructions.isNotBlank()) {
                    effectiveImagePrompt = "$effectiveImagePrompt. ${critique.revisionInstructions.trim()}"
                    ctx.improvements.add(
                        critique.summaryImprovement.ifBlank {
                            "Direção visual refinada antes da síntese."
                        }
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Image prompt review skipped", e)
            }
        }
        setSessionStatus(ctx.sessionId, GenerationStatus.SynthesizingImage(ctx.plan.artifactTitle))
        val refBitmap = if (ctx.plan.editAttachedImage) ctx.primaryBitmap else null
        val generatedBitmap = aiEngine.generateImage(
            prompt = effectiveImagePrompt,
            referenceBitmap = refBitmap,
            fallbackPrompt = ctx.effectiveDirective,
        )
        val imagePath = repository.saveGeneratedImage(generatedBitmap)
        val artifact = repository.saveArtifact(
            sessionId = ctx.sessionId,
            messageId = ctx.modelMessageId,
            type = ArtifactType.IMAGE,
            title = ctx.plan.artifactTitle,
            filePath = imagePath,
        )
        val summary = "Tá na mão: a arte **${ctx.plan.artifactTitle}**, feita do zero e na maior calma do mundo."
        repository.updateMessage(ctx.modelMessageId, summary)
        setActiveArtifactIfViewing(ctx.sessionId, artifact)
    }

    private suspend fun executeAudioMode(ctx: GenerationTurnContext) {
        var script = ctx.plan.narrationScript.ifBlank { ctx.effectivePrompt }
        if (ctx.plan.depth.maxReviewPasses > 0) {
            setSessionStatus(ctx.sessionId, GenerationStatus.Reviewing(1, 1))
            try {
                val critique = aiEngine.reviewDraft(
                    userPrompt = ctx.effectivePrompt,
                    draft = script,
                    modality = "ROTEIRO DE ÁUDIO",
                    memoryContextBlock = ctx.memoryContext.formattedPromptBlock,
                    toneAdaptation = ctx.plan.toneAdaptation,
                    passNumber = 1,
                )
                ctx.reviewPasses++
                ctx.reviewFindings.addAll(critique.findings)
                if ((critique.needsRevision || critique.qualityScore < 9) &&
                    critique.revisionInstructions.isNotBlank()
                ) {
                    setSessionStatus(ctx.sessionId, GenerationStatus.Refining)
                    val refinedScript = aiEngine.refineTextDraft(
                        userPrompt = ctx.effectivePrompt,
                        currentDraft = script,
                        revisionInstructions = critique.revisionInstructions,
                        toneAdaptation = ctx.plan.toneAdaptation,
                        memoryContextBlock = ctx.memoryContext.formattedPromptBlock,
                        depth = ReasoningDepth.BALANCED,
                        onDelta = {},
                    )
                    if (refinedScript.isNotBlank()) {
                        script = refinedScript
                        ctx.improvements.add(
                            critique.summaryImprovement.ifBlank {
                                "Roteiro refinado para leitura natural."
                            }
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Audio script review skipped", e)
            }
        }
        val isProceduralMusic = ctx.moePlan?.isProceduralMusicRequested == true
        val artifact = if (isProceduralMusic) {
            setSessionStatus(ctx.sessionId, GenerationStatus.SynthesizingAudio(ctx.plan.artifactTitle))
            val proc = proceduralAudioEngine.synthesizeFromPrompt(ctx.effectivePrompt)
            val audioPath = repository.saveGeneratedAudio(
                bytes = proc.wavBytes,
                mimeType = "audio/wav",
            )
            ctx.improvements.add("Áudio/música sintetizado localmente (WAV PCM, ${proc.durationSec}s).")
            repository.saveArtifact(
                sessionId = ctx.sessionId,
                messageId = ctx.modelMessageId,
                type = ArtifactType.AUDIO,
                title = proc.title,
                filePath = audioPath,
                transcript = proc.description,
            )
        } else {
            val emotionHint = ctx.moePlan?.affective?.state ?: "calma"
            setSessionStatus(ctx.sessionId, GenerationStatus.SynthesizingAudio(ctx.plan.artifactTitle))
            val synthesized = aiEngine.synthesizeAudio(
                scriptText = script,
                emotionHint = emotionHint,
                voiceSettings = voicePreferences.currentSettings(),
            )
            val audioPath = repository.saveGeneratedAudio(
                bytes = synthesized.bytes,
                mimeType = synthesized.mimeType,
            )
            repository.saveArtifact(
                sessionId = ctx.sessionId,
                messageId = ctx.modelMessageId,
                type = ArtifactType.AUDIO,
                title = ctx.plan.artifactTitle,
                filePath = audioPath,
                transcript = script,
            )
        }
        val summary = if (isProceduralMusic) {
            "Som na caixa, sem stress: gerei **${artifact.title}** localmente em WAV. Só dar play abaixo!"
        } else {
            "Feito na tranquilidade: áudio **${ctx.plan.artifactTitle}** gravado e salvo aqui no app."
        }
        repository.updateMessage(ctx.modelMessageId, summary)
        setActiveArtifactIfViewing(ctx.sessionId, artifact)
    }

    private fun hasProjectHeapHeadroom(stage: String): Boolean {
        val runtime = Runtime.getRuntime()
        val usedBytes = (runtime.totalMemory() - runtime.freeMemory()).coerceAtLeast(0L)
        val headroomBytes = (runtime.maxMemory() - usedBytes).coerceAtLeast(0L)
        val requiredBytes = maxOf(MIN_PROJECT_HEAP_HEADROOM_BYTES, runtime.maxMemory() / 8L)
        if (headroomBytes < requiredBytes) {
            Log.w(
                TAG,
                "Project generation paused at ${stage}: heap headroom=${headroomBytes / (1024 * 1024)}MB, " +
                    "required=${requiredBytes / (1024 * 1024)}MB, max=${runtime.maxMemory() / (1024 * 1024)}MB",
            )
            return false
        }
        return true
    }

    private fun buildCodingLearningDirective(ctx: GenerationTurnContext): String = buildString {
        val moeBlock = ctx.moePlan?.let { moeOrchestrator.formatContextBlock(it) }.orEmpty()
        if (moeBlock.isNotBlank()) {
            appendLine(moeBlock)
            appendLine()
        }
        if (ctx.policyDirective.isNotBlank()) {
            appendLine(ctx.policyDirective)
        }
    }.trim()

    private suspend fun buildStandaloneCodingDirective(instruction: String): String {
        val policy = adaptiveLearningEngine.getPolicyDirective("projeto_codigo")
        val moePlan = moeOrchestrator.route(
            prompt = instruction,
            activeModeName = "PROJECT",
            hasImages = false,
            hasAudio = false,
            enabledConnectors = emptyList(),
            isResearchEnabled = false,
            wantsProjectOrCode = true,
        )
        return buildString {
            appendLine(moeOrchestrator.formatContextBlock(moePlan))
            if (policy.isNotBlank()) {
                appendLine()
                appendLine(policy)
            }
        }.trim()
    }

    private suspend fun forgeProjectWaveFiles(
        ctx: GenerationTurnContext,
        projectId: Long,
        blueprint: ProjectBlueprint,
        visionBlock: String,
        waveNumber: Int,
        plannedWaves: Int,
        waveFocus: String,
        filesInWave: List<PlannedFile>,
        generatedByPath: MutableMap<String, ProjectFileEntity>,
        failedPaths: MutableList<String>,
        offset: Int,
        totalPlanned: Int,
    ) {
        for ((idx, planned) in filesInWave.withIndex()) {
            if (!hasProjectHeapHeadroom("antes de ${planned.path}")) {
                failedPaths.addAll(filesInWave.drop(idx).map { it.path })
                break
            }
            val retainedChars = generatedByPath.values.sumOf { it.content.length.toLong() }
            val isNewFile = planned.path.lowercase() !in generatedByPath
            if ((isNewFile && generatedByPath.size >= MAX_PROJECT_FILES_IN_MEMORY) ||
                retainedChars >= MAX_PROJECT_TOTAL_CHARS_IN_MEMORY
            ) {
                Log.w(TAG, "Project generation paused at the safe file/content budget.")
                failedPaths.addAll(filesInWave.drop(idx).map { it.path })
                break
            }
            val displayDone = offset + idx
            val phase = "Onda $waveNumber/$plannedWaves · $waveFocus (${idx + 1}/${filesInWave.size})"
            setSessionStatus(
                ctx.sessionId,
                GenerationStatus.ForgingProject(
                    phaseLabel = phase,
                    projectId = projectId,
                    projectName = blueprint.projectName,
                    currentFilePath = planned.path,
                    completedFiles = displayDone,
                    totalFiles = totalPlanned,
                    generatedChars = 0,
                ),
            )
            val contracts = projectForgeEngine.buildFullContractRegistry(
                generatedByPath.values.toList(),
                maxTotalChars = 15_000,
            )
            val deps = projectForgeEngine.buildDependencyExcerpts(
                dependsOn = planned.dependsOn,
                generatedFiles = generatedByPath,
                maxTotalChars = 16_000,
            )
            val existingFile = generatedByPath[planned.path.lowercase()]
            try {
                val fileContent = projectForgeEngine.generateProjectFile(
                    blueprint = blueprint,
                    targetFile = planned,
                    contractRegistry = contracts,
                    dependencyExcerpts = deps,
                    userPrompt = ctx.effectiveDirective,
                    memoryContext = ctx.memoryContext.formattedPromptBlock,
                    attachedFilesContext = ctx.filesContextBlock,
                    productionVisionBlock = visionBlock,
                    existingFileContent = existingFile?.content,
                    allKnownPaths = filesInWave,
                    projectTier = ctx.plan.projectTier,
                    sentinelContractBlock = ctx.sentinelContract?.toPromptBlock().orEmpty(),
                    learningDirectiveBlock = buildCodingLearningDirective(ctx),
                    onProgressChars = { count ->
                        emitProgressThrottled(
                            ctx,
                            GenerationStatus.ForgingProject(
                                phaseLabel = phase,
                                projectId = projectId,
                                projectName = blueprint.projectName,
                                currentFilePath = planned.path,
                                completedFiles = displayDone,
                                totalFiles = totalPlanned,
                                generatedChars = count,
                            ),
                        )
                    },
                )
                val projectedChars = retainedChars -
                    (existingFile?.content?.length?.toLong() ?: 0L) + fileContent.length.toLong()
                if (fileContent.length > MAX_PROJECT_FILE_CHARS ||
                    projectedChars > MAX_PROJECT_TOTAL_CHARS_IN_MEMORY
                ) {
                    Log.w(TAG, "Skipped ${planned.path}: safe project memory budget reached.")
                    failedPaths.add(planned.path)
                    continue
                }
                val saved = repository.saveProjectFile(
                    projectId = projectId,
                    relativePath = planned.path,
                    purpose = planned.purpose,
                    language = planned.language,
                    content = fileContent,
                )
                generatedByPath[saved.relativePath.lowercase()] = saved
                repository.refreshProjectTotals(projectId, ProjectStatus.FORGING)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Failed generating project file ${planned.path}", e)
                failedPaths.add(planned.path)
            }
        }
    }

    private suspend fun auditAndRepairForgedProject(
        ctx: GenerationTurnContext,
        projectId: Long,
        projectName: String,
        visionBlock: String,
    ): Triple<String, MutableList<String>, MutableList<String>> {
        val currentProjectEntity = repository.getProjectById(projectId)
        val initialFiles = repository.getProjectFiles(projectId)
        var auditSummary = "Todos os ${initialFiles.size} arquivos foram gravados."
        val auditIssues = mutableListOf<String>()
        val auditFixes = mutableListOf<String>()
        if (currentProjectEntity == null || initialFiles.isEmpty()) {
            return Triple(auditSummary, auditIssues, auditFixes)
        }

        val maxVerifyRounds = MAX_PROJECT_AUDIT_ROUNDS
        val learningDirective = buildCodingLearningDirective(ctx)
        val filesByLower = initialFiles.associateBy { it.relativePath.lowercase() }.toMutableMap()
        var verifiedClean = false
        var lastFidelityScore = 0
        var initialBlockingCount = -1
        val triedFixesHistory = mutableListOf<String>()
        val tempBlueprint = ProjectBlueprint(
            projectName = currentProjectEntity.name,
            projectType = currentProjectEntity.projectType,
            rootFolderName = currentProjectEntity.rootFolderName,
            buildCommand = currentProjectEntity.buildCommand,
            architectureOverview = currentProjectEntity.architectureOverview,
            files = initialFiles.map {
                PlannedFile(it.relativePath, it.purpose, it.language, emptyList())
            },
        )

        for (round in 1..maxVerifyRounds) {
            if (!hasProjectHeapHeadroom("auditoria do projeto, rodada $round")) {
                auditIssues.add("Verificação parcial: auditoria pausada para preservar a memória livre do aparelho.")
                auditSummary = "Auditoria parcial por limite de memória. Os arquivos já salvos foram preservados."
                break
            }
            val snapshotFiles = filesByLower.values.toList()
            setSessionStatus(
                ctx.sessionId,
                GenerationStatus.ForgingProject(
                    phaseLabel = "Sentinel: auditando segurança, lógica e escopo (#$round/$maxVerifyRounds)…",
                    projectId = projectId,
                    projectName = projectName,
                    completedFiles = snapshotFiles.size,
                    totalFiles = snapshotFiles.size,
                ),
            )
            val sentinelContractBlock = ctx.sentinelContract?.toPromptBlock().orEmpty()
            val roundSimReport = runCatching {
                adaptiveLearningEngine.simulateProjectEdgeCases(
                    projectId = projectId,
                    projectName = projectName,
                    files = snapshotFiles,
                )
            }.onFailure { if (it is CancellationException) throw it }.getOrNull()
            val syntheticInstructions = roundSimReport?.toRepairInstructions().orEmpty()
            val audit = try {
                projectForgeEngine.auditProjectCoherence(
                    project = currentProjectEntity,
                    files = snapshotFiles,
                    memoryContext = ctx.memoryContext.formattedPromptBlock,
                    productionVisionBlock = visionBlock,
                    userPrompt = ctx.effectiveDirective,
                    auditRound = round,
                    projectTier = ctx.plan.projectTier,
                    sentinelContractBlock = sentinelContractBlock,
                    learningDirectiveBlock = learningDirective,
                    syntheticFindingsBlock = syntheticInstructions,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Project audit round $round skipped", e)
                break
            }

            // Layer 4: Independent Sentinel adversarial audit when near release or on first check
            val adversarialReport = if (round == 1 || audit.isVerifiedZeroIssues) {
                val detScan = sentinelCodeGuardian.scanDeterministically(snapshotFiles)
                try {
                    sentinelCodeGuardian.auditAdversarially(
                        userPrompt = ctx.effectiveDirective,
                        files = snapshotFiles,
                        contract = ctx.sentinelContract,
                        deterministicScan = detScan,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Sentinel adversarial audit skipped", e)
                    null
                }
            } else null

            val roundBlocking = (adversarialReport?.blockingFindings ?: audit.sentinelBlockingFindings).distinctBy { "${it.filePath}|${it.message}" }
            val roundWarnings = (adversarialReport?.warnings ?: audit.sentinelWarnings).distinctBy { "${it.filePath}|${it.message}" }
            if (initialBlockingCount < 0) initialBlockingCount = roundBlocking.size
            ctx.sentinelBlockingRemaining = roundBlocking
            ctx.sentinelWarnings = roundWarnings

            auditSummary = audit.summary
            lastFidelityScore = audit.fidelityScore
            ctx.reviewPasses = round
            auditIssues.clear()
            auditIssues.addAll(audit.issues)
            roundBlocking.forEach { bf ->
                val line = bf.toCompactLine()
                if (auditIssues.none { it.contains(bf.message.take(24), ignoreCase = true) }) {
                    auditIssues.add(line)
                }
            }
            if (audit.missingRequirements.isNotEmpty()) {
                audit.missingRequirements.forEach { req ->
                    auditIssues.add("Requisito pendente: $req")
                }
            }
            ctx.reviewFindings.addAll(auditIssues.take(8))

            if (audit.isVerifiedZeroIssues && roundBlocking.isEmpty()) {
                verifiedClean = true
                ctx.improvements.add("Auditoria Sentinel #$round aprovada sem bloqueios (fidelidade ${audit.fidelityScore}/10).")
                break
            }

            var changedThisRound = 0

            // 1. Generate any mandatory missing files flagged by the auditor
            val availableFileSlots = (MAX_PROJECT_FILES_IN_MEMORY - filesByLower.size).coerceAtLeast(0)
            val missingFiles = audit.missingFilesToCreate.take(minOf(4, availableFileSlots))
            for ((mIdx, missing) in missingFiles.withIndex()) {
                if (!hasProjectHeapHeadroom("criação de arquivo faltante ${missing.path}")) {
                    auditIssues.add("Verificação parcial: faltou memória livre para concluir todos os arquivos de suporte.")
                    break
                }
                setSessionStatus(
                    ctx.sessionId,
                    GenerationStatus.ForgingProject(
                        phaseLabel = "Verificação #$round · criando arquivo faltante (${mIdx + 1}/${missingFiles.size})…",
                        projectId = projectId,
                        projectName = projectName,
                        currentFilePath = missing.path,
                        completedFiles = filesByLower.size,
                        totalFiles = filesByLower.size + missingFiles.size - mIdx,
                    ),
                )
                try {
                    val contracts = projectForgeEngine.buildFullContractRegistry(filesByLower.values.toList(), 18_000)
                    val deps = projectForgeEngine.buildDependencyExcerpts(missing.dependsOn, filesByLower, 18_000)
                    val generated = projectForgeEngine.generateProjectFile(
                        blueprint = tempBlueprint,
                        targetFile = missing,
                        contractRegistry = contracts,
                        dependencyExcerpts = deps,
                        userPrompt = ctx.effectiveDirective,
                        memoryContext = ctx.memoryContext.formattedPromptBlock,
                        attachedFilesContext = ctx.filesContextBlock,
                        productionVisionBlock = visionBlock,
                        allKnownPaths = filesByLower.values.map {
                            PlannedFile(it.relativePath, it.purpose, it.language, emptyList())
                        } + missingFiles,
                        projectTier = ctx.plan.projectTier,
                        learningDirectiveBlock = learningDirective,
                        onProgressChars = { count ->
                            emitProgressThrottled(
                                ctx,
                                GenerationStatus.ForgingProject(
                                    phaseLabel = "Verificação #$round · criando arquivo faltante (${mIdx + 1}/${missingFiles.size})…",
                                    projectId = projectId,
                                    projectName = projectName,
                                    currentFilePath = missing.path,
                                    completedFiles = filesByLower.size,
                                    totalFiles = filesByLower.size + missingFiles.size - mIdx,
                                    generatedChars = count,
                                ),
                            )
                        },
                    )
                    val existingChars = filesByLower.values.sumOf { it.content.length.toLong() }
                    if (filesByLower.size >= MAX_PROJECT_FILES_IN_MEMORY ||
                        generated.length > MAX_PROJECT_FILE_CHARS ||
                        existingChars + generated.length.toLong() > MAX_PROJECT_TOTAL_CHARS_IN_MEMORY
                    ) {
                        auditIssues.add("Verificação parcial: o orçamento seguro de memória foi atingido antes de criar ${missing.path}.")
                        break
                    }
                    val saved = repository.saveProjectFile(
                        projectId = projectId,
                        relativePath = missing.path,
                        purpose = missing.purpose,
                        language = missing.language,
                        content = generated,
                    )
                    filesByLower[saved.relativePath.lowercase()] = saved
                    auditFixes.add("Criado ${saved.relativePath}: ${missing.purpose}")
                    ctx.improvements.add("Criado arquivo faltante ${saved.relativePath}")
                    changedThisRound++
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Failed creating missing file ${missing.path}", e)
                }
            }

            // 2. Repair every flagged file (plus Sentinel blocking files) with root-cause diagnosis
            val extraSentinelRepairs = roundBlocking
                .filter { bf -> bf.filePath != "geral" && audit.filesToRepair.none { it.path.equals(bf.filePath, ignoreCase = true) } }
                .groupBy { it.filePath.lowercase() }
                .mapNotNull { (_, group) ->
                    val match = filesByLower[group.first().filePath.lowercase()] ?: return@mapNotNull null
                    com.example.ai.RepairTarget(
                        path = match.relativePath,
                        reason = "Bloqueio Escudo Sentinel (${group.size})",
                        instructions = group.joinToString("\n") { "- ${it.toCompactLine()} | Correção: ${it.fixGuidance}" },
                    )
                }
            val repairs = (audit.filesToRepair + extraSentinelRepairs).distinctBy { it.path.lowercase() }.take(MAX_REPAIRS_PER_AUDIT)
            val roundDiagnosisBlock = if (repairs.isNotEmpty() && (round >= 2 || roundBlocking.isNotEmpty())) {
                setSessionStatus(
                    ctx.sessionId,
                    GenerationStatus.ForgingProject(
                        phaseLabel = "Sentinel: depurando causa raiz e eliminando bloqueios (#$round)…",
                        projectId = projectId,
                        projectName = projectName,
                        completedFiles = filesByLower.size,
                        totalFiles = filesByLower.size,
                    ),
                )
                runCatching {
                    val allNow = filesByLower.values.toList()
                    val primaryFiles = repairs.take(2).mapNotNull { filesByLower[it.path.lowercase()] }
                    val neighborExcerpts = primaryFiles.firstOrNull()?.let {
                        projectForgeEngine.buildRepairContextExcerpts(it, allNow, 9_000)
                    }.orEmpty()
                    val sampleContext = buildString {
                        primaryFiles.forEach { f ->
                            appendLine("--- ${f.relativePath} ---")
                            appendLine(f.content.take(4_500))
                            appendLine()
                        }
                        if (neighborExcerpts.isNotBlank()) {
                            appendLine("=== ARQUIVOS VIZINHOS E CONTRATOS RELACIONADOS ===")
                            append(neighborExcerpts)
                        }
                    }
                    sentinelCodeGuardian.diagnoseRootCause(
                        errorReport = (auditIssues + roundBlocking.map { it.toCompactLine() } +
                            (roundSimReport?.failedScenarios?.map { "${it.name}: ${it.detail}" }.orEmpty()))
                            .take(18).joinToString("\n"),
                        relevantCodeContext = sampleContext,
                        userPrompt = ctx.effectiveDirective,
                        alreadyTriedFixes = triedFixesHistory,
                    ).toPromptBlock()
                }.onFailure { if (it is CancellationException) throw it }.getOrDefault("")
            } else ""
            for ((rIdx, target) in repairs.withIndex()) {
                if (!hasProjectHeapHeadroom("reparo de ${target.path}")) {
                    auditIssues.add("Verificação parcial: reparos restantes foram adiados para preservar a memória.")
                    break
                }
                val existing = filesByLower[target.path.lowercase()] ?: continue
                setSessionStatus(
                    ctx.sessionId,
                    GenerationStatus.ForgingProject(
                        phaseLabel = "Verificação #$round · corrigindo (${rIdx + 1}/${repairs.size})…",
                        projectId = projectId,
                        projectName = projectName,
                        currentFilePath = target.path,
                        completedFiles = filesByLower.size,
                        totalFiles = filesByLower.size,
                    ),
                )
                try {
                    val allNow = filesByLower.values.toList()
                    val repairDeps = projectForgeEngine.buildRepairContextExcerpts(existing, allNow, 18_000)
                    val repaired = projectForgeEngine.repairProjectFile(
                        project = currentProjectEntity,
                        file = existing,
                        repairReason = target.reason,
                        repairInstructions = target.instructions,
                        contractRegistry = projectForgeEngine.buildFullContractRegistry(allNow, 18_000),
                        dependencyExcerpts = repairDeps,
                        userPrompt = ctx.effectiveDirective,
                        projectTier = ctx.plan.projectTier,
                        rootCauseDiagnosisBlock = roundDiagnosisBlock,
                        learningDirectiveBlock = learningDirective,
                        onProgressChars = { count ->
                            emitProgressThrottled(
                                ctx,
                                GenerationStatus.ForgingProject(
                                    phaseLabel = "Verificação #$round · corrigindo (${rIdx + 1}/${repairs.size})…",
                                    projectId = projectId,
                                    projectName = projectName,
                                    currentFilePath = target.path,
                                    completedFiles = filesByLower.size,
                                    totalFiles = filesByLower.size,
                                    generatedChars = count,
                                ),
                            )
                        },
                    )
                    if (repaired != existing.content) {
                        val retainedChars = filesByLower.values.sumOf { it.content.length.toLong() }
                        val projectedChars = retainedChars - existing.content.length.toLong() + repaired.length.toLong()
                        if (repaired.length > MAX_PROJECT_FILE_CHARS ||
                            projectedChars > MAX_PROJECT_TOTAL_CHARS_IN_MEMORY
                        ) {
                            auditIssues.add("Verificação parcial: o reparo de ${existing.relativePath} excederia o limite seguro de memória.")
                            continue
                        }
                        val updated = repository.saveProjectFile(
                            projectId = projectId,
                            relativePath = existing.relativePath,
                            purpose = existing.purpose,
                            language = existing.language,
                            content = repaired,
                            wasRepaired = true,
                        )
                        filesByLower[existing.relativePath.lowercase()] = updated
                        val fixEntry = "${existing.relativePath}: ${target.reason}"
                        auditFixes.add(fixEntry)
                        triedFixesHistory.add("Rodada #$round — $fixEntry")
                        ctx.improvements.add("Corrigido ${existing.relativePath} (rodada #$round)")
                        changedThisRound++
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Repair failed for ${target.path} in round $round", e)
                }
            }

            if (changedThisRound == 0) {
                val remainingStatic = projectForgeEngine.runStaticSanityChecks(filesByLower.values.toList())
                if (remainingStatic.isEmpty() && audit.missingRequirements.isEmpty() && audit.filesToRepair.isEmpty()) {
                    verifiedClean = true
                }
                break
            }
            repository.refreshProjectTotals(projectId, ProjectStatus.FORGING)
        }

        val finalFilesNow = filesByLower.values.toList()
        val finalStatic = projectForgeEngine.runStaticSanityChecks(finalFilesNow)
        val finalSentinelScan = sentinelCodeGuardian.scanDeterministically(finalFilesNow)
        val unresolvedBlocking = (finalSentinelScan.blockingFindings + ctx.sentinelBlockingRemaining.filter { prev ->
            finalSentinelScan.blockingFindings.none { it.filePath == prev.filePath && it.message == prev.message }
        }).let { if (finalSentinelScan.hasBlocking) finalSentinelScan.blockingFindings else if (!verifiedClean) ctx.sentinelBlockingRemaining else emptyList() }
        ctx.sentinelBlockingRemaining = unresolvedBlocking
        ctx.sentinelWarnings = finalSentinelScan.warnings
        val finalSimReport = runCatching {
            adaptiveLearningEngine.simulateProjectEdgeCases(
                projectId = projectId,
                projectName = projectName,
                files = finalFilesNow,
            )
        }.onFailure { if (it is CancellationException) throw it }.getOrNull()
        if (finalSimReport != null) {
            ctx.syntheticSummary = finalSimReport.summary
            ctx.improvements.add(finalSimReport.summary)
            finalSimReport.failedScenarios.forEach { s ->
                val line = "[Sandbox] ${s.name}: ${s.detail}"
                if (auditIssues.none { it.contains(s.name, ignoreCase = true) }) {
                    auditIssues.add(line)
                }
            }
        }
        if (initialBlockingCount > 0) {
            ctx.sentinelAutoFixedCount = (initialBlockingCount - unresolvedBlocking.size).coerceAtLeast(0)
        }

        if (verifiedClean && finalStatic.isEmpty() && !finalSentinelScan.hasBlocking) {
            auditIssues.clear()
            auditSummary = "$auditSummary (Aprovado sem bloqueios críticos e fidelidade $lastFidelityScore/10 após ${ctx.reviewPasses} rodada(s) de verificação.)"
        } else {
            finalStatic.forEach { sw ->
                if (auditIssues.none { it.contains(sw.take(24), ignoreCase = true) }) {
                    auditIssues.add(sw)
                }
            }
            unresolvedBlocking.forEach { bf ->
                if (auditIssues.none { it.contains(bf.message.take(24), ignoreCase = true) }) {
                    auditIssues.add(bf.toCompactLine())
                }
            }
            if (auditFixes.isNotEmpty()) {
                auditSummary = "$auditSummary (${auditFixes.size} correção(ões)/adição(ões) aplicadas em ${ctx.reviewPasses} rodada(s) de verificação.)"
            }
        }
        return Triple(auditSummary, auditIssues, auditFixes)
    }

    private suspend fun executeProjectMode(ctx: GenerationTurnContext) {
        var activeForgeProjectId: Long? = null
        try {
            maybeRunDeepResearch(ctx)
            val projectTier = ctx.plan.projectTier
            val directingLabel = when (projectTier) {
                ProjectComplexityTier.ANDROID_GAME -> "Pensando profundamente no jogo Android nativo (Kotlin + Compose)…"
                ProjectComplexityTier.ANDROID_APP -> "Raciocinando arquitetura Android nativa (Kotlin + Compose)…"
                ProjectComplexityTier.STANDARD -> "Definindo direção criativa e engenharia flagship…"
            }
            setSessionStatus(
                ctx.sessionId,
                GenerationStatus.ForgingProject(
                    phaseLabel = directingLabel,
                ),
            )
            val vision = try {
                productionDirector.expandVision(
                    userPrompt = ctx.effectiveDirective,
                    targetKind = ProductionTargetKind.MULTI_FILE_PROJECT,
                    memoryContext = ctx.memoryContext.formattedPromptBlock,
                    attachedFilesContext = ctx.filesContextBlock,
                    designHint = ctx.plan.mediaPrompt,
                    projectTier = projectTier,
                    researchDossierBlock = ctx.researchDossierBlock,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Director vision expansion skipped for Project", e)
                null
            }
            val visionBlock = vision?.toPromptBlock().orEmpty()
            val defaultWaves = when (projectTier) {
                ProjectComplexityTier.ANDROID_GAME -> 4
                ProjectComplexityTier.ANDROID_APP -> 4
                ProjectComplexityTier.STANDARD -> 3
            }
            val minWaves = when (projectTier) {
                ProjectComplexityTier.ANDROID_GAME -> 3
                ProjectComplexityTier.ANDROID_APP -> 3
                ProjectComplexityTier.STANDARD -> 2
            }
            val plannedWaves = (vision?.recommendedWaves ?: defaultWaves).coerceIn(minWaves, 6)
            if (vision != null && vision.northStarVision.isNotBlank()) {
                ctx.strategyTrace = vision.toCompactSummary()
                ctx.improvements.add("Visão flagship definida ($plannedWaves ondas planejadas).")
            }

            setSessionStatus(
                ctx.sessionId,
                GenerationStatus.ForgingProject(
                    phaseLabel = "Sentinel: mapeando regras de negócio e suposições…",
                    projectName = vision?.elevatedTitle.orEmpty(),
                ),
            )
            ctx.sentinelContract = try {
                sentinelCodeGuardian.buildProductContract(
                    userPrompt = ctx.effectiveDirective,
                    targetKind = when (projectTier) {
                        ProjectComplexityTier.ANDROID_GAME -> "Jogo Android nativo (Kotlin + Compose)"
                        ProjectComplexityTier.ANDROID_APP -> "Aplicativo Android nativo (Kotlin + Compose)"
                        ProjectComplexityTier.STANDARD -> "Projeto de software multipasta"
                    },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Sentinel product contract skipped for Project", e)
                null
            }
            val sentinelContractBlock = ctx.sentinelContract?.toPromptBlock().orEmpty()

            setSessionStatus(
                ctx.sessionId,
                GenerationStatus.ForgingProject(
                    phaseLabel = when (projectTier) {
                        ProjectComplexityTier.ANDROID_GAME -> "Projetando motor e arquitetura do jogo · Onda 1/$plannedWaves…"
                        ProjectComplexityTier.ANDROID_APP -> "Projetando arquitetura Kotlin + Compose · Onda 1/$plannedWaves…"
                        ProjectComplexityTier.STANDARD -> "Projetando arquitetura da Onda 1/$plannedWaves…"
                    },
                    projectName = vision?.elevatedTitle.orEmpty(),
                ),
            )
            val codingDirective = buildCodingLearningDirective(ctx)
            val blueprint = projectForgeEngine.planProjectArchitecture(
                userPrompt = ctx.effectiveDirective,
                memoryContext = ctx.memoryContext.formattedPromptBlock,
                attachedFilesContext = ctx.filesContextBlock,
                productionVisionBlock = visionBlock,
                projectTier = projectTier,
                researchDossierBlock = ctx.researchDossierBlock,
                sentinelContractBlock = sentinelContractBlock,
                learningDirectiveBlock = codingDirective,
            )
            val enrichedOverview = buildString {
                if (vision != null && vision.northStarVision.isNotBlank()) {
                    appendLine(vision.toCompactSummary())
                    appendLine()
                }
                append(blueprint.architectureOverview)
            }.trim()
            if (ctx.isNewSession && blueprint.projectName.isNotBlank()) {
                ctx.sessionDisplayTitle = blueprint.projectName.take(48)
                repository.updateSessionTitle(ctx.sessionId, blueprint.projectName.take(48))
            }

            val projectId = repository.createProject(
                ProjectEntity(
                    sessionId = ctx.sessionId,
                    messageId = ctx.modelMessageId,
                    name = blueprint.projectName,
                    projectType = blueprint.projectType,
                    rootFolderName = blueprint.rootFolderName,
                    buildCommand = blueprint.buildCommand,
                    architectureOverview = enrichedOverview,
                    status = ProjectStatus.FORGING,
                )
            )
            activeForgeProjectId = projectId

            val artifact = repository.saveArtifact(
                sessionId = ctx.sessionId,
                messageId = ctx.modelMessageId,
                type = ArtifactType.PROJECT,
                title = blueprint.projectName,
                projectId = projectId,
            )
            setActiveArtifactIfViewing(ctx.sessionId, artifact)

            val generatedByPath = linkedMapOf<String, ProjectFileEntity>()
            val failedPaths = mutableListOf<String>()
            var totalPlanned = blueprint.files.size
            var completedWaves = 1

            forgeProjectWaveFiles(
                ctx = ctx,
                projectId = projectId,
                blueprint = blueprint,
                visionBlock = visionBlock,
                waveNumber = 1,
                plannedWaves = plannedWaves,
                waveFocus = "Fundação e arquitetura",
                filesInWave = blueprint.files,
                generatedByPath = generatedByPath,
                failedPaths = failedPaths,
                offset = 0,
                totalPlanned = totalPlanned,
            )

            for (waveNum in 2..plannedWaves) {
                setSessionStatus(
                    ctx.sessionId,
                    GenerationStatus.ForgingProject(
                        phaseLabel = "Planejando Onda $waveNum/$plannedWaves…",
                        projectId = projectId,
                        projectName = blueprint.projectName,
                        completedFiles = generatedByPath.size,
                        totalFiles = totalPlanned,
                    ),
                )
                val wavePlan = try {
                    projectForgeEngine.planNextWave(
                        userPrompt = ctx.effectiveDirective,
                        blueprint = blueprint,
                        productionVisionBlock = visionBlock,
                        existingFiles = generatedByPath.values.toList(),
                        contractRegistry = projectForgeEngine.buildFullContractRegistry(
                            generatedByPath.values.toList(),
                            maxTotalChars = 16_000,
                        ),
                        waveNumber = waveNum,
                        totalWaves = plannedWaves,
                        memoryContext = ctx.memoryContext.formattedPromptBlock,
                        projectTier = projectTier,
                        learningDirectiveBlock = codingDirective,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Wave $waveNum planning skipped", e)
                    break
                }
                if (wavePlan.isComplete || wavePlan.files.isEmpty()) break
                completedWaves = waveNum
                totalPlanned += wavePlan.files.count { it.path.lowercase() !in generatedByPath }
                ctx.improvements.add("Onda $waveNum: ${wavePlan.waveFocus} (${wavePlan.files.size} arquivos)")
                forgeProjectWaveFiles(
                    ctx = ctx,
                    projectId = projectId,
                    blueprint = blueprint,
                    visionBlock = visionBlock,
                    waveNumber = waveNum,
                    plannedWaves = plannedWaves,
                    waveFocus = wavePlan.waveFocus.take(36),
                    filesInWave = wavePlan.files,
                    generatedByPath = generatedByPath,
                    failedPaths = failedPaths,
                    offset = generatedByPath.size,
                    totalPlanned = totalPlanned,
                )
            }

            val (auditSummary, auditIssues, auditFixes) = auditAndRepairForgedProject(
                ctx = ctx,
                projectId = projectId,
                projectName = blueprint.projectName,
                visionBlock = visionBlock,
            )

            val finalFiles = repository.getProjectFiles(projectId)
            val totalLines = finalFiles.sumOf { it.lineCount }
            val finalStatus = when {
                finalFiles.isEmpty() -> ProjectStatus.ERROR
                failedPaths.isNotEmpty() ||
                    auditIssues.any { it.startsWith("Verificação parcial:") } ||
                    ctx.sentinelBlockingRemaining.isNotEmpty() -> ProjectStatus.PARTIAL
                else -> ProjectStatus.COMPLETE
            }
            if (failedPaths.isNotEmpty()) {
                auditIssues.add("Arquivos que falharam e podem ser gerados via Expandir: ${failedPaths.joinToString(", ")}")
            }
            repository.updateProjectStats(
                projectId = projectId,
                name = blueprint.projectName,
                overview = enrichedOverview,
                buildCommand = blueprint.buildCommand,
                auditSummary = auditSummary,
                auditIssuesJson = serializeStringList(auditIssues.distinct()),
                auditFixesJson = serializeStringList(auditFixes.distinct()),
                totalFiles = finalFiles.size,
                totalLines = totalLines,
                status = finalStatus,
            )

            val summaryText = buildString {
                if (finalStatus == ProjectStatus.PARTIAL) {
                    appendLine("Construí **${blueprint.projectName}** (*${blueprint.projectType}*), mas marquei como **entrega parcial** porque ainda restam pendências que precisam de atenção antes de rodar em produção.")
                } else {
                    appendLine("Fechou! Construí o projeto **${blueprint.projectName}** do zero (*${blueprint.projectType}*), na calma e com capricho.")
                }
                appendLine()
                appendLine("- **Arquivos:** ${finalFiles.size} (${totalLines} linhas · $completedWaves onda(s) de engenharia)")
                if (blueprint.buildCommand.isNotBlank()) {
                    appendLine("- **Build:** `${blueprint.buildCommand}`")
                }
                if (auditFixes.isNotEmpty()) {
                    appendLine("- **Autorreparo:** ${auditFixes.size} arquivo(s) ajustado(s) e reverificado(s).")
                }
                if (ctx.syntheticSummary.isNotBlank()) {
                    appendLine("- **Sandbox sintético:** ${ctx.syntheticSummary}")
                }
                if (auditSummary.isNotBlank()) {
                    appendLine()
                    append(auditSummary)
                }
                append(
                    sentinelCodeGuardian.buildActiveReviewCard(
                        contract = ctx.sentinelContract,
                        blockingRemaining = ctx.sentinelBlockingRemaining,
                        warnings = ctx.sentinelWarnings,
                        filesChecked = finalFiles.size,
                        blockingAutoFixed = ctx.sentinelAutoFixedCount,
                    )
                )
                appendLine()
                appendLine()
                append("Toque em **Abrir projeto** para navegar pelas pastas, refinar arquivos, expandir novos módulos ou exportar o `.zip`.")
            }
            repository.updateMessage(ctx.modelMessageId, summaryText)
        } catch (e: CancellationException) {
            val pid = activeForgeProjectId
            if (pid != null) {
                withContext(NonCancellable) {
                    repository.refreshProjectTotals(pid, ProjectStatus.PARTIAL)
                }
            }
            throw e
        }
    }

    private suspend fun consolidateSessionMemory(sessionId: Long) {
        try {
            val profile = repository.getCommunicationProfile()
            if (!profile.autoLearnEnabled) return
            val session = repository.getSessionById(sessionId) ?: return
            val allMsgs = repository.getMessages(sessionId)
                .filter { it.content.isNotBlank() && it.errorMessage == null }
            if (allMsgs.isEmpty()) return

            val transcript = allMsgs.takeLast(14).joinToString("\n") { m ->
                val who = if (m.role == MessageRole.USER) "Usuário" else "OmniCria"
                "$who: ${m.content.take(900)}"
            }
            val existingEpisode = repository.getEpisodicMemoryBySession(sessionId)
            val profileHint = "Tom: ${profile.toneSummary} | Formalidade: ${profile.formality} | Nível: ${profile.technicalLevel} | Extensão: ${profile.lengthPreference}"

            val result = aiEngine.consolidateMemory(
                conversationTranscript = transcript,
                existingSummary = existingEpisode?.summary.orEmpty(),
                currentProfileHint = profileHint,
            ) ?: return

            memoryEngine.saveExtractedSemanticFacts(result.semanticFacts, sessionId)
            memoryEngine.saveEpisodicSummary(
                sessionId = sessionId,
                sessionTitle = session.title,
                summary = result.episodicSummary,
                topics = result.topics,
                keyDecisions = result.keyDecisions,
                sessionDate = session.createdAt,
                messageCount = allMsgs.size,
            )
            memoryEngine.updateCommunicationProfileIfAllowed(
                toneSummary = result.toneSummary,
                formality = result.formality,
                technicalLevel = result.technicalLevel,
                lengthPreference = result.lengthPreference,
                primaryLanguage = result.primaryLanguage,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Background memory consolidation failed", e)
        }
    }

    private fun serializeRecalledMemories(items: List<RecalledMemoryItem>): String {
        val arr = JSONArray()
        items.forEach { item ->
            arr.put(
                JSONObject()
                    .put("source", item.source)
                    .put("label", item.label)
                    .put("content", item.content)
                    .put("date", item.dateFormatted)
            )
        }
        return arr.toString()
    }

    private fun serializeStringList(items: List<String>): String {
        val arr = JSONArray()
        items.forEach { arr.put(it) }
        return arr.toString()
    }

    fun toggleAudioArtifact(path: String) {
        audioController.togglePlayFile(path)
    }

    fun seekAudio(positionMs: Int) {
        audioController.seekTo(positionMs)
    }

    fun updateVoiceSettings(transform: (VoiceSettings) -> VoiceSettings) {
        voicePreferences.updateSettings(transform)
    }

    fun previewFemaleVoice() {
        val previewId = -900_001L
        val settings = voicePreferences.currentSettings()
        val sample = "Oi! Eu sou a ${settings.profile.displayName}, sua voz do OmniCria. " +
            "Estou pronta para conversar com você com calma, clareza e um toque bem humano."
        speakWithPreferredFemaleVoice(previewId, sample, settings)
    }

    fun toggleSpeakMessage(messageId: Long, text: String) {
        val settings = voicePreferences.currentSettings()
        speakWithPreferredFemaleVoice(messageId, text, settings)
    }

    private fun speakWithPreferredFemaleVoice(
        messageId: Long,
        rawText: String,
        settings: VoiceSettings,
    ) {
        if (audioController.isMessageSpeakingOrLoading(messageId)) {
            voiceSynthJob?.cancel()
            audioController.stopMessageSpeech(messageId)
            return
        }
        val cleanText = AudioPlaybackController.cleanTextForSpeech(rawText)
        if (cleanText.isBlank()) return

        if (!settings.preferAiVoice || aiProviderPrefs.currentConfig().isCustomActive) {
            audioController.toggleSpeakMessage(messageId, cleanText, settings)
            return
        }

        val snippet = if (cleanText.length > 900) cleanText.take(900) else cleanText
        val cacheKey = "${settings.voiceName}|${settings.warmthStyle}|$snippet"

        voiceSynthJob?.cancel()
        audioController.setVoiceLoading(messageId)
        voiceSynthJob = viewModelScope.launch {
            try {
                val cached = withContext(Dispatchers.IO) {
                    audioController.cachedVoiceFile(cacheKey)
                }
                if (cached != null) {
                    audioController.playCachedVoiceFile(
                        messageId = messageId,
                        cacheKey = cacheKey,
                        file = cached,
                        speed = settings.speed,
                        pitch = settings.pitch,
                    )
                    return@launch
                }
                val synthesized = aiEngine.synthesizeAudio(
                    scriptText = snippet,
                    emotionHint = settings.warmthStyle,
                    voiceSettings = settings,
                )
                audioController.playSynthesizedBytes(
                    messageId = messageId,
                    cacheKey = cacheKey,
                    bytes = synthesized.bytes,
                    mimeType = synthesized.mimeType,
                    speed = settings.speed,
                    pitch = settings.pitch,
                )
            } catch (e: CancellationException) {
                audioController.setVoiceLoading(null)
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Neural female voice unavailable, falling back to device pt-BR TTS: ${e.message}")
                audioController.toggleSpeakMessage(messageId, cleanText, settings)
            }
        }
    }

    fun requestAndroidAction(action: PendingAndroidAction) {
        _pendingAndroidAction.value = action
    }

    fun dismissPendingAndroidAction() {
        _pendingAndroidAction.value = null
    }

    fun confirmPendingAndroidAction(context: Context) {
        val action = _pendingAndroidAction.value ?: return
        _pendingAndroidAction.value = null
        val result = AndroidActionHub.executeConfirmedAction(context, action)
        result.onSuccess { msg -> _events.tryEmit(msg) }
            .onFailure { err -> _events.tryEmit(err.localizedMessage ?: "Não foi possível abrir o app.") }
    }

    fun buildShareIntent(artifact: ArtifactEntity, onReady: (Intent) -> Unit) {
        viewModelScope.launch {
            try {
                val intent = when (artifact.type) {
                    ArtifactType.CANVAS -> {
                        val html = artifact.sourceCode.orEmpty()
                        val file = repository.createShareHtmlFile(artifact.title, html)
                        mediaStore.buildShareIntent(file, "text/html", artifact.title)
                    }
                    ArtifactType.IMAGE -> {
                        val path = artifact.filePath ?: return@launch
                        val file = File(path)
                        if (!file.exists()) return@launch
                        mediaStore.buildShareIntent(file, "image/png", artifact.title)
                    }
                    ArtifactType.AUDIO -> {
                        val path = artifact.filePath ?: return@launch
                        val file = File(path)
                        if (!file.exists()) return@launch
                        val mime = when {
                            file.name.endsWith(".mp3") -> "audio/mpeg"
                            file.name.endsWith(".ogg") -> "audio/ogg"
                            else -> "audio/wav"
                        }
                        mediaStore.buildShareIntent(file, mime, artifact.title)
                    }
                    else -> return@launch
                }
                onReady(intent)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed to share artifact", e)
                _events.tryEmit("Não foi possível compartilhar o arquivo.")
            }
        }
    }

    fun openApiHub() {
        _studioState.value = _studioState.value.copy(
            isApiHubOpen = true,
            isMemoryHubOpen = false,
            isCanvasFullscreen = false,
            isInspectorSheetOpen = false,
        )
    }

    fun closeApiHub() {
        _studioState.value = _studioState.value.copy(isApiHubOpen = false)
    }

    fun saveCustomAiConfig(config: CustomAiConfig) {
        aiProviderPrefs.saveConfig(config)
        val message = if (config.isCustomConfigured) {
            "API própria atualizada (${config.model.trim()})."
        } else {
            "Endpoint limpo."
        }
        _events.tryEmit(message)
    }

    fun clearCustomAiConfig() {
        aiProviderPrefs.clearConfig()
        _customAiTestResult.value = null
        _events.tryEmit("Endpoint removido.")
    }

    fun testCustomAiConnection(config: CustomAiConfig) {
        if (_isTestingCustomAi.value) return
        viewModelScope.launch {
            _isTestingCustomAi.value = true
            _customAiTestResult.value = null
            try {
                _customAiTestResult.value = customAiClient.testConnection(config)
            } finally {
                _isTestingCustomAi.value = false
            }
        }
    }

    fun clearCustomAiTestResult() {
        _customAiTestResult.value = null
    }

    fun openMemoryHub() {
        _studioState.value = _studioState.value.copy(
            isMemoryHubOpen = true,
            isApiHubOpen = false,
            isCanvasFullscreen = false,
            isInspectorSheetOpen = false,
        )
    }

    fun closeMemoryHub() {
        _studioState.value = _studioState.value.copy(isMemoryHubOpen = false)
    }

    fun openProjectWorkbench(projectId: Long) {
        _studioState.value = _studioState.value.copy(
            activeWorkbenchProjectId = projectId,
            isMemoryHubOpen = false,
            isApiHubOpen = false,
            isCanvasFullscreen = false,
            isInspectorSheetOpen = false,
        )
    }

    fun closeProjectWorkbench() {
        _studioState.value = _studioState.value.copy(activeWorkbenchProjectId = null)
    }

    fun exportProjectZip(projectId: Long, onReady: (Intent) -> Unit) {
        viewModelScope.launch {
            try {
                val project = repository.getProjectById(projectId) ?: return@launch
                val files = repository.getProjectFiles(projectId)
                if (files.isEmpty()) {
                    _events.tryEmit("Este projeto ainda não possui arquivos para exportar.")
                    return@launch
                }
                val zipFile = withContext(Dispatchers.IO) {
                    ProjectZipExporter.exportProjectToZip(
                        context = getApplication(),
                        project = project,
                        files = files,
                    )
                }
                val intent = ProjectZipExporter.buildShareZipIntent(
                    context = getApplication(),
                    zipFile = zipFile,
                    projectName = project.name,
                )
                onReady(intent)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed to export project ZIP", e)
                _events.tryEmit("Não foi possível exportar o ZIP do projeto.")
            }
        }
    }

    fun reauditProject(projectId: Long) {
        if (workbenchJob?.isActive == true) return
        workbenchJob = OmniCriaTaskCoordinator.backgroundScope.launch {
            try {
                val project = repository.getProjectById(projectId) ?: return@launch
                val files = repository.getProjectFiles(projectId)
                if (files.isEmpty()) return@launch
                updateWorkbenchBusy("Sentinel: auditando coerência, segurança e escopo…", project.name)
                val memoryContext = memoryEngine.recallRelevantContext(project.name, project.sessionId)
                val codingDirective = buildStandaloneCodingDirective("auditar e corrigir projeto ${project.name}")
                val initialSim = runCatching {
                    adaptiveLearningEngine.simulateProjectEdgeCases(projectId, project.name, files)
                }.onFailure { if (it is CancellationException) throw it }.getOrNull()
                val audit = projectForgeEngine.auditProjectCoherence(
                    project = project,
                    files = files,
                    memoryContext = memoryContext.formattedPromptBlock,
                    learningDirectiveBlock = codingDirective,
                    syntheticFindingsBlock = initialSim?.toRepairInstructions().orEmpty(),
                )
                val detScan = sentinelCodeGuardian.scanDeterministically(files)
                val adversarial = runCatching {
                    sentinelCodeGuardian.auditAdversarially(
                        userPrompt = project.architectureOverview.ifBlank { project.name },
                        files = files,
                        contract = null,
                        deterministicScan = detScan,
                    )
                }.onFailure { if (it is CancellationException) throw it }.getOrNull()
                val sentinelBlocking = adversarial?.blockingFindings ?: detScan.blockingFindings
                val fixes = mutableListOf<String>()
                val filesByLower = files.associateBy { it.relativePath.lowercase() }.toMutableMap()
                val extraTargets = sentinelBlocking
                    .filter { bf -> bf.filePath != "geral" && audit.filesToRepair.none { it.path.equals(bf.filePath, ignoreCase = true) } }
                    .groupBy { it.filePath.lowercase() }
                    .mapNotNull { (_, group) ->
                        val match = filesByLower[group.first().filePath.lowercase()] ?: return@mapNotNull null
                        com.example.ai.RepairTarget(
                            path = match.relativePath,
                            reason = "Bloqueio Escudo Sentinel (${group.size})",
                            instructions = group.joinToString("\n") { "- ${it.toCompactLine()} | ${it.fixGuidance}" },
                        )
                    }
                val repairs = (audit.filesToRepair + extraTargets).distinctBy { it.path.lowercase() }.take(MAX_REPAIRS_PER_AUDIT)
                val diagnosisBlock = if (repairs.isNotEmpty()) {
                    _workbenchBusyLabel.value = "Sentinel: diagnosticando causa raiz…"
                    runCatching {
                        val firstTarget = filesByLower[repairs.first().path.lowercase()]
                        val neighbors = firstTarget?.let {
                            projectForgeEngine.buildRepairContextExcerpts(it, filesByLower.values.toList(), 10_000)
                        }.orEmpty()
                        sentinelCodeGuardian.diagnoseRootCause(
                            errorReport = (audit.issues + sentinelBlocking.map { it.toCompactLine() }).take(16).joinToString("\n"),
                            relevantCodeContext = neighbors,
                            userPrompt = project.name,
                        ).toPromptBlock()
                    }.onFailure { if (it is CancellationException) throw it }.getOrDefault("")
                } else ""
                for ((idx, target) in repairs.withIndex()) {
                    val existing = filesByLower[target.path.lowercase()] ?: continue
                    _workbenchBusyLabel.value = "Corrigindo (${idx + 1}/${repairs.size}): ${target.path}"
                    val allNow = filesByLower.values.toList()
                    val repaired = projectForgeEngine.repairProjectFile(
                        project = project,
                        file = existing,
                        repairReason = target.reason,
                        repairInstructions = target.instructions,
                        contractRegistry = projectForgeEngine.buildFullContractRegistry(allNow),
                        dependencyExcerpts = projectForgeEngine.buildRepairContextExcerpts(existing, allNow, 16_000),
                        rootCauseDiagnosisBlock = diagnosisBlock,
                        learningDirectiveBlock = codingDirective,
                        onProgressChars = {},
                    )
                    if (repaired != existing.content) {
                        val updated = repository.saveProjectFile(
                            projectId = projectId,
                            relativePath = existing.relativePath,
                            purpose = existing.purpose,
                            language = existing.language,
                            content = repaired,
                            wasRepaired = true,
                        )
                        filesByLower[existing.relativePath.lowercase()] = updated
                        fixes.add("${existing.relativePath}: ${target.reason}")
                    }
                }
                val finalFiles = repository.getProjectFiles(projectId)
                val androidAfter = com.example.ai.AndroidProjectValidator.validate(finalFiles)
                val sentinelAfter = sentinelCodeGuardian.scanDeterministically(finalFiles)
                val simAfter = runCatching {
                    adaptiveLearningEngine.simulateProjectEdgeCases(projectId, project.name, finalFiles)
                }.onFailure { if (it is CancellationException) throw it }.getOrNull()
                val reauditStatus = if (sentinelAfter.hasBlocking) ProjectStatus.PARTIAL else ProjectStatus.COMPLETE
                val simIssues = simAfter?.failedScenarios?.map { "[Sandbox] ${it.name}: ${it.detail}" }.orEmpty()
                val mergedAuditIssues = (audit.issues + sentinelAfter.blockingFindings.map { it.toCompactLine() } + simIssues).distinct()
                repository.updateProjectStats(
                    projectId = projectId,
                    name = project.name,
                    overview = project.architectureOverview,
                    buildCommand = project.buildCommand,
                    auditSummary = audit.summary,
                    auditIssuesJson = serializeStringList(mergedAuditIssues),
                    auditFixesJson = serializeStringList(fixes),
                    totalFiles = finalFiles.size,
                    totalLines = finalFiles.sumOf { it.lineCount },
                    status = reauditStatus,
                )
                val apkSuffix = if (androidAfter.isAndroidProject) {
                    " Prontidão APK: ${androidAfter.score}/100."
                } else ""
                val sentinelSuffix = if (sentinelAfter.hasBlocking) {
                    " Sentinel: ${sentinelAfter.blockingFindings.size} bloqueio(s) pendente(s)."
                } else ""
                val simSuffix = simAfter?.let { " Sandbox: ${it.passedCount}/${it.scenarios.size}." }.orEmpty()
                val doneMsg = (if (fixes.isNotEmpty()) "Auditoria concluída: ${fixes.size} arquivo(s) corrigido(s)."
                    else "Auditoria concluída sem correções pendentes.") + apkSuffix + sentinelSuffix + simSuffix
                _events.tryEmit(doneMsg)
                OmniCriaTaskCoordinator.notifyTaskCompletedIfBackground("Auditoria: ${project.name}", doneMsg)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Reaudit failed", e)
                _events.tryEmit("Falha na auditoria: ${e.localizedMessage ?: "erro desconhecido"}")
            } finally {
                updateWorkbenchBusy(null)
            }
        }
    }

    fun expandProject(projectId: Long, instruction: String) {
        if (workbenchJob?.isActive == true) return
        val cleaned = instruction.trim()
        if (cleaned.isEmpty()) return
        workbenchJob = OmniCriaTaskCoordinator.backgroundScope.launch {
            try {
                val project = repository.getProjectById(projectId) ?: return@launch
                val existingFiles = repository.getProjectFiles(projectId)
                updateWorkbenchBusy("Planejando expansão da arquitetura…", project.name)
                val memoryContext = memoryEngine.recallRelevantContext(cleaned, project.sessionId)
                val codingDirective = buildStandaloneCodingDirective(cleaned)
                val existingContracts = projectForgeEngine.buildFullContractRegistry(existingFiles)
                val expansionPlan = projectForgeEngine.planProjectArchitecture(
                    userPrompt = cleaned,
                    memoryContext = memoryContext.formattedPromptBlock,
                    attachedFilesContext = "",
                    existingProjectSummary = "${project.name} (${project.projectType}) — ${project.architectureOverview}",
                    existingFilePaths = existingFiles.map { it.relativePath },
                    existingContractRegistry = existingContracts,
                    learningDirectiveBlock = codingDirective,
                )
                val combinedByLower = existingFiles.associateBy { it.relativePath.lowercase() }.toMutableMap()
                for ((idx, planned) in expansionPlan.files.withIndex()) {
                    _workbenchBusyLabel.value = "Gerando (${idx + 1}/${expansionPlan.files.size}): ${planned.path}"
                    val fileContent = projectForgeEngine.generateProjectFile(
                        blueprint = expansionPlan,
                        targetFile = planned,
                        contractRegistry = projectForgeEngine.buildFullContractRegistry(combinedByLower.values.toList()),
                        dependencyExcerpts = projectForgeEngine.buildDependencyExcerpts(planned.dependsOn, combinedByLower),
                        userPrompt = cleaned,
                        memoryContext = memoryContext.formattedPromptBlock,
                        attachedFilesContext = "",
                        learningDirectiveBlock = codingDirective,
                        onProgressChars = {},
                    )
                    val saved = repository.saveProjectFile(
                        projectId = projectId,
                        relativePath = planned.path,
                        purpose = planned.purpose,
                        language = planned.language,
                        content = fileContent,
                    )
                    combinedByLower[saved.relativePath.lowercase()] = saved
                }
                val afterExpandScan = sentinelCodeGuardian.scanDeterministically(combinedByLower.values.toList())
                val simAfterExpand = runCatching {
                    adaptiveLearningEngine.simulateProjectEdgeCases(projectId, project.name, combinedByLower.values.toList())
                }.onFailure { if (it is CancellationException) throw it }.getOrNull()
                repository.refreshProjectTotals(
                    projectId,
                    if (afterExpandScan.hasBlocking) ProjectStatus.PARTIAL else ProjectStatus.COMPLETE,
                )
                val expandSuffix = if (afterExpandScan.hasBlocking) {
                    " (Sentinel marcou ${afterExpandScan.blockingFindings.size} bloqueio(s) para revisão.)"
                } else ""
                val simSuffix = simAfterExpand?.let { " Sandbox: ${it.passedCount}/${it.scenarios.size}." }.orEmpty()
                val expandDoneMsg = "Expansão concluída: ${expansionPlan.files.size} arquivo(s) integrado(s).$expandSuffix$simSuffix"
                _events.tryEmit(expandDoneMsg)
                OmniCriaTaskCoordinator.notifyTaskCompletedIfBackground("Expansão: ${project.name}", expandDoneMsg)
            } catch (e: CancellationException) {
                withContext(NonCancellable) {
                    repository.refreshProjectTotals(projectId, ProjectStatus.PARTIAL)
                }
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Project expansion failed", e)
                _events.tryEmit("Falha ao expandir projeto: ${e.localizedMessage ?: "erro desconhecido"}")
            } finally {
                updateWorkbenchBusy(null)
            }
        }
    }

    fun refineProjectFile(projectId: Long, fileId: Long, instruction: String) {
        if (workbenchJob?.isActive == true) return
        val cleaned = instruction.trim()
        if (cleaned.isEmpty()) return
        workbenchJob = OmniCriaTaskCoordinator.backgroundScope.launch {
            try {
                val project = repository.getProjectById(projectId) ?: return@launch
                val files = repository.getProjectFiles(projectId)
                val target = files.firstOrNull { it.id == fileId } ?: return@launch
                updateWorkbenchBusy("Refinando ${target.relativePath}…", project.name)
                val contracts = projectForgeEngine.buildFullContractRegistry(files.filter { it.id != fileId })
                val codingDirective = buildStandaloneCodingDirective(cleaned)
                val updatedContent = projectForgeEngine.refineSingleFile(
                    project = project,
                    file = target,
                    userInstruction = cleaned,
                    contractRegistry = contracts,
                    learningDirectiveBlock = codingDirective,
                    onProgressChars = {},
                )
                repository.saveProjectFile(
                    projectId = projectId,
                    relativePath = target.relativePath,
                    purpose = target.purpose,
                    language = target.language,
                    content = updatedContent,
                    wasRepaired = true,
                )
                val refinedScan = sentinelCodeGuardian.scanSingleSnippet(target.relativePath, updatedContent)
                repository.refreshProjectTotals(
                    projectId,
                    if (refinedScan.hasBlocking) ProjectStatus.PARTIAL else project.status,
                )
                val suffix = if (refinedScan.hasBlocking) {
                    " (Sentinel: ${refinedScan.blockingFindings.size} ponto(s) para revisar)"
                } else ""
                val refineMsg = "Arquivo refinado: ${target.relativePath}$suffix"
                _events.tryEmit(refineMsg)
                OmniCriaTaskCoordinator.notifyTaskCompletedIfBackground("Refinamento: ${project.name}", refineMsg)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Refine file failed", e)
                _events.tryEmit("Falha ao refinar arquivo: ${e.localizedMessage ?: "erro desconhecido"}")
            } finally {
                updateWorkbenchBusy(null)
            }
        }
    }

    fun saveProjectFileContent(projectId: Long, fileId: Long, newContent: String) {
        viewModelScope.launch {
            try {
                val files = repository.getProjectFiles(projectId)
                val target = files.firstOrNull { it.id == fileId } ?: return@launch
                repository.saveProjectFile(
                    projectId = projectId,
                    relativePath = target.relativePath,
                    purpose = target.purpose,
                    language = target.language,
                    content = newContent,
                    wasRepaired = true,
                )
                val project = repository.getProjectById(projectId)
                repository.refreshProjectTotals(projectId, project?.status ?: ProjectStatus.COMPLETE)
                _events.tryEmit("Alterações salvas em ${target.relativePath}.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Direct project file save failed", e)
                _events.tryEmit("Falha ao salvar arquivo: ${e.localizedMessage ?: "erro desconhecido"}")
            }
        }
    }

    fun polishProject(projectId: Long) {
        if (workbenchJob?.isActive == true) return
        workbenchJob = OmniCriaTaskCoordinator.backgroundScope.launch {
            try {
                val project = repository.getProjectById(projectId) ?: return@launch
                val files = repository.getProjectFiles(projectId)
                if (files.isEmpty()) return@launch
                updateWorkbenchBusy("Elevando acabamento, sistemas e resiliência…", project.name)
                val memoryContext = memoryEngine.recallRelevantContext(project.name, project.sessionId)
                val codingDirective = buildStandaloneCodingDirective("polir arquitetura e qualidade de ${project.name}")
                val initialBlueprint = ProjectBlueprint(
                    projectName = project.name,
                    projectType = project.projectType,
                    rootFolderName = project.rootFolderName,
                    buildCommand = project.buildCommand,
                    architectureOverview = project.architectureOverview,
                    files = files.map { f ->
                        PlannedFile(
                            path = f.relativePath,
                            purpose = f.purpose,
                            language = f.language,
                            dependsOn = emptyList(),
                        )
                    },
                )
                val polishPlan = projectForgeEngine.planNextWave(
                    userPrompt = "Elevar drasticamente a qualidade, profundidade funcional, direção de arte, responsividade, feedback e robustez técnica deste projeto para nível de lançamento profissional de estúdio, sem quebrar nada existente.",
                    blueprint = initialBlueprint,
                    productionVisionBlock = project.architectureOverview,
                    existingFiles = files,
                    contractRegistry = projectForgeEngine.buildFullContractRegistry(files),
                    waveNumber = 2,
                    totalWaves = 2,
                    memoryContext = memoryContext.formattedPromptBlock,
                    learningDirectiveBlock = codingDirective,
                )
                val filesByLower = files.associateBy { it.relativePath.lowercase() }.toMutableMap()
                val targets = polishPlan.files.take(12)
                if (targets.isEmpty()) {
                    _workbenchBusyLabel.value = "Executando auditoria final de qualidade…"
                    val simNow = runCatching {
                        adaptiveLearningEngine.simulateProjectEdgeCases(projectId, project.name, files)
                    }.onFailure { if (it is CancellationException) throw it }.getOrNull()
                    val audit = projectForgeEngine.auditProjectCoherence(
                        project = project,
                        files = files,
                        memoryContext = memoryContext.formattedPromptBlock,
                        learningDirectiveBlock = codingDirective,
                        syntheticFindingsBlock = simNow?.toRepairInstructions().orEmpty(),
                    )
                    val fixes = mutableListOf<String>()
                    for ((idx, repair) in audit.filesToRepair.take(MAX_REPAIRS_PER_AUDIT).withIndex()) {
                        val existing = filesByLower[repair.path.lowercase()] ?: continue
                        _workbenchBusyLabel.value = "Polindo (${idx + 1}): ${repair.path}"
                        val repaired = projectForgeEngine.repairProjectFile(
                            project = project,
                            file = existing,
                            repairReason = repair.reason,
                            repairInstructions = repair.instructions,
                            contractRegistry = projectForgeEngine.buildFullContractRegistry(filesByLower.values.toList()),
                            dependencyExcerpts = "",
                            learningDirectiveBlock = codingDirective,
                            onProgressChars = {},
                        )
                        if (repaired != existing.content) {
                            val saved = repository.saveProjectFile(
                                projectId = projectId,
                                relativePath = existing.relativePath,
                                purpose = existing.purpose,
                                language = existing.language,
                                content = repaired,
                                wasRepaired = true,
                            )
                            filesByLower[existing.relativePath.lowercase()] = saved
                            fixes.add("${existing.relativePath}: ${repair.reason}")
                        }
                    }
                    val afterPolishScan = sentinelCodeGuardian.scanDeterministically(filesByLower.values.toList())
                    val simFinal = runCatching {
                        adaptiveLearningEngine.simulateProjectEdgeCases(projectId, project.name, filesByLower.values.toList())
                    }.onFailure { if (it is CancellationException) throw it }.getOrNull()
                    repository.refreshProjectTotals(
                        projectId,
                        if (afterPolishScan.hasBlocking) ProjectStatus.PARTIAL else ProjectStatus.COMPLETE,
                    )
                    val simSuffix = simFinal?.let { " Sandbox: ${it.passedCount}/${it.scenarios.size}." }.orEmpty()
                    _events.tryEmit(
                        (if (afterPolishScan.hasBlocking) "Polimento parcial: Sentinel ainda detectou ${afterPolishScan.blockingFindings.size} bloqueio(s)."
                        else if (fixes.isNotEmpty()) "Polimento concluído: ${fixes.size} arquivo(s) elevado(s)."
                        else "O projeto já está em excelente nível de acabamento.") + simSuffix
                    )
                    return@launch
                }

                val blueprint = initialBlueprint.copy(files = targets)
                for ((idx, planned) in targets.withIndex()) {
                    _workbenchBusyLabel.value = "Polindo (${idx + 1}/${targets.size}): ${planned.path}"
                    val existing = filesByLower[planned.path.lowercase()]
                    val allKnownPlanned = filesByLower.values.map { f ->
                        PlannedFile(f.relativePath, f.purpose, f.language, emptyList())
                    }
                    val content = projectForgeEngine.generateProjectFile(
                        blueprint = blueprint,
                        targetFile = planned,
                        contractRegistry = projectForgeEngine.buildFullContractRegistry(filesByLower.values.toList()),
                        dependencyExcerpts = projectForgeEngine.buildDependencyExcerpts(planned.dependsOn, filesByLower),
                        userPrompt = "Elevação e polimento flagship de: ${project.name}. ${polishPlan.waveFocus}",
                        memoryContext = memoryContext.formattedPromptBlock,
                        attachedFilesContext = "",
                        productionVisionBlock = project.architectureOverview,
                        existingFileContent = existing?.content,
                        allKnownPaths = allKnownPlanned,
                        learningDirectiveBlock = codingDirective,
                        onProgressChars = {},
                    )
                    val saved = repository.saveProjectFile(
                        projectId = projectId,
                        relativePath = planned.path,
                        purpose = planned.purpose,
                        language = planned.language,
                        content = content,
                        wasRepaired = true,
                    )
                    filesByLower[saved.relativePath.lowercase()] = saved
                }
                val afterPolishWaveScan = sentinelCodeGuardian.scanDeterministically(filesByLower.values.toList())
                val simAfterWave = runCatching {
                    adaptiveLearningEngine.simulateProjectEdgeCases(projectId, project.name, filesByLower.values.toList())
                }.onFailure { if (it is CancellationException) throw it }.getOrNull()
                repository.refreshProjectTotals(
                    projectId,
                    if (afterPolishWaveScan.hasBlocking) ProjectStatus.PARTIAL else ProjectStatus.COMPLETE,
                )
                val simWaveSuffix = simAfterWave?.let { " Sandbox: ${it.passedCount}/${it.scenarios.size}." }.orEmpty()
                val polishDoneMsg = (if (afterPolishWaveScan.hasBlocking) "Polimento parcial: ${targets.size} arquivo(s) aprimorado(s), ${afterPolishWaveScan.blockingFindings.size} bloqueio(s) pendente(s)."
                    else "Polimento concluído: ${targets.size} arquivo(s) aprimorado(s).") + simWaveSuffix
                _events.tryEmit(polishDoneMsg)
                OmniCriaTaskCoordinator.notifyTaskCompletedIfBackground("Polimento: ${project.name}", polishDoneMsg)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Polish project failed", e)
                _events.tryEmit("Falha ao polir projeto: ${e.localizedMessage ?: "erro desconhecido"}")
            } finally {
                updateWorkbenchBusy(null)
            }
        }
    }

    fun autoRepairCanvasArtifact(artifact: ArtifactEntity, errorReport: String) {
        if (_studioState.value.isRepairingCanvas) return
        val currentHtml = artifact.sourceCode.orEmpty()
        if (currentHtml.isBlank()) return
        OmniCriaTaskCoordinator.backgroundScope.launch {
            OmniCriaTaskCoordinator.updateTask(
                taskId = "canvas_repair_${artifact.id}",
                title = artifact.title.take(40).ifBlank { "Reparando Canvas" },
                detail = "Diagnosticando e corrigindo erro em segundo plano…",
            )
            _studioState.value = _studioState.value.copy(isRepairingCanvas = true)
            try {
                val staticScan = sentinelCodeGuardian.scanSingleSnippet("index.html", currentHtml)
                val combinedIssues = buildString {
                    appendLine(errorReport)
                    if (staticScan.hasBlocking) {
                        appendLine()
                        appendLine("Bloqueios Sentinel também detectados:")
                        staticScan.blockingFindings.forEach { appendLine("- ${it.toCompactLine()} | ${it.fixGuidance}") }
                    }
                }.trim()
                val diagnosisBlock = runCatching {
                    sentinelCodeGuardian.diagnoseRootCause(
                        errorReport = combinedIssues,
                        relevantCodeContext = currentHtml.take(18_000),
                        userPrompt = artifact.title,
                    ).toPromptBlock()
                }.onFailure { if (it is CancellationException) throw it }.getOrDefault("")
                val repaired = aiEngine.repairCanvasIssues(
                    userPrompt = artifact.title,
                    currentHtml = currentHtml,
                    issuesReport = combinedIssues,
                    rootCauseDiagnosisBlock = diagnosisBlock,
                )
                if (repaired != currentHtml) {
                    val afterScan = sentinelCodeGuardian.scanSingleSnippet("index.html", repaired)
                    repository.updateArtifactSourceCode(artifact.id, repaired)
                    val updated = artifact.copy(sourceCode = repaired)
                    _studioState.value = _studioState.value.copy(
                        activeArtifact = if (_studioState.value.activeArtifact?.id == artifact.id) updated
                        else _studioState.value.activeArtifact,
                        isRepairingCanvas = false,
                    )
                    val eventMsg = if (afterScan.hasBlocking) {
                        "Reparo aplicado, mas o Sentinel ainda sinaliza ${afterScan.blockingFindings.size} ponto(s) para revisão."
                    } else {
                        "Causa raiz corrigida e validada pelo Escudo Sentinel."
                    }
                    _events.tryEmit(eventMsg)
                    OmniCriaTaskCoordinator.notifyTaskCompletedIfBackground("Canvas: ${artifact.title}", eventMsg)
                } else {
                    _studioState.value = _studioState.value.copy(isRepairingCanvas = false)
                    _events.tryEmit("A IA revisou o código, mas manteve a versão atual.")
                }
            } catch (e: CancellationException) {
                _studioState.value = _studioState.value.copy(isRepairingCanvas = false)
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Canvas runtime auto-repair failed", e)
                _studioState.value = _studioState.value.copy(isRepairingCanvas = false)
                _events.tryEmit("Não foi possível corrigir automaticamente: ${e.localizedMessage ?: "erro"}")
            } finally {
                OmniCriaTaskCoordinator.finishTask("canvas_repair_${artifact.id}")
            }
        }
    }

    fun addSemanticMemory(category: String, content: String, importance: Int) {
        val cleaned = content.trim()
        if (cleaned.length < 4) return
        if (memoryEngine.containsSensitiveSecret(cleaned)) {
            _events.tryEmit("Por segurança, chaves de API, senhas e tokens não são salvos na memória.")
            return
        }
        viewModelScope.launch {
            repository.insertSemanticMemory(
                SemanticMemoryEntity(
                    category = category,
                    content = cleaned.take(360),
                    keywords = memoryEngine.buildKeywords(cleaned),
                    importance = importance.coerceIn(1, 5),
                )
            )
            _events.tryEmit("Memória salva neste aparelho.")
        }
    }

    fun updateSemanticMemory(id: Long, category: String, content: String, importance: Int) {
        val cleaned = content.trim()
        if (cleaned.length < 4) return
        if (memoryEngine.containsSensitiveSecret(cleaned)) {
            _events.tryEmit("Por segurança, chaves de API, senhas e tokens não são salvos na memória.")
            return
        }
        viewModelScope.launch {
            repository.updateSemanticMemory(
                id = id,
                category = category,
                content = cleaned.take(360),
                keywords = memoryEngine.buildKeywords(cleaned),
                importance = importance.coerceIn(1, 5),
            )
        }
    }

    fun togglePinSemanticMemory(id: Long, pinned: Boolean) {
        viewModelScope.launch { repository.setSemanticMemoryPinned(id, pinned) }
    }

    fun deleteSemanticMemory(id: Long) {
        viewModelScope.launch { repository.deleteSemanticMemory(id) }
    }

    fun deleteEpisodicMemory(id: Long) {
        viewModelScope.launch { repository.deleteEpisodicMemory(id) }
    }

    fun openSessionFromMemory(sessionId: Long) {
        closeMemoryHub()
        selectSession(sessionId)
    }

    fun updateCommunicationProfile(profile: CommunicationProfileEntity) {
        if (memoryEngine.containsSensitiveSecret(profile.toneSummary)) {
            _events.tryEmit("Por segurança, não inclua chaves ou tokens no perfil.")
            return
        }
        viewModelScope.launch {
            repository.saveCommunicationProfile(
                profile.copy(updatedAt = System.currentTimeMillis())
            )
            _events.tryEmit("Perfil de comunicação atualizado.")
        }
    }

    fun resetCommunicationProfile() {
        viewModelScope.launch {
            repository.saveCommunicationProfile(CommunicationProfileEntity())
            _events.tryEmit("Perfil de comunicação restaurado.")
        }
    }

    fun toggleApiLan(allowLan: Boolean) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            apiServer.updateConfiguration(port = apiServer.state.value.port, allowLan = allowLan)
        }
    }

    fun updateApiPort(port: Int) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            apiServer.updateConfiguration(port = port, allowLan = apiServer.state.value.allowLan)
        }
    }

    fun createApiKey(name: String) {
        viewModelScope.launch {
            val generated = ApiKeyManager.generateKey()
            repository.insertApiKey(
                ApiKeyEntity(
                    name = name.trim().ifEmpty { "Chave local" }.take(40),
                    keyPrefix = generated.displayPrefix,
                    keyHashHex = generated.hashHex,
                )
            )
            _newlyCreatedKeyPlaintext.value = generated.plaintext
        }
    }

    fun dismissNewApiKey() {
        _newlyCreatedKeyPlaintext.value = null
    }

    fun revokeApiKey(id: Long) {
        viewModelScope.launch { repository.revokeApiKey(id) }
    }

    fun deleteApiKey(id: Long) {
        viewModelScope.launch { repository.deleteApiKey(id) }
    }

    fun clearApiLogs() {
        viewModelScope.launch { repository.clearApiRequestLogs() }
    }

    fun testApiHealth() {
        if (_isTestingApi.value) return
        viewModelScope.launch {
            _isTestingApi.value = true
            _apiTestResult.value = apiTestClient.testHealth(apiServer.state.value.loopbackUrl)
            _isTestingApi.value = false
        }
    }

    fun testApiGenerate(apiKey: String, prompt: String) {
        if (_isTestingApi.value) return
        viewModelScope.launch {
            _isTestingApi.value = true
            _apiTestResult.value = apiTestClient.testGenerate(
                loopbackBaseUrl = apiServer.state.value.loopbackUrl,
                apiKey = apiKey,
                prompt = prompt,
            )
            _isTestingApi.value = false
        }
    }

    // --- 512 MB File Viewer / Search / Hex / Archive / Editor ---
    private val _fileViewerState = MutableStateFlow(FileViewerUiState())
    val fileViewerState: StateFlow<FileViewerUiState> = _fileViewerState.asStateFlow()
    private var fileSearchJob: Job? = null

    fun openFileViewer(record: AttachmentRecord) {
        fileSearchJob?.cancel()
        val initialTab = when {
            record.isImage -> FileViewerTab.IMAGE
            record.isArchive -> FileViewerTab.ARCHIVE
            record.isText -> FileViewerTab.VIEW_EDIT
            else -> FileViewerTab.HEX
        }
        _fileViewerState.value = FileViewerUiState(
            record = record,
            activeTab = initialTab,
            isLoading = true,
        )
        viewModelScope.launch {
            try {
                when (initialTab) {
                    FileViewerTab.IMAGE -> {
                        val bmp = largeFileStore.loadPreviewBitmap(record)
                        _fileViewerState.value = _fileViewerState.value.copy(
                            isLoading = false,
                            previewBitmap = bmp,
                        )
                    }
                    FileViewerTab.ARCHIVE -> {
                        val entries = largeFileStore.listZipEntries(record)
                        _fileViewerState.value = _fileViewerState.value.copy(
                            isLoading = false,
                            zipEntries = entries,
                        )
                    }
                    FileViewerTab.HEX -> {
                        val hexWin = largeFileStore.readBinaryHexWindow(record, 0)
                        _fileViewerState.value = _fileViewerState.value.copy(
                            isLoading = false,
                            hexWindow = hexWin,
                        )
                    }
                    else -> {
                        val win = largeFileStore.readFileWindow(record, 0)
                        _fileViewerState.value = _fileViewerState.value.copy(
                            isLoading = false,
                            textWindow = win,
                            editedText = win.content,
                            isEditMode = false,
                            hasUnsavedChanges = false,
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _fileViewerState.value = _fileViewerState.value.copy(
                    isLoading = false,
                    errorMessage = e.localizedMessage ?: "Não foi possível abrir este arquivo.",
                )
            }
        }
    }

    fun closeFileViewer() {
        fileSearchJob?.cancel()
        _fileViewerState.value = FileViewerUiState()
    }

    fun selectFileViewerTab(tab: FileViewerTab) {
        val current = _fileViewerState.value
        val rec = current.record ?: return
        _fileViewerState.value = current.copy(activeTab = tab, errorMessage = null, statusBanner = null)
        when (tab) {
            FileViewerTab.VIEW_EDIT -> {
                if (current.textWindow == null || current.textWindow.archiveEntryPath != null) {
                    loadFileTextPage(0)
                }
            }
            FileViewerTab.HEX -> {
                if (current.hexWindow == null) {
                    loadFileHexPage(0)
                }
            }
            FileViewerTab.ARCHIVE -> {
                if (current.zipEntries.isEmpty()) {
                    viewModelScope.launch {
                        _fileViewerState.value = _fileViewerState.value.copy(isLoading = true)
                        val entries = largeFileStore.listZipEntries(rec)
                        _fileViewerState.value = _fileViewerState.value.copy(isLoading = false, zipEntries = entries)
                    }
                }
            }
            FileViewerTab.IMAGE -> {
                if (current.previewBitmap == null) {
                    viewModelScope.launch {
                        _fileViewerState.value = _fileViewerState.value.copy(isLoading = true)
                        val bmp = largeFileStore.loadPreviewBitmap(rec)
                        _fileViewerState.value = _fileViewerState.value.copy(isLoading = false, previewBitmap = bmp)
                    }
                }
            }
            FileViewerTab.SEARCH -> Unit
        }
    }

    fun loadFileTextPage(pageIndex: Int) {
        val rec = _fileViewerState.value.record ?: return
        viewModelScope.launch {
            _fileViewerState.value = _fileViewerState.value.copy(
                isLoading = true,
                errorMessage = null,
                statusBanner = null,
                selectedZipEntryPath = null,
            )
            try {
                val win = largeFileStore.readFileWindow(rec, pageIndex)
                _fileViewerState.value = _fileViewerState.value.copy(
                    isLoading = false,
                    textWindow = win,
                    editedText = win.content,
                    hasUnsavedChanges = false,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _fileViewerState.value = _fileViewerState.value.copy(
                    isLoading = false,
                    errorMessage = e.localizedMessage ?: "Falha ao carregar janela do arquivo.",
                )
            }
        }
    }

    fun loadFileHexPage(pageIndex: Int) {
        val rec = _fileViewerState.value.record ?: return
        viewModelScope.launch {
            _fileViewerState.value = _fileViewerState.value.copy(
                isLoading = true,
                errorMessage = null,
            )
            try {
                val hexWin = largeFileStore.readBinaryHexWindow(rec, pageIndex)
                _fileViewerState.value = _fileViewerState.value.copy(
                    isLoading = false,
                    hexWindow = hexWin,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _fileViewerState.value = _fileViewerState.value.copy(
                    isLoading = false,
                    errorMessage = e.localizedMessage ?: "Falha ao ler bloco hexadecimal.",
                )
            }
        }
    }

    fun toggleFileEditMode(enabled: Boolean) {
        val current = _fileViewerState.value
        val win = current.textWindow ?: return
        _fileViewerState.value = current.copy(
            isEditMode = enabled,
            editedText = if (enabled && !current.hasUnsavedChanges) win.content else current.editedText,
            errorMessage = null,
        )
    }

    fun updateFileEditedText(newText: String) {
        val current = _fileViewerState.value
        val original = current.textWindow?.content.orEmpty()
        _fileViewerState.value = current.copy(
            editedText = newText,
            hasUnsavedChanges = newText != original,
        )
    }

    fun saveActiveFileChanges() {
        val current = _fileViewerState.value
        val rec = current.record ?: return
        val win = current.textWindow ?: return
        if (current.isSaving || win.archiveEntryPath != null) return

        viewModelScope.launch {
            _fileViewerState.value = _fileViewerState.value.copy(
                isSaving = true,
                errorMessage = null,
                statusBanner = null,
            )
            when (val result = largeFileStore.saveEditedWindow(
                record = rec,
                offsetBytes = win.offsetBytes,
                originalByteLength = win.lengthBytes,
                newText = current.editedText,
            )) {
                is SaveFileResult.Success -> {
                    val updated = result.updatedRecord
                    syncUpdatedPendingAttachment(updated)
                    val refreshedWin = largeFileStore.readFileWindow(updated, win.pageIndex)
                    _fileViewerState.value = _fileViewerState.value.copy(
                        record = updated,
                        isSaving = false,
                        textWindow = refreshedWin,
                        editedText = refreshedWin.content,
                        hasUnsavedChanges = false,
                        statusBanner = result.message,
                    )
                }
                is SaveFileResult.ReadOnlyFallbackRequired -> {
                    _fileViewerState.value = _fileViewerState.value.copy(
                        record = rec.copy(canWrite = false),
                        isSaving = false,
                        statusBanner = result.reason,
                    )
                }
                is SaveFileResult.Error -> {
                    _fileViewerState.value = _fileViewerState.value.copy(
                        isSaving = false,
                        errorMessage = result.message,
                    )
                }
            }
        }
    }

    fun exportActiveFileCopyToUri(targetUri: Uri) {
        val current = _fileViewerState.value
        val rec = current.record ?: return
        val win = current.textWindow?.takeIf { it.archiveEntryPath == null && current.isEditMode && current.hasUnsavedChanges }
        viewModelScope.launch {
            _fileViewerState.value = _fileViewerState.value.copy(
                isSaving = true,
                errorMessage = null,
                statusBanner = null,
            )
            val res = largeFileStore.exportCopyToUri(
                record = rec,
                targetUri = targetUri,
                pendingEditOffset = win?.offsetBytes,
                pendingOriginalLength = win?.lengthBytes ?: 0,
                pendingNewText = if (win != null) current.editedText else null,
            )
            res.onSuccess { written ->
                _fileViewerState.value = _fileViewerState.value.copy(
                    isSaving = false,
                    statusBanner = "Cópia salva com sucesso (${formatFileSize(written)}).",
                )
            }.onFailure { err ->
                _fileViewerState.value = _fileViewerState.value.copy(
                    isSaving = false,
                    errorMessage = err.localizedMessage ?: "Falha ao salvar cópia.",
                )
            }
        }
    }

    fun aiEditActiveFileWindow(instruction: String) {
        val current = _fileViewerState.value
        val rec = current.record ?: return
        val win = current.textWindow ?: return
        val sourceText = if (current.isEditMode) current.editedText else win.content
        if (sourceText.isBlank() || current.isAiEditing) return

        viewModelScope.launch {
            _fileViewerState.value = _fileViewerState.value.copy(
                isAiEditing = true,
                isEditMode = true,
                errorMessage = null,
                statusBanner = "Aplicando edição com IA…",
            )
            try {
                val updatedText = aiEngine.editFileWindow(
                    fileName = rec.displayName,
                    windowLabel = "Janela ${win.pageIndex + 1}/${win.totalPages} (${formatFileSize(win.offsetBytes)} – ${formatFileSize(win.endOffsetBytes)})",
                    currentContent = sourceText,
                    instruction = instruction,
                )
                val windowScan = sentinelCodeGuardian.scanSingleSnippet(rec.displayName, updatedText)
                val banner = if (windowScan.hasBlocking) {
                    "Sentinel encontrou ${windowScan.blockingFindings.size} ponto(s) para revisar antes de salvar: ${windowScan.blockingFindings.first().message}"
                } else {
                    "Edição da IA pronta e checada pelo Sentinel para revisar e salvar."
                }
                _fileViewerState.value = _fileViewerState.value.copy(
                    isAiEditing = false,
                    isEditMode = true,
                    editedText = updatedText,
                    hasUnsavedChanges = updatedText != win.content,
                    statusBanner = banner,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _fileViewerState.value = _fileViewerState.value.copy(
                    isAiEditing = false,
                    errorMessage = e.localizedMessage ?: "A IA não conseguiu editar este trecho.",
                )
            }
        }
    }

    fun updateFileSearchQuery(query: String) {
        _fileViewerState.value = _fileViewerState.value.copy(searchQuery = query)
    }

    fun executeFileSearch() {
        val rec = _fileViewerState.value.record ?: return
        val query = _fileViewerState.value.searchQuery.trim()
        if (query.isEmpty()) return
        fileSearchJob?.cancel()
        fileSearchJob = viewModelScope.launch {
            _fileViewerState.value = _fileViewerState.value.copy(
                isSearching = true,
                errorMessage = null,
            )
            try {
                val result = largeFileStore.searchInFile(rec, query)
                _fileViewerState.value = _fileViewerState.value.copy(
                    isSearching = false,
                    searchResult = result,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _fileViewerState.value = _fileViewerState.value.copy(
                    isSearching = false,
                    errorMessage = e.localizedMessage ?: "Falha na busca do arquivo.",
                )
            }
        }
    }

    fun jumpToFileSearchPage(pageIndex: Int) {
        _fileViewerState.value = _fileViewerState.value.copy(activeTab = FileViewerTab.VIEW_EDIT)
        loadFileTextPage(pageIndex)
    }

    fun openZipEntry(entry: ZipEntryItem) {
        val rec = _fileViewerState.value.record ?: return
        viewModelScope.launch {
            _fileViewerState.value = _fileViewerState.value.copy(
                isLoading = true,
                selectedZipEntryPath = entry.path,
                errorMessage = null,
            )
            try {
                val win = largeFileStore.readZipEntryWindow(rec, entry.path)
                _fileViewerState.value = _fileViewerState.value.copy(
                    isLoading = false,
                    textWindow = win,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _fileViewerState.value = _fileViewerState.value.copy(
                    isLoading = false,
                    errorMessage = e.localizedMessage ?: "Não foi possível ler esta entrada do pacote.",
                )
            }
        }
    }

    fun closeZipEntry() {
        _fileViewerState.value = _fileViewerState.value.copy(
            selectedZipEntryPath = null,
            textWindow = _fileViewerState.value.textWindow?.takeIf { it.archiveEntryPath == null },
        )
    }

    fun dismissFileViewerBanner() {
        _fileViewerState.value = _fileViewerState.value.copy(
            statusBanner = null,
            errorMessage = null,
        )
    }

    private fun syncUpdatedPendingAttachment(updated: AttachmentRecord) {
        val list = _studioState.value.pendingAttachments
        if (list.any { it.id == updated.id }) {
            _studioState.value = _studioState.value.copy(
                pendingAttachments = list.map { if (it.id == updated.id) updated else it }
            )
        }
    }

    // --- Cognitive Systems Actions: RL Feedback, Perception, Synthetic Sandbox & IoT Tools ---

    fun submitMessageFeedback(
        messageId: Long,
        isPositive: Boolean,
        correctionNote: String = "",
    ) {
        viewModelScope.launch {
            try {
                val trace = repository.getReasoningTraceForMessage(messageId)
                val domainKey = inferDomainFromTrace(trace)
                adaptiveLearningEngine.recordFeedback(
                    messageId = messageId,
                    domainKey = domainKey,
                    isPositive = isPositive,
                    note = correctionNote,
                )
                val msg = if (isPositive) {
                    "Valeu! Reforcei essa estratégia para pedidos parecidos."
                } else {
                    "Anotado com calma — vou redobrar a revisão neste tipo de tarefa."
                }
                _events.tryEmit(msg)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Failed to record RL feedback", e)
            }
        }
    }

    private fun inferDomainFromTrace(trace: ReasoningTraceEntity?): String {
        val experts = trace?.moeExpertsJson.orEmpty().lowercase()
        return when {
            experts.contains("agente/código") -> "projeto_codigo"
            experts.contains("visual/3d") -> "visual_3d"
            experts.contains("música/sfx") -> "musica_sfx"
            experts.contains("lógica/matemática") -> "logica_matematica"
            experts.contains("tradução") -> "traducao_semantica"
            experts.contains("visão") -> "geracao_visual"
            experts.contains("áudio") -> "audio_voz"
            else -> "conversa_geral"
        }
    }

    fun submitVoiceRecording(
        audioFile: File,
        targetLanguage: String,
    ) {
        viewModelScope.launch {
            _isPerceptionBusy.value = true
            try {
                val bytes = withContext(Dispatchers.IO) {
                    if (audioFile.exists()) audioFile.readBytes() else ByteArray(0)
                }
                if (bytes.isEmpty()) {
                    _events.tryEmit("Áudio vazio ou não capturado.")
                    return@launch
                }
                val transcript = aiEngine.analyzeAudioInput(
                    audioBytes = bytes,
                    mimeType = "audio/mp4",
                    targetLanguage = targetLanguage,
                )
                if (transcript.isNotBlank()) {
                    val promptPrefix = if (targetLanguage != "Original") "[Áudio → $targetLanguage] " else ""
                    submitPrompt(overridePrompt = "$promptPrefix$transcript")
                } else {
                    _events.tryEmit("Não consegui identificar fala clara neste áudio.")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _events.tryEmit("Falha ao processar áudio: ${e.localizedMessage ?: "tente novamente"}")
            } finally {
                withContext(NonCancellable + Dispatchers.IO) {
                    runCatching { audioFile.delete() }
                }
                _isPerceptionBusy.value = false
            }
        }
    }

    fun submitCameraCapture(
        frames: List<Bitmap>,
        modeLabel: String,
        question: String = "",
    ) {
        if (frames.isEmpty()) return
        viewModelScope.launch {
            _isPerceptionBusy.value = true
            try {
                val analysis = aiEngine.analyzeVisualFrames(
                    frames = frames,
                    modeLabel = modeLabel,
                    userQuestion = question,
                )
                if (analysis.isNotBlank()) {
                    val prompt = buildString {
                        append("[Visão da câmera · $modeLabel]")
                        if (question.isNotBlank()) append(" Pergunta: $question")
                        appendLine()
                        appendLine("Leitura visual observada:")
                        append(analysis)
                        appendLine()
                        append("Responda de forma útil e prática com base nessa leitura (sem inventar o que não foi visto).")
                    }
                    submitPrompt(overridePrompt = prompt)
                } else {
                    _events.tryEmit("Não foi possível analisar a imagem capturada.")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _events.tryEmit("Falha na visão da câmera: ${e.localizedMessage ?: "tente novamente"}")
            } finally {
                _isPerceptionBusy.value = false
            }
        }
    }

    fun runSyntheticCheckForProject(projectId: Long) {
        viewModelScope.launch {
            try {
                val project = repository.getProjectById(projectId) ?: return@launch
                val files = repository.getProjectFiles(projectId)
                val report = adaptiveLearningEngine.simulateProjectEdgeCases(
                    projectId = projectId,
                    projectName = project.name,
                    files = files,
                )
                _events.tryEmit(report.summary)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _events.tryEmit("Falha na simulação sintética.")
            }
        }
    }

    fun confirmAndExecutePendingTool(editedPayloadJson: String? = null) {
        val proposal = _pendingToolProposal.value ?: return
        val effectiveProposal = if (!editedPayloadJson.isNullOrBlank()) {
            proposal.copy(payloadJson = editedPayloadJson)
        } else {
            proposal
        }
        viewModelScope.launch {
            _isExecutingTool.value = true
            try {
                val result = toolConnectorEngine.executeConfirmedCall(effectiveProposal)
                repository.markToolConnectorCalled(effectiveProposal.connector.id)
                _pendingToolProposal.value = null
                val sid = _activeSessionId.value ?: repository.createSession("Ferramenta · ${effectiveProposal.connector.name}")
                val statusLabel = if (result.success) "HTTP ${result.statusCode} OK" else "Falhou (HTTP ${result.statusCode})"
                val retryNote = if (result.retried) " · reenviado após falha transitória" else ""
                val message = buildString {
                    appendLine("Ação externa executada com sua confirmação manual:")
                    appendLine("- Conector: **${effectiveProposal.connector.name}** (${effectiveProposal.method})")
                    appendLine("- Autenticação: ${toolConnectorEngine.maskedHeaderSummary(effectiveProposal.connector)}")
                    appendLine("- Status: **$statusLabel** em ${result.durationMs} ms$retryNote")
                    if (result.contentType.isNotBlank()) appendLine("- Tipo: `${result.contentType}`")
                    appendLine("- Retorno: `${result.responsePreview.take(400)}`")
                }
                val id = repository.addModelPlaceholder(sid)
                repository.updateMessage(id, message)
                _events.tryEmit(if (result.success) "Conector executado com sucesso." else "Conector retornou erro ($statusLabel).")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _events.tryEmit("Erro ao executar conector: ${e.localizedMessage ?: "desconhecido"}")
            } finally {
                _isExecutingTool.value = false
            }
        }
    }

    fun dismissPendingTool() {
        _pendingToolProposal.value = null
    }

    fun requestManualToolTest(connector: ToolConnectorEntity) {
        _pendingToolProposal.value = PendingToolProposal(
            connector = connector,
            method = connector.httpMethod,
            targetUrl = connector.endpointUrl,
            payloadJson = connector.defaultPayloadTemplate.ifBlank { """{"source":"OmniCria","event":"test"}""" },
            summary = "Testar ${connector.httpMethod} em '${connector.name}'",
        )
    }

    fun saveToolConnector(connector: ToolConnectorEntity, onResult: (String?) -> Unit = {}) {
        val urlErr = toolConnectorEngine.validateConnectorUrl(connector.endpointUrl, connector.allowLocalNetwork)
        if (urlErr != null) {
            onResult(urlErr)
            return
        }
        viewModelScope.launch {
            repository.saveToolConnector(connector)
            onResult(null)
            _events.tryEmit("Conector '${connector.name}' salvo.")
        }
    }

    fun deleteToolConnector(id: Long) {
        viewModelScope.launch {
            repository.deleteToolConnector(id)
            _events.tryEmit("Conector removido.")
        }
    }

    override fun onCleared() {
        super.onCleared()

        runCatching { fileSearchJob?.cancel() }
            .onFailure {
                Log.w(TAG, "Unable to cancel file-search job during teardown.", it)
                StartupDiagnostics.recordNonFatal("viewmodel_cancel_search_job", it)
            }

        runCatching { apiServer.shutdown() }
            .onFailure {
                Log.w(TAG, "Embedded API server shutdown failed during teardown.", it)
                StartupDiagnostics.recordNonFatal("viewmodel_api_server_shutdown", it)
            }

        runCatching { audioController.release() }
            .onFailure {
                Log.w(TAG, "Audio controller shutdown failed during teardown.", it)
                StartupDiagnostics.recordNonFatal("viewmodel_audio_shutdown", it)
            }
    }
}
