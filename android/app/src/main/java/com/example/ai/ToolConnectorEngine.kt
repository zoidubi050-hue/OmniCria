package com.example.ai

import com.example.data.ToolConnectorEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetAddress
import java.net.URI
import java.util.concurrent.TimeUnit

data class PendingToolProposal(
    val connector: ToolConnectorEntity,
    val method: String,
    val targetUrl: String,
    val payloadJson: String,
    val summary: String,
)

data class ToolExecutionResult(
    val success: Boolean,
    val statusCode: Int,
    val responsePreview: String,
    val durationMs: Long,
    val contentType: String = "",
    val retried: Boolean = false,
)

/**
 * Hardened OkHttp REST/Webhook/Home Assistant/IoT connector engine.
 * - Mandatory manual confirmation before every call
 * - Validates JSON payload syntax locally before hitting the network
 * - Blocks cloud metadata IPs (IPv4 & IPv6) and enforces HTTPS by default
 * - Caps response body reading at 64 KB to prevent OOM
 * - Retries once on transient 502/503/504 for idempotent GET/PUT methods
 */
class ToolConnectorEngine {

    private val maxResponseBytes = 64 * 1024L

    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()

    fun validateConnectorUrl(url: String, allowLocalNetwork: Boolean): String? {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return "Informe uma URL válida."
        val uri = try {
            URI(trimmed)
        } catch (_: Exception) {
            return "Formato de URL inválido."
        }
        val scheme = uri.scheme?.lowercase().orEmpty()
        if (scheme != "https" && !(scheme == "http" && allowLocalNetwork)) {
            return "Use HTTPS (ou ative 'Permitir rede local' para HTTP na LAN)."
        }
        val host = uri.host?.lowercase().orEmpty()
        if (host.isEmpty()) return "Host ausente na URL."

        val blockedHosts = setOf(
            "metadata.google.internal",
            "metadata",
            "169.254.169.254",
            "100.100.100.200",
            "fd00:ec2::254",
        )
        if (host in blockedHosts || host.endsWith(".internal")) {
            return "Este endereço de metadados internos é bloqueado por segurança."
        }

        if (!allowLocalNetwork && (host == "localhost" || host == "127.0.0.1" || host == "::1")) {
            return "Endereços locais exigem ativar 'Permitir rede local'."
        }
        return null
    }

    fun validateJsonPayload(payload: String, method: String): String? {
        val upper = method.uppercase()
        if (upper == "GET") return null
        val trimmed = payload.trim()
        if (trimmed.isEmpty() || trimmed == "{}") return null
        return try {
            if (trimmed.startsWith("[")) JSONArray(trimmed) else JSONObject(trimmed)
            null
        } catch (e: Exception) {
            "Payload JSON inválido: ${e.message?.take(80) ?: "verifique chaves e aspas"}"
        }
    }

    fun maskedHeaderSummary(connector: ToolConnectorEntity): String {
        if (connector.authHeaderName.isBlank() || connector.authHeaderValue.isBlank()) {
            return "Sem autenticação extra"
        }
        return "${connector.authHeaderName.trim()}: ••••••••"
    }

    suspend fun executeConfirmedCall(proposal: PendingToolProposal): ToolExecutionResult =
        withContext(Dispatchers.IO) {
            val validationError = validateConnectorUrl(
                proposal.targetUrl,
                proposal.connector.allowLocalNetwork,
            )
            if (validationError != null) {
                return@withContext ToolExecutionResult(false, 0, validationError, 0L)
            }

            val payloadError = validateJsonPayload(proposal.payloadJson, proposal.method)
            if (payloadError != null) {
                return@withContext ToolExecutionResult(false, 0, payloadError, 0L)
            }

            val host = URI(proposal.targetUrl).host.orEmpty()
            try {
                val addrs = InetAddress.getAllByName(host)
                val hitsMetadata = addrs.any { addr ->
                    val ip = addr.hostAddress?.lowercase().orEmpty()
                    ip == "169.254.169.254" || ip.startsWith("169.254.") ||
                        ip == "100.100.100.200" || ip.startsWith("fd00:ec2:")
                }
                if (hitsMetadata) {
                    return@withContext ToolExecutionResult(
                        success = false,
                        statusCode = 0,
                        responsePreview = "Destino resolvido para faixa de metadados bloqueada.",
                        durationMs = 0L,
                    )
                }
            } catch (e: Exception) {
                return@withContext ToolExecutionResult(
                    success = false,
                    statusCode = 0,
                    responsePreview = "Não consegui resolver o endereço: ${e.message ?: "erro de DNS"}",
                    durationMs = 0L,
                )
            }

            val method = proposal.method.uppercase().ifBlank { "POST" }
            val canRetry = method == "GET" || method == "PUT"
            var attempt = 0
            var lastResult: ToolExecutionResult? = null
            val start = System.currentTimeMillis()

            while (attempt < if (canRetry) 2 else 1) {
                if (attempt > 0) delay(600L)
                attempt++
                val builder = Request.Builder().url(proposal.targetUrl)
                if (proposal.connector.authHeaderName.isNotBlank() && proposal.connector.authHeaderValue.isNotBlank()) {
                    builder.header(
                        proposal.connector.authHeaderName.trim(),
                        proposal.connector.authHeaderValue.trim(),
                    )
                }

                when (method) {
                    "GET" -> builder.get()
                    "DELETE" -> builder.delete(
                        if (proposal.payloadJson.isNotBlank() && proposal.payloadJson != "{}") {
                            proposal.payloadJson.toRequestBody("application/json; charset=utf-8".toMediaType())
                        } else null
                    )
                    "PUT" -> builder.put(
                        proposal.payloadJson.ifBlank { "{}" }
                            .toRequestBody("application/json; charset=utf-8".toMediaType())
                    )
                    "PATCH" -> builder.patch(
                        proposal.payloadJson.ifBlank { "{}" }
                            .toRequestBody("application/json; charset=utf-8".toMediaType())
                    )
                    else -> builder.post(
                        proposal.payloadJson.ifBlank { "{}" }
                            .toRequestBody("application/json; charset=utf-8".toMediaType())
                    )
                }

                try {
                    client.newCall(builder.build()).execute().use { response ->
                        val duration = System.currentTimeMillis() - start
                        val contentType = response.header("Content-Type").orEmpty()
                        val rawBody = response.body?.source()?.let { source ->
                            source.request(maxResponseBytes)
                            val bufferCopy = source.buffer.clone()
                            val toRead = minOf(bufferCopy.size, maxResponseBytes)
                            bufferCopy.readUtf8(toRead)
                        }.orEmpty().take(1200)

                        val result = ToolExecutionResult(
                            success = response.isSuccessful,
                            statusCode = response.code,
                            responsePreview = rawBody.ifBlank {
                                if (response.isSuccessful) "OK sem corpo de resposta." else response.message
                            },
                            durationMs = duration,
                            contentType = contentType,
                            retried = attempt > 1,
                        )
                        lastResult = result
                        if (response.isSuccessful || response.code !in setOf(502, 503, 504) || !canRetry) {
                            return@withContext result
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lastResult = ToolExecutionResult(
                        success = false,
                        statusCode = 0,
                        responsePreview = "Falha de conexão: ${e.message ?: "erro desconhecido"}",
                        durationMs = System.currentTimeMillis() - start,
                        retried = attempt > 1,
                    )
                    if (!canRetry) break
                }
            }
            lastResult ?: ToolExecutionResult(false, 0, "Erro inesperado na chamada.", System.currentTimeMillis() - start)
        }
}
