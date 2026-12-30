package com.example.ai

import android.content.Context
import android.graphics.Bitmap
import com.example.data.LocalMediaStore
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ServerException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStreamReader
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.SSLException

private const val PROVIDER_TAG = "CustomAiProvider"
private const val MAX_CUSTOM_AI_RESPONSE_CHARS = 600_000
private const val STREAM_UI_SNAPSHOT_INTERVAL_CHARS = 16_384
private const val KEYSTORE_ALIAS = "omnicria_custom_ai_key_v1"
private const val PREFS_NAME = "omnicria_ai_provider_prefs"

data class CustomApiPreset(
    val id: String,
    val label: String,
    val baseUrl: String,
    val defaultModel: String,
    val defaultImageModel: String = "",
    val requiresKey: Boolean = true,
) {
    companion object {
        val ALL: List<CustomApiPreset> = listOf(
            CustomApiPreset(
                id = "custom",
                label = "Própria",
                baseUrl = "",
                defaultModel = "",
                requiresKey = false,
            ),
            CustomApiPreset(
                id = "ollama",
                label = "Ollama (Local)",
                baseUrl = "http://192.168.0.10:11434/v1",
                defaultModel = "qwen2.5-coder:14b",
                requiresKey = false,
            ),
            CustomApiPreset(
                id = "lmstudio",
                label = "LM Studio",
                baseUrl = "http://192.168.0.10:1234/v1",
                defaultModel = "local-model",
                requiresKey = false,
            ),
            CustomApiPreset(
                id = "openai",
                label = "OpenAI",
                baseUrl = "https://api.openai.com/v1",
                defaultModel = "gpt-4o-mini",
                defaultImageModel = "gpt-image-1",
                requiresKey = true,
            ),
            CustomApiPreset(
                id = "deepseek",
                label = "DeepSeek",
                baseUrl = "https://api.deepseek.com/v1",
                defaultModel = "deepseek-chat",
                requiresKey = true,
            ),
            CustomApiPreset(
                id = "groq",
                label = "Groq",
                baseUrl = "https://api.groq.com/openai/v1",
                defaultModel = "llama-3.3-70b-versatile",
                requiresKey = true,
            ),
            CustomApiPreset(
                id = "openrouter",
                label = "OpenRouter",
                baseUrl = "https://openrouter.ai/api/v1",
                defaultModel = "anthropic/claude-sonnet-4",
                requiresKey = true,
            ),
        )
    }
}

data class CustomAiConfig(
    val baseUrl: String = "",
    val model: String = "",
    val apiKey: String = "",
    val imageModel: String = "",
    val customHeaderName: String = "",
    val customHeaderValue: String = "",
) {
    val normalizedBaseUrl: String
        get() = normalizeEndpointBase(baseUrl)

    val isCustomConfigured: Boolean
        get() = normalizedBaseUrl.isNotBlank() && model.trim().isNotBlank()

    val isCustomActive: Boolean
        get() = isCustomConfigured

    val chatCompletionsUrl: String
        get() = "$normalizedBaseUrl/chat/completions"

    val imageGenerationsUrl: String
        get() = "$normalizedBaseUrl/images/generations"

    val displaySummary: String
        get() = if (isCustomActive) {
            val host = normalizedBaseUrl
                .removePrefix("https://")
                .removePrefix("http://")
                .substringBefore('/')
            "${model.trim()} · $host"
        } else {
            "Motor integrado do aplicativo"
        }

    companion object {
        fun normalizeEndpointBase(raw: String): String {
            var trimmed = raw.trim().trimEnd('/')
            if (trimmed.isBlank()) return ""
            if (trimmed.endsWith("/chat/completions", ignoreCase = true)) {
                trimmed = trimmed.dropLast("/chat/completions".length).trimEnd('/')
            }
            if (trimmed.endsWith("/images/generations", ignoreCase = true)) {
                trimmed = trimmed.dropLast("/images/generations".length).trimEnd('/')
            }
            return trimmed
        }
    }
}

data class CustomConnectionTestResult(
    val success: Boolean,
    val statusCode: Int? = null,
    val latencyMs: Long = 0L,
    val replyPreview: String = "",
    val errorMessage: String = "",
)

data class CustomChatMessage(
    val role: String, // "system", "user", "assistant"
    val text: String,
    val bitmaps: List<Bitmap> = emptyList(),
)

