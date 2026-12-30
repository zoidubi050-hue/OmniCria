package com.example.api

import android.graphics.Bitmap
import com.example.data.LocalMediaStore
import android.util.Base64
import android.util.Log
import com.example.ai.CreationMode
import com.example.ai.MAX_REPAIRS_PER_AUDIT
import com.example.ai.OmniCriaAiEngine
import com.example.ai.ProductionDirector
import com.example.ai.ProductionTargetKind
import com.example.ai.ProjectForgeEngine
import com.example.ai.ReasoningDepth
import com.example.ai.SentinelCodeGuardian
import com.example.ai.SentinelProductContract
import com.example.data.ApiKeyEntity
import com.example.data.ApiRequestLogEntity
import com.example.data.ArtifactType
import com.example.data.MessageRole
import com.example.data.OmniCriaRepository
import com.example.data.ProjectEntity
import com.example.data.ProjectFileEntity
import com.example.data.ProjectStatus
import com.example.data.ReasoningTraceEntity
import com.example.memory.MemoryEngine
import com.example.memory.RecalledMemoryItem
import com.google.firebase.ai.type.content
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.UUID

private const val TAG = "OmniCriaApiServer"
private const val MAX_HEADER_BYTES = 16 * 1024
private const val MAX_BODY_BYTES = 8 * 1024 * 1024
private const val SOCKET_TIMEOUT_MS = 10_000
private const val MAX_CONCURRENT_REQUESTS = 8
private val SESSION_DETAIL_REGEX = Regex("^/v1/sessions/(\\d+)$")

data class ApiServerState(
    val isRunning: Boolean = false,
    val port: Int = 8080,
    val allowLan: Boolean = false,
    val localIp: String? = null,
    val errorMessage: String? = null,
    val activeRequests: Int = 0,
) {
    val baseUrl: String
        get() = if (allowLan && !localIp.isNullOrBlank()) {
            "http://$localIp:$port"
        } else {
            "http://127.0.0.1:$port"
        }

    val loopbackUrl: String
        get() = "http://127.0.0.1:$port"
}

private data class HttpRequest(
    val method: String,
    val rawPath: String,
    val path: String,
    val headers: Map<String, String>,
    val body: String,
)

private data class HttpResponse(
    val statusCode: Int,
    val statusText: String,
    val body: String,
    val contentType: String = "application/json; charset=utf-8",
    val modality: String? = null,
)

