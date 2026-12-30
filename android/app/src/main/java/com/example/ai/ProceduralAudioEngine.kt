package com.example.ai

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.tanh

data class ProceduralAudioResult(
    val wavBytes: ByteArray,
    val title: String,
    val description: String,
    val durationSec: Int,
)

/**
 * Upgraded pure-Kotlin procedural music, ambient pad, synthwave, orchestral, and SFX synthesizer.
 * Features:
 * - Prompt-inferred tempo (BPM) and duration (clamped 2..16s)
 * - Schroeder comb-filter reverb tail for richer acoustic space
 * - Smooth fade-in/fade-out and soft tanh saturation limiter (zero clicks/clipping)
 */
class ProceduralAudioEngine {

    private val sampleRate = 22050

    fun synthesizeFromPrompt(prompt: String): ProceduralAudioResult {
        val lower = prompt.lowercase(Locale.ROOT)
        val requestedSec = Regex("""\b(\d{1,2})\s*(s|seg|segundos?)\b""").find(lower)
            ?.groupValues?.getOrNull(1)?.toIntOrNull()?.coerceIn(2, 16)
        val bpmScale = when {
            containsAny(lower, "lento", "slow", "calmo", "calma", "suave") -> 0.85
            containsAny(lower, "rápido", "rapido", "fast", "agitado", "turbo", "intenso") -> 1.25
            else -> 1.0
        }

        return when {
            containsAny(lower, "efeito", "sfx", "chime", "notifica", "campainha", "moeda", "laser", "alerta") ->
                synthesizeSfx(prompt, lower)
            containsAny(lower, "synthwave", "cyberpunk", "vaporwave", "neon", "retrowave") ->
                synthesizeSynthwaveLoop(prompt, requestedSec ?: 10, (108.0 * bpmScale).coerceIn(80.0, 145.0))
            containsAny(lower, "orquestra", "épico", "epico", "cinemat", "cordas", "strings", "filme", "trilha sonora") ->
                synthesizeCinematicPad(prompt, requestedSec ?: 12)
            containsAny(lower, "ambiente", "ambient", "relax", "chuva", "medita", "espacial", "pad", "sono") ->
                synthesizeAmbientPad(prompt, requestedSec ?: 10)
            containsAny(lower, "chiptune", "8-bit", "8bit", "retro", "arcade", "game") ->
                synthesizeChiptuneLoop(prompt, requestedSec ?: 8, bpmScale)
            else ->
                synthesizeLofiLoop(prompt, requestedSec ?: 8, (82.0 * bpmScale).coerceIn(64.0, 118.0))
        }
    }

    private fun synthesizeLofiLoop(prompt: String, durationSec: Int, bpm: Double): ProceduralAudioResult {
        val totalSamples = sampleRate * durationSec
        val mix = DoubleArray(totalSamples)
        val beatSamples = (sampleRate * 60.0 / bpm).toInt().coerceAtLeast(1)
        val chords = arrayOf(
            doubleArrayOf(220.0, 261.63, 329.63, 392.0),  // Am7
            doubleArrayOf(174.61, 220.0, 261.63, 329.63), // Fmaj7
            doubleArrayOf(196.0, 246.94, 293.66, 392.0),  // G6
            doubleArrayOf(164.81, 196.0, 246.94, 329.63), // Em7
        )

        var noiseState = 123456789
        for (i in 0 until totalSamples) {
            val t = i.toDouble() / sampleRate
            val chordIdx = (i / (beatSamples * 2)) % chords.size
            val chord = chords[chordIdx]
            val localPos = (i % (beatSamples * 2)).toDouble() / (beatSamples * 2)
            val env = sin(PI * localPos).coerceAtLeast(0.0) * 0.45 + 0.25

            var sample = 0.0
            for (freq in chord) {
                sample += sin(2.0 * PI * freq * t) * 0.14
                sample += sin(2.0 * PI * freq * 2.0 * t) * 0.03
            }
            sample *= env

            val beatInBar = (i / beatSamples) % 4
            val posInBeat = (i % beatSamples).toDouble() / sampleRate
            if (beatInBar == 0 || beatInBar == 2) {
                val kickFreq = 52.0 + 75.0 * exp(-posInBeat * 22.0)
                sample += sin(2.0 * PI * kickFreq * posInBeat) * exp(-posInBeat * 9.0) * 0.42
            }

            noiseState = noiseState * 1664525 + 1013904223
            val white = (noiseState shr 16) / 32768.0
            if (beatInBar == 1 || beatInBar == 3) {
                sample += white * exp(-posInBeat * 28.0) * 0.11
            }
            sample += white * 0.007
            mix[i] = sample
        }

        val mastered = finalizeMix(mix, reverbWet = 0.22)
        return ProceduralAudioResult(
            wavBytes = wrapPcmAsWav(mastered),
            title = "Loop Lo-Fi Procedural",
            description = "Base lo-fi sintetizada localmente (${durationSec}s, ${bpm.toInt()} BPM, com reverb) para: ${prompt.take(70)}",
            durationSec = durationSec,
        )
    }