object ResilientAiErrors {
    private val TRANSIENT_HTTP_REGEX = Regex("\\b(?:408|429|500|502|503|504)\\b")
    private val NON_TRANSIENT_HTTP_REGEX = Regex("\\b(?:400|401|403|404)\\b")
    private val HTTP_403_REGEX = Regex("\\b403\\b")
    private val HTTP_429_REGEX = Regex("\\b429\\b")
    private val SERVER_ERROR_HTTP_REGEX = Regex("\\b(?:500|502|503|504)\\b")
    private val TRANSIENT_PHRASES = listOf(
        "unavailable",
        "overloaded",
        "high demand",
        "resource exhausted",
        "resource_exhausted",
        "quota",
        "rate limit",
        "too many requests",
        "deadline exceeded",
        "try again later",
        "temporarily",
        "service unavailable",
        "bad gateway",
        "gateway timeout",
        "internal error",
        "aborted",
        "connection reset",
        "broken pipe",
        "unexpected end of stream",
        "connection closed",
        "stream was reset",
        "rst_stream",
        "network error",
        "failed to connect",
        "end of input",
        "software caused connection abort",
        "resposta vazia",
        "empty response",
        "não retornou um plano",
        "nao retornou um plano",
        "truncat",
        "max_tokens",
        "max tokens",
        "response stopped",
        "finish reason",
        "server error",
        "backend error",
    )
    private val RETRYABLE_AI_EXCEPTION_NAMES = setOf(
        "ResponseStoppedException",
        "SerializationException",
        "ServiceUnavailableException",
    )

    fun isEmptyOrMalformedOutput(e: Exception): Boolean {
        if (e is JSONException) return true
        if (e.javaClass.simpleName in setOf("ResponseStoppedException", "SerializationException")) return true
        val msg = e.message.orEmpty().lowercase()
        return "resposta vazia" in msg ||
            "empty response" in msg ||
            "não retornou um plano" in msg ||
            "nao retornou um plano" in msg ||
            "end of input" in msg ||
            "truncat" in msg ||
            "max_tokens" in msg ||
            "max tokens" in msg ||
            "response stopped" in msg
    }

    fun isAppCheckOrAuthFailure(e: Exception): Boolean {
        val msg = buildString {
            append(e.message.orEmpty())
            e.cause?.message?.let { append(' ').append(it) }
        }.lowercase()
        return "app check" in msg ||
            "appcheck" in msg ||
            "attestation" in msg ||
            "firebaseappcheck" in msg ||
            "unauthenticated" in msg ||
            "permission_denied" in msg ||
            HTTP_403_REGEX.containsMatchIn(msg)
    }

