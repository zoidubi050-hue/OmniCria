package com.example.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.os.Build
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

private const val TAG = "AudioPlaybackController"

data class AudioPlaybackState(
    val activePath: String? = null,
    val isPlaying: Boolean = false,
    val positionMs: Int = 0,
    val durationMs: Int = 0,
    val error: String? = null,
    val activeTtsMessageId: Long? = null,
    val loadingVoiceMessageId: Long? = null,
)

class AudioPlaybackController(
    context: Context,
    private val scope: CoroutineScope,
) {
    private val appContext = context.applicationContext
    private var mediaPlayer: MediaPlayer? = null
    private var progressJob: Job? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var pendingTtsRequest: Triple<Long, String, VoiceSettings>? = null
    private var activeVoiceCacheKey: String? = null
    @Volatile private var released: Boolean = false

    private val _state = MutableStateFlow(AudioPlaybackState())
    val state: StateFlow<AudioPlaybackState> = _state.asStateFlow()

    fun setVoiceLoading(messageId: Long?) {
        if (released) return
        _state.value = _state.value.copy(loadingVoiceMessageId = messageId, error = null)
    }

    fun isMessageSpeakingOrLoading(messageId: Long): Boolean {
        val s = _state.value
        return s.activeTtsMessageId == messageId || s.loadingVoiceMessageId == messageId
    }

    fun stopMessageSpeech(messageId: Long? = null) {
        if (released) return
        val s = _state.value
        if (messageId == null || s.activeTtsMessageId == messageId || s.loadingVoiceMessageId == messageId) {
            stopTts()
            if (activeVoiceCacheKey != null) {
                releaseMediaPlayer()
                activeVoiceCacheKey = null
            }
            _state.value = _state.value.copy(
                activeTtsMessageId = null,
                loadingVoiceMessageId = null,
                isPlaying = false,
            )
        }
    }

    fun togglePlayFile(path: String) {
        if (released) return
        stopTts()
        activeVoiceCacheKey = null
        val current = _state.value
        if (current.activePath == path && mediaPlayer != null) {
            if (current.isPlaying) {
                runCatching { mediaPlayer?.pause() }
                progressJob?.cancel()
                _state.value = current.copy(isPlaying = false)
            } else {
                val resumed = runCatching { mediaPlayer?.start() }.isSuccess
                if (resumed) {
                    _state.value = current.copy(isPlaying = true, error = null)
                    startProgressLoop()
                } else {
                    releaseMediaPlayer()
                    _state.value = current.copy(isPlaying = false, error = "Erro ao retomar o áudio.")
                }
            }
            return
        }

        releaseMediaPlayer()
        val file = File(path)
        if (!file.exists()) {
            _state.value = AudioPlaybackState(activePath = path, error = "Arquivo de áudio não encontrado.")
            return
        }

        playFileInternal(
            file = file,
            pathLabel = path,
            messageId = null,
            speed = 1.0f,
            pitch = 1.0f,
        )
    }

    fun cachedVoiceFile(cacheKey: String): File? {
        val safeName = "voice_cache_${cacheKey.hashCode().toUInt()}"
        val candidates = listOf(".wav", ".mp3", ".ogg", ".m4a")
        return candidates.map { File(appContext.cacheDir, "$safeName$it") }
            .firstOrNull { it.exists() && it.length() > 100L }
    }

    fun playCachedVoiceFile(
        messageId: Long,
        cacheKey: String,
        file: File,
        speed: Float,
        pitch: Float,
    ) {
        if (released) return
        stopTts()
        releaseMediaPlayer()
        activeVoiceCacheKey = cacheKey
        playFileInternal(
            file = file,
            pathLabel = file.absolutePath,
            messageId = messageId,
            speed = speed.coerceIn(0.7f, 1.5f),
            pitch = pitch.coerceIn(0.85f, 1.20f),
        )
    }

    fun playSynthesizedBytes(
        messageId: Long,
        cacheKey: String,
        bytes: ByteArray,
        mimeType: String,
        speed: Float,
        pitch: Float,
    ) {
        if (released) return
        val lowerMime = mimeType.lowercase()
        val (ext, normalizedBytes) = when {
            lowerMime.contains("mpeg") || lowerMime.contains("mp3") -> ".mp3" to bytes
            lowerMime.contains("ogg") || lowerMime.contains("opus") -> ".ogg" to bytes
            lowerMime.contains("mp4") || lowerMime.contains("aac") || lowerMime.contains("m4a") -> ".m4a" to bytes
            lowerMime.contains("wav") -> ".wav" to bytes
            lowerMime.contains("l16") || lowerMime.contains("pcm") -> {
                val sampleRate = (Regex("rate=(\\d+)").find(lowerMime)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 24000)
                    .coerceIn(8000, 96000)
                ".wav" to wrapPcm16MonoToWav(bytes, sampleRate)
            }
            bytes.size >= 4 && bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() -> ".wav" to bytes
            bytes.size >= 3 && bytes[0] == 'I'.code.toByte() && bytes[1] == 'D'.code.toByte() -> ".mp3" to bytes
            else -> ".wav" to wrapPcm16MonoToWav(bytes, 24000)
        }
        val safeName = "voice_cache_${cacheKey.hashCode().toUInt()}$ext"
        val outFile = File(appContext.cacheDir, safeName)
        scope.launch {
            val writeResult = withContext(Dispatchers.IO) {
                runCatching {
                    outFile.writeBytes(normalizedBytes)
                    trimOldVoiceCaches()
                }
            }
            writeResult.onSuccess {
                if (!released &&
                    (_state.value.loadingVoiceMessageId == messageId || _state.value.activeTtsMessageId == messageId)
                ) {
                    playCachedVoiceFile(messageId, cacheKey, outFile, speed, pitch)
                }
            }.onFailure { err ->
                Log.e(TAG, "Failed writing voice cache", err)
                _state.value = _state.value.copy(
                    loadingVoiceMessageId = null,
                    error = "Erro ao preparar o áudio da voz.",
                )
            }
        }
    }

    private fun playFileInternal(
        file: File,
        pathLabel: String,
        messageId: Long?,
        speed: Float,
        pitch: Float,
    ) {
        try {
            val player = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .build()
                )
                setDataSource(file.absolutePath)
                setOnPreparedListener { mp ->
                    if (mediaPlayer !== mp) {
                        runCatching { mp.release() }
                        return@setOnPreparedListener
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && (speed != 1.0f || pitch != 1.0f)) {
                        runCatching {
                            mp.playbackParams = PlaybackParams().setSpeed(speed).setPitch(pitch)
                        }
                    }
                    val started = runCatching {
                        mp.start()
                        mp.duration.coerceAtLeast(1)
                    }.getOrNull()
                    if (started == null) {
                        releaseMediaPlayer()
                        activeVoiceCacheKey = null
                        _state.value = AudioPlaybackState(
                            activePath = pathLabel,
                            error = "Erro ao iniciar a reprodução do áudio.",
                        )
                        return@setOnPreparedListener
                    }
                    _state.value = AudioPlaybackState(
                        activePath = pathLabel,
                        isPlaying = true,
                        positionMs = 0,
                        durationMs = started,
                        activeTtsMessageId = messageId,
                        loadingVoiceMessageId = null,
                    )
                    startProgressLoop()
                }
                setOnCompletionListener { mp ->
                    if (mediaPlayer !== mp) return@setOnCompletionListener
                    progressJob?.cancel()
                    activeVoiceCacheKey = null
                    _state.value = _state.value.copy(
                        isPlaying = false,
                        positionMs = _state.value.durationMs,
                        activeTtsMessageId = if (messageId != null) null else _state.value.activeTtsMessageId,
                    )
                }
                setOnErrorListener { _, what, extra ->
                    Log.e(TAG, "MediaPlayer error what=$what extra=$extra")
                    progressJob?.cancel()
                    activeVoiceCacheKey = null
                    _state.value = AudioPlaybackState(
                        activePath = pathLabel,
                        error = "Erro ao reproduzir este áudio.",
                    )
                    true
                }
                prepareAsync()
            }
            mediaPlayer = player
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start audio playback", e)
            activeVoiceCacheKey = null
            _state.value = AudioPlaybackState(
                activePath = pathLabel,
                error = e.localizedMessage ?: "Não foi possível reproduzir o áudio.",
            )
        }
    }

    fun seekTo(positionMs: Int) {
        val mp = mediaPlayer ?: return
        runCatching {
            val clamped = positionMs.coerceIn(0, mp.duration.coerceAtLeast(1))
            mp.seekTo(clamped)
            _state.value = _state.value.copy(positionMs = clamped)
        }
    }

    fun toggleSpeakMessage(
        messageId: Long,
        text: String,
        voiceSettings: VoiceSettings = VoiceSettings(),
    ) {
        if (released) return
        if (_state.value.activeTtsMessageId == messageId) {
            stopMessageSpeech(messageId)
            return
        }
        pauseFile()
        activeVoiceCacheKey = null
        val cleanText = cleanTextForSpeech(text)
        if (cleanText.isBlank()) {
            _state.value = _state.value.copy(loadingVoiceMessageId = null)
            return
        }

        if (tts == null) {
            pendingTtsRequest = Triple(messageId, cleanText, voiceSettings)
            runCatching {
                tts = TextToSpeech(appContext) { status ->
                    if (released) {
                        pendingTtsRequest = null
                        return@TextToSpeech
                    }
                    if (status == TextToSpeech.SUCCESS) {
                        ttsReady = true
                        runCatching {
                            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                                override fun onStart(utteranceId: String?) {}
                                override fun onDone(utteranceId: String?) {
                                    if (!released) {
                                        _state.value = _state.value.copy(
                                            activeTtsMessageId = null,
                                            loadingVoiceMessageId = null,
                                        )
                                    }
                                }

                                @Deprecated("Deprecated in Java")
                                override fun onError(utteranceId: String?) {
                                    if (!released) {
                                        _state.value = _state.value.copy(
                                            activeTtsMessageId = null,
                                            loadingVoiceMessageId = null,
                                        )
                                    }
                                }
                            })
                        }.onFailure { error ->
                            Log.w(TAG, "Unable to attach TTS progress listener.", error)
                        }

                        val req = pendingTtsRequest
                        pendingTtsRequest = null
                        if (req != null && !released) {
                            applyBestFemalePtBrVoice(req.third)
                            speakInternal(req.first, req.second, req.third)
                        }
                    } else {
                        Log.w(TAG, "TextToSpeech init failed with status=$status")
                        pendingTtsRequest = null
                        runCatching { tts?.shutdown() }
                        tts = null
                        ttsReady = false
                        if (!released) {
                            _state.value = _state.value.copy(
                                loadingVoiceMessageId = null,
                                error = "O mecanismo de voz do Android não está disponível.",
                            )
                        }
                    }
                }
            }.onFailure { error ->
                pendingTtsRequest = null
                tts = null
                ttsReady = false
                Log.w(TAG, "Unable to create Android TextToSpeech engine.", error)
                _state.value = _state.value.copy(
                    loadingVoiceMessageId = null,
                    error = "Não foi possível iniciar o mecanismo de voz deste aparelho.",
                )
            }
        } else if (ttsReady) {
            applyBestFemalePtBrVoice(voiceSettings)
            speakInternal(messageId, cleanText, voiceSettings)
        } else {
            pendingTtsRequest = Triple(messageId, cleanText, voiceSettings)
        }
    }

    private fun applyBestFemalePtBrVoice(settings: VoiceSettings) {
        val engine = tts ?: return
        runCatching {
            engine.language = Locale("pt", "BR")
            val ptVoices = engine.voices.orEmpty().filter {
                it.locale.language.equals("pt", ignoreCase = true)
            }
            val femaleCandidate = ptVoices.sortedByDescending { voice ->
                var score = 0
                val name = voice.name.lowercase()
                if (voice.locale.country.equals("BR", ignoreCase = true)) score += 30
                if (name.contains("female") || name.contains("fem") || name.contains("maria") ||
                    name.contains("vitoria") || name.contains("camila") || name.contains("ptb") ||
                    name.contains("pt-br-x-ptd") || name.contains("pt-br-x-pte")
                ) {
                    score += 50
                }
                if (name.contains("male") && !name.contains("female")) score -= 40
                if (!voice.isNetworkConnectionRequired) score += 10
                score
            }.firstOrNull()

            if (femaleCandidate != null) engine.voice = femaleCandidate
            engine.setSpeechRate(settings.speed.coerceIn(0.7f, 1.5f))
            engine.setPitch(settings.pitch.coerceIn(0.85f, 1.20f))
        }.onFailure { error ->
            // TTS engines can disconnect while Android is tearing down the Activity.
            // Voice configuration is optional and must never crash the Studio.
            Log.w(TAG, "Unable to configure the selected TTS voice; keeping engine defaults.", error)
        }
    }

    private fun speakInternal(messageId: Long, text: String, settings: VoiceSettings) {
        val maxLen = runCatching { TextToSpeech.getMaxSpeechInputLength() }.getOrDefault(3_800).coerceAtLeast(500)
        val safeText = if (text.length > maxLen) text.take(maxLen - 1) else text
        _state.value = _state.value.copy(
            activeTtsMessageId = messageId,
            loadingVoiceMessageId = null,
        )
        runCatching {
            tts?.setSpeechRate(settings.speed.coerceIn(0.7f, 1.5f))
            tts?.setPitch(settings.pitch.coerceIn(0.85f, 1.20f))
            tts?.speak(safeText, TextToSpeech.QUEUE_FLUSH, null, "msg_$messageId")
        }.onFailure { err ->
            Log.w(TAG, "TTS speak failed", err)
            _state.value = _state.value.copy(activeTtsMessageId = null, loadingVoiceMessageId = null)
        }
    }

    private fun pauseFile() {
        val mp = mediaPlayer ?: return
        val playing = runCatching { mp.isPlaying }.getOrDefault(false)
        if (playing) {
            runCatching { mp.pause() }
            progressJob?.cancel()
            _state.value = _state.value.copy(isPlaying = false)
        }
    }

    private fun stopTts() {
        pendingTtsRequest = null
        runCatching { tts?.stop() }
        if (_state.value.activeTtsMessageId != null) {
            _state.value = _state.value.copy(activeTtsMessageId = null)
        }
    }

    private fun startProgressLoop() {
        progressJob?.cancel()
        progressJob = scope.launch {
            while (isActive) {
                val mp = mediaPlayer ?: break
                val progress = runCatching {
                    if (mp.isPlaying) {
                        mp.currentPosition to mp.duration.coerceAtLeast(1)
                    } else null
                }.getOrNull()
                if (progress != null) {
                    _state.value = _state.value.copy(
                        positionMs = progress.first,
                        durationMs = progress.second,
                    )
                }
                delay(150L)
            }
        }
    }

    private fun releaseMediaPlayer() {
        progressJob?.cancel()
        progressJob = null
        val old = mediaPlayer
        mediaPlayer = null
        runCatching { old?.release() }
    }

    private fun trimOldVoiceCaches() {
        val files = appContext.cacheDir.listFiles { f -> f.name.startsWith("voice_cache_") } ?: return
        if (files.size <= 18) return
        files.sortedBy { it.lastModified() }
            .take(files.size - 18)
            .forEach { runCatching { it.delete() } }
    }

    @Synchronized
    fun release() {
        if (released) return
        released = true
        pendingTtsRequest = null
        activeVoiceCacheKey = null

        // Clear references before invoking platform APIs. Their Binder-backed implementations
        // may throw when the audio/TTS service has already died or is being shut down.
        releaseMediaPlayer()
        val oldTts = tts
        tts = null
        ttsReady = false

        runCatching { oldTts?.stop() }
            .onFailure { Log.w(TAG, "TextToSpeech stop failed during release.", it) }
        runCatching { oldTts?.shutdown() }
            .onFailure { Log.w(TAG, "TextToSpeech shutdown failed during release.", it) }

        _state.value = AudioPlaybackState()
    }

    companion object {
        fun cleanTextForSpeech(text: String): String {
            return text
                .replace(Regex("```[\\s\\S]*?```"), " ")
                .replace(Regex("\\$\\$[\\s\\S]*?\\$\\$"), " ")
                .replace(Regex("\\[([^\\]]+)]\\([^)]+\\)"), "$1")
                .replace(Regex("[*_`#>]"), "")
                .replace(Regex("\\s+"), " ")
                .trim()
        }

        private fun wrapPcm16MonoToWav(pcm: ByteArray, sampleRate: Int): ByteArray {
            val channels = 1
            val bitsPerSample = 16
            val byteRate = sampleRate * channels * bitsPerSample / 8
            val blockAlign = channels * bitsPerSample / 8
            val totalDataLen = pcm.size + 36
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray(Charsets.US_ASCII))
                putInt(totalDataLen)
                put("WAVE".toByteArray(Charsets.US_ASCII))
                put("fmt ".toByteArray(Charsets.US_ASCII))
                putInt(16)
                putShort(1)
                putShort(channels.toShort())
                putInt(sampleRate)
                putInt(byteRate)
                putShort(blockAlign.toShort())
                putShort(bitsPerSample.toShort())
                put("data".toByteArray(Charsets.US_ASCII))
                putInt(pcm.size)
            }.array()
            return ByteArrayOutputStream(44 + pcm.size).apply {
                write(header)
                write(pcm)
            }.toByteArray()
        }
    }
}
