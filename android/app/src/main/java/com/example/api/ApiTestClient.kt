package com.example.api

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class ApiTestResult(
    val statusCode: Int,
    val latencyMs: Long,
    val responseBody: String,
    val isSuccess: Boolean,
)

class ApiTestClient {
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(65, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    suspend fun testHealth(loopbackBaseUrl: String): ApiTestResult =
        executeRequest(
            Request.Builder()
                .url("$loopbackBaseUrl/v1/health")
                .get()
                .build()
        )

    suspend fun testGenerate(
        loopbackBaseUrl: String,
        apiKey: String,
        prompt: String,
    ): ApiTestResult {
        val jsonBody = JSONObject()
            .put("prompt", prompt)
            .put("save_to_history", false)
            .toString()
        val request = Request.Builder()
            .url("$loopbackBaseUrl/v1/generate")
            .header("Authorization", "Bearer $apiKey")
            .post(jsonBody.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        return executeRequest(request)
    }

    private suspend fun executeRequest(request: Request): ApiTestResult = withContext(Dispatchers.IO) {
        val startNs = System.nanoTime()
        try {
            httpClient.newCall(request).execute().use { res ->
                val rawBody = res.body?.string().orEmpty()
                val formatted = formatJsonSafely(rawBody)
                val latencyMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)
                ApiTestResult(
                    statusCode = res.code,
                    latencyMs = latencyMs,
                    responseBody = formatted,
                    isSuccess = res.isSuccessful,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val latencyMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)
            ApiTestResult(
                statusCode = 0,
                latencyMs = latencyMs,
                responseBody = e.localizedMessage ?: "Falha de conexão com a API local.",
                isSuccess = false,
            )
        }
    }

    private fun formatJsonSafely(raw: String): String {
        return try {
            val pretty = JSONObject(raw).toString(2)
            if (pretty.length > 6000) pretty.take(6000) + "\n… (truncado na visualização)" else pretty
        } catch (_: Exception) {
            raw.take(4000)
        }
    }
}
