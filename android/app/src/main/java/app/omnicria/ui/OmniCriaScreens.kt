package app.omnicria.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import app.omnicria.api.ApiKeyRecord
import app.omnicria.api.ApiRequestLog
import app.omnicria.api.LocalApiUiState
import app.omnicria.core.ChatMessage
import app.omnicria.core.MainTab
import app.omnicria.core.MessageRole
import app.omnicria.core.ProviderConfig
import app.omnicria.core.ProviderProtocol
import app.omnicria.ui.OmniCriaViewModel
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OmniCriaRoot(vm: OmniCriaViewModel = viewModel()) {
    val state by vm.state.collectAsState()
    val context = LocalContext.current

    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris -> vm.addAttachments(uris) }

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("OmniCria", fontWeight = FontWeight.SemiBold)
                        Text("Núcleo de criação e programação", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                actions = {
                    IconButton(onClick = vm::openSettings) {
                        Icon(Icons.Default.Settings, contentDescription = "Configurações da IA")
                    }
                },
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = state.tab == MainTab.CHAT,
                    onClick = { vm.setTab(MainTab.CHAT) },
                    icon = { Icon(Icons.Default.ChatBubbleOutline, contentDescription = null) },
                    label = { Text("Chat") },
                )
                NavigationBarItem(
                    selected = state.tab == MainTab.PROJECTS,
                    onClick = { vm.setTab(MainTab.PROJECTS) },
                    icon = { Icon(Icons.Default.FolderOpen, contentDescription = null) },
                    label = { Text("Projetos") },
                )
                NavigationBarItem(
                    selected = state.tab == MainTab.MEMORY,
                    onClick = { vm.setTab(MainTab.MEMORY) },
                    icon = { Icon(Icons.Default.Bookmarks, contentDescription = null) },
                    label = { Text("Memória") },
                )
                NavigationBarItem(
                    selected = state.tab == MainTab.API,
                    onClick = { vm.refreshApiData(); vm.setTab(MainTab.API) },
                    icon = { Text("API", fontWeight = FontWeight.Bold) },
                    label = { Text("API") },
                )
            }
        },
    ) { innerPadding ->
        Column(Modifier.fillMaxSize().padding(innerPadding)) {
            if (state.error != null) {
                Surface(color = MaterialTheme.colorScheme.errorContainer) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(state.error.orEmpty(), modifier = Modifier.weight(1f),
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodySmall)
                        IconButton(onClick = { vm.closeSettings() }) {
                            Icon(Icons.Default.Close, contentDescription = "Fechar aviso")
                        }
                    }
                }
            }
            when (state.tab) {
                MainTab.CHAT -> ChatScreen(
                    state = state,
                    onPromptChange = vm::updatePrompt,
                    onAttach = { filePicker.launch(arrayOf("*/*")) },
                    onRemoveAttachment = vm::removeAttachment,
                    onSend = vm::send,
                    onClear = vm::clearConversation,
                )
                MainTab.PROJECTS -> ProjectsScreen(
                    projects = state.projects,
                    onExport = { id ->
                        val file = vm.exportProject(id) ?: return@ProjectsScreen
                        runCatching {
                            val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
                            val share = Intent(Intent.ACTION_SEND).apply {
                                type = "application/zip"
                                putExtra(Intent.EXTRA_STREAM, uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(share, "Exportar projeto OmniCria"))
                        }.onFailure { vm.openSettings() }
                    },
                )
                MainTab.MEMORY -> MemoryScreen(
                    memories = state.memories,
                    onAdd = vm::addMemory,
                    onRemove = vm::removeMemory,
                )
                MainTab.API -> LocalApiScreen(
                    api = state.api,
                    onStart = vm::startLocalApi,
                    onStop = vm::stopLocalApi,
                    onCreateKey = vm::createApiKey,
                    onDismissSecret = vm::dismissCreatedApiKey,
                    onRevokeKey = vm::revokeApiKey,
                    onClearLogs = vm::clearApiLogs,
                    onRefresh = vm::refreshApiData,
                    onTestHealth = vm::testApiHealth,
                    onTestGenerate = vm::testApiGenerate,
                )
            }
        }
    }

    if (state.settingsOpen) {
        ProviderSettingsDialog(
            initial = state.provider,
            onDismiss = vm::closeSettings,
            onSave = vm::saveProvider,
        )
    }
}

