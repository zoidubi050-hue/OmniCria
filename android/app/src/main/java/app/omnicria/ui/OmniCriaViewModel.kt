package app.omnicria.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.omnicria.ai.CodingAgent
import app.omnicria.api.ApiKeyStore
import app.omnicria.api.ApiRequestLogStore
import app.omnicria.api.ApiSettingsStore
import app.omnicria.api.LocalApiSettings
import app.omnicria.api.LocalApiUiState
import app.omnicria.api.OmniCriaLocalApiServer
import app.omnicria.core.AgentProgress
import app.omnicria.core.AttachmentInfo
import app.omnicria.core.ChatMessage
import app.omnicria.core.MainTab
import app.omnicria.core.MessageRole
import app.omnicria.core.ProjectSummary
import app.omnicria.core.ProviderConfig
import app.omnicria.data.AttachmentReader
import app.omnicria.data.ConversationStore
import app.omnicria.data.MemoryStore
import app.omnicria.data.ProjectArtifactStore
import app.omnicria.data.ProviderPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.TimeUnit
import java.io.File
import java.util.UUID

data class OmniCriaUiState(
    val tab: MainTab = MainTab.CHAT,
    val messages: List<ChatMessage> = emptyList(),
    val prompt: String = "",
    val attachments: List<AttachmentInfo> = emptyList(),
    val isGenerating: Boolean = false,
    val progress: AgentProgress = AgentProgress(),
    val projects: List<ProjectSummary> = emptyList(),
    val memories: List<String> = emptyList(),
    val provider: ProviderConfig = ProviderConfig(),
    val settingsOpen: Boolean = false,
    val error: String? = null,
    val api: LocalApiUiState = LocalApiUiState(),
)

class OmniCriaViewModel(application: Application) : AndroidViewModel(application) {
    private val conversationStore = ConversationStore(application)
    private val attachmentReader = AttachmentReader(application)
    private val projectStore = ProjectArtifactStore(application)
    private val memoryStore = MemoryStore(application)
    private val providerPreferences = ProviderPreferences(application)
    private val agent = CodingAgent()
    private val apiKeyStore = ApiKeyStore(application)
    private val apiLogStore = ApiRequestLogStore(application)
    private val apiSettingsStore = ApiSettingsStore(application)
    private var localApiServer: OmniCriaLocalApiServer? = null
    private val apiTesterHttp = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(240, TimeUnit.SECONDS)
        .callTimeout(250, TimeUnit.SECONDS)
        .build()

    private val _state = MutableStateFlow(
        OmniCriaUiState(
            messages = conversationStore.latest(),
            projects = projectStore.list(),
            memories = memoryStore.list(),
            provider = providerPreferences.load(),
            api = LocalApiUiState(
                settings = apiSettingsStore.load(),
                keys = apiKeyStore.list(),
                recentLogs = apiLogStore.list(),
            ),
        )
    )
    val state: StateFlow<OmniCriaUiState> = _state.asStateFlow()

    init {
        // The integrated API is available whenever OmniCria is open. The saved default is
        // loopback-only; LAN listening is enabled only after the user explicitly opts in.
        val savedApiSettings = _state.value.api.settings
        viewModelScope.launch(Dispatchers.IO) {
            startLocalApi(savedApiSettings.port, savedApiSettings.allowLan)
        }
    }

    fun setTab(tab: MainTab) { _state.value = _state.value.copy(tab = tab) }
    fun updatePrompt(value: String) { _state.value = _state.value.copy(prompt = value) }
    fun openSettings() { _state.value = _state.value.copy(settingsOpen = true, error = null) }
    fun closeSettings() { _state.value = _state.value.copy(settingsOpen = false) }

    fun saveProvider(config: ProviderConfig) {
        runCatching { providerPreferences.save(config) }
            .onSuccess { _state.value = _state.value.copy(provider = config, settingsOpen = false, error = null) }
            .onFailure { _state.value = _state.value.copy(error = it.message ?: "Falha ao salvar as configurações.") }
    }

