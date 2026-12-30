package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.HealthAndSafety
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ai.AndroidProjectValidator
import com.example.ai.AndroidValidationReport
import com.example.ai.CheckSeverity
import com.example.data.BundledProjectPreview
import com.example.data.ProjectEntity
import com.example.data.ProjectFileEntity
import com.example.data.ProjectHtmlBundler
import com.example.data.ProjectStatus
import com.example.ui.theme.JetBrainsMonoFamily
import org.json.JSONArray

private enum class WorkbenchTab {
    PREVIEW,
    FILES,
    ARCHITECTURE,
    EXPAND,
}

@Composable
fun ProjectWorkbenchScreen(
    project: ProjectEntity,
    files: List<ProjectFileEntity>,
    isBusy: Boolean,
    busyLabel: String?,
    onClose: () -> Unit,
    onExportZip: () -> Unit,
    onReaudit: () -> Unit,
    onPolishProject: () -> Unit,
    onExpandProject: (String) -> Unit,
    onRefineFile: (Long, String) -> Unit,
    onSaveFileContent: (Long, String) -> Unit,
    onSimulateEdgeCases: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val clipboard = LocalClipboardManager.current
    val bundledPreview = remember(files) { ProjectHtmlBundler.bundleForPreview(files) }
    val availableTabs = remember(bundledPreview != null) {
        buildList {
            if (bundledPreview != null) add(WorkbenchTab.PREVIEW)
            add(WorkbenchTab.FILES)
            add(WorkbenchTab.ARCHITECTURE)
            add(WorkbenchTab.EXPAND)
        }
    }

    var selectedTab by remember(project.id) {
        mutableStateOf(if (bundledPreview != null) WorkbenchTab.PREVIEW else WorkbenchTab.FILES)
    }
    var selectedFileId by remember(project.id) { mutableStateOf<Long?>(null) }
    var refineTargetFile by remember { mutableStateOf<ProjectFileEntity?>(null) }
    var refineInstruction by remember { mutableStateOf("") }
    var expandPrompt by remember { mutableStateOf("") }
    var copiedBanner by remember { mutableStateOf<String?>(null) }

    val selectedFile = remember(files, selectedFileId) {
        files.firstOrNull { it.id == selectedFileId } ?: files.firstOrNull()
    }

    LaunchedEffect(files.size) {
        if (selectedFileId == null && files.isNotEmpty()) {
            selectedFileId = files.first().id
        }
    }

    LaunchedEffect(availableTabs) {
        if (selectedTab !in availableTabs) {
            selectedTab = availableTabs.firstOrNull() ?: WorkbenchTab.FILES
        }
    }

    val groupedFiles = remember(files) {
        files.groupBy { file ->
            val idx = file.relativePath.lastIndexOf('/')
            if (idx > 0) file.relativePath.substring(0, idx) else "/"
        }.toSortedMap()
    }

    val auditIssues = remember(project.auditIssuesJson) { parseJsonStringList(project.auditIssuesJson) }
    val auditFixes = remember(project.auditFixesJson) { parseJsonStringList(project.auditFixesJson) }
    val androidReport = remember(files) { AndroidProjectValidator.validate(files) }

    Surface(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            // Top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.testTag("close_project_workbench_button"),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = stringResource(R.string.cd_close_workbench),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = project.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(
                            R.string.project_stats_format,
                            files.size,
                            files.sumOf { it.lineCount },
                        ) + " · " + project.projectType,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                FilledTonalButton(
                    onClick = onExportZip,
                    enabled = files.isNotEmpty(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier.testTag("workbench_export_zip_button"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.FolderZip,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.project_action_zip))
                }
            }

            if (isBusy || project.status == ProjectStatus.FORGING) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp),
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = busyLabel ?: stringResource(R.string.project_status_forging),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            if (copiedBanner != null) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { copiedBanner = null },
                ) {
                    Text(
                        text = copiedBanner.orEmpty(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    )
                }
            }

            val selectedTabIndex = availableTabs.indexOf(selectedTab).coerceAtLeast(0)
            TabRow(
                selectedTabIndex = selectedTabIndex,
                containerColor = MaterialTheme.colorScheme.surface,
            ) {
                availableTabs.forEach { tab ->
                    val label = when (tab) {
                        WorkbenchTab.PREVIEW -> stringResource(R.string.project_tab_preview)
                        WorkbenchTab.FILES -> stringResource(R.string.project_tab_files)
                        WorkbenchTab.ARCHITECTURE -> stringResource(R.string.project_tab_architecture)
                        WorkbenchTab.EXPAND -> stringResource(R.string.project_tab_expand)
                    }
                    Tab(
                        selected = selectedTab == tab,
                        onClick = { selectedTab = tab },
                        text = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        modifier = Modifier.testTag("workbench_tab_${tab.name.lowercase()}"),
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            when (selectedTab) {
                WorkbenchTab.PREVIEW -> {
                    val preview = bundledPreview
                    if (preview != null) {
                        ProjectLivePreviewTab(
                            preview = preview,
                            isBusy = isBusy,
                            onAutoFixError = { errReport ->
                                val entryFile = files.firstOrNull { it.relativePath == preview.entryPath }
                                if (entryFile != null) {
                                    onRefineFile(
                                        entryFile.id,
                                        "Corrija este erro detectado em execução ao vivo no navegador:\n$errReport",
                                    )
                                }
                            },
                        )
                    }
                }

                WorkbenchTab.FILES -> FilesTabContent(
                    groupedFiles = groupedFiles,
                    selectedFile = selectedFile,
                    isBusy = isBusy,
                    onSelectFile = { selectedFileId = it.id },
                    onCopyFile = { file ->
                        clipboard.setText(AnnotatedString(file.content))
                        copiedBanner = "Copiado: ${file.relativePath}"
                    },
                    onOpenRefine = { file ->
                        refineTargetFile = file
                        refineInstruction = ""
                    },
                    onSaveFile = { fileId, newContent ->
                        onSaveFileContent(fileId, newContent)
                        copiedBanner = "Arquivo salvo no projeto."
                    },
                )

                WorkbenchTab.ARCHITECTURE -> ArchitectureTabContent(
                    project = project,
                    androidReport = androidReport,
                    auditIssues = auditIssues,
                    auditFixes = auditFixes,
                    isBusy = isBusy,
                    onCopyCommand = { cmd ->
                        clipboard.setText(AnnotatedString(cmd))
                        copiedBanner = "Comando copiado."
                    },
                    onReaudit = onReaudit,
                    onPolishProject = onPolishProject,
                    onExportZip = onExportZip,
                    hasFiles = files.isNotEmpty(),
                    onSimulateEdgeCases = onSimulateEdgeCases,
                )

                WorkbenchTab.EXPAND -> ExpandTabContent(
                    project = project,
                    fileCount = files.size,
                    expandPrompt = expandPrompt,
                    isBusy = isBusy,
                    onPromptChange = { expandPrompt = it },
                    onSubmitExpand = {
                        val trimmed = expandPrompt.trim()
                        if (trimmed.isNotEmpty()) {
                            onExpandProject(trimmed)
                            expandPrompt = ""
                            selectedTab = WorkbenchTab.FILES
                        }
                    },
                )
            }
        }
    }

    val refining = refineTargetFile
    if (refining != null) {
        AlertDialog(
            onDismissRequest = { refineTargetFile = null },
            title = { Text(stringResource(R.string.project_refine_dialog_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = refining.relativePath,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    OutlinedTextField(
                        value = refineInstruction,
                        onValueChange = { refineInstruction = it },
                        placeholder = { Text(stringResource(R.string.project_refine_dialog_hint)) },
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("refine_file_input"),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val instruction = refineInstruction.trim()
                        if (instruction.isNotEmpty()) {
                            onRefineFile(refining.id, instruction)
                            refineTargetFile = null
                        }
                    },
                    enabled = refineInstruction.isNotBlank() && !isBusy,
                    modifier = Modifier.testTag("confirm_refine_file_button"),
                ) {
                    Text(stringResource(R.string.project_action_refine_file))
                }
            },
            dismissButton = {
                TextButton(onClick = { refineTargetFile = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@Composable
private fun ProjectLivePreviewTab(
    preview: BundledProjectPreview,
    isBusy: Boolean,
    onAutoFixError: (String) -> Unit,
) {
    var reloadKey by remember(preview.entryPath) { mutableIntStateOf(0) }
    var viewportMode by remember(preview.entryPath) { mutableStateOf(CanvasViewportMode.FLUID) }
    val runtimeErrors = remember(preview.html, reloadKey) { mutableStateListOf<String>() }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(
                    R.string.project_preview_bundled_note,
                    preview.entryPath,
                    preview.inlinedAssetsCount,
                ),
                fontFamily = JetBrainsMonoFamily,
                fontSize = 10.5.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            CanvasViewportSelectorBar(
                viewportMode = viewportMode,
                onViewportSelected = { viewportMode = it },
            )
            IconButton(
                onClick = { reloadKey++ },
                modifier = Modifier.testTag("project_preview_reload_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = stringResource(R.string.action_reload),
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        RuntimeDiagnosticsBanner(
            errors = runtimeErrors,
            isRepairing = isBusy,
            onAutoRepair = onAutoFixError,
            onDismiss = { runtimeErrors.clear() },
        )

        if (preview.missingRefs.isNotEmpty()) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "Referências locais não encontradas: ${preview.missingRefs.take(4).joinToString(", ")}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        SandboxedHtmlCanvas(
            html = preview.html,
            reloadKey = reloadKey,
            viewportMode = viewportMode,
            onRuntimeError = { err ->
                if (runtimeErrors.size < 6 && err !in runtimeErrors) {
                    runtimeErrors.add(err)
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        )
    }
}

@Composable
private fun FilesTabContent(
    groupedFiles: Map<String, List<ProjectFileEntity>>,
    selectedFile: ProjectFileEntity?,
    isBusy: Boolean,
    onSelectFile: (ProjectFileEntity) -> Unit,
    onCopyFile: (ProjectFileEntity) -> Unit,
    onOpenRefine: (ProjectFileEntity) -> Unit,
    onSaveFile: (Long, String) -> Unit,
) {
    if (groupedFiles.isEmpty()) {
        Box(
            modifier = Modifier.fillMaxSize().padding(32.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.project_files_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }

    var isEditing by remember(selectedFile?.id) { mutableStateOf(false) }
    var draftContent by remember(selectedFile?.id, selectedFile?.content) {
        mutableStateOf(selectedFile?.content.orEmpty())
    }
    val hasDirtyChanges = selectedFile != null && isEditing && draftContent != selectedFile.content

    Column(modifier = Modifier.fillMaxSize()) {
        // Folder & File browser strip (top 38%)
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(0.38f),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            groupedFiles.forEach { (folder, folderFiles) ->
                item(key = "dir_$folder") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Folder,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = folder,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                items(folderFiles, key = { it.id }) { file ->
                    val isSelected = selectedFile?.id == file.id
                    val fileName = file.relativePath.substringAfterLast('/')
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                        border = if (isSelected) BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
                        else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelectFile(file) }
                            .testTag("project_file_row"),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Description,
                                contentDescription = null,
                                tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = fileName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = file.purpose,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (file.wasRepaired) {
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = MaterialTheme.colorScheme.secondaryContainer,
                                ) {
                                    Text(
                                        text = stringResource(R.string.project_badge_repaired),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                    )
                                }
                            }
                            Text(
                                text = "${file.lineCount}L",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        // Code viewer & inline editor (bottom 62%)
        if (selectedFile != null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(0.62f)
                    .background(MaterialTheme.colorScheme.surfaceContainerLowest),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Code,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = selectedFile.relativePath + if (hasDirtyChanges) " *" else "",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (hasDirtyChanges) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (hasDirtyChanges) {
                        IconButton(
                            onClick = {
                                onSaveFile(selectedFile.id, draftContent)
                                isEditing = false
                            },
                            enabled = !isBusy,
                            modifier = Modifier.testTag("workbench_save_file_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Save,
                                contentDescription = stringResource(R.string.project_action_save_file),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    IconButton(
                        onClick = { isEditing = !isEditing },
                        enabled = !isBusy,
                        modifier = Modifier.testTag("workbench_edit_file_button"),
                    ) {
                        Icon(
                            imageVector = if (isEditing) Icons.Outlined.Visibility else Icons.Outlined.Edit,
                            contentDescription = stringResource(R.string.project_action_edit_file),
                            tint = if (isEditing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                    IconButton(
                        onClick = { onOpenRefine(selectedFile) },
                        enabled = !isBusy,
                        modifier = Modifier.testTag("workbench_refine_file_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoFixHigh,
                            contentDescription = stringResource(R.string.project_action_refine_file),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    IconButton(
                        onClick = { onCopyFile(selectedFile) },
                        modifier = Modifier.testTag("workbench_copy_file_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ContentCopy,
                            contentDescription = stringResource(R.string.action_copy),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                val vScroll = rememberScrollState()
                val hScroll = rememberScrollState()
                if (isEditing) {
                    BasicTextField(
                        value = draftContent,
                        onValueChange = { draftContent = it },
                        textStyle = TextStyle(
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(vScroll)
                            .horizontalScroll(hScroll)
                            .padding(14.dp)
                            .testTag("workbench_code_editor"),
                    )
                } else {
                    SelectionContainer(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(vScroll)
                            .horizontalScroll(hScroll)
                            .padding(14.dp),
                    ) {
                        Text(
                            text = selectedFile.content,
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ArchitectureTabContent(
    project: ProjectEntity,
    androidReport: AndroidValidationReport,
    auditIssues: List<String>,
    auditFixes: List<String>,
    isBusy: Boolean,
    onCopyCommand: (String) -> Unit,
    onReaudit: () -> Unit,
    onPolishProject: () -> Unit,
    onExportZip: () -> Unit,
    hasFiles: Boolean = false,
    onSimulateEdgeCases: (() -> Unit)? = null,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (androidReport.isAndroidProject) {
            AndroidApkReadinessCard(
                report = androidReport,
                isBusy = isBusy,
                onAutoFix = onReaudit,
            )
        }

        // Overview Card
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.project_overview_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = project.architectureOverview.ifBlank { project.projectType },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.project_zip_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // Build command card
        if (project.buildCommand.isNotBlank()) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Terminal,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = stringResource(R.string.project_build_command_title),
                            style = MaterialTheme.typography.titleSmall,
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = project.buildCommand,
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(
                                onClick = { onCopyCommand(project.buildCommand) },
                                modifier = Modifier.testTag("copy_build_command_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.ContentCopy,
                                    contentDescription = stringResource(R.string.action_copy),
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        // Audit & Polish Card
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.HealthAndSafety,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = stringResource(R.string.project_audit_title),
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.weight(1f),
                    )
                }
                Text(
                    text = project.auditSummary.ifBlank { stringResource(R.string.project_audit_clean) },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                if (auditFixes.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.project_audit_fixes_title),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    auditFixes.forEach { fix ->
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.CheckCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp).padding(top = 2.dp),
                            )
                            Text(
                                text = fix,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }

                if (auditIssues.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.project_audit_issues_title),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    auditIssues.forEach { issue ->
                        Text(
                            text = "• $issue",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onReaudit,
                        enabled = !isBusy,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("workbench_reaudit_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.project_action_reaudit))
                    }
                    FilledTonalButton(
                        onClick = onPolishProject,
                        enabled = !isBusy,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("workbench_polish_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.AutoAwesome,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.project_action_polish))
                    }
                }
                if (onSimulateEdgeCases != null) {
                    OutlinedButton(
                        onClick = onSimulateEdgeCases,
                        enabled = !isBusy && hasFiles,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("workbench_simulate_edge_cases_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Science,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Simular casos de borda (sandbox)")
                    }
                }
                Button(
                    onClick = onExportZip,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("workbench_arch_export_zip_button"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.FolderZip,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.project_action_export_zip))
                }
            }
        }
    }
}

@Composable
private fun ExpandTabContent(
    project: ProjectEntity,
    fileCount: Int,
    expandPrompt: String,
    isBusy: Boolean,
    onPromptChange: (String) -> Unit,
    onSubmitExpand: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp)
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Build,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.project_expand_title),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = "${project.name} · $fileCount arquivos atuais",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Text(
                    text = stringResource(R.string.project_expand_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = expandPrompt,
                    onValueChange = onPromptChange,
                    placeholder = { Text(stringResource(R.string.project_expand_hint)) },
                    minLines = 4,
                    maxLines = 10,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("workbench_expand_input"),
                )
                Button(
                    onClick = onSubmitExpand,
                    enabled = expandPrompt.isNotBlank() && !isBusy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("workbench_expand_submit_button"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.AutoAwesome,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.project_action_expand))
                }
            }
        }
    }
}

private fun parseJsonStringList(raw: String): List<String> {
    if (raw.isBlank()) return emptyList()
    return runCatching {
        val arr = JSONArray(raw)
        buildList {
            for (i in 0 until arr.length()) {
                val item = arr.optString(i).trim()
                if (item.isNotEmpty()) add(item)
            }
        }
    }.getOrDefault(emptyList())
}

@Composable
private fun AndroidApkReadinessCard(
    report: AndroidValidationReport,
    isBusy: Boolean,
    onAutoFix: () -> Unit,
) {
    val scoreColor = when {
        report.score >= 85 -> MaterialTheme.colorScheme.primary
        report.score >= 60 -> MaterialTheme.colorScheme.secondary
        else -> MaterialTheme.colorScheme.error
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, scoreColor.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth().testTag("android_apk_readiness_card"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Android,
                    contentDescription = null,
                    tint = scoreColor,
                    modifier = Modifier.size(22.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.android_readiness_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(
                            R.string.android_readiness_summary,
                            report.passCount,
                            report.warnCount,
                            report.failCount,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = scoreColor.copy(alpha = 0.14f),
                ) {
                    Text(
                        text = stringResource(R.string.android_readiness_score, report.score),
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 12.sp,
                        color = scoreColor,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }

            LinearProgressIndicator(
                progress = { report.score / 100f },
                color = scoreColor,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(999.dp)),
            )

            if (!report.hasActionableIssues) {
                Text(
                    text = stringResource(R.string.android_readiness_ready),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            report.checks.forEach { check ->
                val icon = when (check.severity) {
                    CheckSeverity.PASS -> Icons.Outlined.CheckCircle
                    CheckSeverity.WARN -> Icons.Outlined.WarningAmber
                    CheckSeverity.FAIL -> Icons.Outlined.ErrorOutline
                }
                val tint = when (check.severity) {
                    CheckSeverity.PASS -> MaterialTheme.colorScheme.primary
                    CheckSeverity.WARN -> MaterialTheme.colorScheme.secondary
                    CheckSeverity.FAIL -> MaterialTheme.colorScheme.error
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = tint,
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .size(16.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${check.category} · ${check.title}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = check.detail,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (report.hasActionableIssues) {
                Button(
                    onClick = onAutoFix,
                    enabled = !isBusy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("android_readiness_fix_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoFixHigh,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.android_readiness_fix_button))
                }
            }
        }
    }
}
