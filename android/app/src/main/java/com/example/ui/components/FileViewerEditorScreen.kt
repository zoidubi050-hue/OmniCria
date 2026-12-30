package com.example.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.SaveAs
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Visibility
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
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.AttachmentRecord
import com.example.data.FileSearchResult
import com.example.data.FileWindow
import com.example.data.ZipEntryItem
import com.example.data.formatFileSize
import com.example.ui.theme.JetBrainsMonoFamily

enum class FileViewerTab {
    VIEW_EDIT,
    SEARCH,
    HEX,
    ARCHIVE,
    IMAGE,
}

data class FileViewerUiState(
    val record: AttachmentRecord? = null,
    val activeTab: FileViewerTab = FileViewerTab.VIEW_EDIT,
    val isLoading: Boolean = false,
    val isSaving: Boolean = false,
    val isAiEditing: Boolean = false,
    val isSearching: Boolean = false,
    val textWindow: FileWindow? = null,
    val hexWindow: FileWindow? = null,
    val isEditMode: Boolean = false,
    val editedText: String = "",
    val hasUnsavedChanges: Boolean = false,
    val searchQuery: String = "",
    val searchResult: FileSearchResult? = null,
    val zipEntries: List<ZipEntryItem> = emptyList(),
    val selectedZipEntryPath: String? = null,
    val previewBitmap: Bitmap? = null,
    val statusBanner: String? = null,
    val errorMessage: String? = null,
)