@Composable
private fun ChatScreen(
    state: OmniCriaUiState,
    onPromptChange: (String) -> Unit,
    onAttach: () -> Unit,
    onRemoveAttachment: (String) -> Unit,
    onSend: () -> Unit,
    onClear: () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        if (state.messages.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("O que vamos construir?", style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold)
                    Text(
                        "Descreva um aplicativo, jogo, site, ferramenta ou problema de código. O agente planeja, produz e revisa a entrega.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text("Configure um provedor no ícone de engrenagem para começar.",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary)
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(state.messages, key = { it.id }) { message -> MessageBubble(message) }
                if (state.isGenerating) {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            Column {
                                Text(
                                    when (state.progress.phase) {
                                        "planning" -> "Planejando"
                                        "building" -> "Construindo"
                                        "reviewing" -> "Revisando"
                                        "repairing" -> "Corrigindo"
                                        "saving" -> "Salvando arquivos"
                                        else -> "Trabalhando"
                                    },
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(state.progress.detail, style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }

        if (state.attachments.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                state.attachments.forEach { item ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.AttachFile, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text(item.name, modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, maxLines = 1)
                        Text(if (item.sizeBytes < 0) "?" else "${(item.sizeBytes / 1024)} KB",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        IconButton(onClick = { onRemoveAttachment(item.uri) }) {
                            Icon(Icons.Default.Close, contentDescription = "Remover anexo", modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }

        Surface(tonalElevation = 2.dp) {
            Column(Modifier.fillMaxWidth().padding(12.dp)) {
                OutlinedTextField(
                    value = state.prompt,
                    onValueChange = onPromptChange,
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Descreva o que deseja criar...") },
                    minLines = 2,
                    maxLines = 5,
                    enabled = !state.isGenerating,
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row {
                        IconButton(onClick = onAttach, enabled = !state.isGenerating) {
                            Icon(Icons.Default.AttachFile, contentDescription = "Anexar arquivos")
                        }
                        if (state.messages.isNotEmpty()) {
                            IconButton(onClick = onClear, enabled = !state.isGenerating) {
                                Icon(Icons.Default.DeleteOutline, contentDescription = "Limpar conversa")
                            }
                        }
                    }
                    Button(onClick = onSend, enabled = !state.isGenerating && state.prompt.isNotBlank()) {
                        Text(if (state.isGenerating) "Gerando" else "Enviar")
                        Spacer(Modifier.size(8.dp))
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(17.dp))
                    }
                }
                Text("Anexos locais: até 512 MB por arquivo. Arquivos grandes não são enviados integralmente ao modelo.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun MessageBubble(message: ChatMessage) {
    val isUser = message.role == MessageRole.USER
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.92f),
            shape = RoundedCornerShape(18.dp),
            color = if (isUser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
        ) {
            Column(Modifier.padding(14.dp)) {
                Text(
                    if (isUser) "Você" else "OmniCria",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (isUser) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.height(5.dp))
                Text(
                    message.content,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (isUser) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

@Composable
private fun ProjectsScreen(
    projects: List<app.omnicria.core.ProjectSummary>,
    onExport: (String) -> Unit,
) {
    if (projects.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(42.dp),
                    tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.height(12.dp))
                Text("Nenhum projeto gerado ainda", style = MaterialTheme.typography.titleMedium)
                Text("Quando o agente devolver arquivos de projeto, eles aparecerão aqui.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    } else {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(projects, key = { it.id }) { project ->
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Text(project.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text("${project.fileCount} arquivos · ${DateFormat.getDateTimeInstance().format(Date(project.updatedAt))}",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(12.dp))
                        Button(onClick = { onExport(project.id) }) {
                            Icon(Icons.Default.Share, contentDescription = null)
                            Spacer(Modifier.size(8.dp))
                            Text("Exportar projeto ZIP")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MemoryScreen(
    memories: List<String>,
    onAdd: (String) -> Unit,
    onRemove: (String) -> Unit,
) {
    var value by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("Memória persistente", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Text("Registre preferências, regras e informações importantes para o agente consultar nas próximas conversas.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = value,
            onValueChange = { value = it },
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("O que o OmniCria deve lembrar?") },
            minLines = 2,
            maxLines = 4,
        )
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = { onAdd(value); value = "" },
            enabled = value.isNotBlank(),
        ) {
            Icon(Icons.Default.Add, contentDescription = null)
            Spacer(Modifier.size(6.dp))
            Text("Guardar memória")
        }
        Spacer(Modifier.height(14.dp))
        Divider()
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(memories) { memory ->
                Card {
                    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(memory, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        IconButton(onClick = { onRemove(memory) }) {
                            Icon(Icons.Default.DeleteOutline, contentDescription = "Excluir memória")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProviderSettingsDialog(
    initial: ProviderConfig,
    onDismiss: () -> Unit,
    onSave: (ProviderConfig) -> Unit,
) {
    var protocol by remember(initial) { mutableStateOf(initial.protocol) }
    var endpoint by remember(initial) { mutableStateOf(initial.endpoint) }
    var model by remember(initial) { mutableStateOf(initial.model) }
    var apiKey by remember(initial) { mutableStateOf(initial.apiKey) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Configurar inteligência artificial") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Escolha o protocolo aceito pelo seu provedor. A chave, quando necessária, é criptografada no aparelho.",
                    style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = protocol == ProviderProtocol.OPENAI_COMPATIBLE,
                        onClick = { protocol = ProviderProtocol.OPENAI_COMPATIBLE },
                        label = { Text("Compatível OpenAI") },
                    )
                    FilterChip(
                        selected = protocol == ProviderProtocol.ANTHROPIC,
                        onClick = { protocol = ProviderProtocol.ANTHROPIC },
                        label = { Text("Anthropic") },
                    )
                }
                OutlinedTextField(
                    value = endpoint,
                    onValueChange = { endpoint = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Endpoint base") },
                    placeholder = {
                        Text(if (protocol == ProviderProtocol.ANTHROPIC) "https://api.anthropic.com" else "https://seu-provedor/v1")
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
                OutlinedTextField(
                    value = model,
                    onValueChange = { model = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Modelo") },
                    placeholder = { Text("Nome exato do modelo") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Chave de API (opcional para endpoints locais)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(initial.copy(
                        protocol = protocol,
                        endpoint = endpoint.trim(),
                        model = model.trim(),
                        apiKey = apiKey,
                    ))
                },
                enabled = endpoint.startsWith("https://") && model.isNotBlank(),
            ) { Text("Salvar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}


@Composable
private fun LocalApiScreen(
    api: LocalApiUiState,
    onStart: (Int, Boolean) -> Unit,
    onStop: () -> Unit,
    onCreateKey: (String) -> Unit,
    onDismissSecret: () -> Unit,
    onRevokeKey: (String) -> Unit,
    onClearLogs: () -> Unit,
    onRefresh: () -> Unit,
    onTestHealth: () -> Unit,
    onTestGenerate: (String, String) -> Unit,
) {
    val context = LocalContext.current
    var portText by remember(api.settings.port) { mutableStateOf(api.settings.port.toString()) }
    var allowLan by remember(api.settings.allowLan) { mutableStateOf(api.settings.allowLan) }
    var keyLabel by remember { mutableStateOf("Meu aplicativo") }
    var testerKey by remember { mutableStateOf("") }
    var testerPrompt by remember { mutableStateOf("Resuma em uma frase o que a API do OmniCria faz.") }

    fun copy(value: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("OmniCria API", value))
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("API própria do OmniCria", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("Seu aplicativo pode enviar pedidos ao OmniCria pela rede local, usando uma chave criada aqui.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (api.isRunning) "Servidor ativo" else "Servidor desligado",
                            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f))
                        Surface(
                            color = if (api.isRunning) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                            shape = CircleShape,
                        ) {
                            Text(if (api.isRunning) "ONLINE" else "OFFLINE",
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    Text(api.statusMessage, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedTextField(
                        value = portText,
                        onValueChange = { if (it.length <= 5 && it.all(Char::isDigit)) portText = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Porta") },
                        singleLine = true,
                        enabled = !api.isRunning,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Permitir acesso pela rede Wi-Fi", fontWeight = FontWeight.Medium)
                            Text("Outros aparelhos na mesma rede poderão chamar a API.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(
                            checked = allowLan,
                            onCheckedChange = { allowLan = it },
                            enabled = !api.isRunning,
                        )
                    }
                    if (allowLan) {
                        Text("Acesso LAN usa HTTP sem TLS. Use somente em uma rede confiável, mantenha a chave privada e desligue esta opção em Wi-Fi público.",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall)
                    }
                    if (api.isRunning) {
                        Text(api.baseUrl, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { copy(api.baseUrl) }) { Text("Copiar endereço") }
                            Button(onClick = onStop) { Text("Desligar API") }
                        }
                    } else {
                        Button(
                            onClick = {
                                val port = portText.toIntOrNull()
                                if (port != null && port in 1024..65535) onStart(port, allowLan)
                            },
                            enabled = (portText.toIntOrNull() ?: 0) in 1024..65535,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Iniciar API do OmniCria") }
                    }
                    if (api.error != null) Text(api.error, color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        item {
            Text("Chaves de acesso", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text("Crie uma chave para cada aplicativo que for conectar. A chave completa aparece uma única vez.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = keyLabel,
                    onValueChange = { keyLabel = it.take(50) },
                    modifier = Modifier.weight(1f),
                    label = { Text("Nome da chave") },
                    singleLine = true,
                )
                Button(onClick = { onCreateKey(keyLabel) }, enabled = keyLabel.isNotBlank()) {
                    Text("Criar")
                }
            }
        }

        if (api.keys.isEmpty()) {
            item { Text("Nenhuma chave criada.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant) }
        } else {
            items(api.keys, key = { it.id }) { key ->
                ApiKeyCard(key, onRevokeKey)
            }
        }

        item {
            Text("Endpoints e documentação", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("GET /v1/health", fontWeight = FontWeight.SemiBold)
                    Text("Verifica se o servidor está online. Não exige chave.",
                        style = MaterialTheme.typography.bodySmall)
                    Text("GET /v1/models", fontWeight = FontWeight.SemiBold)
                    Text("Lista o modelo configurado. Exige Bearer token.",
                        style = MaterialTheme.typography.bodySmall)
                    Text("POST /v1/generate", fontWeight = FontWeight.SemiBold)
                    Text("Gera uma resposta ou um projeto com arquivos. Exige Bearer token.",
                        style = MaterialTheme.typography.bodySmall)
                    Text("POST /v1/chat/completions", fontWeight = FontWeight.SemiBold)
                    Text("Formato básico compatível com clientes OpenAI.",
                        style = MaterialTheme.typography.bodySmall)
                    Text("GET /docs  ·  GET /openapi.json", fontWeight = FontWeight.SemiBold)
                    Text("Documentação HTML e especificação OpenAPI.",
                        style = MaterialTheme.typography.bodySmall)
                    val curl = """curl -X POST ${api.baseUrl}/v1/generate \
  -H "Authorization: Bearer oc_live_SUA_CHAVE" \
  -H "Content-Type: application/json" \
  -d '{"prompt":"Crie um aplicativo de tarefas"}'"""
                    Text(curl, style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { copy(curl) }) { Text("Copiar exemplo cURL") }
                        TextButton(onClick = { copy("${api.baseUrl}/docs") }) { Text("Copiar docs") }
                    }
                }
            }
        }

        item {
            Text("Testar API ao vivo", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onTestHealth, enabled = api.isRunning && !api.isTesting) {
                        Text("Testar GET /v1/health")
                    }
                    OutlinedTextField(
                        value = testerKey,
                        onValueChange = { testerKey = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Chave oc_live_") },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = testerPrompt,
                        onValueChange = { testerPrompt = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Prompt para POST /v1/generate") },
                        minLines = 2,
                        maxLines = 4,
                    )
                    Button(
                        onClick = { onTestGenerate(testerPrompt, testerKey) },
                        enabled = api.isRunning && !api.isTesting && testerPrompt.isNotBlank() && testerKey.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (api.isTesting) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        else Text("Testar geração pela própria API")
                    }
                    if (api.testerResult.isNotBlank()) {
                        SelectionText(api.testerResult)
                    }
                }
            }
        }

        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Log de requisições", style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                TextButton(onClick = onRefresh) { Text("Atualizar") }
                TextButton(onClick = onClearLogs) { Text("Limpar") }
            }
        }
        if (api.recentLogs.isEmpty()) {
            item { Text("Nenhuma chamada registrada.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant) }
        } else {
            items(api.recentLogs, key = { it.id }) { log -> ApiLogRow(log) }
        }
    }

    if (api.justCreatedSecret != null) {
        AlertDialog(
            onDismissRequest = onDismissSecret,
            title = { Text("Guarde sua chave da API") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Esta é a única vez que a chave completa será exibida. Copie-a agora e não compartilhe em lugares públicos.")
                    SelectionText(api.justCreatedSecret.orEmpty())
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { copy(api.justCreatedSecret.orEmpty()); onDismissSecret() }) { Text("Copiar e fechar") }
                    TextButton(onClick = onDismissSecret) { Text("Fechar") }
                }
            },
        )
    }
}

@Composable
private fun ApiKeyCard(key: ApiKeyRecord, onRevoke: (String) -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(key.label, fontWeight = FontWeight.SemiBold)
                Text(
                    "${if (key.revoked) "Revogada" else "Ativa"} · ${key.requestCount} chamadas",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (key.revoked) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text("Criada em ${DateFormat.getDateTimeInstance().format(Date(key.createdAt))}",
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (!key.revoked) TextButton(onClick = { onRevoke(key.id) }) { Text("Revogar") }
        }
    }
}

@Composable
private fun ApiLogRow(log: ApiRequestLog) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(log.status.toString(), fontWeight = FontWeight.Bold,
            color = if (log.status in 200..299) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
        Column(Modifier.weight(1f)) {
            Text("${log.method} ${log.path}", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
            Text(DateFormat.getTimeInstance().format(Date(log.createdAt)),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text("${log.durationMs} ms", style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SelectionText(value: String) {
    androidx.compose.foundation.text.selection.SelectionContainer {
        Text(value, style = MaterialTheme.typography.bodySmall)
    }
}
