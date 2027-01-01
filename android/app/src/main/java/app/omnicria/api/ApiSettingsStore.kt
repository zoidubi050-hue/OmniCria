package app.omnicria.api

import android.content.Context

class ApiSettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("omnicria_local_api_v2", Context.MODE_PRIVATE)

    fun load(): LocalApiSettings = LocalApiSettings(
        port = prefs.getInt("port", 8765).coerceIn(1024, 65535),
        allowLan = prefs.getBoolean("allowLan", false),
    )

    fun save(settings: LocalApiSettings) {
        require(settings.port in 1024..65535) { "A porta deve estar entre 1024 e 65535." }
        prefs.edit()
            .putInt("port", settings.port)
            .putBoolean("allowLan", settings.allowLan)
            .apply()
    }
}