    private fun synthesizeSynthwaveLoop(prompt: String, durationSec: Int, bpm: Double): ProceduralAudioResult {
        val totalSamples = sampleRate * durationSec
        val mix = DoubleArray(totalSamples)
        val sixteenthSamples = (sampleRate * 60.0 / (bpm * 4.0)).toInt().coerceAtLeast(1)
        val beatSamples = sixteenthSamples * 4
        val bassRoots = doubleArrayOf(55.0, 43.65, 49.0, 41.20) // A1, F1, G1, E1
        val arpOffsets = doubleArrayOf(2.0, 3.0, 4.0, 3.0, 5.0, 4.0, 3.0, 2.0)

        for (i in 0 until totalSamples) {
            val t = i.toDouble() / sampleRate
            val barIdx = (i / (beatSamples * 4)) % bassRoots.size
            val root = bassRoots[barIdx]
            val step = (i / sixteenthSamples) % arpOffsets.size
            val posInStep = (i % sixteenthSamples).toDouble() / sixteenthSamples

            // Punchy pulsing synth bass
            val bassEnv = exp(-posInStep * 2.2)
            val bassWave = ((t * root) % 1.0) * 2.0 - 1.0 // sawtooth
            val sidechain = 0.45 + 0.55 * ((i % beatSamples).toDouble() / beatSamples)
            var sample = bassWave * 0.24 * bassEnv * sidechain

            // Neon lead arpeggio
            val arpFreq = root * 2.0 * arpOffsets[step]
            sample += sin(2.0 * PI * arpFreq * t) * 0.14 * exp(-posInStep * 2.8)
            sample += sin(2.0 * PI * arpFreq * 1.5 * t) * 0.05 * exp(-posInStep * 3.5)

            // Kick on every beat
            val posInBeat = (i % beatSamples).toDouble() / sampleRate
            val kickFreq = 48.0 + 95.0 * exp(-posInBeat * 24.0)
            sample += sin(2.0 * PI * kickFreq * posInBeat) * exp(-posInBeat * 10.0) * 0.45
            mix[i] = sample
        }

        val mastered = finalizeMix(mix, reverbWet = 0.28)
        return ProceduralAudioResult(
            wavBytes = wrapPcmAsWav(mastered),
            title = "Trilha Synthwave Neon",
            description = "Arpejo synthwave retrô-futurista (${durationSec}s, ${bpm.toInt()} BPM) para: ${prompt.take(70)}",
            durationSec = durationSec,
        )
    }

