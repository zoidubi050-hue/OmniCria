package app.omnicria.data

import android.content.Context
import app.omnicria.core.ProviderConfig
import app.omnicria.core.ProviderProtocol
import app.omnicria.security.SecretVault

class ProviderPreferences(context: Context) {
    private val prefs = context.getSharedPreferences("omnicria_provider_v2", Context.MODE_PRIVATE)
    private val vault = SecretVault()

    fun load(): ProviderConfig {
        val protocol = runCatching {
            ProviderProtocol.valueOf(prefs.getString("protocol", ProviderProtocol.OPENAI_COMPATIBLE.name)!!)
        }.getOrDefault(ProviderProtocol.OPENAI_COMPATIBLE)

        val encryptedKey = prefs.getString("secret", "").orEmpty()
        val apiKey = runCatching { vault.decrypt(encryptedKey) }.getOrDefault("")

        return ProviderConfig(
            protocol = protocol,
            endpoint = prefs.getString("endpoint", "").orEmpty(),
            model = prefs.getString("model", "").orEmpty(),
            apiKey = apiKey,
            temperature = prefs.getFloat("temperature", 0.2f).coerceIn(0f, 1f),
        )
    }

    fun save(config: ProviderConfig) {
        val encrypted = runCatching { vault.encrypt(config.apiKey) }.getOrElse {
            throw IllegalStateException("Não foi possível proteger a chave da IA neste aparelho.", it)
        }
        prefs.edit()
            .putString("protocol", config.protocol.name)
            .putString("endpoint", config.endpoint.trim())
            .putString("model", config.model.trim())
            .putString("secret", encrypted)
            .putFloat("temperature", config.temperature.coerceIn(0f, 1f))
            .apply()
    }
}
