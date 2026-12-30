package com.example.audio

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class FemaleVoiceProfile(
    val id: String,
    val displayName: String,
    val subtitle: String,
    val styleHint: String,
)

val FEMALE_VOICE_PROFILES: List<FemaleVoiceProfile> = listOf(
    FemaleVoiceProfile(
        id = "Despina",
        displayName = "Despina",
        subtitle = "Suave, calorosa e acolhedora",
        styleHint = "suave, calorosa, humana e acolhedora, com pausas naturais",
    ),
    FemaleVoiceProfile(
        id = "Aoede",
        displayName = "Aoede",
        subtitle = "Leve, fluida e melódica",
        styleHint = "leve, natural, fluida e sorridente, como uma conversa próxima",
    ),
    FemaleVoiceProfile(
        id = "Sulafat",
        displayName = "Sulafat",
        subtitle = "Quente, serena e confiante",
        styleHint = "quente, calma, madura e confiante, com dicção impecável",
    ),
    FemaleVoiceProfile(
        id = "Kore",
        displayName = "Kore",
        subtitle = "Clara, viva e expressiva",
        styleHint = "clara, expressiva e natural, transmitindo clareza e energia calma",
    ),
    FemaleVoiceProfile(
        id = "Leda",
        displayName = "Leda",
        subtitle = "Jovem, doce e tranquila",
        styleHint = "jovem, tranquila, simpática e espontânea, bem humana",
    ),
)

val VOICE_WARMTH_STYLES: List<String> = listOf(
    "Acolhedora",
    "Natural",
    "Animada",
    "Serena",
    "Profissional",
)

data class VoiceSettings(
    val voiceName: String = "Despina",
    val speed: Float = 1.0f,
    val pitch: Float = 1.02f,
    val warmthStyle: String = "Acolhedora",
    val preferAiVoice: Boolean = true,
) {
    val profile: FemaleVoiceProfile
        get() = FEMALE_VOICE_PROFILES.firstOrNull { it.id.equals(voiceName, ignoreCase = true) }
            ?: FEMALE_VOICE_PROFILES.first()

    val directionPrompt: String
        get() {
            val styleDesc = when (warmthStyle.lowercase()) {
                "animada" -> "expressiva, leve e empolgada sem exageros"
                "serena" -> "bem calma, suave, tranquila e pausada"
                "profissional" -> "articulada, clara, gentil e segura"
                "natural" -> "espontânea, descontraída e muito humana"
                else -> "calorosa, acolhedora, simpática e muito humana"
            }
            return "Voz feminina brasileira natural (${profile.styleHint}), tom $styleDesc, com respiração e cadência reais."
        }
}

class VoicePreferencesStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _settings = MutableStateFlow(readSettings())
    val settings: StateFlow<VoiceSettings> = _settings.asStateFlow()

    fun currentSettings(): VoiceSettings = _settings.value

    fun updateSettings(transform: (VoiceSettings) -> VoiceSettings) {
        val updated = transform(_settings.value).let { raw ->
            raw.copy(
                voiceName = raw.voiceName.takeIf { id ->
                    FEMALE_VOICE_PROFILES.any { it.id.equals(id, ignoreCase = true) }
                } ?: "Despina",
                speed = raw.speed.coerceIn(0.7f, 1.5f),
                pitch = raw.pitch.coerceIn(0.85f, 1.20f),
                warmthStyle = raw.warmthStyle.ifBlank { "Acolhedora" },
            )
        }
        prefs.edit()
            .putString(KEY_VOICE_NAME, updated.voiceName)
            .putFloat(KEY_SPEED, updated.speed)
            .putFloat(KEY_PITCH, updated.pitch)
            .putString(KEY_WARMTH, updated.warmthStyle)
            .putBoolean(KEY_PREFER_AI, updated.preferAiVoice)
            .apply()
        _settings.value = updated
    }

    private fun readSettings(): VoiceSettings = VoiceSettings(
        voiceName = prefs.getString(KEY_VOICE_NAME, "Despina") ?: "Despina",
        speed = prefs.getFloat(KEY_SPEED, 1.0f).coerceIn(0.7f, 1.5f),
        pitch = prefs.getFloat(KEY_PITCH, 1.02f).coerceIn(0.85f, 1.20f),
        warmthStyle = prefs.getString(KEY_WARMTH, "Acolhedora") ?: "Acolhedora",
        preferAiVoice = prefs.getBoolean(KEY_PREFER_AI, true),
    )

    companion object {
        private const val PREFS_NAME = "omnicria_voice_prefs"
        private const val KEY_VOICE_NAME = "voice_name"
        private const val KEY_SPEED = "voice_speed"
        private const val KEY_PITCH = "voice_pitch"
        private const val KEY_WARMTH = "voice_warmth"
        private const val KEY_PREFER_AI = "prefer_ai_voice"
    }
}
