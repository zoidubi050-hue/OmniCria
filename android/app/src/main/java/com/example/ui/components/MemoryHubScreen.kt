package com.example.ui.components

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.CommunicationProfileEntity
import com.example.data.EpisodicMemoryEntity
import com.example.data.MemoryCategory
import com.example.data.SemanticMemoryEntity
import com.example.ui.theme.JetBrainsMonoFamily
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class MemoryTab { SEMANTIC, EPISODIC, PROFILE }

@Composable
fun MemoryHubScreen(
    semanticMemories: List<SemanticMemoryEntity>,
    episodicMemories: List<EpisodicMemoryEntity>,
    communicationProfile: CommunicationProfileEntity,
    onAddSemanticMemory: (category: String, content: String, importance: Int) -> Unit,
    onUpdateSemanticMemory: (id: Long, category: String, content: String, importance: Int) -> Unit,
    onTogglePinMemory: (id: Long, pinned: Boolean) -> Unit,
    onDeleteSemanticMemory: (id: Long) -> Unit,
    onDeleteEpisodicMemory: (id: Long) -> Unit,
    onOpenSourceSession: (sessionId: Long) -> Unit,
    onUpdateProfile: (CommunicationProfileEntity) -> Unit,
    onResetProfile: () -> Unit,
    onBack: () -> Unit,
) {
    var activeTab by remember { mutableStateOf(MemoryTab.SEMANTIC) }
    var searchQuery by remember { mutableStateOf("") }
    var showAddDialog by remember { mutableStateOf(false) }
    var editingMemory by remember { mutableStateOf<SemanticMemoryEntity?>(null) }

    val filteredSemantic = remember(semanticMemories, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) semanticMemories
        else semanticMemories.filter {
            it.content.lowercase().contains(q) || it.category.lowercase().contains(q)
        }
    }

    val filteredEpisodic = remember(episodicMemories, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) episodicMemories
        else episodicMemories.filter {
            it.sessionTitle.lowercase().contains(q) ||
                it.summary.lowercase().contains(q) ||
                it.topics.lowercase().contains(q) ||
                it.keyDecisions.lowercase().contains(q)
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Surface(color = MaterialTheme.colorScheme.background) {
                Column(modifier = Modifier.statusBarsPadding()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(58.dp)
                            .padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier.testTag("memory_hub_back_button"),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                                contentDescription = stringResource(R.string.cd_close_memory_hub),
                                modifier = Modifier.size(22.dp),
                            )
                        }
                        Spacer(modifier = Modifier.width(4.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.memory_hub_title),
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onBackground,
                            )
                            Text(
                                text = stringResource(
                                    R.string.memory_hub_subtitle,
                                    semanticMemories.size,
                                    episodicMemories.size,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(
                            onClick = { showAddDialog = true },
                            modifier = Modifier.testTag("add_memory_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Add,
                                contentDescription = stringResource(R.string.memory_add_title),
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .navigationBarsPadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 720.dp)
                    .fillMaxSize(),
            ) {
                SingleChoiceSegmentedButtonRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    MemoryTab.entries.forEachIndexed { idx, tab ->
                        SegmentedButton(
                            selected = activeTab == tab,
                            onClick = { activeTab = tab },
                            shape = SegmentedButtonDefaults.itemShape(
                                index = idx,
                                count = MemoryTab.entries.size,
                            ),
                            modifier = Modifier.testTag("memory_tab_${tab.name.lowercase()}"),
                        ) {
                            Text(
                                text = when (tab) {
                                    MemoryTab.SEMANTIC -> stringResource(R.string.memory_tab_semantic)
                                    MemoryTab.EPISODIC -> stringResource(R.string.memory_tab_episodic)
                                    MemoryTab.PROFILE -> stringResource(R.string.memory_tab_profile)
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                if (activeTab != MemoryTab.PROFILE) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text(stringResource(R.string.memory_search_hint)) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Outlined.Search,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(onClick = { searchQuery = "" }) {
                                    Icon(
                                        imageVector = Icons.Outlined.Close,
                                        contentDescription = stringResource(R.string.cd_clear_search),
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = MaterialTheme.colorScheme.surface,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                            focusedBorderColor = MaterialTheme.colorScheme.primary,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                            .testTag("memory_search_input"),
                    )
                }

                when (activeTab) {
                    MemoryTab.SEMANTIC -> {
                        if (filteredSemantic.isEmpty()) {
                            MemoryEmptyState(
                                icon = Icons.Outlined.Psychology,
                                title = stringResource(R.string.memory_semantic_empty_title),
                                subtitle = stringResource(R.string.memory_semantic_empty_subtitle),
                            )
                        } else {
                            LazyColumn(
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                items(filteredSemantic, key = { "sem_${it.id}" }) { mem ->
                                    SemanticMemoryCard(
                                        memory = mem,
                                        onTogglePin = { onTogglePinMemory(mem.id, !mem.isPinned) },
                                        onEdit = { editingMemory = mem },
                                        onDelete = { onDeleteSemanticMemory(mem.id) },
                                    )
                                }
                            }
                        }
                    }

                    MemoryTab.EPISODIC -> {
                        if (filteredEpisodic.isEmpty()) {
                            MemoryEmptyState(
                                icon = Icons.Outlined.History,
                                title = stringResource(R.string.memory_episodic_empty_title),
                                subtitle = stringResource(R.string.memory_episodic_empty_subtitle),
                            )
                        } else {
                            LazyColumn(
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                items(filteredEpisodic, key = { "ep_${it.id}" }) { ep ->
                                    EpisodicMemoryCard(
                                        memory = ep,
                                        onOpenSession = { onOpenSourceSession(ep.sessionId) },
                                        onDelete = { onDeleteEpisodicMemory(ep.id) },
                                    )
                                }
                            }
                        }
                    }

                    MemoryTab.PROFILE -> {
                        CommunicationProfilePane(
                            profile = communicationProfile,
                            onUpdateProfile = onUpdateProfile,
                            onResetProfile = onResetProfile,
                        )
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        SemanticMemoryEditorDialog(
            title = stringResource(R.string.memory_add_title),
            initialCategory = MemoryCategory.PREFERENCE,
            initialContent = "",
            initialImportance = 4,
            onDismiss = { showAddDialog = false },
            onSave = { cat, content, imp ->
                onAddSemanticMemory(cat, content, imp)
                showAddDialog = false
            },
        )
    }

    val editing = editingMemory
    if (editing != null) {
        SemanticMemoryEditorDialog(
            title = stringResource(R.string.memory_edit_title),
            initialCategory = editing.category,
            initialContent = editing.content,
            initialImportance = editing.importance,
            onDismiss = { editingMemory = null },
            onSave = { cat, content, imp ->
                onUpdateSemanticMemory(editing.id, cat, content, imp)
                editingMemory = null
            },
        )
    }
}

@Composable
private fun SemanticMemoryCard(
    memory: SemanticMemoryEntity,
    onTogglePin: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val dateLabel = remember(memory.createdAt) {
        SimpleDateFormat("dd/MM/yyyy", Locale("pt", "BR")).format(Date(memory.createdAt))
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = 1.dp,
            color = if (memory.isPinned) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
            else MaterialTheme.colorScheme.outlineVariant,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 4.dp, top = 10.dp, bottom = 6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = if (memory.isPinned) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceContainer,
                    ) {
                        Text(
                            text = memory.category.uppercase(),
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 10.sp,
                            color = if (memory.isPinned) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                    Text(
                        text = dateLabel,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Row {
                    IconButton(onClick = onTogglePin) {
                        Icon(
                            imageVector = if (memory.isPinned) Icons.Rounded.PushPin else Icons.Outlined.PushPin,
                            contentDescription = stringResource(R.string.memory_action_pin),
                            tint = if (memory.isPinned) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    IconButton(onClick = onEdit) {
                        Icon(
                            imageVector = Icons.Outlined.Edit,
                            contentDescription = stringResource(R.string.memory_edit_title),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    IconButton(onClick = onDelete) {
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = stringResource(R.string.action_delete),
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
            Text(
                text = memory.content,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(end = 10.dp, bottom = 8.dp),
            )
        }
    }
}

@Composable
private fun EpisodicMemoryCard(
    memory: EpisodicMemoryEntity,
    onOpenSession: () -> Unit,
    onDelete: () -> Unit,
) {
    val dateLabel = remember(memory.sessionDate) {
        SimpleDateFormat("dd MMM yyyy", Locale("pt", "BR")).format(Date(memory.sessionDate))
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 4.dp, top = 12.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = memory.sessionTitle,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "$dateLabel · ${memory.messageCount} msgs",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                IconButton(onClick = onOpenSession) {
                    Icon(
                        imageVector = Icons.Outlined.OpenInNew,
                        contentDescription = stringResource(R.string.memory_open_session),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
                IconButton(onClick = onDelete) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = stringResource(R.string.action_delete),
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            Text(
                text = memory.summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(end = 10.dp),
            )
            if (memory.keyDecisions.isNotBlank()) {
                Text(
                    text = "Decisões: ${memory.keyDecisions}",
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(end = 10.dp),
                )
            }
            if (memory.topics.isNotBlank()) {
                Text(
                    text = memory.topics,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(end = 10.dp),
                )
            }
        }
    }
}

@Composable
private fun CommunicationProfilePane(
    profile: CommunicationProfileEntity,
    onUpdateProfile: (CommunicationProfileEntity) -> Unit,
    onResetProfile: () -> Unit,
) {
    var toneInput by remember(profile.toneSummary) { mutableStateOf(profile.toneSummary) }
    var formalityInput by remember(profile.formality) { mutableStateOf(profile.formality) }
    var techInput by remember(profile.technicalLevel) { mutableStateOf(profile.technicalLevel) }
    var lengthInput by remember(profile.lengthPreference) { mutableStateOf(profile.lengthPreference) }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.memory_auto_learn_title),
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                text = stringResource(R.string.memory_auto_learn_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = profile.autoLearnEnabled,
                            onCheckedChange = { enabled ->
                                onUpdateProfile(profile.copy(autoLearnEnabled = enabled))
                            },
                            modifier = Modifier.testTag("memory_auto_learn_switch"),
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    OutlinedTextField(
                        value = toneInput,
                        onValueChange = { toneInput = it },
                        label = { Text(stringResource(R.string.profile_tone_label)) },
                        maxLines = 4,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = formalityInput,
                        onValueChange = { formalityInput = it },
                        label = { Text(stringResource(R.string.profile_formality_label)) },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = techInput,
                        onValueChange = { techInput = it },
                        label = { Text(stringResource(R.string.profile_tech_label)) },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = lengthInput,
                        onValueChange = { lengthInput = it },
                        label = { Text(stringResource(R.string.profile_length_label)) },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = onResetProfile,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(0.42f),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.RestartAlt,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.action_reset))
                        }
                        Button(
                            onClick = {
                                onUpdateProfile(
                                    profile.copy(
                                        toneSummary = toneInput.trim(),
                                        formality = formalityInput.trim(),
                                        technicalLevel = techInput.trim(),
                                        lengthPreference = lengthInput.trim(),
                                        updatedAt = System.currentTimeMillis(),
                                    )
                                )
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(0.58f),
                        ) {
                            Text(stringResource(R.string.action_save))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SemanticMemoryEditorDialog(
    title: String,
    initialCategory: String,
    initialContent: String,
    initialImportance: Int,
    onDismiss: () -> Unit,
    onSave: (category: String, content: String, importance: Int) -> Unit,
) {
    var category by remember { mutableStateOf(initialCategory) }
    var content by remember { mutableStateOf(initialContent) }
    var importance by remember { mutableStateOf(initialImportance) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    MemoryCategory.ALL.forEach { cat ->
                        FilterChip(
                            selected = category == cat,
                            onClick = { category = cat },
                            label = { Text(cat.replaceFirstChar { it.uppercase() }) },
                        )
                    }
                }
                OutlinedTextField(
                    value = content,
                    onValueChange = { content = it },
                    label = { Text(stringResource(R.string.memory_content_hint)) },
                    minLines = 3,
                    maxLines = 5,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                enabled = content.trim().length >= 4,
                onClick = { onSave(category, content.trim(), importance) },
            ) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

@Composable
private fun MemoryEmptyState(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.outline,
            modifier = Modifier.size(36.dp),
        )
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