class OmniCriaApiServer(
    private val repository: OmniCriaRepository,
    private val aiEngine: OmniCriaAiEngine,
    private val memoryEngine: MemoryEngine,
    private val projectForgeEngine: ProjectForgeEngine = ProjectForgeEngine(),
    private val productionDirector: ProductionDirector = ProductionDirector(),
    private val sentinelGuardian: SentinelCodeGuardian = SentinelCodeGuardian(),
) {
    private val serverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val concurrencyLimit = Semaphore(MAX_CONCURRENT_REQUESTS)
    private val activeRequestCount = AtomicInteger(0)

    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null

    private val _state = MutableStateFlow(
        ApiServerState(localIp = ApiKeyManager.findLocalIpv4Address())
    )
    val state: StateFlow<ApiServerState> = _state.asStateFlow()

    @Synchronized
    fun start(port: Int = _state.value.port, allowLan: Boolean = _state.value.allowLan) {
        val preferredPort = port.coerceIn(1024, 65535)
        stop()

        val lanIp = ApiKeyManager.findLocalIpv4Address()
        val bindAddress = if (allowLan) {
            InetAddress.getByName("0.0.0.0")
        } else {
            InetAddress.getLoopbackAddress()
        }

        val candidatePorts = buildList {
            add(preferredPort)
            for (p in 8080..8090) {
                if (p != preferredPort) add(p)
            }
            add(0) // OS-assigned free port guarantee
        }

        var boundSocket: ServerSocket? = null
        var lastError: Exception? = null
        for (candidate in candidatePorts) {
            try {
                boundSocket = ServerSocket(candidate, 32, bindAddress)
                break
            } catch (e: Exception) {
                lastError = e
                Log.w(TAG, "Port $candidate unavailable, trying next fallback port", e)
            }
        }

        val socket = boundSocket
        if (socket == null) {
            Log.e(TAG, "Failed to bind built-in API server", lastError)
            _state.value = _state.value.copy(
                isRunning = false,
                port = preferredPort,
                allowLan = allowLan,
                localIp = lanIp,
                errorMessage = lastError?.localizedMessage
                    ?: "Não foi possível iniciar a API integrada.",
            )
            return
        }

        val actualPort = socket.localPort
        serverSocket = socket
        _state.value = ApiServerState(
            isRunning = true,
            port = actualPort,
            allowLan = allowLan,
            localIp = lanIp,
            errorMessage = null,
            activeRequests = 0,
        )

        acceptJob = serverScope.launch {
            while (isActive && !socket.isClosed) {
                val client = try {
                    socket.accept()
                } catch (_: SocketException) {
                    break
                } catch (e: Exception) {
                    Log.w(TAG, "Accept error", e)
                    continue
                }

                launch {
                    handleClientSocket(client)
                }
            }
        }
    }

    @Synchronized
    fun stop() {
        acceptJob?.cancel()
        acceptJob = null
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
        activeRequestCount.set(0)
        _state.update {
            it.copy(
                isRunning = false,
                activeRequests = 0,
                errorMessage = null,
            )
        }
    }

    fun updateConfiguration(port: Int, allowLan: Boolean) {
        val clamped = port.coerceIn(1024, 65535)
        start(port = clamped, allowLan = allowLan)
    }

    private suspend fun handleClientSocket(socket: Socket) {
        val startNs = System.nanoTime()
        var loggedMethod = "UNKNOWN"
        var loggedPath = "/"
        var usedKey: ApiKeyEntity? = null
        var response = HttpResponse(500, "Internal Server Error", jsonError("internal_error", "Erro interno."))

        if (!concurrencyLimit.tryAcquire()) {
            try {
                socket.soTimeout = 3_000
                writeHttpResponse(
                    socket.getOutputStream(),
                    HttpResponse(429, "Too Many Requests", jsonError("rate_limited", "Limite de requisições simultâneas atingido.")),
                )
            } catch (_: Exception) {
            } finally {
                runCatching { socket.close() }
            }
            return
        }

        val currentActive = activeRequestCount.incrementAndGet()
        _state.update { it.copy(activeRequests = currentActive) }

        try {
            socket.soTimeout = SOCKET_TIMEOUT_MS
            val request = readHttpRequest(BufferedInputStream(socket.getInputStream()))
            if (request == null) {
                response = HttpResponse(400, "Bad Request", jsonError("bad_request", "Requisição HTTP inválida."))
            } else if (request.rawPath == "__TOO_LARGE__") {
                response = HttpResponse(413, "Payload Too Large", jsonError("payload_too_large", "Corpo da requisição excede o limite de 8 MB."))
            } else {
                loggedMethod = request.method
                loggedPath = request.path
                val (res, matchedKey) = routeRequest(request)
                response = res
                usedKey = matchedKey
            }

            writeHttpResponse(socket.getOutputStream(), response)
        } catch (e: TimeoutCancellationException) {
            response = HttpResponse(504, "Gateway Timeout", jsonError("timeout", "A geração excedeu o tempo limite."))
            runCatching { writeHttpResponse(socket.getOutputStream(), response) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Error handling request $loggedMethod $loggedPath", e)
            response = HttpResponse(500, "Internal Server Error", jsonError("internal_error", e.localizedMessage ?: "Erro interno."))
            runCatching { writeHttpResponse(socket.getOutputStream(), response) }
        } finally {
            runCatching { socket.close() }
            concurrencyLimit.release()
            val remaining = activeRequestCount.decrementAndGet().coerceAtLeast(0)
            _state.update { it.copy(activeRequests = remaining) }
            val durationMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)
            if (loggedPath != "/v1/health") {
                runCatching {
                    repository.insertApiRequestLog(
                        ApiRequestLogEntity(
                            method = loggedMethod,
                            path = loggedPath.take(64),
                            statusCode = response.statusCode,
                            durationMs = durationMs,
                            keyPrefix = usedKey?.keyPrefix,
                            modality = response.modality,
                        )
                    )
                }
            }
        }
    }

    private suspend fun routeRequest(request: HttpRequest): Pair<HttpResponse, ApiKeyEntity?> {
        // Public routes
        if (request.method == "GET" && request.path == "/v1/health") {
            val payload = JSONObject()
                .put("status", "ok")
                .put("service", "OmniCria API")
                .put("version", "1.0.0")
                .put("port", _state.value.port)
                .put("scope", if (_state.value.allowLan) "lan" else "loopback")
            return HttpResponse(200, "OK", payload.toString()) to null
        }

        if (request.method == "GET" && request.path == "/v1/openapi.json") {
            return HttpResponse(200, "OK", buildOpenApiSchema(_state.value.baseUrl)) to null
        }

        // Reject unsupported methods on known public routes
        if (request.path == "/v1/health" || request.path == "/v1/openapi.json") {
            return HttpResponse(405, "Method Not Allowed", jsonError("method_not_allowed", "Método HTTP não permitido.")) to null
        }

        // Authenticate all remaining routes
        val authKey = authenticateRequest(request)
            ?: return HttpResponse(
                401,
                "Unauthorized",
                jsonError("unauthorized", "Chave de API ausente, inválida ou revogada. Envie Authorization: Bearer oc_... ou X-API-Key."),
            ) to null

        repository.recordApiKeyUsage(authKey.id)

        return when {
            request.method == "GET" && request.path == "/v1/sessions" -> {
                handleListSessions() to authKey
            }

            request.method == "GET" && SESSION_DETAIL_REGEX.matches(request.path) -> {
                val idStr = SESSION_DETAIL_REGEX.find(request.path)?.groupValues?.getOrNull(1)
                val sessionId = idStr?.toLongOrNull()
                    ?: return HttpResponse(400, "Bad Request", jsonError("invalid_id", "ID de sessão inválido.")) to authKey
                handleGetSession(sessionId) to authKey
            }

            request.method == "POST" && request.path == "/v1/generate" -> {
                handleGenerate(request.body) to authKey
            }

            request.method == "POST" && request.path == "/v1/chat/completions" -> {
                handleChatCompletions(request.body) to authKey
            }

            else -> {
                HttpResponse(404, "Not Found", jsonError("not_found", "Rota não encontrada: ${request.path}")) to authKey
            }
        }
    }

    private suspend fun authenticateRequest(request: HttpRequest): ApiKeyEntity? {
        val rawHeader = request.headers["authorization"]
            ?.takeIf { it.startsWith("Bearer ", ignoreCase = true) }
            ?.substring(7)
            ?.trim()
            ?: request.headers["x-api-key"]?.trim()

        if (rawHeader.isNullOrBlank() || !rawHeader.startsWith("oc_")) {
            return null
        }

        val candidateHash = ApiKeyManager.hashKey(rawHeader)
        val activeKeys = repository.getActiveApiKeys()
        var matched: ApiKeyEntity? = null
        for (key in activeKeys) {
            if (ApiKeyManager.constantTimeHashEquals(candidateHash, key.keyHashHex)) {
                matched = key
            }
        }
        return matched
    }

    private suspend fun handleListSessions(): HttpResponse {
        val sessions = repository.getSessionsSnapshot()
        val array = JSONArray()
        for (session in sessions) {
            array.put(
                JSONObject()
                    .put("id", session.id)
                    .put("title", session.title)
                    .put("primary_modality", session.primaryModality)
                    .put("created_at", session.createdAt)
                    .put("updated_at", session.updatedAt)
            )
        }
        val body = JSONObject().put("sessions", array).toString()
        return HttpResponse(200, "OK", body)
    }

    private suspend fun handleGetSession(sessionId: Long): HttpResponse {
        val session = repository.getSessionById(sessionId)
            ?: return HttpResponse(404, "Not Found", jsonError("not_found", "Sessão $sessionId não encontrada."))
        val messages = repository.getMessages(sessionId)
        val messagesArray = JSONArray()
        for (msg in messages) {
            val artifacts = repository.getArtifactsForMessage(msg.id)
            val artArray = JSONArray()
            for (art in artifacts) {
                artArray.put(
                    JSONObject()
                        .put("id", art.id)
                        .put("type", art.type)
                        .put("title", art.title)
                        .put("has_source_code", !art.sourceCode.isNullOrBlank())
                        .put("has_file", !art.filePath.isNullOrBlank())
                        .put("created_at", art.createdAt)
                )
            }
            messagesArray.put(
                JSONObject()
                    .put("id", msg.id)
                    .put("role", msg.role.lowercase())
                    .put("content", msg.content)
                    .put("artifacts", artArray)
                    .put("created_at", msg.createdAt)
            )
        }
        val body = JSONObject()
            .put("id", session.id)
            .put("title", session.title)
            .put("primary_modality", session.primaryModality)
            .put("messages", messagesArray)
            .toString()
        return HttpResponse(200, "OK", body)
    }

    private suspend fun handleGenerate(rawBody: String): HttpResponse {
        val json = try {
            JSONObject(rawBody)
        } catch (_: Exception) {
            return HttpResponse(400, "Bad Request", jsonError("invalid_json", "Corpo JSON inválido."))
        }

        val prompt = json.optString("prompt", "").trim()
        if (prompt.isEmpty()) {
            return HttpResponse(400, "Bad Request", jsonError("missing_prompt", "O campo 'prompt' é obrigatório."))
        }
        if (prompt.length > 24_000) {
            return HttpResponse(400, "Bad Request", jsonError("prompt_too_long", "O prompt excede o limite de 24.000 caracteres."))
        }

        val saveToHistory = json.optBoolean("save_to_history", true)
        val requestedSessionId = if (json.has("session_id") && !json.isNull("session_id")) {
            json.optLong("session_id", -1L).takeIf { it > 0L }
                ?: return HttpResponse(400, "Bad Request", jsonError("invalid_session_id", "session_id deve ser um inteiro positivo."))
        } else {
            null
        }

        val attachedBitmap = decodeOptionalBase64Bitmap(json.optString("image_base64", ""))
        if (json.has("image_base64") && !json.isNull("image_base64") &&
            json.optString("image_base64").isNotBlank() && attachedBitmap == null
        ) {
            return HttpResponse(400, "Bad Request", jsonError("invalid_image", "image_base64 inválido."))
        }

        val result = executeUniversalGeneration(
            prompt = prompt,
            attachedBitmap = attachedBitmap,
            existingSessionId = requestedSessionId,
            saveToHistory = saveToHistory,
        )

        val responseObj = JSONObject()
            .put("id", "gen_${UUID.randomUUID().toString().replace("-", "").take(16)}")
            .put("mode", result.mode)
            .put("title", result.title)
            .put("text", result.text)
            .put("depth", result.depth)
            .put("reasoning_summary", result.reasoningSummary)
            .put("review_passes", result.reviewPasses)
            .put("review_notes", JSONArray(result.reviewNotes))
            .put("recalled_memories", result.recalledMemoriesCount)
        if (result.sessionId != null) {
            responseObj.put("session_id", result.sessionId)
        }
        if (result.artifactJson != null) {
            responseObj.put("artifact", result.artifactJson)
        }
        return HttpResponse(200, "OK", responseObj.toString(), modality = result.mode)
    }

    private suspend fun handleChatCompletions(rawBody: String): HttpResponse {
        val json = try {
            JSONObject(rawBody)
        } catch (_: Exception) {
            return HttpResponse(400, "Bad Request", jsonError("invalid_json", "Corpo JSON inválido."))
        }

        val messagesArr = json.optJSONArray("messages")
            ?: return HttpResponse(400, "Bad Request", jsonError("missing_messages", "O campo 'messages' (array) é obrigatório."))
        if (messagesArr.length() == 0) {
            return HttpResponse(400, "Bad Request", jsonError("empty_messages", "O array 'messages' não pode estar vazio."))
        }

        val history = mutableListOf<com.google.firebase.ai.type.Content>()
        var latestUserPrompt = ""
        for (i in 0 until messagesArr.length()) {
            val item = messagesArr.optJSONObject(i) ?: continue
            val roleRaw = item.optString("role", "user").lowercase()
            val textContent = item.optString("content", "").trim()
            if (textContent.isEmpty()) continue
            if (i == messagesArr.length() - 1 && roleRaw == "user") {
                latestUserPrompt = textContent
            } else {
                val mappedRole = if (roleRaw == "assistant" || roleRaw == "model") "model" else "user"
                history.add(content(mappedRole) { text(textContent) })
            }
        }

        if (latestUserPrompt.isEmpty()) {
            val lastItem = messagesArr.optJSONObject(messagesArr.length() - 1)
            latestUserPrompt = lastItem?.optString("content", "").orEmpty().trim()
        }
        if (latestUserPrompt.isEmpty()) {
            return HttpResponse(400, "Bad Request", jsonError("missing_content", "Nenhuma mensagem válida encontrada."))
        }

        val memoryContext = memoryEngine.recallRelevantContext(
            query = latestUserPrompt,
            currentSessionId = -1L,
        )
        val plan = aiEngine.planCreation(
            userPrompt = latestUserPrompt,
            attachedBitmap = null,
            hasExistingCanvas = false,
            recentSummary = "",
            memoryContextBlock = memoryContext.formattedPromptBlock,
        )
        var reply = aiEngine.streamTextReply(
            history = history.takeLast(14),
            userPrompt = latestUserPrompt,
            attachedBitmap = null,
            depth = plan.depth,
            strategy = plan.strategy,
            toneAdaptation = plan.toneAdaptation,
            memoryContextBlock = memoryContext.formattedPromptBlock,
            pragmaticIntent = plan.pragmaticIntent,
            isExplainingProject = plan.isExplainingProject,
            onDelta = {},
        )
        for (pass in 1..plan.depth.maxReviewPasses) {
            val critique = try {
                aiEngine.reviewDraft(
                    userPrompt = latestUserPrompt,
                    draft = reply,
                    modality = ArtifactType.TEXT,
                    memoryContextBlock = memoryContext.formattedPromptBlock,
                    toneAdaptation = plan.toneAdaptation,
                    passNumber = pass,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "API chat self-review pass $pass skipped", e)
                break
            }
            val shouldRefine = (critique.needsRevision ||
                (plan.depth == ReasoningDepth.DEEP && critique.qualityScore < 9)) &&
                critique.revisionInstructions.isNotBlank()
            if (shouldRefine) {
                val refined = try {
                    aiEngine.refineTextDraft(
                        userPrompt = latestUserPrompt,
                        currentDraft = reply,
                        revisionInstructions = critique.revisionInstructions,
                        toneAdaptation = plan.toneAdaptation,
                        memoryContextBlock = memoryContext.formattedPromptBlock,
                        depth = plan.depth,
                        onDelta = {},
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    reply
                }
                if (refined != reply) reply = refined else break
            } else {
                break
            }
        }

        val nowSec = System.currentTimeMillis() / 1000L
        val completion = JSONObject()
            .put("id", "chatcmpl_${UUID.randomUUID().toString().replace("-", "").take(16)}")
            .put("object", "chat.completion")
            .put("created", nowSec)
            .put("model", "omnicria-universal")
            .put(
                "choices",
                JSONArray().put(
                    JSONObject()
                        .put("index", 0)
                        .put(
                            "message",
                            JSONObject()
                                .put("role", "assistant")
                                .put("content", reply)
                        )
                        .put("finish_reason", "stop")
                )
            )

        return HttpResponse(200, "OK", completion.toString(), modality = ArtifactType.TEXT)
    }

    private data class GenerationApiResult(
        val sessionId: Long?,
        val mode: String,
        val title: String,
        val text: String,
        val artifactJson: JSONObject?,
        val depth: String,
        val reasoningSummary: String,
        val reviewPasses: Int,
        val reviewNotes: List<String>,
        val recalledMemoriesCount: Int,
    )

    private suspend fun executeUniversalGeneration(
        prompt: String,
        attachedBitmap: Bitmap?,
        existingSessionId: Long?,
        saveToHistory: Boolean,
    ): GenerationApiResult {
        val startNs = System.nanoTime()
        var sessionId = existingSessionId
        var historyContent = emptyList<com.google.firebase.ai.type.Content>()
        var recentSummary = ""
        var existingHtml: String? = null

        if (sessionId != null) {
            val existingMsgs = repository.getMessages(sessionId)
                .filter { it.content.isNotBlank() && it.errorMessage == null }
                .takeLast(14)
            historyContent = existingMsgs.map { m ->
                content(if (m.role == MessageRole.USER) "user" else "model") { text(m.content) }
            }
            recentSummary = existingMsgs.takeLast(4).joinToString(" | ") {
                "${if (it.role == MessageRole.USER) "U" else "IA"}: ${it.content.take(100)}"
            }
            existingHtml = repository.getLatestArtifactForSession(sessionId)
                ?.takeIf { it.type == ArtifactType.CANVAS }
                ?.sourceCode
        }

        val memoryContext = memoryEngine.recallRelevantContext(
            query = prompt,
            currentSessionId = sessionId ?: -1L,
        )

        val plan = aiEngine.planCreation(
            userPrompt = prompt,
            attachedBitmap = attachedBitmap,
            hasExistingCanvas = existingHtml != null,
            recentSummary = recentSummary,
            memoryContextBlock = memoryContext.formattedPromptBlock,
        )

        var modelMsgId: Long? = null
        if (saveToHistory) {
            if (sessionId == null) {
                sessionId = repository.createSession(plan.sessionTitle)
            }
            repository.addUserMessage(sessionId, prompt, null)
            modelMsgId = repository.addModelPlaceholder(sessionId)
        }

        val reviewFindings = mutableListOf<String>()
        val improvements = mutableListOf<String>()
        var reviewPasses = 0

        val effectiveApiMode = if (!plan.requiresCreation) CreationMode.TEXT else plan.mode
        val result = when (effectiveApiMode) {
            CreationMode.TEXT -> {
                var reply = aiEngine.streamTextReply(
                    history = historyContent,
                    userPrompt = prompt,
                    attachedBitmap = attachedBitmap,
                    depth = plan.depth,
                    strategy = plan.strategy,
                    toneAdaptation = plan.toneAdaptation,
                    memoryContextBlock = memoryContext.formattedPromptBlock,
                    pragmaticIntent = plan.pragmaticIntent,
                    isExplainingProject = plan.isExplainingProject,
                    onDelta = {},
                )
                for (pass in 1..plan.depth.maxReviewPasses) {
                    val critique = try {
                        aiEngine.reviewDraft(
                            userPrompt = prompt,
                            draft = reply,
                            modality = ArtifactType.TEXT,
                            memoryContextBlock = memoryContext.formattedPromptBlock,
                            toneAdaptation = plan.toneAdaptation,
                            passNumber = pass,
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "API text review pass $pass skipped", e)
                        break
                    }
                    reviewPasses++
                    reviewFindings.addAll(critique.findings)
                    val shouldRefine = (critique.needsRevision ||
                        (plan.depth == ReasoningDepth.DEEP && critique.qualityScore < 9)) &&
                        critique.revisionInstructions.isNotBlank()
                    if (shouldRefine) {
                        val refined = try {
                            aiEngine.refineTextDraft(
                                userPrompt = prompt,
                                currentDraft = reply,
                                revisionInstructions = critique.revisionInstructions,
                                toneAdaptation = plan.toneAdaptation,
                                memoryContextBlock = memoryContext.formattedPromptBlock,
                                depth = plan.depth,
                                onDelta = {},
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            reply
                        }
                        if (refined != reply) {
                            reply = refined
                            improvements.add(
                                critique.summaryImprovement.ifBlank { "Refinamento #$pass aplicado." }
                            )
                        } else {
                            break
                        }
                    } else {
                        if (critique.summaryImprovement.isNotBlank()) improvements.add(critique.summaryImprovement)
                        break
                    }
                }
                // Escudo Sentinel snippet check + active-learning card for code replies
                val codeBlocks = sentinelGuardian.extractFencedCodeBlocks(reply)
                if (codeBlocks.isNotEmpty()) {
                    val snippetBlocking = codeBlocks.flatMap { (name, code) ->
                        sentinelGuardian.scanSingleSnippet(name, code).blockingFindings
                    }
                    val snippetWarnings = codeBlocks.flatMap { (name, code) ->
                        sentinelGuardian.scanSingleSnippet(name, code).warnings
                    }
                    var remainingBlocking = snippetBlocking
                    if (snippetBlocking.isNotEmpty()) {
                        val fixInstructions = "Corrija obrigatoriamente estes bloqueios sem inventar recursos extras:\n" +
                            snippetBlocking.joinToString("\n") { "- ${it.toCompactLine()} | ${it.fixGuidance}" }
                        val healed = try {
                            aiEngine.refineTextDraft(
                                userPrompt = prompt,
                                currentDraft = reply,
                                revisionInstructions = fixInstructions,
                                toneAdaptation = plan.toneAdaptation,
                                memoryContextBlock = memoryContext.formattedPromptBlock,
                                depth = plan.depth,
                                onDelta = {},
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            reply
                        }
                        if (healed != reply) {
                            reply = healed
                            val reBlocks = sentinelGuardian.extractFencedCodeBlocks(reply)
                            remainingBlocking = reBlocks.flatMap { (name, code) ->
                                sentinelGuardian.scanSingleSnippet(name, code).blockingFindings
                            }
                            improvements.add("Escudo Sentinel corrigiu falha(s) no trecho entregue.")
                        }
                    }
                    reply += sentinelGuardian.buildActiveReviewCard(
                        contract = null,
                        blockingRemaining = remainingBlocking,
                        warnings = snippetWarnings,
                    )
                }
                var apiIntegrity = com.example.ai.CognitiveIntegrityGuard.auditAndSanitize(
                    reply = reply,
                    researchDossierBlock = "",
                    hasExecutionOccurred = false,
                    stripOpener = true,
                )
                reply = apiIntegrity.cleanedText
                if (apiIntegrity.requiresRevision) {
                    val integrityInstructions = apiIntegrity.issues.joinToString("\n") {
                        "- ${it.message} Correção: ${it.fixGuidance}"
                    }
                    val repaired = try {
                        aiEngine.refineTextDraft(
                            userPrompt = prompt,
                            currentDraft = reply,
                            revisionInstructions = integrityInstructions,
                            toneAdaptation = plan.toneAdaptation,
                            memoryContextBlock = memoryContext.formattedPromptBlock,
                            depth = plan.depth,
                            onDelta = {},
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        reply
                    }
                    if (repaired != reply) {
                        apiIntegrity = com.example.ai.CognitiveIntegrityGuard.auditAndSanitize(
                            reply = repaired,
                            researchDossierBlock = "",
                            hasExecutionOccurred = false,
                            stripOpener = true,
                        )
                        reply = apiIntegrity.cleanedText
                        improvements.add("Auditoria cognitiva refinou honestidade e objetividade da resposta.")
                    }
                }
                reply += com.example.ai.CognitiveIntegrityGuard.buildEpistemicCheckNote(
                    isDeepOrExplanatory = plan.depth == ReasoningDepth.DEEP || plan.isExplainingProject,
                    hadResearchDossier = false,
                    strippedUnverifiedUrls = apiIntegrity.strippedUnverifiedUrls,
                    hadCodeReviewCard = codeBlocks.isNotEmpty(),
                )
                if (modelMsgId != null) repository.updateMessage(modelMsgId, reply)
                GenerationApiResult(
                    sessionId = sessionId,
                    mode = ArtifactType.TEXT,
                    title = plan.sessionTitle,
                    text = reply,
                    artifactJson = null,
                    depth = plan.depth.labelPt,
                    reasoningSummary = plan.strategy,
                    reviewPasses = reviewPasses,
                    reviewNotes = (improvements + reviewFindings).distinct().take(6),
                    recalledMemoriesCount = memoryContext.items.size,
                )
            }

            CreationMode.CANVAS, CreationMode.CANVAS_AND_AUDIO -> {
                val vision = try {
                    productionDirector.expandVision(
                        userPrompt = prompt,
                        targetKind = ProductionTargetKind.LIVE_CANVAS,
                        memoryContext = memoryContext.formattedPromptBlock,
                        hasExistingArtifact = existingHtml != null,
                        designHint = plan.mediaPrompt,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                val canvasTitle = vision?.elevatedTitle?.ifBlank { plan.artifactTitle } ?: plan.artifactTitle
                val visionBlock = vision?.toPromptBlock().orEmpty()
                if (vision != null && vision.northStarVision.isNotBlank()) {
                    improvements.add("Visão flagship planejada: ${vision.elevatedTitle}")
                }

                var html = aiEngine.generateCanvasHtml(
                    userPrompt = prompt,
                    designIntent = plan.mediaPrompt,
                    existingHtml = existingHtml,
                    revisionInstructions = null,
                    attachedBitmap = attachedBitmap,
                    productionVisionBlock = visionBlock,
                    onProgressChars = {},
                )
                val deepened = try {
                    aiEngine.deepenCanvasCraft(
                        userPrompt = prompt,
                        currentHtml = html,
                        productionVisionBlock = visionBlock,
                        onProgressChars = {},
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    html
                }
                if (deepened != html) {
                    html = deepened
                    improvements.add("Aprofundamento de sistemas, visual e áudio aplicado.")
                }

                for (pass in 1..plan.depth.maxReviewPasses) {
                    val critique = try {
                        aiEngine.reviewDraft(
                            userPrompt = prompt,
                            draft = html,
                            modality = "HTML5 CANVAS",
                            memoryContextBlock = memoryContext.formattedPromptBlock,
                            toneAdaptation = plan.toneAdaptation,
                            passNumber = pass,
                            productionVisionBlock = visionBlock,
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        break
                    }
                    reviewPasses++
                    reviewFindings.addAll(critique.findings)
                    if ((critique.needsRevision || critique.qualityScore < 9) &&
                        critique.revisionInstructions.isNotBlank()
                    ) {
                        val refined = try {
                            aiEngine.generateCanvasHtml(
                                userPrompt = prompt,
                                designIntent = plan.mediaPrompt,
                                existingHtml = html,
                                revisionInstructions = critique.revisionInstructions,
                                attachedBitmap = attachedBitmap,
                                productionVisionBlock = visionBlock,
                                onProgressChars = {},
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            html
                        }
                        if (refined != html) {
                            html = refined
                            improvements.add(
                                critique.summaryImprovement.ifBlank { "Canvas refinado (#$pass)." }
                            )
                        } else {
                            break
                        }
                    } else {
                        break
                    }
                }
                val sentinelCanvasScan = sentinelGuardian.scanSingleSnippet("index.html", html)
                if (sentinelCanvasScan.hasBlocking) {
                    val issueText = sentinelCanvasScan.blockingFindings.joinToString("\n") {
                        "- ${it.toCompactLine()} | ${it.fixGuidance}"
                    }
                    val repaired = try {
                        aiEngine.repairCanvasIssues(
                            userPrompt = prompt,
                            currentHtml = html,
                            issuesReport = issueText,
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        html
                    }
                    if (repaired != html) {
                        html = repaired
                        improvements.add("Escudo Sentinel corrigiu ${sentinelCanvasScan.blockingFindings.size} bloqueio(s) no Canvas.")
                    }
                }
                val finalCanvasScan = sentinelGuardian.scanSingleSnippet("index.html", html)
                val artifactJson = JSONObject()
                    .put("type", ArtifactType.CANVAS)
                    .put("title", canvasTitle)
                    .put("html", html)

                if (sessionId != null && modelMsgId != null) {
                    repository.saveArtifact(
                        sessionId = sessionId,
                        messageId = modelMsgId,
                        type = ArtifactType.CANVAS,
                        title = canvasTitle,
                        sourceCode = html,
                    )
                }

                if (plan.mode == CreationMode.CANVAS_AND_AUDIO && plan.narrationScript.isNotBlank()) {
                    try {
                        val audio = aiEngine.synthesizeAudio(plan.narrationScript)
                        val audioB64 = Base64.encodeToString(audio.bytes, Base64.NO_WRAP)
                        artifactJson.put("audio_base64", audioB64)
                        artifactJson.put("audio_mime", audio.mimeType)
                        artifactJson.put("transcript", plan.narrationScript)
                        if (sessionId != null && modelMsgId != null) {
                            val savedAudioPath = repository.saveGeneratedAudio(audio.bytes, audio.mimeType)
                            repository.saveArtifact(
                                sessionId = sessionId,
                                messageId = modelMsgId,
                                type = ArtifactType.AUDIO,
                                title = "Narração · $canvasTitle",
                                filePath = savedAudioPath,
                                transcript = plan.narrationScript,
                            )
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "Companion audio omitted in API response", e)
                        artifactJson.put("audio_error", e.localizedMessage ?: "Falha na síntese de áudio.")
                    }
                }

                val summary = "Experiência interativa '$canvasTitle' gerada via API." +
                    sentinelGuardian.buildActiveReviewCard(
                        contract = null,
                        blockingRemaining = finalCanvasScan.blockingFindings,
                        warnings = finalCanvasScan.warnings,
                    )
                if (modelMsgId != null) repository.updateMessage(modelMsgId, summary)
                GenerationApiResult(
                    sessionId = sessionId,
                    mode = ArtifactType.CANVAS,
                    title = canvasTitle,
                    text = summary,
                    artifactJson = artifactJson,
                    depth = plan.depth.labelPt,
                    reasoningSummary = vision?.toCompactSummary()?.ifBlank { plan.strategy } ?: plan.strategy,
                    reviewPasses = reviewPasses,
                    reviewNotes = (improvements + reviewFindings).distinct().take(6),
                    recalledMemoriesCount = memoryContext.items.size,
                )
            }

            CreationMode.PROJECT -> {
                val vision = try {
                    productionDirector.expandVision(
                        userPrompt = prompt,
                        targetKind = ProductionTargetKind.MULTI_FILE_PROJECT,
                        memoryContext = memoryContext.formattedPromptBlock,
                        designHint = plan.mediaPrompt,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                val visionBlock = vision?.toPromptBlock().orEmpty()
                val plannedWaves = (vision?.recommendedWaves ?: 2).coerceIn(1, 3)

                val sentinelContract: SentinelProductContract? = try {
                    sentinelGuardian.buildProductContract(
                        userPrompt = prompt,
                        targetKind = "Projeto multipasta via API",
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                val sentinelContractBlock = sentinelContract?.toPromptBlock().orEmpty()

                val blueprint = projectForgeEngine.planProjectArchitecture(
                    userPrompt = prompt,
                    memoryContext = memoryContext.formattedPromptBlock,
                    attachedFilesContext = "",
                    productionVisionBlock = visionBlock,
                    sentinelContractBlock = sentinelContractBlock,
                )
                val enrichedOverview = buildString {
                    if (vision != null && vision.northStarVision.isNotBlank()) {
                        appendLine(vision.toCompactSummary())
                        appendLine()
                    }
                    append(blueprint.architectureOverview)
                }.trim()
                val projectId = if (saveToHistory && sessionId != null && modelMsgId != null) {
                    repository.createProject(
                        ProjectEntity(
                            sessionId = sessionId,
                            messageId = modelMsgId,
                            name = blueprint.projectName,
                            projectType = blueprint.projectType,
                            rootFolderName = blueprint.rootFolderName,
                            buildCommand = blueprint.buildCommand,
                            architectureOverview = enrichedOverview,
                            status = ProjectStatus.FORGING,
                        )
                    )
                } else null

                val generatedFiles = linkedMapOf<String, ProjectFileEntity>()
                suspend fun writeWave(filesInWave: List<com.example.ai.PlannedFile>) {
                    for (planned in filesInWave) {
                        val existingFile = generatedFiles[planned.path.lowercase()]
                        val contentText = projectForgeEngine.generateProjectFile(
                            blueprint = blueprint,
                            targetFile = planned,
                            contractRegistry = projectForgeEngine.buildFullContractRegistry(generatedFiles.values.toList()),
                            dependencyExcerpts = projectForgeEngine.buildDependencyExcerpts(planned.dependsOn, generatedFiles),
                            userPrompt = prompt,
                            memoryContext = memoryContext.formattedPromptBlock,
                            attachedFilesContext = "",
                            productionVisionBlock = visionBlock,
                            existingFileContent = existingFile?.content,
                            allKnownPaths = filesInWave,
                            sentinelContractBlock = sentinelContractBlock,
                            onProgressChars = {},
                        )
                        val lineCount = if (contentText.isEmpty()) 0 else contentText.count { it == '\n' } + 1
                        val savedEntity = if (projectId != null) {
                            repository.saveProjectFile(
                                projectId = projectId,
                                relativePath = planned.path,
                                purpose = planned.purpose,
                                language = planned.language,
                                content = contentText,
                            )
                        } else {
                            ProjectFileEntity(
                                projectId = 0L,
                                relativePath = planned.path,
                                purpose = planned.purpose,
                                language = planned.language,
                                content = contentText,
                                lineCount = lineCount,
                                sizeBytes = contentText.toByteArray(Charsets.UTF_8).size,
                            )
                        }
                        generatedFiles[savedEntity.relativePath.lowercase()] = savedEntity
                    }
                }

                writeWave(blueprint.files)
                var completedWaves = 1
                for (waveNum in 2..plannedWaves) {
                    val wavePlan = try {
                        projectForgeEngine.planNextWave(
                            userPrompt = prompt,
                            blueprint = blueprint,
                            productionVisionBlock = visionBlock,
                            existingFiles = generatedFiles.values.toList(),
                            contractRegistry = projectForgeEngine.buildFullContractRegistry(generatedFiles.values.toList()),
                            waveNumber = waveNum,
                            totalWaves = plannedWaves,
                            memoryContext = memoryContext.formattedPromptBlock,
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        break
                    }
                    if (wavePlan.isComplete || wavePlan.files.isEmpty()) break
                    completedWaves = waveNum
                    improvements.add("Onda $waveNum: ${wavePlan.waveFocus}")
                    writeWave(wavePlan.files)
                }

                val tempProject = ProjectEntity(
                    id = projectId ?: 0L,
                    sessionId = sessionId ?: 0L,
                    messageId = modelMsgId ?: 0L,
                    name = blueprint.projectName,
                    projectType = blueprint.projectType,
                    rootFolderName = blueprint.rootFolderName,
                    buildCommand = blueprint.buildCommand,
                    architectureOverview = enrichedOverview,
                )
                val initialDetCount = sentinelGuardian.scanDeterministically(generatedFiles.values.toList()).blockingFindings.size
                val triedApiFixes = mutableListOf<String>()
                val maxApiAuditRounds = 3
                var lastAuditSummary = ""
                for (round in 1..maxApiAuditRounds) {
                    val snapshot = generatedFiles.values.toList()
                    val audit = try {
                        projectForgeEngine.auditProjectCoherence(
                            project = tempProject,
                            files = snapshot,
                            memoryContext = memoryContext.formattedPromptBlock,
                            productionVisionBlock = visionBlock,
                            userPrompt = prompt,
                            auditRound = round,
                            sentinelContractBlock = sentinelContractBlock,
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        break
                    }
                    reviewPasses = round
                    lastAuditSummary = audit.summary
                    reviewFindings.addAll(audit.issues)
                    if (audit.isVerifiedZeroIssues && audit.sentinelBlockingFindings.isEmpty()) break

                    val extraBlocking = audit.sentinelBlockingFindings
                        .filter { bf -> bf.filePath != "geral" && audit.filesToRepair.none { it.path.equals(bf.filePath, ignoreCase = true) } }
                        .groupBy { it.filePath.lowercase() }
                        .mapNotNull { (_, group) ->
                            val match = generatedFiles[group.first().filePath.lowercase()] ?: return@mapNotNull null
                            com.example.ai.RepairTarget(
                                path = match.relativePath,
                                reason = "Bloqueio Sentinel (${group.size})",
                                instructions = group.joinToString("\n") { "- ${it.toCompactLine()} | ${it.fixGuidance}" },
                            )
                        }
                    val targets = (audit.filesToRepair + extraBlocking).distinctBy { it.path.lowercase() }.take(MAX_REPAIRS_PER_AUDIT)
                    if (targets.isEmpty()) break

                    val diagBlock = if (round >= 2 || audit.sentinelBlockingFindings.isNotEmpty()) {
                        val firstFile = generatedFiles[targets.first().path.lowercase()]
                        val neighbors = firstFile?.let {
                            projectForgeEngine.buildRepairContextExcerpts(it, snapshot, 9_000)
                        }.orEmpty()
                        runCatching {
                            sentinelGuardian.diagnoseRootCause(
                                errorReport = (audit.issues + audit.sentinelBlockingFindings.map { it.toCompactLine() }).take(14).joinToString("\n"),
                                relevantCodeContext = neighbors,
                                userPrompt = prompt,
                                alreadyTriedFixes = triedApiFixes,
                            ).toPromptBlock()
                        }.onFailure { if (it is CancellationException) throw it }.getOrDefault("")
                    } else ""

                    var changed = 0
                    for (target in targets) {
                        val existing = generatedFiles[target.path.lowercase()] ?: continue
                        val allNow = generatedFiles.values.toList()
                        val repaired = try {
                            projectForgeEngine.repairProjectFile(
                                project = tempProject,
                                file = existing,
                                repairReason = target.reason,
                                repairInstructions = target.instructions,
                                contractRegistry = projectForgeEngine.buildFullContractRegistry(allNow),
                                dependencyExcerpts = projectForgeEngine.buildRepairContextExcerpts(existing, allNow, 12_000),
                                userPrompt = prompt,
                                rootCauseDiagnosisBlock = diagBlock,
                                onProgressChars = {},
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            existing.content
                        }
                        if (repaired != existing.content) {
                            val updated = if (projectId != null) {
                                repository.saveProjectFile(
                                    projectId = projectId,
                                    relativePath = existing.relativePath,
                                    purpose = existing.purpose,
                                    language = existing.language,
                                    content = repaired,
                                    wasRepaired = true,
                                )
                            } else {
                                existing.copy(content = repaired, wasRepaired = true)
                            }
                            generatedFiles[existing.relativePath.lowercase()] = updated
                            improvements.add("Corrigido ${existing.relativePath} (rodada #$round)")
                            triedApiFixes.add("Rodada #$round — ${existing.relativePath}: ${target.reason}")
                            changed++
                        }
                    }
                    if (changed == 0) break
                }

                val finalFiles = generatedFiles.values.toList()
                val totalLines = finalFiles.sumOf { it.lineCount }
                val finalSentinelScan = sentinelGuardian.scanDeterministically(finalFiles)
                val finalStatus = if (finalSentinelScan.hasBlocking) ProjectStatus.PARTIAL else ProjectStatus.COMPLETE
                val autoFixedCount = (initialDetCount - finalSentinelScan.blockingFindings.size).coerceAtLeast(0)
                if (projectId != null && sessionId != null && modelMsgId != null) {
                    repository.saveArtifact(
                        sessionId = sessionId,
                        messageId = modelMsgId,
                        type = ArtifactType.PROJECT,
                        title = blueprint.projectName,
                        projectId = projectId,
                    )
                    repository.refreshProjectTotals(projectId, finalStatus)
                }
                val filesJson = JSONArray()
                finalFiles.forEach { f ->
                    filesJson.put(
                        JSONObject()
                            .put("path", f.relativePath)
                            .put("language", f.language)
                            .put("purpose", f.purpose)
                            .put("lines", f.lineCount)
                            .put("was_repaired", f.wasRepaired)
                            .put("content", f.content)
                    )
                }
                val statusLabel = if (finalStatus == ProjectStatus.PARTIAL) " (entrega parcial — pendências detectadas)" else ""
                val summary = "Projeto '${blueprint.projectName}' (${finalFiles.size} arquivos, $totalLines linhas, $completedWaves onda(s)) gerado via API$statusLabel." +
                    sentinelGuardian.buildActiveReviewCard(
                        contract = sentinelContract,
                        blockingRemaining = finalSentinelScan.blockingFindings,
                        warnings = finalSentinelScan.warnings,
                        filesChecked = finalFiles.size,
                        blockingAutoFixed = autoFixedCount,
                    )
                if (modelMsgId != null) repository.updateMessage(modelMsgId, summary)
                GenerationApiResult(
                    sessionId = sessionId,
                    mode = ArtifactType.PROJECT,
                    title = blueprint.projectName,
                    text = summary,
                    artifactJson = JSONObject()
                        .put("type", ArtifactType.PROJECT)
                        .put("project_id", projectId ?: JSONObject.NULL)
                        .put("root_folder", blueprint.rootFolderName)
                        .put("project_type", blueprint.projectType)
                        .put("build_command", blueprint.buildCommand)
                        .put("waves_completed", completedWaves)
                        .put("audit_summary", lastAuditSummary)
                        .put("total_files", finalFiles.size)
                        .put("total_lines", totalLines)
                        .put("files", filesJson),
                    depth = plan.depth.labelPt,
                    reasoningSummary = enrichedOverview,
                    reviewPasses = reviewPasses,
                    reviewNotes = (improvements + reviewFindings).distinct().take(6),
                    recalledMemoriesCount = memoryContext.items.size,
                )
            }

            CreationMode.IMAGE -> {
                var effectivePrompt = plan.mediaPrompt
                if (plan.depth.maxReviewPasses > 0) {
                    try {
                        val critique = aiEngine.reviewDraft(
                            userPrompt = prompt,
                            draft = effectivePrompt,
                            modality = "PROMPT DE IMAGEM",
                            memoryContextBlock = memoryContext.formattedPromptBlock,
                            toneAdaptation = plan.toneAdaptation,
                            passNumber = 1,
                        )
                        reviewPasses++
                        reviewFindings.addAll(critique.findings)
                        if (critique.needsRevision && critique.revisionInstructions.isNotBlank()) {
                            effectivePrompt = "$effectivePrompt. ${critique.revisionInstructions.trim()}"
                            improvements.add(critique.summaryImprovement.ifBlank { "Direção visual refinada." })
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                    }
                }
                val bitmap = aiEngine.generateImage(
                    prompt = effectivePrompt,
                    referenceBitmap = if (plan.editAttachedImage) attachedBitmap else null,
                    fallbackPrompt = prompt,
                )
                val pngOut = ByteArrayOutputStream()
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, pngOut)
                val b64 = Base64.encodeToString(pngOut.toByteArray(), Base64.NO_WRAP)
                if (sessionId != null && modelMsgId != null) {
                    val savedPath = repository.saveGeneratedImage(bitmap)
                    repository.saveArtifact(
                        sessionId = sessionId,
                        messageId = modelMsgId,
                        type = ArtifactType.IMAGE,
                        title = plan.artifactTitle,
                        filePath = savedPath,
                    )
                }
                val summary = "Arte '${plan.artifactTitle}' gerada via API."
                if (modelMsgId != null) repository.updateMessage(modelMsgId, summary)
                GenerationApiResult(
                    sessionId = sessionId,
                    mode = ArtifactType.IMAGE,
                    title = plan.artifactTitle,
                    text = summary,
                    artifactJson = JSONObject()
                        .put("type", ArtifactType.IMAGE)
                        .put("title", plan.artifactTitle)
                        .put("image_mime", "image/png")
                        .put("image_base64", b64),
                    depth = plan.depth.labelPt,
                    reasoningSummary = plan.strategy,
                    reviewPasses = reviewPasses,
                    reviewNotes = (improvements + reviewFindings).distinct().take(6),
                    recalledMemoriesCount = memoryContext.items.size,
                )
            }

            CreationMode.AUDIO -> {
                var script = plan.narrationScript.ifBlank { prompt }
                if (plan.depth.maxReviewPasses > 0) {
                    try {
                        val critique = aiEngine.reviewDraft(
                            userPrompt = prompt,
                            draft = script,
                            modality = "ROTEIRO DE ÁUDIO",
                            memoryContextBlock = memoryContext.formattedPromptBlock,
                            toneAdaptation = plan.toneAdaptation,
                            passNumber = 1,
                        )
                        reviewPasses++
                        reviewFindings.addAll(critique.findings)
                        if ((critique.needsRevision || critique.qualityScore < 9) &&
                            critique.revisionInstructions.isNotBlank()
                        ) {
                            val refined = aiEngine.refineTextDraft(
                                userPrompt = prompt,
                                currentDraft = script,
                                revisionInstructions = critique.revisionInstructions,
                                toneAdaptation = plan.toneAdaptation,
                                memoryContextBlock = memoryContext.formattedPromptBlock,
                                depth = ReasoningDepth.BALANCED,
                                onDelta = {},
                            )
                            if (refined.isNotBlank()) {
                                script = refined
                                improvements.add(critique.summaryImprovement.ifBlank { "Roteiro refinado." })
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                    }
                }
                val synthesized = aiEngine.synthesizeAudio(script)
                val b64 = Base64.encodeToString(synthesized.bytes, Base64.NO_WRAP)
                if (sessionId != null && modelMsgId != null) {
                    val savedPath = repository.saveGeneratedAudio(synthesized.bytes, synthesized.mimeType)
                    repository.saveArtifact(
                        sessionId = sessionId,
                        messageId = modelMsgId,
                        type = ArtifactType.AUDIO,
                        title = plan.artifactTitle,
                        filePath = savedPath,
                        transcript = script,
                    )
                }
                val summary = "Áudio '${plan.artifactTitle}' sintetizado via API."
                if (modelMsgId != null) repository.updateMessage(modelMsgId, summary)
                GenerationApiResult(
                    sessionId = sessionId,
                    mode = ArtifactType.AUDIO,
                    title = plan.artifactTitle,
                    text = summary,
                    artifactJson = JSONObject()
                        .put("type", ArtifactType.AUDIO)
                        .put("title", plan.artifactTitle)
                        .put("audio_mime", synthesized.mimeType)
                        .put("audio_base64", b64)
                        .put("transcript", script),
                    depth = plan.depth.labelPt,
                    reasoningSummary = plan.strategy,
                    reviewPasses = reviewPasses,
                    reviewNotes = (improvements + reviewFindings).distinct().take(6),
                    recalledMemoriesCount = memoryContext.items.size,
                )
            }
        }

        if (modelMsgId != null) {
            val totalDurationMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)
            val thinkingUsed = when (plan.depth) {
                ReasoningDepth.DIRECT -> "LOW"
                ReasoningDepth.BALANCED -> "MEDIUM"
                ReasoningDepth.DEEP -> "HIGH"
            }
            runCatching {
                repository.saveReasoningTrace(
                    ReasoningTraceEntity(
                        messageId = modelMsgId,
                        depthLevel = plan.depth.labelPt,
                        thinkingLevelUsed = thinkingUsed,
                        strategy = plan.strategy,
                        toneAdaptation = plan.toneAdaptation,
                        recalledMemoriesJson = serializeRecalledMemories(memoryContext.items),
                        reviewFindingsJson = JSONArray(reviewFindings.distinct().take(8)).toString(),
                        improvementsJson = JSONArray(improvements.distinct().take(6)).toString(),
                        reviewPasses = reviewPasses,
                        totalDurationMs = totalDurationMs,
                    )
                )
            }
        }

        if (saveToHistory && sessionId != null) {
            val targetSessionId = sessionId
            serverScope.launch {
                consolidateApiSessionMemory(targetSessionId)
            }
        }

        return result
    }

    private suspend fun consolidateApiSessionMemory(sessionId: Long) {
        try {
            val profile = repository.getCommunicationProfile()
            if (!profile.autoLearnEnabled) return
            val session = repository.getSessionById(sessionId) ?: return
            val allMsgs = repository.getMessages(sessionId)
                .filter { it.content.isNotBlank() && it.errorMessage == null }
            if (allMsgs.isEmpty()) return
            val transcript = allMsgs.takeLast(14).joinToString("\n") { m ->
                "${if (m.role == MessageRole.USER) "Usuário" else "OmniCria"}: ${m.content.take(900)}"
            }
            val existingEpisode = repository.getEpisodicMemoryBySession(sessionId)
            val hint = "Tom: ${profile.toneSummary} | Formalidade: ${profile.formality} | Nível: ${profile.technicalLevel}"
            val result = aiEngine.consolidateMemory(
                conversationTranscript = transcript,
                existingSummary = existingEpisode?.summary.orEmpty(),
                currentProfileHint = hint,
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
            Log.w(TAG, "API background memory consolidation failed", e)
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

    private fun decodeOptionalBase64Bitmap(raw: String): Bitmap? {
        if (raw.isBlank()) return null
        return try {
            val cleaned = raw.substringAfter("base64,", raw).trim()
            val bytes = Base64.decode(cleaned, Base64.DEFAULT)
            LocalMediaStore.decodeSampledBytes(bytes, maxDim = 1600)
        } catch (_: OutOfMemoryError) {
            null
        } catch (_: Exception) {
            null
        }
    }

    private fun readHttpRequest(input: BufferedInputStream): HttpRequest? {
        val headerBuffer = ByteArrayOutputStream()
        var state = 0
        var headerComplete = false
        while (headerBuffer.size() < MAX_HEADER_BYTES) {
            val b = input.read()
            if (b == -1) return null
            headerBuffer.write(b)
            state = when (state) {
                0 -> if (b == '\r'.code) 1 else 0
                1 -> if (b == '\n'.code) 2 else if (b == '\r'.code) 1 else 0
                2 -> if (b == '\r'.code) 3 else 0
                3 -> if (b == '\n'.code) {
                    headerComplete = true
                    break
                } else if (b == '\r'.code) 1 else 0
                else -> 0
            }
        }
        if (!headerComplete) return null
        val headerText = headerBuffer.toString(Charsets.ISO_8859_1.name())
        val lines = headerText.split("\r\n").filter { it.isNotEmpty() }
        if (lines.isEmpty()) return null

        val requestLineParts = lines.first().split(' ')
        if (requestLineParts.size < 2) return null
        val method = requestLineParts[0].uppercase()
        val rawPath = requestLineParts[1]
        val path = rawPath.substringBefore('?')

        val headers = mutableMapOf<String, String>()
        for (i in 1 until lines.size) {
            val idx = lines[i].indexOf(':')
            if (idx > 0) {
                val name = lines[i].substring(0, idx).trim().lowercase()
                val value = lines[i].substring(idx + 1).trim()
                headers[name] = value
            }
        }

        val contentLengthLong = headers["content-length"]?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
        if (contentLengthLong > MAX_BODY_BYTES.toLong()) {
            return HttpRequest(method, "__TOO_LARGE__", path, headers, "")
        }
        val contentLength = contentLengthLong.toInt()

        val bodyBytes = ByteArray(contentLength)
        var offset = 0
        while (offset < contentLength) {
            val read = input.read(bodyBytes, offset, contentLength - offset)
            if (read == -1) break
            offset += read
        }
        val body = String(bodyBytes, 0, offset, Charsets.UTF_8)
        return HttpRequest(method, rawPath, path, headers, body)
    }

    private fun writeHttpResponse(output: OutputStream, response: HttpResponse) {
        val bodyBytes = response.body.toByteArray(Charsets.UTF_8)
        val headers = buildString {
            append("HTTP/1.1 ${response.statusCode} ${response.statusText}\r\n")
            append("Content-Type: ${response.contentType}\r\n")
            append("Content-Length: ${bodyBytes.size}\r\n")
            append("X-Content-Type-Options: nosniff\r\n")
            append("Cache-Control: no-store\r\n")
            append("Connection: close\r\n")
            append("\r\n")
        }.toByteArray(Charsets.ISO_8859_1)
        output.write(headers)
        output.write(bodyBytes)
        output.flush()
    }

    private fun jsonError(code: String, message: String): String =
        JSONObject()
            .put(
                "error",
                JSONObject()
                    .put("code", code)
                    .put("message", message)
            )
            .toString()

    private fun buildOpenApiSchema(baseUrl: String): String {
        val paths = JSONObject()
            .put(
                "/v1/health",
                JSONObject().put(
                    "get",
                    JSONObject()
                        .put("summary", "Verifica status do servidor OmniCria API")
                        .put("security", JSONArray())
                )
            )
            .put(
                "/v1/generate",
                JSONObject().put(
                    "post",
                    JSONObject()
                        .put("summary", "Gera texto, código, tradução, arte, áudio ou canvas interativo dinamicamente")
                        .put("requestBody", JSONObject().put("required", true))
                )
            )
            .put(
                "/v1/chat/completions",
                JSONObject().put(
                    "post",
                    JSONObject()
                        .put("summary", "Endpoint compatível com o formato chat completions")
                        .put("requestBody", JSONObject().put("required", true))
                )
            )
            .put(
                "/v1/sessions",
                JSONObject().put(
                    "get",
                    JSONObject().put("summary", "Lista sessões locais salvas neste aparelho")
                )
            )
            .put(
                "/v1/sessions/{id}",
                JSONObject().put(
                    "get",
                    JSONObject().put("summary", "Retorna mensagens e artefatos de uma sessão")
                )
            )

        return JSONObject()
            .put("openapi", "3.1.0")
            .put(
                "info",
                JSONObject()
                    .put("title", "OmniCria API")
                    .put("version", "1.0.0")
                    .put("description", "API REST local universal do OmniCria protegida por chave de API.")
            )
            .put("servers", JSONArray().put(JSONObject().put("url", baseUrl)))
            .put("paths", paths)
            .toString(2)
    }

    fun shutdown() {
        stop()
        serverScope.coroutineContext[Job]?.cancel()
    }
}