    private fun synthesizeCinematicPad(prompt: String, durationSec: Int): ProceduralAudioResult {
        val totalSamples = sampleRate * durationSec
        val mix = DoubleArray(totalSamples)
        val chord1 = doubleArrayOf(110.0, 164.81, 220.0, 261.63, 329.63) // Am add
        val chord2 = doubleArrayOf(98.0, 146.83, 196.0, 246.94, 293.66)  // G
        val halfSamples = totalSamples / 2

        for (i in 0 until totalSamples) {
            val t = i.toDouble() / sampleRate
            val blend = ((i - halfSamples * 0.85) / (halfSamples * 0.30)).coerceIn(0.0, 1.0)
            val swell = sin(PI * (i.toDouble() / totalSamples)).coerceAtLeast(0.0)

            var s1 = 0.0
            var s2 = 0.0
            chord1.forEachIndexed { idx, f ->
                val vib = 1.0 + 0.0025 * sin(2.0 * PI * (4.2 + idx * 0.3) * t)
                s1 += (sin(2.0 * PI * f * vib * t) + 0.3 * sin(4.0 * PI * f * vib * t)) * (0.14 / (idx * 0.2 + 1.0))
            }
            chord2.forEachIndexed { idx, f ->
                val vib = 1.0 + 0.0025 * sin(2.0 * PI * (4.0 + idx * 0.3) * t)
                s2 += (sin(2.0 * PI * f * vib * t) + 0.3 * sin(4.0 * PI * f * vib * t)) * (0.14 / (idx * 0.2 + 1.0))
            }
            mix[i] = (s1 * (1.0 - blend) + s2 * blend) * (0.35 + 0.65 * swell)
        }

        val mastered = finalizeMix(mix, reverbWet = 0.36)
        return ProceduralAudioResult(
            wavBytes = wrapPcmAsWav(mastered),
            title = "Cordas Cinematográficas",
            description = "Pad orquestral com vibrato e reverb (${durationSec}s) para: ${prompt.take(70)}",
            durationSec = durationSec,
        )
    }

    private fun synthesizeAmbientPad(prompt: String, durationSec: Int): ProceduralAudioResult {
        val totalSamples = sampleRate * durationSec
        val mix = DoubleArray(totalSamples)
        val freqs = doubleArrayOf(130.81, 196.0, 246.94, 329.63)

        for (i in 0 until totalSamples) {
            val t = i.toDouble() / sampleRate
            val lfo = 0.72 + 0.28 * sin(2.0 * PI * 0.18 * t)

            var sample = 0.0
            freqs.forEachIndexed { idx, f ->
                val detune = 1.0 + 0.004 * sin(2.0 * PI * (0.11 + idx * 0.04) * t)
                sample += sin(2.0 * PI * f * detune * t) * (0.20 / (idx * 0.25 + 1.0))
            }
            mix[i] = sample * lfo
        }

        val mastered = finalizeMix(mix, reverbWet = 0.38)
        return ProceduralAudioResult(
            wavBytes = wrapPcmAsWav(mastered),
            title = "Trilha Ambiente Procedural",
            description = "Pad atmosférico calmo sintetizado localmente (${durationSec}s) para: ${prompt.take(70)}",
            durationSec = durationSec,
        )
    }

    private fun synthesizeChiptuneLoop(prompt: String, durationSec: Int, bpmScale: Double): ProceduralAudioResult {
        val totalSamples = sampleRate * durationSec
        val mix = DoubleArray(totalSamples)
        val melody = doubleArrayOf(523.25, 659.25, 783.99, 659.25, 587.33, 698.46, 880.0, 783.99)
        val stepSamples = ((sampleRate * 0.18) / bpmScale).toInt().coerceAtLeast(1)

        for (i in 0 until totalSamples) {
            val t = i.toDouble() / sampleRate
            val step = (i / stepSamples) % melody.size
            val pos = (i % stepSamples).toDouble() / stepSamples
            val freq = melody[step]
            val square = if (sin(2.0 * PI * freq * t) >= 0.0) 0.34 else -0.34
            val bass = if (sin(2.0 * PI * (freq * 0.25) * t) >= 0.0) 0.20 else -0.20
            mix[i] = (square * 0.7 + bass * 0.3) * exp(-pos * 3.5)
        }

        val mastered = finalizeMix(mix, reverbWet = 0.12)
        return ProceduralAudioResult(
            wavBytes = wrapPcmAsWav(mastered),
            title = "Loop Chiptune 8-bit",
            description = "Trilha retrô sintetizada localmente (${durationSec}s) para: ${prompt.take(70)}",
            durationSec = durationSec,
        )
    }

