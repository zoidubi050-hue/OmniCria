package app.omnicria.ai

import app.omnicria.core.ProviderConfig
import app.omnicria.core.ProviderProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class AiProvider(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .callTimeout(210, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build(),
) {
    suspend fun complete(
        config: ProviderConfig,
        system: String,
        user: String,
        maxTokens: Int = 4096,
    ): String = withContext(Dispatchers.IO) {
        validate(config)
        when (config.protocol) {
            ProviderProtocol.OPENAI_COMPATIBLE -> openAiComplete(config, system, user, maxTokens)
            ProviderProtocol.ANTHROPIC -> anthropicComplete(config, system, user, maxTokens)
        }
    }

    private fun validate(config: ProviderConfig) {
        require(config.endpoint.startsWith("https://")) {
            "Por segurança, use um endpoint HTTPS válido."
        }
        require(config.model.isNotBlank()) { "Informe o nome exato do modelo disponibilizado pelo provedor." }
    }

    private fun openAiComplete(
        config: ProviderConfig,
        system: String,
        user: String,
        maxTokens: Int,
    ): String {
        val endpoint = normalizeEndpoint(config.endpoint, "/v1/chat/completions", "/chat/completions")
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", system))
            .put(JSONObject().put("role", "user").put("content", user))
        val payload = JSONObject()
            .put("model", config.model)
            .put("messages", messages)
            .put("temperature", config.temperature.toDouble())
            .put("max_tokens", maxTokens)

        val request = Request.Builder()
            .url(endpoint)
            .header("Accept", "application/json")
            .apply {
                if (config.apiKey.isNotBlank()) header("Authorization", "Bearer ${config.apiKey}")
            }
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        return http.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw providerError(response.code, body)
            val root = JSONObject(body)
            val choice = root.optJSONArray("choices")?.optJSONObject(0)
                ?: throw IllegalStateException("O provedor não retornou choices na resposta.")
            val message = choice.optJSONObject("message")
            val content = message?.opt("content")
            val answer = when (content) {
                is String -> content
                is JSONArray -> buildString {
                    for (i in 0 until content.length()) {
                        val item = content.optJSONObject(i) ?: continue
                        append(item.optString("text", ""))
                    }
                }
                else -> ""
            }
            answer.trim().ifBlank { throw IllegalStateException("O modelo retornou uma resposta vazia.") }
        }
    }

    private fun anthropicComplete(
        config: ProviderConfig,
        system: String,
        user: String,
        maxTokens: Int,
    ): String {
        val endpoint = normalizeEndpoint(config.endpoint, "/v1/messages", "/messages")
        val payload = JSONObject()
            .put("model", config.model)
            .put("max_tokens", maxTokens)
            .put("temperature", config.temperature.toDouble())
            .put("system", system)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", user)))

        val request = Request.Builder()
            .url(endpoint)
            .header("Accept", "application/json")
            .header("anthropic-version", "2023-06-01")
            .apply {
                if (config.apiKey.isNotBlank()) header("x-api-key", config.apiKey)
            }
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        return http.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw providerError(response.code, body)
            val blocks = JSONObject(body).optJSONArray("content")
                ?: throw IllegalStateException("O provedor não retornou o campo content.")
            val answer = buildString {
                for (i in 0 until blocks.length()) {
                    val block = blocks.optJSONObject(i) ?: continue
                    if (block.optString("type") == "text") append(block.optString("text"))
                }
            }.trim()
            answer.ifBlank { throw IllegalStateException("O modelo retornou uma resposta vazia.") }
        }
    }

    private fun normalizeEndpoint(value: String, fullPath: String, suffix: String): String {
        val base = value.trim().trimEnd('/')
        return when {
            base.endsWith(suffix) -> base
            base.endsWith(fullPath) -> base
            base.endsWith("/v1") -> base + suffix
            else -> base + fullPath
        }
    }

    private fun providerError(code: Int, rawBody: String): IllegalStateException {
        val detail = runCatching {
            val root = JSONObject(rawBody)
            root.optJSONObject("error")?.optString("message")
                ?.takeIf { !it.isNullOrBlank() }
                ?: root.optString("message").takeIf { it.isNotBlank() }
        }.getOrNull()
        val safeDetail = detail?.take(300) ?: rawBody.take(300)
        return IllegalStateException("O provedor respondeu HTTP $code. $safeDetail")
    }
}
