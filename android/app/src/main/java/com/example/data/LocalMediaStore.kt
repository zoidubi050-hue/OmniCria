package com.example.data

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

private const val TAG = "LocalMediaStore"
private const val ARTIFACTS_DIR = "artifacts"
private const val SHARED_DIR = "shared"
private const val MAX_INLINE_IMAGE_DIM = 1280

class LocalMediaStore(private val context: Context) {

    private val artifactsDir: File
        get() = File(context.filesDir, ARTIFACTS_DIR).apply { if (!exists()) mkdirs() }

    private val sharedDir: File
        get() = File(context.cacheDir, SHARED_DIR).apply { if (!exists()) mkdirs() }

    /**
     * Copies and downscales a picked Photo Picker image into private app storage
     * so payloads sent to Gemini stay crisp yet comfortably under the 20MB limit.
     */
    suspend fun saveUserAttachment(uri: Uri): String? = withContext(Dispatchers.IO) {
        try {
            val bitmap = decodeScaledBitmap(uri) ?: return@withContext null
            val outFile = File(artifactsDir, "att_${UUID.randomUUID()}.jpg")
            try {
                FileOutputStream(outFile).use { fos ->
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 88, fos)
                }
            } finally {
                if (!bitmap.isRecycled) bitmap.recycle()
            }
            outFile.absolutePath
        } catch (e: Exception) {
            Log.e(TAG, "Failed to save user attachment", e)
            null
        }
    }

    suspend fun loadBitmap(path: String): Bitmap? = withContext(Dispatchers.IO) {
        decodeSampledFile(path, maxDim = 2048)
    }

    suspend fun saveGeneratedImage(bitmap: Bitmap): String = withContext(Dispatchers.IO) {
        val outFile = File(artifactsDir, "img_${UUID.randomUUID()}.png")
        val softwareBitmap = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O &&
            bitmap.config == Bitmap.Config.HARDWARE
        ) {
            bitmap.copy(Bitmap.Config.ARGB_8888, false)
                ?: throw IllegalStateException("Falha ao converter a imagem gerada para salvamento.")
        } else {
            bitmap
        }
        try {
            FileOutputStream(outFile).use { fos ->
                val ok = softwareBitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
                if (!ok) {
                    throw IllegalStateException("Falha ao gravar a imagem gerada em disco.")
                }
                fos.flush()
            }
            outFile.absolutePath
        } catch (e: Exception) {
            if (outFile.exists()) outFile.delete()
            throw e
        } finally {
            if (softwareBitmap !== bitmap && !softwareBitmap.isRecycled) {
                softwareBitmap.recycle()
            }
        }
    }

    /**
     * Saves synthesized audio bytes to private storage.
     * If Gemini TTS returns raw PCM (e.g., audio/L16 or audio/pcm), wraps it in a standard WAV header.
     */
    suspend fun saveGeneratedAudio(bytes: ByteArray, mimeType: String): String = withContext(Dispatchers.IO) {
        val normalized = mimeType.lowercase()
        val isWavContainer = bytes.size >= 12 &&
            String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF" &&
            String(bytes, 8, 4, Charsets.US_ASCII) == "WAVE"
        val isMp3 = normalized.contains("mpeg") || normalized.contains("mp3")
        val isOgg = normalized.contains("ogg")

        val (finalBytes, ext) = when {
            isWavContainer -> bytes to "wav"
            isMp3 -> bytes to "mp3"
            isOgg -> bytes to "ogg"
            normalized.contains("wav") -> bytes to "wav"
            else -> {
                val sampleRate = parseSampleRate(normalized) ?: 24000
                wrapPcm16MonoAsWav(bytes, sampleRate) to "wav"
            }
        }

        val outFile = File(artifactsDir, "aud_${UUID.randomUUID()}.$ext")
        FileOutputStream(outFile).use { it.write(finalBytes) }
        outFile.absolutePath
    }

    suspend fun writeTempHtmlForShare(title: String, htmlContent: String): File = withContext(Dispatchers.IO) {
        val safeName = title
            .lowercase()
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
            .take(36)
            .ifEmpty { "omnicria_criacao" }
        val file = File(sharedDir, "${safeName}.html")
        file.writeText(htmlContent, Charsets.UTF_8)
        file
    }

    fun buildShareIntent(file: File, mimeType: String, title: String): Intent {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file,
        )
        return Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    suspend fun deleteFileQuietly(path: String?) = withContext(Dispatchers.IO) {
        if (path.isNullOrBlank()) return@withContext
        try {
            val file = File(path)
            if (file.exists()) file.delete()
        } catch (e: Exception) {
            Log.w(TAG, "Unable to delete file $path", e)
        }
    }

    private fun decodeScaledBitmap(uri: Uri): Bitmap? {
        val maxBytes = MAX_SINGLE_INLINE_BYTES.toInt()
        val rawBytes = context.contentResolver.openInputStream(uri)?.use { input ->
            val buffer = ByteArrayOutputStream()
            val chunk = ByteArray(16 * 1024)
            var total = 0
            while (total < maxBytes) {
                val read = input.read(chunk, 0, minOf(chunk.size, maxBytes - total))
                if (read <= 0) break
                buffer.write(chunk, 0, read)
                total += read
            }
            if (total >= maxBytes && input.read() != -1) return@use null
            buffer.toByteArray()
        } ?: return null

        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, boundsOpts)
        val maxSide = maxOf(boundsOpts.outWidth, boundsOpts.outHeight)
        if (maxSide <= 0) return null
        var sampleSize = 1
        while (maxSide / sampleSize > MAX_INLINE_IMAGE_DIM) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        return BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts)
    }

    private fun parseSampleRate(mimeType: String): Int? {
        val match = Regex("rate=(\\d+)").find(mimeType)
        return match?.groupValues?.getOrNull(1)?.toIntOrNull()?.coerceIn(8000, 96000)
    }

    private fun wrapPcm16MonoAsWav(pcmData: ByteArray, sampleRate: Int): ByteArray {
        val channels = 1
        val bitsPerSample = 16
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = channels * bitsPerSample / 8
        val dataSize = pcmData.size
        val chunkSize = 36 + dataSize

        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(chunkSize)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(1.toShort()) // PCM
            putShort(channels.toShort())
            putInt(sampleRate)
            putInt(byteRate)
            putShort(blockAlign.toShort())
            putShort(bitsPerSample.toShort())
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataSize)
        }.array()

        return header + pcmData
    }

    companion object {
        fun decodeSampledFile(path: String, maxDim: Int = 1024): Bitmap? {
            if (path.isBlank()) return null
            val safeMaxDim = maxDim.coerceAtLeast(1)
            return try {
                val file = File(path)
                if (!file.exists() || !file.isFile) return null
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, bounds)
                val maxSide = maxOf(bounds.outWidth, bounds.outHeight)
                if (maxSide <= 0) return null
                var sampleSize = 1
                while (maxSide / sampleSize > safeMaxDim) {
                    sampleSize *= 2
                }
                BitmapFactory.decodeFile(
                    file.absolutePath,
                    BitmapFactory.Options().apply { inSampleSize = sampleSize },
                )
            } catch (e: OutOfMemoryError) {
                Log.e(TAG, "OOM decoding bitmap file $path", e)
                null
            } catch (e: Exception) {
                Log.e(TAG, "Failed to decode bitmap file $path", e)
                null
            }
        }

        fun decodeSampledBytes(bytes: ByteArray, maxDim: Int = 1600): Bitmap? {
            if (bytes.isEmpty()) return null
            val safeMaxDim = maxDim.coerceAtLeast(1)
            return try {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                val maxSide = maxOf(bounds.outWidth, bounds.outHeight)
                if (maxSide <= 0) return null
                var sampleSize = 1
                while (maxSide / sampleSize > safeMaxDim) {
                    sampleSize *= 2
                }
                BitmapFactory.decodeByteArray(
                    bytes,
                    0,
                    bytes.size,
                    BitmapFactory.Options().apply { inSampleSize = sampleSize },
                )
            } catch (e: OutOfMemoryError) {
                Log.e(TAG, "OOM decoding bitmap bytes (${bytes.size})", e)
                null
            } catch (e: Exception) {
                Log.e(TAG, "Failed to decode bitmap bytes (${bytes.size})", e)
                null
            }
        }
    }
}
