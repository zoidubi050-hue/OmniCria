package com.example.ui

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import com.example.data.LocalMediaStore
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.Api
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.StopCircle
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.audio.AudioPlaybackState
import com.example.data.ArtifactEntity
import com.example.data.AttachmentRecord
import com.example.data.MessageRole
import com.example.data.MessageWithArtifacts
import com.example.data.ProjectEntity
import com.example.ui.components.ApiHubScreen
import com.example.ui.components.ArtifactCardRouter
import com.example.ui.components.ArtifactInspectorPane
import com.example.ui.components.AttachmentChipCard
import com.example.ui.components.AttachmentPickerSheet
import com.example.ui.components.CameraPerceptionSheet
import com.example.ui.components.FileViewerEditorScreen
import com.example.ui.components.FormattedContent
import com.example.ui.components.HistoryDrawerContent
import com.example.ui.components.MemoryHubScreen
import com.example.ui.components.PendingAttachmentsRow
import com.example.ui.components.ProjectForgingProgressCard
import com.example.ui.components.ProjectWorkbenchScreen
import com.example.ui.components.ReasoningReviewPanel
import com.example.ui.components.SynthesisShimmerCard
import com.example.ai.PendingAndroidAction
import com.example.data.MAX_ATTACHMENTS_PER_MESSAGE
import com.example.ui.components.ToolConfirmationDialog
import com.example.ui.components.VoiceRecorderSheet
import com.example.ui.components.VoiceSettingsSheet
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Mic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun OmniCriaStudioScreen(
    viewModel: OmniCriaViewModel,
    onOpenAppCheckSetup: () -> Unit = {},
    showAppCheckSetupButton: Boolean = false,
) {
    val studioState by viewModel.studioState.collectAsStateWithLifecycle()
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val filteredSessions by viewModel.filteredSessions.collectAsStateWithLifecycle()
    val allSessions by viewModel.allSessions.collectAsStateWithLifecycle()
    val audioState by viewModel.audioState.collectAsStateWithLifecycle()
    val apiServerState by viewModel.apiServerState.collectAsStateWithLifecycle()
    val apiKeys by viewModel.apiKeys.collectAsStateWithLifecycle()
    val apiRequestLogs by viewModel.apiRequestLogs.collectAsStateWithLifecycle()
    val newlyCreatedKey by viewModel.newlyCreatedKeyPlaintext.collectAsStateWithLifecycle()
    val apiTestResult by viewModel.apiTestResult.collectAsStateWithLifecycle()
    val isTestingApi by viewModel.isTestingApi.collectAsStateWithLifecycle()
    val semanticMemories by viewModel.semanticMemories.collectAsStateWithLifecycle()
    val episodicMemories by viewModel.episodicMemories.collectAsStateWithLifecycle()
    val communicationProfile by viewModel.communicationProfile.collectAsStateWithLifecycle()
    val allProjectsMap by viewModel.allProjectsMap.collectAsStateWithLifecycle()
    val activeProject by viewModel.activeProject.collectAsStateWithLifecycle()
    val activeProjectFiles by viewModel.activeProjectFiles.collectAsStateWithLifecycle()
    val workbenchBusyLabel by viewModel.workbenchBusyLabel.collectAsStateWithLifecycle()
    val fileViewerState by viewModel.fileViewerState.collectAsStateWithLifecycle()
    val sessionGenerationStatuses by viewModel.sessionGenerationStatuses.collectAsStateWithLifecycle()
    val customAiConfig by viewModel.customAiConfig.collectAsStateWithLifecycle()
    val customAiTestResult by viewModel.customAiTestResult.collectAsStateWithLifecycle()
    val isTestingCustomAi by viewModel.isTestingCustomAi.collectAsStateWithLifecycle()
    val toolConnectors by viewModel.toolConnectors.collectAsStateWithLifecycle()
    val pendingToolProposal by viewModel.pendingToolProposal.collectAsStateWithLifecycle()
    val isExecutingTool by viewModel.isExecutingTool.collectAsStateWithLifecycle()
    val isPerceptionBusy by viewModel.isPerceptionBusy.collectAsStateWithLifecycle()
    val voiceSettings by viewModel.voiceSettings.collectAsStateWithLifecycle()
    val pendingAndroidAction by viewModel.pendingAndroidAction.collectAsStateWithLifecycle()

    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    var showAttachSheet by remember { mutableStateOf(false) }
    var showVoiceSheet by remember { mutableStateOf(false) }
    var showVoiceSettingsSheet by remember { mutableStateOf(false) }
    var showCameraSheet by remember { mutableStateOf(false) }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(MAX_ATTACHMENTS_PER_MESSAGE),
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.attachFiles(uris, isFromOpenDocument = false)
        }
    }

    val openDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.attachFiles(uris, isFromOpenDocument = true)
        }
    }

    val createDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*"),
    ) { targetUri ->
        if (targetUri != null) {
            viewModel.exportActiveFileCopyToUri(targetUri)
        }
    }

    var hasAskedNotificationPermission by remember { mutableStateOf(false) }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { /* Even if denied, background scope keeps tasks running uninterrupted. */ }

    val hasAnyActiveTask = sessionGenerationStatuses.isNotEmpty() || !workbenchBusyLabel.isNullOrBlank()
    LaunchedEffect(hasAnyActiveTask) {
        if (hasAnyActiveTask && !hasAskedNotificationPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            hasAskedNotificationPermission = true
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    LaunchedEffect(Unit) {
        viewModel.events.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    val shareTitle = stringResource(R.string.share_chooser_title)
    val onShareArtifact: (ArtifactEntity) -> Unit = { artifact ->
        viewModel.buildShareIntent(artifact) { intent ->
            val chooser = android.content.Intent.createChooser(intent, shareTitle)
            runCatching { context.startActivity(chooser) }
                .onFailure {
                    scope.launch { snackbarHostState.showSnackbar("Nenhum app disponível para compartilhar.") }
                }
        }
    }

    val onExportProjectZip: (Long) -> Unit = { projectId ->
        viewModel.exportProjectZip(projectId) { intent ->
            val chooser = android.content.Intent.createChooser(intent, shareTitle)
            runCatching { context.startActivity(chooser) }
                .onFailure {
                    scope.launch { snackbarHostState.showSnackbar("Nenhum app disponível para exportar.") }
                }
        }
    }

    val isFileViewerOpen = fileViewerState.record != null
    val isWorkbenchOpen = studioState.activeWorkbenchProjectId != null
    BackHandler(enabled = isFileViewerOpen) {
        viewModel.closeFileViewer()
    }
    BackHandler(enabled = !isFileViewerOpen && isWorkbenchOpen) {
        viewModel.closeProjectWorkbench()
    }
    BackHandler(enabled = !isFileViewerOpen && !isWorkbenchOpen && studioState.isMemoryHubOpen) {
        viewModel.closeMemoryHub()
    }
    BackHandler(enabled = !isFileViewerOpen && !isWorkbenchOpen && !studioState.isMemoryHubOpen && studioState.isApiHubOpen) {
        viewModel.closeApiHub()
    }
    BackHandler(enabled = !isFileViewerOpen && !isWorkbenchOpen && !studioState.isMemoryHubOpen && !studioState.isApiHubOpen && studioState.isCanvasFullscreen) {
        viewModel.exitFullscreen()
    }
    BackHandler(enabled = !isFileViewerOpen && !isWorkbenchOpen && !studioState.isMemoryHubOpen && !studioState.isApiHubOpen && !studioState.isCanvasFullscreen && studioState.isInspectorSheetOpen) {
        viewModel.closeInspectorSheet()
    }
    BackHandler(enabled = !isFileViewerOpen && !isWorkbenchOpen && !studioState.isMemoryHubOpen && !studioState.isApiHubOpen && !studioState.isCanvasFullscreen && !studioState.isInspectorSheetOpen && drawerState.isOpen) {
        scope.launch { drawerState.close() }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        ModalNavigationDrawer(
            drawerState = drawerState,
            gesturesEnabled = !studioState.isCanvasFullscreen && !studioState.isInspectorSheetOpen,
            drawerContent = {
                HistoryDrawerContent(
                    sessions = filteredSessions,
                    activeSessionId = studioState.activeSessionId,
                    hasAnySessions = allSessions.isNotEmpty(),
                    searchQuery = studioState.searchQuery,
                    activeFilter = studioState.historyFilter,
                    onSearchChanged = viewModel::onSearchQueryChanged,
                    onFilterSelected = viewModel::onHistoryFilterSelected,
                    onSelectSession = viewModel::selectSession,
                    onNewSession = viewModel::startNewSession,
                    onDeleteSession = viewModel::deleteSession,
                    onCloseDrawer = { scope.launch { drawerState.close() } },
                    sessionGenerationStatuses = sessionGenerationStatuses,
                )
            },
        ) {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val isExpanded = maxWidth >= 840.dp

                Row(modifier = Modifier.fillMaxSize()) {
                    // Main Studio Column
                    Scaffold(
                        modifier = Modifier
                            .weight(if (isExpanded) 0.56f else 1f)
                            .fillMaxHeight(),
                        containerColor = MaterialTheme.colorScheme.background,
                        snackbarHost = { SnackbarHost(snackbarHostState) },
                        topBar = {
                            StudioTopBar(
                                isApiRunning = apiServerState.isRunning,
                                memoryCount = semanticMemories.size + episodicMemories.size,
                                onOpenHistory = { scope.launch { drawerState.open() } },
                                onOpenVoiceSettings = { showVoiceSettingsSheet = true },
                                onOpenMemoryHub = viewModel::openMemoryHub,
                                onOpenApiHub = viewModel::openApiHub,
                                onOpenAppCheckSetup = onOpenAppCheckSetup,
                                showAppCheckSetupButton = showAppCheckSetupButton,
                                onNewSession = viewModel::startNewSession,
                            )
                        },
                        bottomBar = {
                            StudioComposerBar(
                                promptText = studioState.promptText,
                                attachmentPath = studioState.pendingAttachmentPath,
                                pendingAttachments = studioState.pendingAttachments,
                                isBusy = isPerceptionBusy || (studioState.generationStatus !is GenerationStatus.Idle &&
                                    studioState.generationStatus !is GenerationStatus.Error),
                                onPromptChanged = viewModel::onPromptChanged,
                                onAttachClick = { showAttachSheet = true },
                                onMicClick = { showVoiceSheet = true },
                                onCameraClick = { showCameraSheet = true },
                                onRemoveAttachment = viewModel::clearPendingAttachment,
                                onRemoveFileAttachment = viewModel::removePendingAttachment,
                                onOpenFileAttachment = viewModel::openFileViewer,
                                onSend = { viewModel.submitPrompt() },
                                onStop = viewModel::stopGeneration,
                            )
                        },
                    ) { innerPadding ->
                        StudioFeedArea(
                            messages = messages,
                            generationStatus = studioState.generationStatus,
                            audioState = audioState,
                            projectsById = allProjectsMap,
                            onOpenInspector = { artifact ->
                                viewModel.openArtifact(
                                    artifact = artifact,
                                    openFullscreen = false,
                                    openSheet = !isExpanded,
                                )
                            },
                            onOpenFullscreen = { artifact ->
                                viewModel.openArtifact(artifact, openFullscreen = true)
                            },
                            onShare = onShareArtifact,
                            onToggleAudio = viewModel::toggleAudioArtifact,
                            onSeekAudio = viewModel::seekAudio,
                            onSpeakMessage = viewModel::toggleSpeakMessage,
                            onOpenProject = viewModel::openProjectWorkbench,
                            onExportProjectZip = onExportProjectZip,
                            onOpenAttachment = viewModel::openFileViewer,
                            onRetry = viewModel::retryLastFailedPrompt,
                            onDismissError = viewModel::dismissError,
                            onOpenCustomApi = viewModel::openApiHub,
                            onFeedback = { msgId, isPositive, note ->
                                viewModel.submitMessageFeedback(msgId, isPositive, note)
                            },
                            onRequestAndroidAction = viewModel::requestAndroidAction,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(innerPadding),
                        )
                    }

                    // Expanded Screen Side-by-Side Live Inspector Pane
                    if (isExpanded) {
                        VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        ArtifactInspectorPane(
                            artifact = studioState.activeArtifact,
                            inspectorTab = studioState.inspectorTab,
                            isFullscreen = false,
                            audioState = audioState,
                            onTabSelected = viewModel::onInspectorTabSelected,
                            onToggleFullscreen = viewModel::enterFullscreen,
                            onClose = null,
                            onShare = onShareArtifact,
                            onToggleAudio = viewModel::toggleAudioArtifact,
                            onSeekAudio = viewModel::seekAudio,
                            isRepairingCanvas = studioState.isRepairingCanvas,
                            onAutoRepairCanvas = viewModel::autoRepairCanvasArtifact,
                            modifier = Modifier
                                .weight(0.44f)
                                .fillMaxHeight()
                                .statusBarsPadding()
                                .navigationBarsPadding(),
                        )
                    }
                }
            }
        }

        // Compact Inspector Overlay (keeps WebView interactive and crisp)
        AnimatedVisibility(
            visible = studioState.isInspectorSheetOpen && !studioState.isCanvasFullscreen && studioState.activeArtifact != null,
            enter = fadeIn() + slideInVertically { it / 6 },
            exit = fadeOut() + slideOutVertically { it / 6 },
        ) {
            ArtifactInspectorPane(
                artifact = studioState.activeArtifact,
                inspectorTab = studioState.inspectorTab,
                isFullscreen = true,
                audioState = audioState,
                onTabSelected = viewModel::onInspectorTabSelected,
                onToggleFullscreen = viewModel::enterFullscreen,
                onClose = viewModel::closeInspectorSheet,
                onShare = onShareArtifact,
                onToggleAudio = viewModel::toggleAudioArtifact,
                onSeekAudio = viewModel::seekAudio,
                isRepairingCanvas = studioState.isRepairingCanvas,
                onAutoRepairCanvas = viewModel::autoRepairCanvasArtifact,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // Fullscreen Canvas / Image Modal
        AnimatedVisibility(
            visible = studioState.isCanvasFullscreen && studioState.activeArtifact != null,
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            ArtifactInspectorPane(
                artifact = studioState.activeArtifact,
                inspectorTab = studioState.inspectorTab,
                isFullscreen = true,
                audioState = audioState,
                onTabSelected = viewModel::onInspectorTabSelected,
                onToggleFullscreen = viewModel::exitFullscreen,
                onClose = viewModel::exitFullscreen,
                onShare = onShareArtifact,
                onToggleAudio = viewModel::toggleAudioArtifact,
                onSeekAudio = viewModel::seekAudio,
                isRepairingCanvas = studioState.isRepairingCanvas,
                onAutoRepairCanvas = viewModel::autoRepairCanvasArtifact,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // OmniCria API Hub Overlay
        AnimatedVisibility(
            visible = studioState.isApiHubOpen,
            enter = fadeIn() + slideInVertically { it / 8 },
            exit = fadeOut() + slideOutVertically { it / 8 },
        ) {
            ApiHubScreen(
                serverState = apiServerState,
                apiKeys = apiKeys,
                requestLogs = apiRequestLogs,
                newlyCreatedKeyPlaintext = newlyCreatedKey,
                testResult = apiTestResult,
                isTesting = isTestingApi,
                customAiConfig = customAiConfig,
                customAiTestResult = customAiTestResult,
                isTestingCustomAi = isTestingCustomAi,
                onSaveCustomAiConfig = viewModel::saveCustomAiConfig,
                onClearCustomAiConfig = viewModel::clearCustomAiConfig,
                onTestCustomAiConnection = viewModel::testCustomAiConnection,
                onClearCustomAiTestResult = viewModel::clearCustomAiTestResult,
                onToggleLan = viewModel::toggleApiLan,
                onChangePort = viewModel::updateApiPort,
                onCreateKey = viewModel::createApiKey,
                onDismissNewKey = viewModel::dismissNewApiKey,
                onRevokeKey = viewModel::revokeApiKey,
                onDeleteKey = viewModel::deleteApiKey,
                onTestHealth = viewModel::testApiHealth,
                onTestGenerate = viewModel::testApiGenerate,
                onClearLogs = viewModel::clearApiLogs,
                onBack = viewModel::closeApiHub,
                toolConnectors = toolConnectors,
                onSaveToolConnector = viewModel::saveToolConnector,
                onDeleteToolConnector = viewModel::deleteToolConnector,
                onRequestToolTest = viewModel::requestManualToolTest,
            )
        }

        // Long-Term Memory Hub Overlay
        AnimatedVisibility(
            visible = studioState.isMemoryHubOpen,
            enter = fadeIn() + slideInVertically { it / 8 },
            exit = fadeOut() + slideOutVertically { it / 8 },
        ) {
            MemoryHubScreen(
                semanticMemories = semanticMemories,
                episodicMemories = episodicMemories,
                communicationProfile = communicationProfile,
                onAddSemanticMemory = viewModel::addSemanticMemory,
                onUpdateSemanticMemory = viewModel::updateSemanticMemory,
                onTogglePinMemory = viewModel::togglePinSemanticMemory,
                onDeleteSemanticMemory = viewModel::deleteSemanticMemory,
                onDeleteEpisodicMemory = viewModel::deleteEpisodicMemory,
                onOpenSourceSession = viewModel::openSessionFromMemory,
                onUpdateProfile = viewModel::updateCommunicationProfile,
                onResetProfile = viewModel::resetCommunicationProfile,
                onBack = viewModel::closeMemoryHub,
            )
        }

        // Multi-File Project Workbench Overlay
        val currentWorkbenchProject = activeProject
        AnimatedVisibility(
            visible = studioState.activeWorkbenchProjectId != null && currentWorkbenchProject != null,
            enter = fadeIn() + slideInVertically { it / 8 },
            exit = fadeOut() + slideOutVertically { it / 8 },
        ) {
            if (currentWorkbenchProject != null) {
                val forgingThisProject = sessionGenerationStatuses.values
                    .filterIsInstance<GenerationStatus.ForgingProject>()
                    .firstOrNull { it.projectId == currentWorkbenchProject.id }
                ProjectWorkbenchScreen(
                    project = currentWorkbenchProject,
                    files = activeProjectFiles,
                    isBusy = workbenchBusyLabel != null || forgingThisProject != null,
                    busyLabel = workbenchBusyLabel ?: forgingThisProject?.phaseLabel,
                    onClose = viewModel::closeProjectWorkbench,
                    onExportZip = { onExportProjectZip(currentWorkbenchProject.id) },
                    onReaudit = { viewModel.reauditProject(currentWorkbenchProject.id) },
                    onPolishProject = { viewModel.polishProject(currentWorkbenchProject.id) },
                    onExpandProject = { prompt -> viewModel.expandProject(currentWorkbenchProject.id, prompt) },
                    onRefineFile = { fileId, instruction ->
                        viewModel.refineProjectFile(currentWorkbenchProject.id, fileId, instruction)
                    },
                    onSaveFileContent = { fileId, newContent ->
                        viewModel.saveProjectFileContent(currentWorkbenchProject.id, fileId, newContent)
                    },
                    onSimulateEdgeCases = { viewModel.runSyntheticCheckForProject(currentWorkbenchProject.id) },
                )
            }
        }

        // 512 MB File Viewer / Search / Hex / Archive / Editor Overlay
        AnimatedVisibility(
            visible = fileViewerState.record != null,
            enter = fadeIn() + slideInVertically { it / 8 },
            exit = fadeOut() + slideOutVertically { it / 8 },
        ) {
            FileViewerEditorScreen(
                state = fileViewerState,
                onClose = viewModel::closeFileViewer,
                onSelectTab = viewModel::selectFileViewerTab,
                onLoadTextPage = viewModel::loadFileTextPage,
                onLoadHexPage = viewModel::loadFileHexPage,
                onToggleEditMode = viewModel::toggleFileEditMode,
                onEditedTextChange = viewModel::updateFileEditedText,
                onSaveChanges = viewModel::saveActiveFileChanges,
                onExportCopy = {
                    val suggested = fileViewerState.record?.displayName ?: "arquivo_editado"
                    createDocumentLauncher.launch(suggested)
                },
                onAiEditWindow = viewModel::aiEditActiveFileWindow,
                onSearchQueryChange = viewModel::updateFileSearchQuery,
                onExecuteSearch = viewModel::executeFileSearch,
                onJumpToSearchPage = viewModel::jumpToFileSearchPage,
                onOpenZipEntry = viewModel::openZipEntry,
                onCloseZipEntry = viewModel::closeZipEntry,
                onDismissBanner = viewModel::dismissFileViewerBanner,
            )
        }

        if (showAttachSheet) {
            AttachmentPickerSheet(
                onPickImage = {
                    photoPickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
                onPickFile = {
                    openDocumentLauncher.launch(arrayOf("*/*"))
                },
                onDismiss = { showAttachSheet = false },
            )
        }

        if (showVoiceSheet) {
            VoiceRecorderSheet(
                onDismiss = { showVoiceSheet = false },
                onSubmitAudio = { file, targetLanguage ->
                    viewModel.submitVoiceRecording(file, targetLanguage)
                },
            )
        }

        if (showCameraSheet) {
            CameraPerceptionSheet(
                onDismiss = { showCameraSheet = false },
                onSubmitCapture = { frames, modeLabel, question ->
                    viewModel.submitCameraCapture(frames, modeLabel, question)
                },
            )
        }

        val proposal = pendingToolProposal
        if (proposal != null) {
            ToolConfirmationDialog(
                proposal = proposal,
                isExecuting = isExecutingTool,
                onConfirm = { editedPayload -> viewModel.confirmAndExecutePendingTool(editedPayload) },
                onDismiss = viewModel::dismissPendingTool,
            )
        }

        if (showVoiceSettingsSheet) {
            VoiceSettingsSheet(
                settings = voiceSettings,
                isPreviewLoading = audioState.loadingVoiceMessageId == -900_001L,
                isPreviewPlaying = audioState.activeTtsMessageId == -900_001L,
                onUpdateSettings = viewModel::updateVoiceSettings,
                onPreviewVoice = viewModel::previewFemaleVoice,
                onDismiss = { showVoiceSettingsSheet = false },
            )
        }

        val androidAction = pendingAndroidAction
        if (androidAction != null) {
            AlertDialog(
                onDismissRequest = viewModel::dismissPendingAndroidAction,
                title = { Text(stringResource(R.string.rich_agent_dialog_title)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "${androidAction.type.labelPt}: ${androidAction.title}",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        if (androidAction.summary.isNotBlank()) {
                            Text(
                                text = androidAction.summary,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                        if (androidAction.primaryValue.isNotBlank()) {
                            Text(
                                text = androidAction.primaryValue,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            text = stringResource(R.string.rich_agent_dialog_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = { viewModel.confirmPendingAndroidAction(context) },
                        modifier = Modifier.testTag("confirm_android_action_button"),
                    ) {
                        Text(stringResource(R.string.rich_agent_confirm))
                    }
                },
                dismissButton = {
                    TextButton(onClick = viewModel::dismissPendingAndroidAction) {
                        Text(stringResource(R.string.action_cancel))
                    }
                },
            )
        }
    }
}

@Composable
private fun StudioTopBar(
    isApiRunning: Boolean,
    memoryCount: Int,
    onOpenHistory: () -> Unit,
    onOpenVoiceSettings: () -> Unit,
    onOpenMemoryHub: () -> Unit,
    onOpenApiHub: () -> Unit,
    onOpenAppCheckSetup: () -> Unit,
    showAppCheckSetupButton: Boolean,
    onNewSession: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.background,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.statusBarsPadding()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(58.dp)
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = onOpenHistory,
                    modifier = Modifier.testTag("open_history_button"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Menu,
                        contentDescription = stringResource(R.string.cd_open_history),
                        tint = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.size(22.dp),
                    )
                }

                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 6.dp),
                )

                IconButton(
                    onClick = onOpenVoiceSettings,
                    modifier = Modifier.testTag("voice_settings_button"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.RecordVoiceOver,
                        contentDescription = stringResource(R.string.cd_voice_settings),
                        tint = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.size(21.dp),
                    )
                }

                IconButton(
                    onClick = onOpenMemoryHub,
                    modifier = Modifier.testTag("open_memory_hub_button"),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Outlined.Psychology,
                            contentDescription = stringResource(R.string.cd_open_memory_hub),
                            tint = if (memoryCount > 0) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.size(22.dp),
                        )
                        if (memoryCount > 0) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary),
                            )
                        }
                    }
                }

                IconButton(
                    onClick = onOpenApiHub,
                    modifier = Modifier.testTag("open_api_hub_button"),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Outlined.Api,
                            contentDescription = stringResource(R.string.cd_open_api_hub),
                            tint = if (isApiRunning) MaterialTheme.colorScheme.secondary
                            else MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.size(22.dp),
                        )
                        if (isApiRunning) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.secondary),
                            )
                        }
                    }
                }

                if (showAppCheckSetupButton) {
                    IconButton(
                        onClick = onOpenAppCheckSetup,
                        modifier = Modifier.testTag("app_check_setup_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Lock,
                            contentDescription = "Configurar autenticação da IA",
                            tint = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.size(21.dp),
                        )
                    }
                }

                IconButton(
                    onClick = onNewSession,
                    modifier = Modifier.testTag("new_session_button"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Add,
                        contentDescription = stringResource(R.string.cd_new_session),
                        tint = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
                thickness = 1.dp,
            )
        }
    }
}

