package app.omnicria.api

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Request history intentionally excludes prompts, response bodies and authorization headers.
 */
class ApiRequestLogStore(context: Context) {
    private val prefs = context.getSharedPreferences("omnicria_api_logs_v2", Context.MODE_PRIVATE)

    @Synchronized
    fun list(): List<ApiRequestLog> = runCatching {
        val array = JSONArray(prefs.getString("logs", "[]").orEmpty())
        buildList {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                add(
                    ApiRequestLog(
                        id = item.optString("id"),
                        method = item.optString("method"),
                        path = item.optString("path"),
                        status = item.optInt("status"),
                        durationMs = item.optLong("durationMs"),
                        createdAt = item.optLong("createdAt"),
                    )
                )
            }
        }.sortedByDescending { it.createdAt }
    }.getOrDefault(emptyList())

    @Synchronized
    fun record(method: String, path: String, status: Int, durationMs: Long) {
        val next = (list() + ApiRequestLog(
            id = UUID.randomUUID().toString(),
            method = method.take(10),
            path = path.take(100),
            status = status,
            durationMs = durationMs.coerceAtLeast(0),
            createdAt = System.currentTimeMillis(),
        )).sortedByDescending { it.createdAt }.take(MAX_LOGS)
        persist(next)
    }

    @Synchronized
    fun clear() = persist(emptyList())

    private fun persist(logs: List<ApiRequestLog>) {
        val array = JSONArray()
        logs.forEach { log ->
            array.put(
                JSONObject()
                    .put("id", log.id)
                    .put("method", log.method)
                    .put("path", log.path)
                    .put("status", log.status)
                    .put("durationMs", log.durationMs)
                    .put("createdAt", log.createdAt)
            )
        }
        prefs.edit().putString("logs", array.toString()).apply()
    }

    companion object { private const val MAX_LOGS = 100 }
}