    fun saveApiSettings(port: Int, allowLan: Boolean) {
        val settings = LocalApiSettings(port.coerceIn(1024, 65535), allowLan)
        runCatching { apiSettingsStore.save(settings) }
            .onSuccess {
                val host = if (settings.allowLan) lanIpv4Address() ?: "IP-DO-APARELHO" else "127.0.0.1"
                _state.value = _state.value.copy(
                    api = _state.value.api.copy(settings = settings, baseUrl = "http://$host:${settings.port}", error = null),
                )
            }
            .onFailure {
                _state.value = _state.value.copy(api = _state.value.api.copy(error = it.message ?: "Não foi possível salvar as configurações da API."))
            }
    }

    fun startLocalApi(port: Int, allowLan: Boolean) {
        if (localApiServer != null) {
            refreshApiData()
            return
        }
        val settings = LocalApiSettings(port.coerceIn(1024, 65535), allowLan)
        runCatching {
            apiSettingsStore.save(settings)
            val server = OmniCriaLocalApiServer(
                port = settings.port,
                allowLan = settings.allowLan,
                keyStore = apiKeyStore,
                logStore = apiLogStore,
                providerConfig = { providerPreferences.load() },
                generate = { prompt, history ->
                    val config = providerPreferences.load()
                    val result = agent.run(
                        config = config,
                        prompt = prompt,
                        history = history,
                        memories = memoryStore.list(),
                        attachmentsContext = "",
                    )
                    if (result.files.isNotEmpty()) {
                        runCatching {
                            projectStore.save(result.projectName.ifBlank { "Projeto via API" }, result.files)
                        }
                    }
                    result
                },
                onRequestLogged = ::refreshApiData,
            )
            server.start(5_000, false)
            localApiServer = server
            val host = if (settings.allowLan) lanIpv4Address() ?: "IP-DO-APARELHO" else "127.0.0.1"
            _state.value = _state.value.copy(
                api = _state.value.api.copy(
                    isRunning = true,
                    settings = settings,
                    baseUrl = "http://$host:${settings.port}",
                    statusMessage = if (settings.allowLan) "API ativa na rede local" else "API ativa apenas neste aparelho",
                    error = null,
                    keys = apiKeyStore.list(),
                    recentLogs = apiLogStore.list(),
                )
            )
        }.onFailure { error ->
            localApiServer?.stop()
            localApiServer = null
            _state.value = _state.value.copy(
                api = _state.value.api.copy(
                    isRunning = false,
                    error = error.message ?: "Não foi possível iniciar a API. Verifique se a porta está livre.",
                    statusMessage = "Falha ao iniciar",
                )
            )
        }
    }

    fun stopLocalApi() {
        runCatching { localApiServer?.stop() }
        localApiServer = null
        _state.value = _state.value.copy(
            api = _state.value.api.copy(isRunning = false, statusMessage = "Servidor desligado", error = null),
        )
        refreshApiData()
    }

    fun createApiKey(label: String) {
        runCatching { apiKeyStore.create(label) }
            .onSuccess { (_, secret) ->
                _state.value = _state.value.copy(
                    api = _state.value.api.copy(
                        keys = apiKeyStore.list(),
                        justCreatedSecret = secret,
                        error = null,
                    )
                )
            }
            .onFailure {
                _state.value = _state.value.copy(api = _state.value.api.copy(error = it.message ?: "Não foi possível criar a chave."))
            }
    }

    fun dismissCreatedApiKey() {
        _state.value = _state.value.copy(api = _state.value.api.copy(justCreatedSecret = null))
    }

    fun revokeApiKey(id: String) {
        apiKeyStore.revoke(id)
        refreshApiData()
    }

    fun clearApiLogs() {
        apiLogStore.clear()
        refreshApiData()
    }

    fun refreshApiData() {
        _state.value = _state.value.copy(
            api = _state.value.api.copy(
                keys = apiKeyStore.list(),
                recentLogs = apiLogStore.list(),
            )
        )
    }