    fun isTransientFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (
            e is SocketTimeoutException ||
            e is SocketException ||
            e is ConnectException ||
            e is EOFException ||
            e is InterruptedIOException ||
            e is SSLException ||
            e is JSONException
        ) {
            return true
        }
        if (e.javaClass.simpleName in RETRYABLE_AI_EXCEPTION_NAMES) return true
        if (e is CustomApiHttpException) {
            return e.statusCode in setOf(408, 429, 500, 502, 503, 504)
        }
        val msg = e.message.orEmpty().lowercase()
        if ("app check" in msg || NON_TRANSIENT_HTTP_REGEX.containsMatchIn(msg)) {
            return false
        }
        if (e is ServerException) {
            if (
                TRANSIENT_HTTP_REGEX.containsMatchIn(msg) ||
                TRANSIENT_PHRASES.any { it in msg } ||
                "internal" in msg
            ) {
                return true
            }
        }
        val cause = e.cause
        if (cause is Exception && cause !== e && (
                cause is SocketTimeoutException ||
                cause is SocketException ||
                cause is ConnectException ||
                cause is EOFException ||
                cause is SSLException ||
                cause is InterruptedIOException
            )
        ) {
            return true
        }
        return TRANSIENT_HTTP_REGEX.containsMatchIn(msg) ||
            TRANSIENT_PHRASES.any { it in msg }
    }

    fun toUserFriendlyError(e: Exception, usingCustomApi: Boolean): String {
        val raw = e.message.orEmpty().trim()
        val causeRaw = e.cause?.message.orEmpty().trim()
        val lower = "$raw $causeRaw".lowercase()
        Log.e(PROVIDER_TAG, "AI error (custom=$usingCustomApi, type=${e.javaClass.simpleName}): $raw", e)

        if (e is CustomApiHttpException) {
            return when (e.statusCode) {
                401, 403 -> "Chave de acesso recusada pela API personalizada (HTTP ${e.statusCode}). Revise a chave e os cabeçalhos no Hub de API."
                404 -> "Endpoint ou modelo não encontrado na API personalizada (HTTP 404). Confira a URL base e o nome do modelo."
                429 -> "Limite de requisições atingido na API personalizada (HTTP 429). Aguarde alguns segundos e tente novamente."
                500, 502, 503, 504 -> "Sua API personalizada respondeu com instabilidade (HTTP ${e.statusCode}). Tente novamente em instantes."
                else -> "Erro da API personalizada (HTTP ${e.statusCode}): ${e.detail.ifBlank { raw }}"
            }
        }

        if (e is UnknownHostException) {
            return if (usingCustomApi) {
                "Não foi possível localizar o servidor da API personalizada. Confira a URL e sua conexão de internet."
            } else {
                "Sem conexão com a internet no momento. Verifique sua rede e tente novamente."
            }
        }

        if (e is SocketException || e is ConnectException || e is EOFException || e is SSLException) {
            return "A conexão oscilou durante o envio. Tente novamente em instantes."
        }

        if (e is SocketTimeoutException || e is TimeoutCancellationException || e is RequestTimeoutException || e is InterruptedIOException) {
            return if (usingCustomApi) {
                "A API personalizada demorou mais que o esperado para responder. Tente novamente ou verifique o servidor."
            } else {
                "O servidor de IA demorou mais que o esperado para responder. Tente novamente em instantes."
            }
        }

        if (e is JSONException || e.javaClass.simpleName == "ResponseStoppedException") {
            return "A resposta chegou incompleta do servidor. Tente enviar novamente."
        }

        return when {
            ("app check" in lower || "appcheck" in lower || "attestation" in lower || "firebaseappcheck" in lower) && !usingCustomApi ->
                "Falha de verificação de segurança do aplicativo (App Check). Feche e reabra o app para renovar a sessão."
            (HTTP_403_REGEX.containsMatchIn(lower) || "permission_denied" in lower || "unauthenticated" in lower) && !usingCustomApi ->
                "O servidor recusou a solicitação agora (HTTP 403). Tente novamente em instantes ou reabra o app."
            "overloaded" in lower || "high demand" in lower || "unavailable" in lower || SERVER_ERROR_HTTP_REGEX.containsMatchIn(lower) ->
                if (usingCustomApi) {
                    "A API configurada está sobrecarregada no momento. Aguarde alguns segundos e tente novamente."
                } else {
                    "Os servidores do motor estão temporariamente sobrecarregados. Tente novamente em instantes ou defina seu endpoint próprio no Hub de API."
                }
            e is QuotaExceededException || HTTP_429_REGEX.containsMatchIn(lower) || "quota" in lower || "resource_exhausted" in lower || "resource exhausted" in lower || "rate limit" in lower ->
                if (usingCustomApi) {
                    "Limite de uso da API atingido. Aguarde um instante e tente novamente."
                } else {
                    "Limite temporário de uso atingido. Aguarde alguns segundos ou defina seu endpoint próprio no Hub de API."
                }
            "billing" in lower || "blaze" in lower ->
                "Este recurso requer faturamento ativo no projeto ou um endpoint próprio configurado no Hub de API."
            "safety" in lower || "blocked" in lower || "policy" in lower ->
                "O pedido foi bloqueado pelas regras de segurança do servidor. Tente reformular a descrição."
            "resposta vazia" in lower || "empty response" in lower ->
                "O servidor retornou uma resposta vazia desta vez. Tente novamente."
            "gemini" in lower ->
                if (usingCustomApi) {
                    raw.replace(Regex("Gemini(\\s+Developer)?(\\s+API)?", RegexOption.IGNORE_CASE), "API de IA")
                } else {
                    "O motor não pôde concluir agora. Tente novamente ou defina seu endpoint próprio no Hub de API."
                }
            raw.isNotBlank() -> raw
            else -> "Não foi possível concluir a geração agora. Tente novamente."
        }
    }
}

class CustomApiHttpException(
    val statusCode: Int,
    val detail: String,
) : IOException("HTTP $statusCode: $detail")

/**
 * Private preferences + Android Keystore AES-256-GCM encryption for user-supplied
 * custom API credentials. Uses only platform crypto APIs (no extra Gradle deps).
 */
class AiProviderPreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _config = MutableStateFlow(readConfig())
    val config: StateFlow<CustomAiConfig> = _config.asStateFlow()

    fun currentConfig(): CustomAiConfig = _config.value

    fun saveConfig(newConfig: CustomAiConfig) {
        val cleaned = newConfig.copy(
            baseUrl = CustomAiConfig.normalizeEndpointBase(newConfig.baseUrl),
            model = newConfig.model.trim(),
            apiKey = newConfig.apiKey.trim(),
            imageModel = newConfig.imageModel.trim(),
            customHeaderName = newConfig.customHeaderName.trim(),
            customHeaderValue = newConfig.customHeaderValue.trim(),
        )
        prefs.edit()
            .putString(KEY_BASE_URL, cleaned.baseUrl)
            .putString(KEY_MODEL, cleaned.model)
            .putString(KEY_IMAGE_MODEL, cleaned.imageModel)
            .putString(KEY_HEADER_NAME, cleaned.customHeaderName)
            .putString(KEY_API_KEY_ENC, encryptSecret(cleaned.apiKey))
            .putString(KEY_HEADER_VAL_ENC, encryptSecret(cleaned.customHeaderValue))
            .apply()
        _config.value = cleaned
    }

    fun clearConfig() {
        saveConfig(CustomAiConfig())
    }

    private fun readConfig(): CustomAiConfig = CustomAiConfig(
        baseUrl = prefs.getString(KEY_BASE_URL, "").orEmpty(),
        model = prefs.getString(KEY_MODEL, "").orEmpty(),
        apiKey = decryptSecret(prefs.getString(KEY_API_KEY_ENC, "").orEmpty()),
        imageModel = prefs.getString(KEY_IMAGE_MODEL, "").orEmpty(),
        customHeaderName = prefs.getString(KEY_HEADER_NAME, "").orEmpty(),
        customHeaderValue = decryptSecret(prefs.getString(KEY_HEADER_VAL_ENC, "").orEmpty()),
    )

    private fun getOrCreateKey(): SecretKey? = runCatching {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = keyStore.getKey(KEYSTORE_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(
            KEYSTORE_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        generator.generateKey()
    }.onFailure {
        Log.w(PROVIDER_TAG, "Android Keystore unavailable; storing obfuscated empty fallback", it)
    }.getOrNull()

    private fun encryptSecret(plain: String): String {
        if (plain.isEmpty()) return ""
        val key = getOrCreateKey() ?: return ""
        return runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            val encrypted = cipher.doFinal(plain.toByteArray(StandardCharsets.UTF_8))
            val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
            val dataB64 = Base64.encodeToString(encrypted, Base64.NO_WRAP)
            "v1:$ivB64:$dataB64"
        }.onFailure {
            Log.w(PROVIDER_TAG, "Failed to encrypt custom API secret", it)
        }.getOrDefault("")
    }

    private fun decryptSecret(blob: String): String {
        if (blob.isEmpty()) return ""
        if (!blob.startsWith("v1:")) return ""
        val parts = blob.split(':', limit = 3)
        if (parts.size != 3) return ""
        val key = getOrCreateKey() ?: return ""
        return runCatching {
            val iv = Base64.decode(parts[1], Base64.NO_WRAP)
            val encrypted = Base64.decode(parts[2], Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            String(cipher.doFinal(encrypted), StandardCharsets.UTF_8)
        }.onFailure {
            Log.w(PROVIDER_TAG, "Failed to decrypt custom API secret", it)
        }.getOrDefault("")
    }

    companion object {
        private const val KEY_BASE_URL = "custom_base_url"
        private const val KEY_MODEL = "custom_model"
        private const val KEY_IMAGE_MODEL = "custom_image_model"
        private const val KEY_HEADER_NAME = "custom_header_name"
        private const val KEY_API_KEY_ENC = "custom_api_key_enc"
        private const val KEY_HEADER_VAL_ENC = "custom_header_val_enc"
    }
}

/**
 * Real OpenAI-compatible HTTP client supporting SSE streaming, multimodal images,
 * JSON responses, image generation endpoints, and live connection diagnostics.
 */
class CustomAiClient {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(360, TimeUnit.SECONDS)
            .writeTimeout(90, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    private fun validateUrl(url: String) {
        val lower = url.lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            throw IllegalArgumentException("A URL da API personalizada deve começar com https:// ou http://.")
        }
    }

    private fun Request.Builder.applyAuthHeaders(config: CustomAiConfig): Request.Builder {
        if (config.apiKey.isNotBlank()) {
            header("Authorization", "Bearer ${config.apiKey.trim()}")
        }
        val headerName = config.customHeaderName.trim()
        val headerVal = config.customHeaderValue.trim()
        if (headerName.isNotBlank() && headerVal.isNotBlank()) {
            runCatching { header(headerName, headerVal) }
        }
        return this
    }

    private fun buildMessagesJson(
        systemPrompt: String,
        messages: List<CustomChatMessage>,
    ): JSONArray {
        val arr = JSONArray()
        if (systemPrompt.isNotBlank()) {
            arr.put(
                JSONObject()
                    .put("role", "system")
                    .put("content", systemPrompt)
            )
        }
        for (msg in messages) {
            if (msg.bitmaps.isEmpty()) {
                arr.put(
                    JSONObject()
                        .put("role", msg.role)
                        .put("content", msg.text)
                )
            } else {
                val parts = JSONArray()
                if (msg.text.isNotBlank()) {
                    parts.put(
                        JSONObject()
                            .put("type", "text")
                            .put("text", msg.text)
                    )
                }
                for (bmp in msg.bitmaps.take(4)) {
                    val dataUrl = encodeBitmapAsDataUrl(bmp)
                    if (dataUrl != null) {
                        parts.put(
                            JSONObject()
                                .put("type", "image_url")
                                .put("image_url", JSONObject().put("url", dataUrl))
                        )
                    }
                }
                arr.put(
                    JSONObject()
                        .put("role", msg.role)
                        .put("content", parts)
                )
            }
        }
        return arr
    }

    suspend fun generateChat(
        config: CustomAiConfig,
        systemPrompt: String,
        messages: List<CustomChatMessage>,
        jsonMode: Boolean = false,
        maxTokens: Int? = null,
        timeoutMs: Long = 90_000L,
        maxResponseChars: Int = MAX_CUSTOM_AI_RESPONSE_CHARS,
        onDelta: (suspend (String) -> Unit)? = null,
    ): String = withTimeout(timeoutMs) {
        withContext(Dispatchers.IO) {
            val url = config.chatCompletionsUrl
            validateUrl(url)

            val maxAttempts = 2
            var lastError: Exception? = null
            for (attempt in 1..maxAttempts) {
                if (attempt > 1) delay(750L)
                try {
                    val deltaCallback = onDelta
                    val shouldStream = deltaCallback != null && !jsonMode
                    if (shouldStream) {
                        try {
                            return@withContext executeStreamingChat(
                                config = config,
                                url = url,
                                systemPrompt = systemPrompt,
                                messages = messages,
                                maxTokens = maxTokens,
                                maxResponseChars = maxResponseChars,
                                onDelta = deltaCallback,
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: CustomApiHttpException) {
                            // Only fallback to non-streaming if the endpoint rejects stream parameter (400/415/422/501)
                            if (e.statusCode !in setOf(400, 415, 422, 501)) throw e
                            Log.w(PROVIDER_TAG, "Custom API rejected streaming (${e.statusCode}); retrying non-streaming")
                        }
                    }

                    val raw = executeNonStreamingChat(
                        config = config,
                        url = url,
                        systemPrompt = systemPrompt,
                        messages = messages,
                        jsonMode = jsonMode,
                        maxTokens = maxTokens,
                        maxResponseChars = maxResponseChars,
                    )
                    if (raw.length > maxResponseChars) {
                        throw IllegalStateException("A resposta da IA ultrapassou o limite seguro de $maxResponseChars caracteres.")
                    }
                    if (onDelta != null && raw.isNotEmpty()) {
                        onDelta(raw)
                    }
                    return@withContext if (jsonMode) extractCleanJson(raw) else raw
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (attempt >= maxAttempts || !ResilientAiErrors.isTransientFailure(e)) {
                        throw e
                    }
                    lastError = e
                    Log.w(PROVIDER_TAG, "Custom API attempt $attempt hit transient error; retrying", e)
                }
            }
            throw lastError ?: IllegalStateException("Não foi possível concluir a requisição.")
        }
    }

    private suspend fun executeStreamingChat(
        config: CustomAiConfig,
        url: String,
        systemPrompt: String,
        messages: List<CustomChatMessage>,
        maxTokens: Int?,
        maxResponseChars: Int,
        onDelta: suspend (String) -> Unit,
    ): String {
        val bodyJson = JSONObject()
            .put("model", config.model.trim())
            .put("messages", buildMessagesJson(systemPrompt, messages))
            .put("stream", true)
        if (maxTokens != null && maxTokens > 0) {
            bodyJson.put("max_tokens", maxTokens)
        }

        val request = Request.Builder()
            .url(url)
            .applyAuthHeaders(config)
            .header("Accept", "text/event-stream")
            .post(bodyJson.toString().toRequestBody(jsonMediaType))
            .build()

        executeCancellable(request).use { response ->
            if (!response.isSuccessful) {
                val errBody = response.body?.string().orEmpty().take(500)
                throw CustomApiHttpException(response.code, parseErrorDetail(errBody))
            }
            val body = response.body ?: throw IllegalStateException("Resposta vazia da API personalizada.")
            val contentType = response.header("Content-Type").orEmpty().lowercase()

            // Some custom servers ignore stream=true and return normal JSON.
            if ("application/json" in contentType) {
                val declaredLength = body.contentLength()
                if (declaredLength > maxResponseChars.toLong() * 4L + 65_536L) {
                    throw IllegalStateException("A API personalizada enviou uma resposta maior que o limite seguro.")
                }
                val jsonText = body.string()
                val text = extractMessageTextFromJson(jsonText)
                if (text.length > maxResponseChars) {
                    throw IllegalStateException("A resposta da IA ultrapassou o limite seguro de $maxResponseChars caracteres.")
                }
                if (text.isNotEmpty()) onDelta(text)
                return text
            }

            val accumulated = StringBuilder()
            var lastUiSnapshotLength = 0
            BufferedReader(InputStreamReader(body.byteStream(), StandardCharsets.UTF_8)).use { reader ->
                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    currentCoroutineContext().ensureActive()
                    val trimmed = line.orEmpty().trim()
                    if (!trimmed.startsWith("data:")) continue
                    val payload = trimmed.removePrefix("data:").trim()
                    if (payload.isEmpty() || payload == "[DONE]") continue
                    val delta = extractDeltaTextFromSse(payload)
                    if (!delta.isNullOrEmpty()) {
                        if (delta.length > maxResponseChars - accumulated.length) {
                            throw IllegalStateException("A resposta da IA ultrapassou o limite seguro de $maxResponseChars caracteres. Divida a tarefa em módulos menores.")
                        }
                        accumulated.append(delta)
                        if (accumulated.length - lastUiSnapshotLength >= STREAM_UI_SNAPSHOT_INTERVAL_CHARS) {
                            lastUiSnapshotLength = accumulated.length
                            onDelta(accumulated.toString())
                        }
                    }
                }
            }
            if (accumulated.isEmpty()) {
                throw IllegalStateException("A API personalizada retornou uma resposta vazia.")
            }
            val finalText = accumulated.toString()
            if (lastUiSnapshotLength != finalText.length) onDelta(finalText)
            return finalText
        }
    }

    private suspend fun executeNonStreamingChat(
        config: CustomAiConfig,
        url: String,
        systemPrompt: String,
        messages: List<CustomChatMessage>,
        jsonMode: Boolean,
        maxTokens: Int?,
        maxResponseChars: Int,
    ): String {
        val bodyJson = JSONObject()
            .put("model", config.model.trim())
            .put("messages", buildMessagesJson(systemPrompt, messages))
            .put("stream", false)
        if (maxTokens != null && maxTokens > 0) {
            bodyJson.put("max_tokens", maxTokens)
        }
        if (jsonMode) {
            bodyJson.put("response_format", JSONObject().put("type", "json_object"))
        }

        val request = Request.Builder()
            .url(url)
            .applyAuthHeaders(config)
            .post(bodyJson.toString().toRequestBody(jsonMediaType))
            .build()

        executeCancellable(request).use { response ->
            val responseBody = response.body
            val declaredLength = responseBody?.contentLength() ?: -1L
            if (declaredLength > maxResponseChars.toLong() * 4L + 65_536L) {
                throw IllegalStateException("A API personalizada enviou um corpo maior que o limite seguro.")
            }
            val rawBody = responseBody?.string().orEmpty()
            if (!response.isSuccessful) {
                // Retry once without response_format if the custom server doesn't support it
                if (jsonMode && response.code in setOf(400, 422)) {
                    bodyJson.remove("response_format")
                    val retryReq = Request.Builder()
                        .url(url)
                        .applyAuthHeaders(config)
                        .post(bodyJson.toString().toRequestBody(jsonMediaType))
                        .build()
                    executeCancellable(retryReq).use { retryResp ->
                        val retryResponseBody = retryResp.body
                        val retryLength = retryResponseBody?.contentLength() ?: -1L
                        if (retryLength > maxResponseChars.toLong() * 4L + 65_536L) {
                            throw IllegalStateException("A API personalizada enviou um corpo maior que o limite seguro.")
                        }
                        val retryBody = retryResponseBody?.string().orEmpty()
                        if (!retryResp.isSuccessful) {
                            throw CustomApiHttpException(retryResp.code, parseErrorDetail(retryBody))
                        }
                        val retryText = extractMessageTextFromJson(retryBody)
                        if (retryText.length > maxResponseChars) {
                            throw IllegalStateException("A resposta da IA ultrapassou o limite seguro de $maxResponseChars caracteres.")
                        }
                        return retryText
                    }
                }
                throw CustomApiHttpException(response.code, parseErrorDetail(rawBody))
            }
            val resultText = extractMessageTextFromJson(rawBody)
            if (resultText.length > maxResponseChars) {
                throw IllegalStateException("A resposta da IA ultrapassou o limite seguro de $maxResponseChars caracteres.")
            }
            return resultText
        }
    }

    private suspend fun executeCancellable(request: Request): Response =
        suspendCancellableCoroutine { cont ->
            val call = client.newCall(request)
            cont.invokeOnCancellation { runCatching { call.cancel() } }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    if (cont.isActive) {
                        cont.resume(response)
                    } else {
                        runCatching { response.close() }
                    }
                }
            })
        }

    suspend fun generateImage(
        config: CustomAiConfig,
        prompt: String,
        timeoutMs: Long = 60_000L,
    ): Bitmap = withTimeout(timeoutMs) {
        withContext(Dispatchers.IO) {
            val url = config.imageGenerationsUrl
            validateUrl(url)
            val modelName = config.imageModel.trim().ifBlank { config.model.trim() }
            val bodyJson = JSONObject()
                .put("model", modelName)
                .put("prompt", prompt)
                .put("n", 1)
                .put("size", "1024x1024")
                .put("response_format", "b64_json")

            val request = Request.Builder()
                .url(url)
                .applyAuthHeaders(config)
                .post(bodyJson.toString().toRequestBody(jsonMediaType))
                .build()

            executeCancellable(request).use { response ->
                val rawBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw CustomApiHttpException(response.code, parseErrorDetail(rawBody))
                }
                val root = JSONObject(rawBody)
                val first = root.optJSONArray("data")?.optJSONObject(0)
                    ?: throw IllegalStateException("A API personalizada não retornou nenhuma imagem em 'data'.")
                val b64 = first.optString("b64_json", "")
                if (b64.isNotBlank()) {
                    val bytes = runCatching { Base64.decode(b64, Base64.DEFAULT) }
                        .getOrElse { throw IllegalStateException("Dados de imagem em base64 inválidos.", it) }
                    return@withContext LocalMediaStore.decodeSampledBytes(bytes, maxDim = 2048)
                        ?: throw IllegalStateException("Não foi possível decodificar a imagem recebida.")
                }
                val imageUrl = first.optString("url", "").trim()
                if (imageUrl.isNotBlank()) {
                    validateUrl(imageUrl)
                    val dlReq = Request.Builder().url(imageUrl).get().build()
                    executeCancellable(dlReq).use { dlResp ->
                        if (!dlResp.isSuccessful) {
                            throw IllegalStateException("Falha ao baixar imagem retornada pela API (HTTP ${dlResp.code}).")
                        }
                        val bytes = dlResp.body?.bytes()
                            ?: throw IllegalStateException("Arquivo de imagem vazio.")
                        return@withContext LocalMediaStore.decodeSampledBytes(bytes, maxDim = 2048)
                            ?: throw IllegalStateException("Formato de imagem não suportado.")
                    }
                }
                throw IllegalStateException("A API personalizada não retornou b64_json nem url de imagem.")
            }
        }
    }

    suspend fun testConnection(config: CustomAiConfig): CustomConnectionTestResult =
        withContext(Dispatchers.IO) {
            val startMs = System.currentTimeMillis()
            try {
                if (!config.isCustomConfigured) {
                    return@withContext CustomConnectionTestResult(
                        success = false,
                        errorMessage = "Preencha a URL base e o nome do modelo antes de testar.",
                    )
                }
                val url = config.chatCompletionsUrl
                validateUrl(url)

                val bodyJson = JSONObject()
                    .put("model", config.model.trim())
                    .put(
                        "messages",
                        JSONArray().put(
                            JSONObject()
                                .put("role", "user")
                                .put("content", "Responda apenas com: OK")
                        )
                    )
                    .put("max_tokens", 16)
                    .put("stream", false)

                val request = Request.Builder()
                    .url(url)
                    .applyAuthHeaders(config)
                    .post(bodyJson.toString().toRequestBody(jsonMediaType))
                    .build()

                executeCancellable(request).use { response ->
                    val elapsed = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                    val rawBody = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        val detail = parseErrorDetail(rawBody)
                        return@withContext CustomConnectionTestResult(
                            success = false,
                            statusCode = response.code,
                            latencyMs = elapsed,
                            errorMessage = "HTTP ${response.code}: ${detail.ifBlank { "Erro na resposta do servidor." }}",
                        )
                    }
                    val text = extractMessageTextFromJson(rawBody)
                    CustomConnectionTestResult(
                        success = true,
                        statusCode = response.code,
                        latencyMs = elapsed,
                        replyPreview = text.take(120).ifBlank { "Conectado com sucesso." },
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val elapsed = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                CustomConnectionTestResult(
                    success = false,
                    latencyMs = elapsed,
                    errorMessage = ResilientAiErrors.toUserFriendlyError(e, usingCustomApi = true),
                )
            }
        }

    private fun extractDeltaTextFromSse(payload: String): String? {
        return runCatching {
            val obj = JSONObject(payload)
            val choices = obj.optJSONArray("choices") ?: return null
            val first = choices.optJSONObject(0) ?: return null
            val delta = first.optJSONObject("delta")
            if (delta != null) {
                val content = delta.opt("content")
                if (content is String && content.isNotEmpty()) return content
                if (content is JSONArray) return joinContentArrayText(content)
            }
            val msg = first.optJSONObject("message")
            if (msg != null) {
                val content = msg.opt("content")
                if (content is String && content.isNotEmpty()) return content
            }
            null
        }.getOrNull()
    }

    private fun extractMessageTextFromJson(rawJson: String): String {
        val root = JSONObject(rawJson)
        val choices = root.optJSONArray("choices")
        if (choices != null && choices.length() > 0) {
            val first = choices.optJSONObject(0)
            val message = first?.optJSONObject("message")
            if (message != null) {
                val content = message.opt("content")
                when (content) {
                    is String -> return content
                    is JSONArray -> return joinContentArrayText(content)
                }
            }
            val text = first?.optString("text", "")
            if (!text.isNullOrBlank()) return text
        }
        val fallback = root.optString("response", "").ifBlank { root.optString("output", "") }
        if (fallback.isNotBlank()) return fallback
        throw IllegalStateException("Formato de resposta não reconhecido pela API personalizada.")
    }

    private fun joinContentArrayText(arr: JSONArray): String {
        val sb = StringBuilder()
        for (i in 0 until arr.length()) {
            val item = arr.opt(i)
            when (item) {
                is String -> sb.append(item)
                is JSONObject -> {
                    val t = item.optString("text", "")
                    if (t.isNotEmpty()) sb.append(t)
                }
            }
        }
        return sb.toString()
    }

    private fun parseErrorDetail(rawBody: String): String {
        if (rawBody.isBlank()) return ""
        return runCatching {
            val obj = JSONObject(rawBody)
            obj.optJSONObject("error")?.optString("message", "").orEmpty()
                .ifBlank { obj.optString("message", "") }
                .ifBlank { obj.optString("detail", "") }
                .ifBlank { rawBody.take(240) }
        }.getOrElse { rawBody.take(240) }
    }

    private fun encodeBitmapAsDataUrl(bitmap: Bitmap): String? = runCatching {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return null
        val soft = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O &&
            bitmap.config == Bitmap.Config.HARDWARE
        ) {
            bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: bitmap
        } else {
            bitmap
        }
        val maxSide = maxOf(soft.width, soft.height)
        val scaled = if (maxSide > 1024) {
            val scale = 1024f / maxSide.toFloat()
            Bitmap.createScaledBitmap(
                soft,
                (soft.width * scale).toInt().coerceAtLeast(1),
                (soft.height * scale).toInt().coerceAtLeast(1),
                true,
            )
        } else {
            soft
        }
        val baos = ByteArrayOutputStream()
        try {
            scaled.compress(Bitmap.CompressFormat.JPEG, 82, baos)
            val b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
            "data:image/jpeg;base64,$b64"
        } finally {
            if (scaled !== soft && scaled !== bitmap && !scaled.isRecycled) scaled.recycle()
            if (soft !== bitmap && !soft.isRecycled) soft.recycle()
        }
    }.getOrNull()

    fun extractCleanJson(raw: String): String {
        val trimmed = raw.trim()
            .removePrefix("```json")
            .removePrefix("```JSON")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val firstBrace = trimmed.indexOf('{')
        val lastBrace = trimmed.lastIndexOf('}')
        return if (firstBrace >= 0 && lastBrace > firstBrace) {
            trimmed.substring(firstBrace, lastBrace + 1)
        } else {
            trimmed
        }
    }
}
