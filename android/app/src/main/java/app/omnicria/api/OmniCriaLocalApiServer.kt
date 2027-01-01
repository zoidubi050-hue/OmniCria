package app.omnicria.api

import app.omnicria.core.AgentResult
import app.omnicria.core.ProviderConfig
import fi.iki.elonen.NanoHTTPD
import fi.iki.elonen.NanoHTTPD.Response.Status
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

/**
 * OmniCria's own REST server. It binds to loopback by default. LAN access is opt-in and all
 * non-health endpoints require an API token. Logs never store prompts, bodies or credentials.
 */
class OmniCriaLocalApiServer(
    port: Int,
    allowLan: Boolean,
    private val keyStore: ApiKeyStore,
    private val logStore: ApiRequestLogStore,
    private val providerConfig: () -> ProviderConfig,
    private val generate: suspend (String, List<String>) -> AgentResult,
    private val onRequestLogged: () -> Unit = {},
) : NanoHTTPD(if (allowLan) "0.0.0.0" else "127.0.0.1", port) {

    private val generationSlots = Semaphore(1, true)

    override fun serve(session: IHTTPSession): Response {
        val startedAt = System.nanoTime()
        val method = session.method.name
        val path = session.uri.substringBefore('?').take(100)
        val (response, status) = try {
            route(session)
        } catch (error: Exception) {
            jsonResponse(
                Status.INTERNAL_ERROR,
                JSONObject().put("error", JSONObject()
                    .put("type", "internal_error")
                    .put("message", error.message?.take(300) ?: "Falha interna no servidor OmniCria.")),
            ) to 500
        }

        response.addHeader("Access-Control-Allow-Origin", "*")
        response.addHeader("Access-Control-Allow-Headers", "Authorization, Content-Type, X-API-Key")
        response.addHeader("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
        response.addHeader("Cache-Control", "no-store")
        runCatching {
            logStore.record(method, path, status, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt))
            onRequestLogged()
        }
        return response
    }

    private fun route(session: IHTTPSession): Pair<Response, Int> {
        if (session.method == Method.OPTIONS) return emptyResponse(Status.NO_CONTENT) to 204

        if (session.method == Method.GET && session.uri == "/docs") {
            val docs = """
                <!doctype html><html lang="pt-BR"><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
                <title>OmniCria API</title><body style="font-family:system-ui;max-width:760px;margin:40px auto;padding:0 18px;background:#10141c;color:#edf2ff">
                <h1>OmniCria API v2</h1><p>API REST do aplicativo OmniCria.</p>
                <h2>Autenticação</h2><p>Use <code>Authorization: Bearer oc_live_...</code>. A rota de saúde não exige chave.</p>
                <h2>Endpoints</h2><ul><li>GET /v1/health</li><li>GET /v1/models (autenticado)</li><li>POST /v1/generate (autenticado)</li><li>POST /v1/chat/completions (autenticado e compatível com o formato OpenAI básico)</li></ul>
                <h2>Exemplo</h2><pre>curl -X POST http://127.0.0.1:8765/v1/generate \
                  -H "Authorization: Bearer SUA_CHAVE" -H "Content-Type: application/json" \
                  -d '{"prompt":"Crie uma calculadora em HTML"}'</pre>
                <p>O servidor escuta apenas em 127.0.0.1 por padrão. Habilite LAN no aplicativo somente em uma rede confiável.</p>
                <p><a href="/openapi.json" style="color:#abc5ff">Especificação OpenAPI</a></p></body></html>
            """.trimIndent()
            return newFixedLengthResponse(Status.OK, "text/html; charset=utf-8", docs) to 200
        }

        if (session.method == Method.GET && session.uri == "/openapi.json") {
            val spec = JSONObject()
                .put("openapi", "3.0.3")
                .put("info", JSONObject().put("title", "OmniCria API").put("version", "2.0.0"))
                .put("servers", JSONArray().put(JSONObject().put("url", "http://127.0.0.1:8765")))
                .put("paths", JSONObject()
                    .put("/v1/health", JSONObject().put("get", JSONObject().put("summary", "Verifica se o OmniCria está ativo")))
                    .put("/v1/models", JSONObject().put("get", JSONObject()
                        .put("summary", "Lista o modelo configurado")
                        .put("security", JSONArray().put(JSONObject().put("BearerAuth", JSONArray())))))
                    .put("/v1/generate", JSONObject().put("post", JSONObject()
                        .put("summary", "Gera texto ou projeto")
                        .put("security", JSONArray().put(JSONObject().put("BearerAuth", JSONArray())))
                        .put("requestBody", JSONObject().put("required", true).put("content", JSONObject()
                            .put("application/json", JSONObject().put("schema", JSONObject()
                                .put("type", "object").put("required", JSONArray().put("prompt"))
                                .put("properties", JSONObject().put("prompt", JSONObject().put("type", "string")))))))))
                    .put("/v1/chat/completions", JSONObject().put("post", JSONObject().put("summary", "Endpoint de chat compatível com OpenAI"))))
                .put("components", JSONObject().put("securitySchemes", JSONObject()
                    .put("BearerAuth", JSONObject().put("type", "http").put("scheme", "bearer"))))
            return jsonResponse(Status.OK, spec) to 200
        }

        if (session.method == Method.GET && session.uri == "/v1/health") {
            return jsonResponse(
                Status.OK,
                JSONObject()
                    .put("ok", true)
                    .put("name", "OmniCria API")
                    .put("version", "2.0")
                    .put("status", "online"),
            ) to 200
        }

        if (!authenticate(session)) {
            return errorResponse(Status.UNAUTHORIZED, 401, "invalid_api_key", "Envie uma chave válida no cabeçalho Authorization: Bearer.")
        }

        if (session.method == Method.GET && session.uri == "/v1/models") {
            val config = providerConfig()
            val models = JSONArray()
            if (config.model.isNotBlank()) {
                models.put(JSONObject()
                    .put("id", config.model)
                    .put("object", "model")
                    .put("owned_by", "configured-provider"))
            }
            return jsonResponse(Status.OK, JSONObject().put("object", "list").put("data", models)) to 200
        }

        if (session.method == Method.POST && session.uri in setOf("/v1/generate", "/v1/chat/completions")) {
            return handleGenerate(session)
        }

        return errorResponse(Status.NOT_FOUND, 404, "not_found", "Endpoint não encontrado. Consulte /docs ou /openapi.json.")
    }

    private fun handleGenerate(session: IHTTPSession): Pair<Response, Int> {
        val contentLength = session.headers.entries
            .firstOrNull { it.key.equals("content-length", true) }
            ?.value?.toLongOrNull() ?: 0L
        if (contentLength > MAX_REQUEST_BYTES) {
            return errorResponse(Status.PAYLOAD_TOO_LARGE, 413, "payload_too_large", "O corpo máximo é 64 KB.")
        }

        val bodyFiles = HashMap<String, String>()
        try {
            session.parseBody(bodyFiles)
        } catch (error: IOException) {
            return errorResponse(Status.BAD_REQUEST, 400, "invalid_body", "Não foi possível ler o corpo JSON.")
        }
        val raw = bodyFiles["postData"].orEmpty()
        if (raw.toByteArray(Charsets.UTF_8).size > MAX_REQUEST_BYTES) {
            return errorResponse(Status.BAD_REQUEST, 413, "payload_too_large", "O corpo máximo é 64 KB.")
        }

        val input = runCatching { JSONObject(raw) }.getOrElse {
            return errorResponse(Status.BAD_REQUEST, 400, "invalid_json", "Envie um objeto JSON válido.")
        }
        val prompt: String
        val history: List<String>
        if (session.uri == "/v1/chat/completions") {
            val messages = input.optJSONArray("messages") ?: JSONArray()
            val parsed = buildList {
                for (i in 0 until minOf(messages.length(), 16)) {
                    val item = messages.optJSONObject(i) ?: continue
                    val role = item.optString("role")
                    val content = item.optString("content")
                    if (role == "user" || role == "assistant") add("$role: ${content.take(8000)}")
                }
            }
            prompt = parsed.lastOrNull { it.startsWith("user:") }?.removePrefix("user:")?.trim().orEmpty()
            history = parsed.dropLast(1).takeLast(12)
        } else {
            prompt = input.optString("prompt").trim()
            val historyArray = input.optJSONArray("history") ?: JSONArray()
            history = buildList {
                for (i in 0 until minOf(historyArray.length(), 12)) {
                    historyArray.optString(i).takeIf { it.isNotBlank() }?.let { add(it.take(8000)) }
                }
            }
        }

        if (prompt.isBlank()) return errorResponse(Status.BAD_REQUEST, 400, "empty_prompt", "O campo prompt ou uma mensagem user é obrigatório.")
        if (prompt.length > MAX_PROMPT_CHARS) {
            return errorResponse(Status.BAD_REQUEST, 413, "prompt_too_large", "O prompt máximo é 20.000 caracteres.")
        }

        val config = providerConfig()
        if (config.endpoint.isBlank() || config.model.isBlank()) {
            return errorResponse(Status.SERVICE_UNAVAILABLE, 503, "model_not_configured", "Configure o provedor e o modelo no aplicativo.")
        }
        if (!generationSlots.tryAcquire()) {
            return errorResponse(Status.SERVICE_UNAVAILABLE, 503, "generation_busy", "Outra geração pela API está em andamento. Tente novamente.")
        }

        return try {
            val result = runBlocking(Dispatchers.IO) { generate(prompt, history) }
            val files = JSONArray()
            result.files.forEach { file ->
                files.put(JSONObject()
                    .put("path", file.path)
                    .put("content", file.content)
                    .put("purpose", file.purpose))
            }
            val response = if (session.uri == "/v1/chat/completions") {
                JSONObject()
                    .put("id", "omnicria-${System.currentTimeMillis()}")
                    .put("object", "chat.completion")
                    .put("created", System.currentTimeMillis() / 1000)
                    .put("model", config.model)
                    .put("choices", JSONArray().put(JSONObject()
                        .put("index", 0)
                        .put("finish_reason", "stop")
                        .put("message", JSONObject()
                            .put("role", "assistant")
                            .put("content", result.answer))))
                    .put("omnicria", JSONObject()
                        .put("project_name", result.projectName)
                        .put("files", files)
                        .put("review_summary", result.reviewSummary))
            } else {
                JSONObject()
                    .put("ok", true)
                    .put("answer", result.answer)
                    .put("projectName", result.projectName)
                    .put("files", files)
                    .put("tests", JSONArray().also { array -> result.tests.forEach(array::put) })
                    .put("reviewSummary", result.reviewSummary)
            }
            jsonResponse(Status.OK, response) to 200
        } catch (error: Exception) {
            errorResponse(Status.INTERNAL_ERROR, 500, "generation_failed", error.message ?: "Falha ao gerar resposta.")
        } finally {
            generationSlots.release()
        }
    }

    private fun authenticate(session: IHTTPSession): Boolean {
        val header = session.headers.entries.firstOrNull { it.key.equals("authorization", true) }?.value.orEmpty()
        val token = if (header.startsWith("Bearer ", true)) {
            header.substringAfter(' ').trim()
        } else {
            session.headers.entries.firstOrNull { it.key.equals("x-api-key", true) }?.value.orEmpty()
        }
        return keyStore.authenticate(token) != null
    }

    private fun errorResponse(
        status: Status,
        code: Int,
        type: String,
        message: String,
    ): Pair<Response, Int> = jsonResponse(
        status,
        JSONObject().put("error", JSONObject()
            .put("code", code)
            .put("type", type)
            .put("message", message.take(500))),
    ) to code

    private fun jsonResponse(status: Status, body: JSONObject): Response =
        newFixedLengthResponse(status, "application/json; charset=utf-8", body.toString())

    private fun emptyResponse(status: Status): Response =
        newFixedLengthResponse(status, "text/plain; charset=utf-8", "")

    companion object {
        const val MAX_REQUEST_BYTES = 64 * 1024
        const val MAX_PROMPT_CHARS = 20_000
    }
}