    fun testApiHealth() {
        val snapshot = _state.value.api
        if (!snapshot.isRunning) {
            _state.value = _state.value.copy(api = snapshot.copy(testerResult = "Inicie o servidor antes do teste."))
            return
        }
        _state.value = _state.value.copy(api = snapshot.copy(isTesting = true, testerResult = "Consultando /v1/health..."))
        viewModelScope.launch(Dispatchers.IO) {
            val output = runCatching {
                val request = Request.Builder().url("${snapshot.baseUrl}/v1/health").get().build()
                apiTesterHttp.newCall(request).execute().use { response ->
                    "HTTP ${response.code}\n${response.body?.string().orEmpty()}"
                }
            }.getOrElse { "Falha no teste: ${it.message ?: "erro de conexão"}" }
            withContext(Dispatchers.Main) {
                _state.value = _state.value.copy(api = _state.value.api.copy(
                    isTesting = false, testerResult = output, recentLogs = apiLogStore.list()
                ))
            }
        }
    }

    fun testApiGenerate(prompt: String, token: String) {
        val snapshot = _state.value.api
        if (!snapshot.isRunning) {
            _state.value = _state.value.copy(api = snapshot.copy(testerResult = "Inicie o servidor antes do teste."))
            return
        }
        if (prompt.isBlank() || token.isBlank()) {
            _state.value = _state.value.copy(api = snapshot.copy(testerResult = "Informe o prompt e uma chave oc_live_."))
            return
        }
        _state.value = _state.value.copy(api = snapshot.copy(isTesting = true, testerResult = "Enviando POST /v1/generate..."))
        viewModelScope.launch(Dispatchers.IO) {
            val output = runCatching {
                val body = JSONObject().put("prompt", prompt.trim().take(20_000)).toString()
                    .toRequestBody("application/json; charset=utf-8".toMediaType())
                val request = Request.Builder()
                    .url("${snapshot.baseUrl}/v1/generate")
                    .header("Authorization", "Bearer ${token.trim()}")
                    .post(body)
                    .build()
                apiTesterHttp.newCall(request).execute().use { response ->
                    "HTTP ${response.code}\n${response.body?.string().orEmpty()}"
                }
            }.getOrElse { "Falha no teste: ${it.message ?: "erro de conexão"}" }
            withContext(Dispatchers.Main) {
                _state.value = _state.value.copy(api = _state.value.api.copy(
                    isTesting = false, testerResult = output, recentLogs = apiLogStore.list()
                ))
            }
        }
    }

    private fun lanIpv4Address(): String? = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .flatMap { network -> network.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .firstOrNull { it.isSiteLocalAddress && !it.isLoopbackAddress }
            ?.hostAddress
    }.getOrNull()

    override fun onCleared() {
        runCatching { localApiServer?.stop() }
        localApiServer = null
        super.onCleared()
    }

    fun addAttachments(uris: List<Uri>) {
        viewModelScope.launch {
            val existing = _state.value.attachments.toMutableList()
            uris.take(12).forEach { uri ->
                runCatching {
                    getApplication<Application>().contentResolver.takePersistableUriPermission(
                        uri,
                        android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,
                    )
                }
                runCatching { attachmentReader.inspect(uri) }
                    .onSuccess { item -> if (existing.none { it.uri == item.uri }) existing += item }
                    .onFailure { _state.value = _state.value.copy(error = it.message ?: "Não foi possível ler o anexo.") }
            }
            _state.value = _state.value.copy(attachments = existing.take(12))
        }
    }

    fun removeAttachment(uri: String) {
        _state.value = _state.value.copy(attachments = _state.value.attachments.filterNot { it.uri == uri })
    }