@Composable
fun FileViewerEditorScreen(
    state: FileViewerUiState,
    onClose: () -> Unit,
    onSelectTab: (FileViewerTab) -> Unit,
    onLoadTextPage: (Int) -> Unit,
    onLoadHexPage: (Int) -> Unit,
    onToggleEditMode: (Boolean) -> Unit,
    onEditedTextChange: (String) -> Unit,
    onSaveChanges: () -> Unit,
    onExportCopy: () -> Unit,
    onAiEditWindow: (String) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onExecuteSearch: () -> Unit,
    onJumpToSearchPage: (Int) -> Unit,
    onOpenZipEntry: (ZipEntryItem) -> Unit,
    onCloseZipEntry: () -> Unit,
    onDismissBanner: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val record = state.record ?: return
    val clipboard = LocalClipboardManager.current
    var showAiEditDialog by remember { mutableStateOf(false) }
    var aiEditInstruction by remember { mutableStateOf("") }
    var localCopiedBanner by remember { mutableStateOf<String?>(null) }

    val availableTabs = remember(record.mode, record.isImage, record.isArchive) {
        buildList {
            if (record.isImage) add(FileViewerTab.IMAGE)
            if (record.isArchive) add(FileViewerTab.ARCHIVE)
            add(FileViewerTab.VIEW_EDIT)
            if (!record.isImage) add(FileViewerTab.SEARCH)
            add(FileViewerTab.HEX)
        }
    }

    val safeSelectedIndex = availableTabs.indexOf(state.activeTab).coerceAtLeast(0)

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
            // Header bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.testTag("close_file_viewer_button"),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = stringResource(R.string.cd_close_file_viewer),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = record.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${record.sizeFormatted} · ${record.mimeType} · " + stringResource(
                            if (record.canWrite) R.string.file_badge_writable else R.string.file_badge_readonly
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(
                    onClick = onExportCopy,
                    enabled = !state.isSaving && !state.isLoading,
                    modifier = Modifier.testTag("file_viewer_export_copy_button"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.SaveAs,
                        contentDescription = stringResource(R.string.file_action_save_copy),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            if (state.isLoading || state.isSaving || state.isAiEditing || state.isSearching) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            val banner = state.errorMessage ?: state.statusBanner ?: localCopiedBanner
            if (!banner.isNullOrBlank()) {
                val isErr = state.errorMessage != null
                Surface(
                    color = if (isErr) MaterialTheme.colorScheme.errorContainer
                    else MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            localCopiedBanner = null
                            onDismissBanner()
                        },
                ) {
                    Text(
                        text = banner,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isErr) MaterialTheme.colorScheme.onErrorContainer
                        else MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }

            TabRow(
                selectedTabIndex = safeSelectedIndex,
                containerColor = MaterialTheme.colorScheme.surface,
            ) {
                availableTabs.forEach { tab ->
                    val label = when (tab) {
                        FileViewerTab.VIEW_EDIT -> stringResource(R.string.file_tab_view_edit)
                        FileViewerTab.SEARCH -> stringResource(R.string.file_tab_search)
                        FileViewerTab.HEX -> stringResource(R.string.file_tab_hex)
                        FileViewerTab.ARCHIVE -> stringResource(R.string.file_tab_archive)
                        FileViewerTab.IMAGE -> stringResource(R.string.file_tab_image)
                    }
                    Tab(
                        selected = state.activeTab == tab,
                        onClick = { onSelectTab(tab) },
                        text = {
                            Text(
                                text = label,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        modifier = Modifier.testTag("file_viewer_tab_${tab.name.lowercase()}"),
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            when (state.activeTab) {
                FileViewerTab.IMAGE -> ImagePreviewTab(
                    bitmap = state.previewBitmap,
                    record = record,
                    isLoading = state.isLoading,
                )

                FileViewerTab.ARCHIVE -> ArchiveBrowserTab(
                    entries = state.zipEntries,
                    selectedEntryPath = state.selectedZipEntryPath,
                    entryWindow = state.textWindow?.takeIf { it.archiveEntryPath != null },
                    isLoading = state.isLoading,
                    onOpenEntry = onOpenZipEntry,
                    onCloseEntry = onCloseZipEntry,
                    onCopyText = { text ->
                        clipboard.setText(AnnotatedString(text))
                        localCopiedBanner = "Conteúdo copiado para a área de transferência."
                    },
                )

                FileViewerTab.SEARCH -> SearchInFileTab(
                    query = state.searchQuery,
                    result = state.searchResult,
                    isSearching = state.isSearching,
                    totalBytes = record.sizeBytes,
                    onQueryChange = onSearchQueryChange,
                    onSearch = onExecuteSearch,
                    onJumpToMatch = onJumpToSearchPage,
                )

                FileViewerTab.HEX -> WindowedTextOrHexPane(
                    window = state.hexWindow,
                    isEditMode = false,
                    editedText = "",
                    isBusy = state.isLoading,
                    isSaving = false,
                    isAiEditing = false,
                    canEdit = false,
                    canWriteDirectly = false,
                    hasUnsavedChanges = false,
                    isHexMode = true,
                    onLoadPage = onLoadHexPage,
                    onToggleEditMode = {},
                    onEditedTextChange = {},
                    onCopy = { text ->
                        clipboard.setText(AnnotatedString(text))
                        localCopiedBanner = "Bloco Hex copiado."
                    },
                    onOpenAiEdit = {},
                    onSave = {},
                    onExportCopy = onExportCopy,
                )

                FileViewerTab.VIEW_EDIT -> {
                    val activeWindow = state.textWindow?.takeIf { it.archiveEntryPath == null }
                    WindowedTextOrHexPane(
                        window = activeWindow,
                        isEditMode = state.isEditMode,
                        editedText = state.editedText,
                        isBusy = state.isLoading || state.isAiEditing,
                        isSaving = state.isSaving,
                        isAiEditing = state.isAiEditing,
                        canEdit = activeWindow != null && !activeWindow.isBinary && !record.isArchive,
                        canWriteDirectly = record.canWrite,
                        hasUnsavedChanges = state.hasUnsavedChanges,
                        isHexMode = activeWindow?.isBinary == true,
                        onLoadPage = onLoadTextPage,
                        onToggleEditMode = onToggleEditMode,
                        onEditedTextChange = onEditedTextChange,
                        onCopy = { text ->
                            clipboard.setText(AnnotatedString(text))
                            localCopiedBanner = "Trecho copiado."
                        },
                        onOpenAiEdit = {
                            aiEditInstruction = ""
                            showAiEditDialog = true
                        },
                        onSave = onSaveChanges,
                        onExportCopy = onExportCopy,
                    )
                }
            }
        }
    }

    if (showAiEditDialog) {
        AlertDialog(
            onDismissRequest = { showAiEditDialog = false },
            title = { Text(stringResource(R.string.file_ai_edit_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.file_ai_edit_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = aiEditInstruction,
                        onValueChange = { aiEditInstruction = it },
                        placeholder = { Text(stringResource(R.string.file_ai_edit_hint)) },
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("file_ai_edit_input"),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val trimmed = aiEditInstruction.trim()
                        if (trimmed.isNotEmpty()) {
                            showAiEditDialog = false
                            onAiEditWindow(trimmed)
                        }
                    },
                    enabled = aiEditInstruction.isNotBlank() && !state.isAiEditing,
                    modifier = Modifier.testTag("file_ai_edit_confirm_button"),
                ) {
                    Text(stringResource(R.string.file_action_apply_ai))
                }
            },
            dismissButton = {
                TextButton(onClick = { showAiEditDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@Composable
private fun WindowedTextOrHexPane(
    window: FileWindow?,
    isEditMode: Boolean,
    editedText: String,
    isBusy: Boolean,
    isSaving: Boolean,
    isAiEditing: Boolean,
    canEdit: Boolean,
    canWriteDirectly: Boolean,
    hasUnsavedChanges: Boolean,
    isHexMode: Boolean,
    onLoadPage: (Int) -> Unit,
    onToggleEditMode: (Boolean) -> Unit,
    onEditedTextChange: (String) -> Unit,
    onCopy: (String) -> Unit,
    onOpenAiEdit: () -> Unit,
    onSave: () -> Unit,
    onExportCopy: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        // Toolbar
        Surface(color = MaterialTheme.colorScheme.surface) {
            Column {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (window != null) {
                        Text(
                            text = if (isHexMode) {
                                "${formatFileSize(window.offsetBytes)} – ${formatFileSize(window.endOffsetBytes)} · Hex"
                            } else {
                                "${formatFileSize(window.offsetBytes)} – ${formatFileSize(window.endOffsetBytes)} / ${formatFileSize(window.totalBytes)}"
                            },
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 10.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .padding(start = 6.dp),
                        )
                    } else {
                        Spacer(modifier = Modifier.weight(1f))
                    }

                    if (canEdit) {
                        IconButton(
                            onClick = onOpenAiEdit,
                            enabled = !isBusy && !isSaving,
                            modifier = Modifier.testTag("file_viewer_ai_edit_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.AutoFixHigh,
                                contentDescription = stringResource(R.string.file_ai_edit_title),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        IconButton(
                            onClick = { onToggleEditMode(!isEditMode) },
                            enabled = !isBusy && !isSaving,
                            modifier = Modifier.testTag("file_viewer_toggle_edit_button"),
                        ) {
                            Icon(
                                imageVector = if (isEditMode) Icons.Outlined.Visibility else Icons.Outlined.Edit,
                                contentDescription = stringResource(
                                    if (isEditMode) R.string.file_action_preview else R.string.file_action_edit
                                ),
                                tint = if (isEditMode) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }

                    IconButton(
                        onClick = {
                            val text = if (isEditMode) editedText else window?.content.orEmpty()
                            if (text.isNotEmpty()) onCopy(text)
                        },
                        enabled = window != null,
                        modifier = Modifier.testTag("file_viewer_copy_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ContentCopy,
                            contentDescription = stringResource(R.string.action_copy),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }

                // Edit save bar
                if (isEditMode) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "${editedText.length} car." + if (hasUnsavedChanges) " · alterado" else "",
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 11.sp,
                            color = if (hasUnsavedChanges) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        if (isAiEditing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                            )
                        }
                        if (canWriteDirectly) {
                            Button(
                                onClick = onSave,
                                enabled = hasUnsavedChanges && !isSaving && !isAiEditing,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                modifier = Modifier.testTag("file_viewer_save_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Save,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(stringResource(R.string.action_save))
                            }
                        } else {
                            FilledTonalButton(
                                onClick = onExportCopy,
                                enabled = !isSaving && !isAiEditing,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                modifier = Modifier.testTag("file_viewer_save_copy_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.SaveAs,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(stringResource(R.string.file_action_save_copy))
                            }
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }

        // Content area
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(MaterialTheme.colorScheme.surfaceContainerLowest),
        ) {
            if (window == null && isBusy) {
                CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
            } else if (window == null) {
                Text(
                    text = stringResource(R.string.file_viewer_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.Center),
                )
            } else if (isEditMode) {
                val vScroll = rememberScrollState()
                val hScroll = rememberScrollState()
                BasicTextField(
                    value = editedText,
                    onValueChange = onEditedTextChange,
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
                        .testTag("file_viewer_editor_field"),
                )
            } else {
                val vScroll = rememberScrollState()
                val hScroll = rememberScrollState()
                SelectionContainer(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(vScroll)
                        .horizontalScroll(hScroll)
                        .padding(14.dp),
                ) {
                    Text(
                        text = window.content.ifEmpty { "(Janela vazia)" },
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }

        // Pagination footer
        if (window != null && window.totalPages > 1) {
            var sliderPos by remember(window.pageIndex, window.totalPages) {
                mutableFloatStateOf(window.pageIndex.toFloat())
            }
            LaunchedEffect(window.pageIndex) {
                sliderPos = window.pageIndex.toFloat()
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Surface(color = MaterialTheme.colorScheme.surface) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(
                            onClick = { onLoadPage(window.pageIndex - 1) },
                            enabled = window.hasPrev && !isBusy,
                            modifier = Modifier.testTag("file_viewer_prev_page_button"),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                                contentDescription = stringResource(R.string.file_action_prev_page),
                            )
                        }
                        Slider(
                            value = sliderPos,
                            onValueChange = { sliderPos = it },
                            valueRange = 0f..(window.totalPages - 1).coerceAtLeast(1).toFloat(),
                            onValueChangeFinished = {
                                val target = sliderPos.toInt().coerceIn(0, window.totalPages - 1)
                                if (target != window.pageIndex) {
                                    onLoadPage(target)
                                }
                            },
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = { onLoadPage(window.pageIndex + 1) },
                            enabled = window.hasNext && !isBusy,
                            modifier = Modifier.testTag("file_viewer_next_page_button"),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = stringResource(R.string.file_action_next_page),
                            )
                        }
                    }
                    Text(
                        text = stringResource(
                            R.string.file_window_indicator,
                            window.pageIndex + 1,
                            window.totalPages,
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .padding(bottom = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchInFileTab(
    query: String,
    result: FileSearchResult?,
    isSearching: Boolean,
    totalBytes: Long,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onJumpToMatch: (Int) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                placeholder = { Text(stringResource(R.string.file_search_hint)) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSearch() }),
                modifier = Modifier
                    .weight(1f)
                    .testTag("file_search_input"),
            )
            Button(
                onClick = onSearch,
                enabled = query.isNotBlank() && !isSearching,
                modifier = Modifier.testTag("file_search_button"),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Search,
                    contentDescription = stringResource(R.string.file_tab_search),
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        if (result != null) {
            Text(
                text = if (result.matches.isEmpty()) {
                    "Nenhuma ocorrência encontrada (varridos ${formatFileSize(result.scannedBytes)} de ${formatFileSize(totalBytes)})."
                } else {
                    "${result.matches.size}${if (result.reachedLimit) "+" else ""} ocorrências · varridos ${formatFileSize(result.scannedBytes)}"
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(result.matches) { match ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onJumpToMatch(match.pageIndex) }
                            .testTag("file_search_match_row"),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = "Linha ${match.lineNumber} · Janela ${match.pageIndex + 1} · ${formatFileSize(match.offsetBytes)}",
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 10.5.sp,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = match.snippet,
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        } else if (!isSearching) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.file_search_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ArchiveBrowserTab(
    entries: List<ZipEntryItem>,
    selectedEntryPath: String?,
    entryWindow: FileWindow?,
    isLoading: Boolean,
    onOpenEntry: (ZipEntryItem) -> Unit,
    onCloseEntry: () -> Unit,
    onCopyText: (String) -> Unit,
) {
    if (selectedEntryPath != null && entryWindow != null) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = onCloseEntry,
                    modifier = Modifier.testTag("archive_entry_back_button"),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = stringResource(R.string.file_archive_back),
                    )
                }
                Text(
                    text = selectedEntryPath,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = { onCopyText(entryWindow.content) },
                    modifier = Modifier.testTag("archive_entry_copy_button"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ContentCopy,
                        contentDescription = stringResource(R.string.action_copy),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            SelectionContainer(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                    .verticalScroll(rememberScrollState())
                    .horizontalScroll(rememberScrollState())
                    .padding(14.dp),
            ) {
                Text(
                    text = entryWindow.content,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        return
    }

    if (entries.isEmpty() && isLoading) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    if (entries.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Text(
                text = stringResource(R.string.file_archive_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items(entries, key = { it.path }) { entry ->
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !entry.isDirectory) { onOpenEntry(entry) }
                    .testTag("archive_entry_row"),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = when {
                            entry.isDirectory -> Icons.Outlined.Folder
                            entry.looksTextLike -> Icons.Outlined.Description
                            entry.path.endsWith(".zip", true) -> Icons.Outlined.FolderZip
                            else -> Icons.Outlined.Memory
                        },
                        contentDescription = null,
                        tint = if (entry.looksTextLike) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = entry.path,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = entry.sizeLabel,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun ImagePreviewTab(
    bitmap: Bitmap?,
    record: AttachmentRecord,
    isLoading: Boolean,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (bitmap != null) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = record.displayName,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(420.dp)
                        .padding(8.dp),
                )
            }
            Text(
                text = "${bitmap.width} × ${bitmap.height} px · ${record.sizeFormatted} · ${record.mimeType}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else if (isLoading) {
            CircularProgressIndicator(modifier = Modifier.padding(top = 48.dp))
        } else {
            Text(
                text = stringResource(R.string.error_image_read),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 48.dp),
            )
        }
    }
}
