package app.omnicria.api

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID

/**
 * API tokens are displayed only at creation. Only SHA-256 fingerprints are persisted.
 */
class ApiKeyStore(context: Context) {
    private val prefs = context.getSharedPreferences("omnicria_api_keys_v2", Context.MODE_PRIVATE)
    private val random = SecureRandom()

    @Synchronized
    fun list(): List<ApiKeyRecord> = runCatching {
        val array = JSONArray(prefs.getString("keys", "[]").orEmpty())
        buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                add(
                    ApiKeyRecord(
                        id = item.optString("id"),
                        label = item.optString("label"),
                        fingerprint = item.optString("fingerprint"),
                        createdAt = item.optLong("createdAt"),
                        lastUsedAt = item.optLong("lastUsedAt"),
                        requestCount = item.optLong("requestCount"),
                        revoked = item.optBoolean("revoked"),
                    )
                )
            }
        }.sortedByDescending { it.createdAt }
    }.getOrDefault(emptyList())

    @Synchronized
    fun create(label: String): Pair<ApiKeyRecord, String> {
        val clean = label.trim().take(50).ifBlank { "Chave sem nome" }
        val activeCount = list().count { !it.revoked }
        require(activeCount < MAX_ACTIVE_KEYS) { "Limite de $MAX_ACTIVE_KEYS chaves ativas atingido." }

        val bytes = ByteArray(32).also(random::nextBytes)
        val secret = "oc_live_" + Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val record = ApiKeyRecord(
            id = UUID.randomUUID().toString(),
            label = clean,
            fingerprint = sha256(secret),
            createdAt = System.currentTimeMillis(),
        )
        persist(list() + record)
        return record to secret
    }

    @Synchronized
    fun authenticate(secret: String): ApiKeyRecord? {
        if (!secret.startsWith("oc_live_") || secret.length !in 36..80) return null
        val digest = sha256(secret)
        val match = list().firstOrNull { record ->
            !record.revoked && MessageDigest.isEqual(
                record.fingerprint.toByteArray(Charsets.US_ASCII),
                digest.toByteArray(Charsets.US_ASCII),
            )
        } ?: return null

        val updated = match.copy(
            lastUsedAt = System.currentTimeMillis(),
            requestCount = match.requestCount + 1,
        )
        persist(list().map { if (it.id == match.id) updated else it })
        return updated
    }

    @Synchronized
    fun revoke(id: String) {
        persist(list().map { if (it.id == id) it.copy(revoked = true) else it })
    }

    private fun persist(records: List<ApiKeyRecord>) {
        val array = JSONArray()
        records.sortedByDescending { it.createdAt }.take(MAX_STORED_KEYS).forEach { item ->
            array.put(
                JSONObject()
                    .put("id", item.id)
                    .put("label", item.label)
                    .put("fingerprint", item.fingerprint)
                    .put("createdAt", item.createdAt)
                    .put("lastUsedAt", item.lastUsedAt)
                    .put("requestCount", item.requestCount)
                    .put("revoked", item.revoked)
            )
        }
        check(prefs.edit().putString("keys", array.toString()).commit()) {
            "Não foi possível salvar a chave da API."
        }
    }

    private fun sha256(value: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    companion object {
        const val MAX_ACTIVE_KEYS = 10
        private const val MAX_STORED_KEYS = 50
    }
}