    fun send() {
        val before = _state.value
        val prompt = before.prompt.trim()
        if (prompt.isBlank() || before.isGenerating) return
        if (before.provider.endpoint.isBlank() || before.provider.model.isBlank()) {
            _state.value = before.copy(
                settingsOpen = true,
                error = "Configure um provedor, endereço e modelo antes da primeira conversa.",
            )
            return
        }

        val attached = before.attachments.toList()
        val userMessage = ChatMessage(UUID.randomUUID().toString(), MessageRole.USER, prompt)
        val history = before.messages.takeLast(12).map {
            "${if (it.role == MessageRole.USER) "Usuário" else "OmniCria"}: ${it.content}"
        }
        _state.value = before.copy(
            messages = before.messages + userMessage,
            prompt = "",
            attachments = emptyList(),
            isGenerating = true,
            progress = AgentProgress("planning", "Preparando a tarefa."),
            error = null,
        )
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { conversationStore.append(userMessage) }
            val assistantId = UUID.randomUUID().toString()
            try {
                val context = attached.joinToString("\n\n") { item ->
                    buildString {
                        append("Arquivo: ${item.name} | tipo: ${item.mimeType} | tamanho: ${formatSize(item.sizeBytes)}")
                        if (item.textPreview.isNotBlank()) {
                            appendLine()
                            appendLine("Conteúdo textual disponível (trecho inicial):")
                            append(item.textPreview)
                        } else {
                            appendLine()
                            append("O arquivo está anexado localmente, mas seu conteúdo binário/completo não foi enviado ao modelo nesta etapa.")
                        }
                    }
                }
                val result = agent.run(
                    config = before.provider,
                    prompt = prompt,
                    history = history,
                    memories = before.memories,
                    attachmentsContext = context,
                ) { progress ->
                    _state.value = _state.value.copy(progress = progress)
                }
                val savedProject = if (result.files.isNotEmpty()) {
                    runCatching {
                        projectStore.save(result.projectName.ifBlank { "Projeto OmniCria" }, result.files)
                    }.getOrNull()
                } else null

                val assistantText = buildString {
                    append(result.answer)
                    if (savedProject != null) {
                        appendLine()
                        appendLine()
                        append("**Projeto salvo neste aparelho:** ${savedProject.name} (${savedProject.fileCount} arquivos). Abra a aba Projetos para exportar o ZIP.")
                    }
                    if (result.reviewSummary.isNotBlank()) {
                        appendLine()
                        appendLine()
                        append("Revisão: ${result.reviewSummary.take(600)}")
                    }
                }
                val reply = ChatMessage(assistantId, MessageRole.ASSISTANT, assistantText)
                runCatching { conversationStore.append(reply) }
                withContext(Dispatchers.Main) {
                    _state.value = _state.value.copy(
                        messages = _state.value.messages + reply,
                        isGenerating = false,
                        progress = AgentProgress("done", "Resposta concluída."),
                        projects = projectStore.list(),
                        error = null,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val reply = ChatMessage(
                    assistantId,
                    MessageRole.ASSISTANT,
                    "Não consegui concluir esta tarefa. ${error.message ?: "Erro não identificado."}",
                )
                runCatching { conversationStore.append(reply) }
                withContext(Dispatchers.Main) {
                    _state.value = _state.value.copy(
                        messages = _state.value.messages + reply,
                        isGenerating = false,
                        progress = AgentProgress(),
                        error = error.message ?: "Falha na geração.",
                    )
                }
            }
        }
    }

    fun addMemory(value: String) {
        runCatching { memoryStore.add(value) }
            .onSuccess { _state.value = _state.value.copy(memories = memoryStore.list(), error = null) }
            .onFailure { _state.value = _state.value.copy(error = it.message ?: "Não foi possível guardar a memória.") }
    }

    fun removeMemory(value: String) {
        memoryStore.remove(value)
        _state.value = _state.value.copy(memories = memoryStore.list())
    }

    fun clearConversation() {
        viewModelScope.launch(Dispatchers.IO) {
            conversationStore.clear()
            withContext(Dispatchers.Main) {
                _state.value = _state.value.copy(messages = emptyList(), error = null)
            }
        }
    }

    fun exportProject(projectId: String): File? = runCatching {
        projectStore.exportZip(projectId, getApplication<Application>().cacheDir)
    }.getOrNull()

    private fun formatSize(bytes: Long): String = when {
        bytes < 0 -> "tamanho desconhecido"
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> "${bytes / 1024} KB"
        else -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
    }
}
