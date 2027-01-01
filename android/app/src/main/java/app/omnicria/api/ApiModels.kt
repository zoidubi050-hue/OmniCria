package app.omnicria.api

data class ApiKeyRecord(
    val id: String,
    val label: String,
    val fingerprint: String,
    val createdAt: Long,
    val lastUsedAt: Long = 0L,
    val requestCount: Long = 0L,
    val revoked: Boolean = false,
)

data class ApiRequestLog(
    val id: String,
    val method: String,
    val path: String,
    val status: Int,
    val durationMs: Long,
    val createdAt: Long,
)

data class LocalApiSettings(
    val port: Int = 8765,
    val allowLan: Boolean = false,
)

data class LocalApiUiState(
    val isRunning: Boolean = false,
    val settings: LocalApiSettings = LocalApiSettings(),
    val baseUrl: String = "http://127.0.0.1:8765",
    val keys: List<ApiKeyRecord> = emptyList(),
    val recentLogs: List<ApiRequestLog> = emptyList(),
    val justCreatedSecret: String? = null,
    val statusMessage: String = "Servidor desligado",
    val error: String? = null,
    val isTesting: Boolean = false,
    val testerResult: String = "",
)