@Composable
private fun StudioFeedArea(
    messages: List<MessageWithArtifacts>,
    generationStatus: GenerationStatus,
    audioState: AudioPlaybackState,
    projectsById: Map<Long, ProjectEntity>,
    onOpenInspector: (ArtifactEntity) -> Unit,
    onOpenFullscreen: (ArtifactEntity) -> Unit,
    onShare: (ArtifactEntity) -> Unit,
    onToggleAudio: (String) -> Unit,
    onSeekAudio: (Int) -> Unit,
    onSpeakMessage: (Long, String) -> Unit,
    onOpenProject: (Long) -> Unit,
    onExportProjectZip: (Long) -> Unit,
    onOpenAttachment: (AttachmentRecord) -> Unit,
    onRetry: () -> Unit,
    onDismissError: () -> Unit,
    onOpenCustomApi: () -> Unit,
    onFeedback: (Long, Boolean, String) -> Unit = { _, _, _ -> },
    onRequestAndroidAction: (PendingAndroidAction) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()

    LaunchedEffect(messages.size, generationStatus) {
        val lastIdx = listState.layoutInfo.totalItemsCount - 1
        if (lastIdx >= 0) {
            listState.animateScrollToItem(lastIdx)
        }
    }

    if (messages.isEmpty() && generationStatus is GenerationStatus.Idle) {
        // Serene minimalist empty welcome state — zero hardcoded capability lists
        Box(
            modifier = modifier.padding(horizontal = 28.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier.widthIn(max = 460.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Image(
                    painter = painterResource(id = R.drawable.img_studio_emblem_1798228951490),
                    contentDescription = stringResource(R.string.cd_studio_emblem),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(168.dp)
                        .clip(RoundedCornerShape(36.dp)),
                )
                Spacer(modifier = Modifier.height(24.dp))
                Text(
                    text = stringResource(R.string.welcome_headline),
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = stringResource(R.string.welcome_subtitle),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
        return
    }

    LazyColumn(
        state = listState,
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        items(messages, key = { it.message.id }) { item ->
            val streamingOverride = (generationStatus as? GenerationStatus.StreamingText)
                ?.takeIf { it.messageId == item.message.id }
                ?.text

            MessageBlock(
                item = item,
                streamingText = streamingOverride,
                isSpeaking = audioState.activeTtsMessageId == item.message.id,
                audioState = audioState,
                projectsById = projectsById,
                onOpenInspector = onOpenInspector,
                onOpenFullscreen = onOpenFullscreen,
                onShare = onShare,
                onToggleAudio = onToggleAudio,
                onSeekAudio = onSeekAudio,
                onSpeakMessage = onSpeakMessage,
                onOpenProject = onOpenProject,
                onExportProjectZip = onExportProjectZip,
                onOpenAttachment = onOpenAttachment,
                onFeedback = onFeedback,
                onRequestAndroidAction = onRequestAndroidAction,
            )
        }

        // Active Synthesis / Cognitive Status Card
        when (generationStatus) {
            is GenerationStatus.ReadingFiles -> item(key = "status_reading_files") {
                SynthesisShimmerCard(
                    statusLabel = stringResource(R.string.status_reading_files),
                    modifier = Modifier.widthIn(max = 680.dp),
                )
            }
            is GenerationStatus.RecallingMemory -> item(key = "status_memory") {
                SynthesisShimmerCard(
                    statusLabel = stringResource(R.string.status_recalling_memory),
                    modifier = Modifier.widthIn(max = 680.dp),
                )
            }
            is GenerationStatus.Interpreting -> item(key = "status_interpreting") {
                SynthesisShimmerCard(
                    statusLabel = stringResource(R.string.status_interpreting),
                    modifier = Modifier.widthIn(max = 680.dp),
                )
            }
            is GenerationStatus.Researching -> item(key = "status_researching") {
                val statsDetail = if (generationStatus.sitesVisited > 0) {
                    "${generationStatus.sitesVisited}/${generationStatus.targetSites} sites · ${generationStatus.uniqueDomains} domínios"
                } else {
                    "Meta: até ${generationStatus.targetSites} fontes reais"
                }
                SynthesisShimmerCard(
                    statusLabel = generationStatus.phaseLabel,
                    detailText = statsDetail,
                    modifier = Modifier.widthIn(max = 680.dp),
                )
            }
            is GenerationStatus.Planning -> item(key = "status_planning") {
                SynthesisShimmerCard(
                    statusLabel = stringResource(R.string.status_planning_strategy, generationStatus.label),
                    modifier = Modifier.widthIn(max = 680.dp),
                )
            }
            is GenerationStatus.BuildingCanvas -> item(key = "status_canvas") {
                val kbText = if (generationStatus.generatedChars > 0) {
                    "${generationStatus.title} · ${generationStatus.generatedChars} caracteres"
                } else generationStatus.title
                SynthesisShimmerCard(
                    statusLabel = generationStatus.phaseLabel.ifBlank {
                        stringResource(R.string.status_creating_canvas)
                    },
                    detailText = kbText,
                    showLargeFrame = true,
                    modifier = Modifier.widthIn(max = 680.dp),
                )
            }
            is GenerationStatus.ForgingProject -> item(key = "status_forging_project") {
                ProjectForgingProgressCard(
                    phaseLabel = generationStatus.phaseLabel,
                    projectName = generationStatus.projectName,
                    currentFilePath = generationStatus.currentFilePath,
                    completedFiles = generationStatus.completedFiles,
                    totalFiles = generationStatus.totalFiles,
                    generatedChars = generationStatus.generatedChars,
                    onOpenLive = generationStatus.projectId?.let { pid -> { onOpenProject(pid) } },
                    modifier = Modifier.widthIn(max = 680.dp),
                )
            }
            is GenerationStatus.SynthesizingImage -> item(key = "status_image") {
                SynthesisShimmerCard(
                    statusLabel = stringResource(R.string.status_creating_image),
                    detailText = generationStatus.title,
                    showLargeFrame = true,
                    modifier = Modifier.widthIn(max = 680.dp),
                )
            }
            is GenerationStatus.SynthesizingAudio -> item(key = "status_audio") {
                SynthesisShimmerCard(
                    statusLabel = stringResource(R.string.status_creating_audio),
                    detailText = generationStatus.title,
                    modifier = Modifier.widthIn(max = 680.dp),
                )
            }
            is GenerationStatus.Reviewing -> item(key = "status_reviewing") {
                SynthesisShimmerCard(
                    statusLabel = stringResource(
                        R.string.status_reviewing_pass,
                        generationStatus.pass,
                        generationStatus.maxPasses,
                    ),
                    modifier = Modifier.widthIn(max = 680.dp),
                )
            }
            is GenerationStatus.Refining -> item(key = "status_refining") {
                SynthesisShimmerCard(
                    statusLabel = stringResource(R.string.status_refining_draft),
                    modifier = Modifier.widthIn(max = 680.dp),
                )
            }
            is GenerationStatus.Error -> item(key = "status_error") {
                ErrorBannerCard(
                    message = generationStatus.message,
                    onRetry = onRetry,
                    onDismiss = onDismissError,
                    onOpenCustomApi = onOpenCustomApi,
                    modifier = Modifier.widthIn(max = 680.dp),
                )
            }
            else -> Unit
        }
    }
}

@Composable
private fun MessageBlock(
    item: MessageWithArtifacts,
    streamingText: String?,
    isSpeaking: Boolean,
    audioState: AudioPlaybackState,
    projectsById: Map<Long, ProjectEntity>,
    onOpenInspector: (ArtifactEntity) -> Unit,
    onOpenFullscreen: (ArtifactEntity) -> Unit,
    onShare: (ArtifactEntity) -> Unit,
    onToggleAudio: (String) -> Unit,
    onSeekAudio: (Int) -> Unit,
    onSpeakMessage: (Long, String) -> Unit,
    onOpenProject: (Long) -> Unit,
    onExportProjectZip: (Long) -> Unit,
    onOpenAttachment: (AttachmentRecord) -> Unit,
    onFeedback: (Long, Boolean, String) -> Unit = { _, _, _ -> },
    onRequestAndroidAction: (PendingAndroidAction) -> Unit = {},
) {
    val msg = item.message
    val displayText = streamingText ?: msg.content
    val clipboard = LocalClipboardManager.current

    Column(
        modifier = Modifier
            .widthIn(max = 680.dp)
            .fillMaxWidth(),
        horizontalAlignment = if (msg.role == MessageRole.USER) Alignment.End else Alignment.Start,
    ) {
        if (msg.role == MessageRole.USER) {
            Surface(
                shape = RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.widthIn(max = 520.dp),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val messageAttachments = remember(msg.attachmentsJson) {
                        AttachmentRecord.deserializeList(msg.attachmentsJson)
                    }
                    if (!msg.attachmentPath.isNullOrBlank()) {
                        LocalThumbnailImage(
                            path = msg.attachmentPath,
                            contentDescription = stringResource(R.string.cd_attached_image),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(160.dp)
                                .clip(RoundedCornerShape(12.dp)),
                        )
                    }
                    if (messageAttachments.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            messageAttachments.forEach { rec ->
                                AttachmentChipCard(
                                    record = rec,
                                    onClick = { onOpenAttachment(rec) },
                                )
                            }
                        }
                    }
                    Text(
                        text = msg.content,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        } else {
            // Model Response — clean editorial presentation directly on canvas
            if (displayText.isNotBlank() || item.artifacts.isNotEmpty() || item.reasoningTrace != null) {
                Text(
                    text = stringResource(R.string.role_ai),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(bottom = 6.dp),
                )
            }

            if (item.reasoningTrace != null && streamingText == null) {
                ReasoningReviewPanel(
                    trace = item.reasoningTrace,
                    onFeedback = onFeedback,
                    modifier = Modifier.padding(bottom = 10.dp),
                )
            }

            if (displayText.isNotBlank()) {
                FormattedContent(
                    text = displayText,
                    onRequestAndroidAction = onRequestAndroidAction,
                )
            }

            if (item.artifacts.isNotEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    item.artifacts.forEach { artifact ->
                        ArtifactCardRouter(
                            artifact = artifact,
                            audioState = audioState,
                            onOpenInspector = onOpenInspector,
                            onOpenFullscreen = onOpenFullscreen,
                            onShare = onShare,
                            onToggleAudio = onToggleAudio,
                            onSeekAudio = onSeekAudio,
                            projectsById = projectsById,
                            onOpenProject = onOpenProject,
                            onExportProjectZip = onExportProjectZip,
                        )
                    }
                }
            }

            if (displayText.isNotBlank() && streamingText == null) {
                Row(
                    modifier = Modifier.padding(top = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(0.dp),
                ) {
                    IconButton(
                        onClick = { clipboard.setText(AnnotatedString(displayText)) },
                        modifier = Modifier.testTag("copy_message_button_${msg.id}"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ContentCopy,
                            contentDescription = stringResource(R.string.action_copy),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    val isVoiceLoading = audioState.loadingVoiceMessageId == msg.id
                    IconButton(
                        onClick = { onSpeakMessage(msg.id, displayText) },
                        modifier = Modifier.testTag("speak_message_button_${msg.id}"),
                    ) {
                        if (isVoiceLoading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(17.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        } else {
                            Icon(
                                imageVector = if (isSpeaking) Icons.Outlined.StopCircle else Icons.Outlined.VolumeUp,
                                contentDescription = stringResource(
                                    if (isSpeaking) R.string.action_stop_reading else R.string.action_read_aloud
                                ),
                                tint = if (isSpeaking) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(19.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ErrorBannerCard(
    message: String,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
    onOpenCustomApi: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.28f)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.ErrorOutline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = stringResource(R.string.status_error_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = onOpenCustomApi,
                        modifier = Modifier.testTag("open_custom_api_from_error_button"),
                    ) {
                        Text(
                            text = stringResource(R.string.custom_ai_action_open),
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                        )
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("dismiss_error_button"),
                    ) {
                        Text(
                            text = stringResource(R.string.action_dismiss),
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            maxLines = 1,
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = onRetry,
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.testTag("retry_generation_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.action_retry),
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StudioComposerBar(
    promptText: String,
    attachmentPath: String?,
    pendingAttachments: List<AttachmentRecord>,
    isBusy: Boolean,
    onPromptChanged: (String) -> Unit,
    onAttachClick: () -> Unit,
    onMicClick: () -> Unit = {},
    onCameraClick: () -> Unit = {},
    onRemoveAttachment: () -> Unit,
    onRemoveFileAttachment: (String) -> Unit,
    onOpenFileAttachment: (AttachmentRecord) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
) {
    val canSend = promptText.isNotBlank() || attachmentPath != null || pendingAttachments.isNotEmpty()

    Surface(
        color = MaterialTheme.colorScheme.background,
        modifier = Modifier
            .fillMaxWidth()
            .imePadding()
            .navigationBarsPadding(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                modifier = Modifier
                    .widthIn(max = 680.dp)
                    .fillMaxWidth(),
                shape = RoundedCornerShape(26.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                shadowElevation = 2.dp,
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    if (pendingAttachments.isNotEmpty()) {
                        PendingAttachmentsRow(
                            attachments = pendingAttachments,
                            onRemove = onRemoveFileAttachment,
                            onOpen = onOpenFileAttachment,
                            onClearAll = onRemoveAttachment,
                            maxAttachments = MAX_ATTACHMENTS_PER_MESSAGE,
                        )
                    }
                    if (!attachmentPath.isNullOrBlank()) {
                        Box(
                            modifier = Modifier
                                .padding(start = 14.dp, top = 12.dp)
                                .size(76.dp),
                        ) {
                            LocalThumbnailImage(
                                path = attachmentPath,
                                contentDescription = stringResource(R.string.cd_attached_image),
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(RoundedCornerShape(12.dp)),
                            )
                            IconButton(
                                onClick = onRemoveAttachment,
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .testTag("remove_attachment_button"),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(22.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.8f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Close,
                                        contentDescription = stringResource(R.string.cd_remove_attachment),
                                        tint = MaterialTheme.colorScheme.inverseOnSurface,
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 4.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        IconButton(
                            onClick = onAttachClick,
                            enabled = !isBusy,
                            modifier = Modifier.testTag("attach_image_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.AttachFile,
                                contentDescription = stringResource(R.string.cd_attach_file),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        IconButton(
                            onClick = onMicClick,
                            enabled = !isBusy,
                            modifier = Modifier.testTag("voice_input_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Mic,
                                contentDescription = stringResource(R.string.cd_voice_input),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        IconButton(
                            onClick = onCameraClick,
                            enabled = !isBusy,
                            modifier = Modifier.testTag("camera_input_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.CameraAlt,
                                contentDescription = stringResource(R.string.cd_camera_input),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp),
                            )
                        }

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .padding(vertical = 12.dp, horizontal = 4.dp),
                        ) {
                            if (promptText.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.prompt_placeholder),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                                )
                            }
                            BasicTextField(
                                value = promptText,
                                onValueChange = onPromptChanged,
                                textStyle = MaterialTheme.typography.bodyLarge.copy(
                                    color = MaterialTheme.colorScheme.onSurface,
                                ),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                maxLines = 5,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                keyboardActions = KeyboardActions(
                                    onSend = { if (canSend && !isBusy) onSend() }
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("prompt_input"),
                            )
                        }

                        if (isBusy) {
                            IconButton(
                                onClick = onStop,
                                modifier = Modifier.testTag("stop_generation_button"),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.onSurface),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Stop,
                                        contentDescription = stringResource(R.string.cd_stop_generation),
                                        tint = MaterialTheme.colorScheme.surface,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        } else {
                            IconButton(
                                onClick = onSend,
                                enabled = canSend,
                                modifier = Modifier.testTag("send_prompt_button"),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (canSend) MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.surfaceContainerHigh
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.ArrowUpward,
                                        contentDescription = stringResource(R.string.cd_send_prompt),
                                        tint = if (canSend) MaterialTheme.colorScheme.onPrimary
                                        else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LocalThumbnailImage(
    path: String,
    contentDescription: String,
    modifier: Modifier = Modifier,
) {
    val bitmap by produceState<Bitmap?>(initialValue = null, key1 = path) {
        value = withContext(Dispatchers.IO) {
            LocalMediaStore.decodeSampledFile(path, maxDim = 320)
        }
    }
    val loaded = bitmap
    if (loaded != null) {
        Image(
            bitmap = loaded.asImageBitmap(),
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            modifier = modifier,
        )
    } else {
        Box(
            modifier = modifier.background(MaterialTheme.colorScheme.surfaceContainer),
        )
    }
}