    private fun synthesizeSfx(prompt: String, lower: String): ProceduralAudioResult {
        val durationSec = 2
        val totalSamples = sampleRate * durationSec
        val mix = DoubleArray(totalSamples)
        val isLaser = lower.contains("laser")
        val isAlert = lower.contains("alerta") || lower.contains("alarme")

        for (i in 0 until totalSamples) {
            val t = i.toDouble() / sampleRate
            mix[i] = when {
                isLaser -> {
                    val f = 1400.0 * exp(-t * 4.5) + 120.0
                    sin(2.0 * PI * f * t) * exp(-t * 2.8) * 0.72
                }
                isAlert -> {
                    val f = if ((t * 4).toInt() % 2 == 0) 880.0 else 660.0
                    sin(2.0 * PI * f * t) * exp(-t * 0.8) * 0.56
                }
                else -> {
                    val note1 = sin(2.0 * PI * 587.33 * t) * exp(-t * 2.5) * 0.45
                    val note2 = if (t > 0.14) sin(2.0 * PI * 880.0 * (t - 0.14)) * exp(-(t - 0.14) * 2.1) * 0.45 else 0.0
                    note1 + note2
                }
            }
        }

        val mastered = finalizeMix(mix, reverbWet = 0.18)
        return ProceduralAudioResult(
            wavBytes = wrapPcmAsWav(mastered),
            title = "Efeito Sonoro Procedural",
            description = "SFX sintetizado localmente (${durationSec}s) para: ${prompt.take(70)}",
            durationSec = durationSec,
        )
    }

    private fun finalizeMix(input: DoubleArray, reverbWet: Double): ShortArray {
        val out = ShortArray(input.size)
        val delay1 = (sampleRate * 0.097).toInt()
        val delay2 = (sampleRate * 0.149).toInt()
        val buf1 = DoubleArray(delay1)
        val buf2 = DoubleArray(delay2)
        val fadeSamples = (sampleRate * 0.08).toInt().coerceAtMost(input.size / 6)

        for (i in input.indices) {
            val idx1 = i % delay1
            val idx2 = i % delay2
            val wet = (buf1[idx1] + buf2[idx2]) * 0.5
            buf1[idx1] = input[i] + buf1[idx1] * 0.36
            buf2[idx2] = input[i] + buf2[idx2] * 0.31

            var sample = input[i] * (1.0 - reverbWet * 0.4) + wet * reverbWet
            val fadeIn = if (i < fadeSamples) i.toDouble() / fadeSamples else 1.0
            val fadeOut = if (i > input.size - fadeSamples) (input.size - i).toDouble() / fadeSamples else 1.0
            sample *= fadeIn * fadeOut

            // Soft tanh limiter avoids harsh digital clipping
            val limited = tanh(sample * 1.15) * 0.94
            out[i] = (limited.coerceIn(-0.98, 0.98) * Short.MAX_VALUE).toInt().toShort()
        }
        return out
    }

    private fun wrapPcmAsWav(pcm: ShortArray): ByteArray {
        val dataSize = pcm.size * 2
        val out = ByteArrayOutputStream(44 + dataSize)
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray(Charsets.US_ASCII))
        header.putInt(36 + dataSize)
        header.put("WAVE".toByteArray(Charsets.US_ASCII))
        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putInt(16)
        header.putShort(1)
        header.putShort(1)
        header.putInt(sampleRate)
        header.putInt(sampleRate * 2)
        header.putShort(2)
        header.putShort(16)
        header.put("data".toByteArray(Charsets.US_ASCII))
        header.putInt(dataSize)
        out.write(header.array())

        val dataBuf = ByteBuffer.allocate(dataSize).order(ByteOrder.LITTLE_ENDIAN)
        for (s in pcm) dataBuf.putShort(s)
        out.write(dataBuf.array())
        return out.toByteArray()
    }

    private fun containsAny(text: String, vararg terms: String): Boolean =
        terms.any { text.contains(it) }
}
