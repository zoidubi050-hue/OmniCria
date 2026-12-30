package com.example.data

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipInputStream

private const val TAG = "LargeFileStore"

/**
 * Exact 512 MB limit (536.870.912 bytes) validated via SAF metadata.
 * Large files are streamed in bounded windows so reading, searching, viewing,
 * and editing never cause OutOfMemoryError on mobile devices.
 */
const val MAX_ATTACHMENT_BYTES: Long = 512L * 1024L * 1024L // 512 MB

/**
 * Safe inline payload cap for Firebase AI Logic / Gemini requests (keeps total < 20 MB to avoid HTTP 413).
 */
const val MAX_SINGLE_INLINE_BYTES: Long = 15L * 1024L * 1024L // 15 MB
const val MAX_TOTAL_INLINE_BYTES: Long = 18L * 1024L * 1024L // 18 MB
const val MAX_ATTACHMENTS_PER_MESSAGE: Int = 40
private const val MAX_IMAGE_DIM = 1600
private const val MAX_BATCH_IMAGE_DIM = 1024
private const val MAX_FULL_INLINE_IMAGES = 8
private const val MAX_TOTAL_FILES_TEXT_CHARS = 160_000

// Expanded text & archive caps for greater freedom reading files
const val TEXT_FULL_MAX_BYTES: Long = 512L * 1024L // 512 KB read completely into AI context
const val DEFAULT_WINDOW_BYTES: Int = 64 * 1024 // 64 KB per viewer/editor window
const val DEFAULT_HEX_WINDOW_BYTES: Int = 4 * 1024 // 4 KB per hex page
private const val HEAD_SAMPLE_BYTES = 64 * 1024
private const val QUARTER_SAMPLE_BYTES = 16 * 1024
private const val MID_SAMPLE_BYTES = 24 * 1024
private const val TAIL_SAMPLE_BYTES = 32 * 1024
private const val MAX_AI_SEARCH_SCAN_BYTES = 64L * 1024L * 1024L // 64 MB keyword scan for AI context
private const val MAX_ZIP_ENTRIES_AI = 300
private const val MAX_ZIP_ENTRIES_UI = 600
private const val MAX_ZIP_ENTRY_READ_BYTES = 256 * 1024
private const val HEADER_HASH_MAX_BYTES = 4 * 1024 * 1024
private const val STREAM_COPY_BUFFER_BYTES = 64 * 1024
private const val MAX_EDIT_INLINE_WRITE_BYTES = 8L * 1024L * 1024L

object AttachmentMode {
    const val IMAGE = "IMAGE"           // Decoded Bitmap sent visually
    const val INLINE_MEDIA = "INLINE"   // PDF / audio / video <= 15 MB sent natively
    const val TEXT_FULL = "TEXT_FULL"   // Text/code up to 512 KB read completely
    const val TEXT_STREAM = "STREAM"    // Large text/log/CSV/code up to 512 MB via streaming windows
    const val ARCHIVE = "ARCHIVE"       // ZIP/APK/JAR/DOCX/etc. entry browser & text reader
    const val METADATA = "METADATA"     // Binary/media > 15 MB (metadata + hex viewer + optional copy)
}

data class AttachmentRecord(
    val id: String = UUID.randomUUID().toString(),
    val uriString: String,
    val localThumbPath: String? = null,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val mode: String,
    val strategyNote: String,
    val canWrite: Boolean = false,
) {
    val sizeFormatted: String get() = formatFileSize(sizeBytes)
    val isImage: Boolean get() = mode == AttachmentMode.IMAGE || mimeType.startsWith("image/", ignoreCase = true)
    val isText: Boolean get() = mode == AttachmentMode.TEXT_FULL || mode == AttachmentMode.TEXT_STREAM
    val isArchive: Boolean get() = mode == AttachmentMode.ARCHIVE

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("uri", uriString)
        .put("thumb", localThumbPath ?: JSONObject.NULL)
        .put("name", displayName)
        .put("mime", mimeType)
        .put("size", sizeBytes)
        .put("mode", mode)
        .put("note", strategyNote)
        .put("canWrite", canWrite)

    companion object {
        fun fromJson(obj: JSONObject): AttachmentRecord? {
            val uri = obj.optString("uri", "").trim()
            if (uri.isEmpty()) return null
            val thumb = obj.optString("thumb", "").takeIf { it.isNotBlank() && it != "null" }
            return AttachmentRecord(
                id = obj.optString("id", UUID.randomUUID().toString()),
                uriString = uri,
                localThumbPath = thumb,
                displayName = obj.optString("name", "arquivo"),
                mimeType = obj.optString("mime", "application/octet-stream"),
                sizeBytes = obj.optLong("size", 0L).coerceAtLeast(0L),
                mode = obj.optString("mode", AttachmentMode.METADATA),
                strategyNote = obj.optString("note", ""),
                canWrite = obj.optBoolean("canWrite", false),
            )
        }

        fun serializeList(items: List<AttachmentRecord>): String? {
            if (items.isEmpty()) return null
            val arr = JSONArray()
            items.forEach { arr.put(it.toJson()) }
            return arr.toString()
        }

        fun deserializeList(raw: String?): List<AttachmentRecord> {
            if (raw.isNullOrBlank()) return emptyList()
            return try {
                val arr = JSONArray(raw)
                buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        fromJson(obj)?.let { add(it) }
                    }
                }
            } catch (_: Exception) {
                emptyList()
            }
        }
    }
}

sealed interface AttachFileResult {
    data class Success(val record: AttachmentRecord) : AttachFileResult
    data class Error(val message: String) : AttachFileResult
}

data class PreparedAttachment(
    val record: AttachmentRecord,
    val bitmap: Bitmap? = null,
    val inlineBytes: ByteArray? = null,
    val inlineMimeType: String? = null,
    val textContext: String = "",
)

data class FileWindow(
    val offsetBytes: Long,
    val lengthBytes: Int,
    val totalBytes: Long,
    val content: String,
    val isBinary: Boolean,
    val pageIndex: Int,
    val totalPages: Int,
    val windowSizeBytes: Int,
    val archiveEntryPath: String? = null,
) {
    val hasPrev: Boolean get() = pageIndex > 0
    val hasNext: Boolean get() = pageIndex + 1 < totalPages
    val endOffsetBytes: Long get() = (offsetBytes + lengthBytes.toLong()).coerceAtMost(totalBytes)
}

data class FileSearchMatch(
    val offsetBytes: Long,
    val pageIndex: Int,
    val lineNumber: Long,
    val snippet: String,
)

data class FileSearchResult(
    val query: String,
    val matches: List<FileSearchMatch>,
    val scannedBytes: Long,
    val totalBytes: Long,
    val reachedLimit: Boolean,
)

data class ZipEntryItem(
    val path: String,
    val sizeBytes: Long,
    val isDirectory: Boolean,
) {
    val sizeLabel: String get() = if (isDirectory) "Pasta" else if (sizeBytes >= 0L) formatFileSize(sizeBytes) else "?"
    val looksTextLike: Boolean
        get() {
            if (isDirectory) return false
            val ext = path.substringAfterLast('.', "").lowercase()
            return ext in TEXT_EXTENSIONS
        }
}

sealed interface SaveFileResult {
    data class Success(
        val updatedRecord: AttachmentRecord,
        val bytesWritten: Long,
        val message: String,
    ) : SaveFileResult

    data class ReadOnlyFallbackRequired(val reason: String) : SaveFileResult
    data class Error(val message: String) : SaveFileResult
}

fun formatFileSize(bytes: Long): String {
    if (bytes < 0L) return "Tamanho desconhecido"
    val kb = 1024.0
    val mb = kb * 1024.0
    val gb = mb * 1024.0
    val locale = Locale("pt", "BR")
    return when {
        bytes >= gb -> String.format(locale, "%.2f GB", bytes / gb)
        bytes >= mb -> String.format(locale, "%.1f MB", bytes / mb)
        bytes >= kb -> String.format(locale, "%.1f KB", bytes / kb)
        else -> "$bytes B"
    }
}

private val TEXT_EXTENSIONS = setOf(
    "txt", "md", "markdown", "csv", "tsv", "json", "jsonl", "xml", "yaml", "yml",
    "html", "htm", "css", "js", "mjs", "cjs", "ts", "jsx", "tsx", "kt", "kts", "java",
    "py", "c", "h", "cpp", "hpp", "cc", "cs", "go", "rs", "rb", "php", "sql", "sh", "bash",
    "zsh", "bat", "ps1", "ini", "cfg", "conf", "env", "log", "toml", "gradle", "properties",
    "svg", "tex", "rtf", "srt", "vtt", "diff", "patch", "swift", "dart", "r", "lua", "asm",
    "makefile", "dockerfile", "gitignore", "proguard", "pro", "manifest", "lock", "graphql",
)

private val ARCHIVE_EXTENSIONS = setOf("zip", "jar", "apk", "aab", "docx", "xlsx", "pptx", "epub", "odt")

private val INLINE_GEMINI_MIME_PREFIXES = listOf("audio/", "video/")
private val INLINE_GEMINI_EXACT_MIMES = setOf("application/pdf")

class LargeFileStore(
    private val context: Context,
    private val mediaStore: LocalMediaStore,
) {

    private val editTempDir: File
        get() = File(context.cacheDir, "file_edits").apply { mkdirs() }

    /**
     * Zero-copy attachment registration using Android Storage Access Framework.
     * Validates exact 512 MB cap and requests persistable read+write access for viewing & editing.
     */
    suspend fun registerPickedFile(
        uri: Uri,
        isFromOpenDocument: Boolean,
    ): AttachFileResult = withContext(Dispatchers.IO) {
        try {
            var hasWrite = false
            if (isFromOpenDocument) {
                hasWrite = runCatching {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                    )
                    true
                }.getOrElse {
                    runCatching {
                        context.contentResolver.takePersistableUriPermission(
                            uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION,
                        )
                    }
                    false
                }
            }

            if (!hasWrite) {
                hasWrite = isUriWritable(uri)
            }

            val meta = queryFileMetadata(uri)
                ?: return@withContext AttachFileResult.Error("Não foi possível ler os metadados deste arquivo.")

            if (meta.sizeBytes > MAX_ATTACHMENT_BYTES) {
                return@withContext AttachFileResult.Error(
                    "O arquivo \"${meta.name}\" (${formatFileSize(meta.sizeBytes)}) excede o limite de 512 MB."
                )
            }

            val ext = meta.name.substringAfterLast('.', "").lowercase()
            val mime = meta.mimeType.ifBlank { guessMimeFromExtension(ext) }
            val (mode, note) = classifyAttachment(mime, ext, meta.sizeBytes)

            var localThumb: String? = null
            if (mode == AttachmentMode.IMAGE) {
                localThumb = mediaStore.saveUserAttachment(uri)
            }

            AttachFileResult.Success(
                AttachmentRecord(
                    uriString = uri.toString(),
                    localThumbPath = localThumb,
                    displayName = meta.name,
                    mimeType = mime,
                    sizeBytes = meta.sizeBytes,
                    mode = mode,
                    strategyNote = note,
                    canWrite = hasWrite,
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: SecurityException) {
            Log.e(TAG, "Permission denied reading picked URI", e)
            AttachFileResult.Error("Sem permissão para acessar este arquivo.")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to register picked file", e)
            AttachFileResult.Error(e.localizedMessage ?: "Não foi possível anexar este arquivo.")
        }
    }

    /**
     * Streams generous, OOM-safe content from every attached file (up to 512 MB) before sending to Gemini.
     */
    suspend fun prepareForInference(
        records: List<AttachmentRecord>,
        userQuery: String,
    ): List<PreparedAttachment> = withContext(Dispatchers.IO) {
        val batchCount = records.size
        val dynamicImageDim = if (batchCount > 6) MAX_BATCH_IMAGE_DIM else MAX_IMAGE_DIM
        val perTextFileCharCap = when {
            batchCount >= 20 -> 5_000
            batchCount >= 10 -> 12_000
            batchCount >= 5 -> 30_000
            else -> 120_000
        }
        var remainingInlineBudget = MAX_TOTAL_INLINE_BYTES
        var remainingTextCharsBudget = MAX_TOTAL_FILES_TEXT_CHARS
        var decodedImagesCount = 0

        records.map { record ->
            try {
                val uri = Uri.parse(record.uriString)
                when (record.mode) {
                    AttachmentMode.IMAGE -> {
                        if (decodedImagesCount >= MAX_FULL_INLINE_IMAGES) {
                            PreparedAttachment(
                                record = record,
                                textContext = "Arquivo de imagem adicional: \"${record.displayName}\" (${record.sizeFormatted}, ${record.mimeType}). " +
                                    "Incluída apenas por metadados porque o limite visual simultâneo por turno ($MAX_FULL_INLINE_IMAGES imagens) foi atingido.",
                            )
                        } else {
                            val bmp = record.localThumbPath?.let { mediaStore.loadBitmap(it) }
                                ?: decodeScaledBitmapFromUri(uri, dynamicImageDim)
                            if (bmp != null) {
                                decodedImagesCount++
                                PreparedAttachment(
                                    record = record,
                                    bitmap = bmp,
                                    textContext = "Arquivo de imagem: \"${record.displayName}\" (${record.sizeFormatted}, ${record.mimeType}). Enviada visualmente.",
                                )
                            } else {
                                buildMetadataOnlyAttachment(record, uri, "Imagem não pôde ser decodificada; apenas metadados disponíveis.")
                            }
                        }
                    }

                    AttachmentMode.INLINE_MEDIA -> {
                        if (record.sizeBytes in 1L..remainingInlineBudget &&
                            record.sizeBytes <= MAX_SINGLE_INLINE_BYTES
                        ) {
                            val bytes = readBoundedBytes(uri, MAX_SINGLE_INLINE_BYTES.toInt())
                            if (bytes != null) {
                                remainingInlineBudget -= bytes.size.toLong()
                                PreparedAttachment(
                                    record = record,
                                    inlineBytes = bytes,
                                    inlineMimeType = record.mimeType,
                                    textContext = "Arquivo multimídia enviado integralmente (${record.sizeFormatted}, ${record.mimeType}): \"${record.displayName}\".",
                                )
                            } else {
                                buildMetadataOnlyAttachment(record, uri, "Não foi possível ler os bytes do arquivo.")
                            }
                        } else {
                            buildMetadataOnlyAttachment(
                                record,
                                uri,
                                "Excede o limite inline por requisição (${formatFileSize(remainingInlineBudget)} restantes). O usuário pode inspecionar qualquer trecho no modo Hex do visualizador.",
                            )
                        }
                    }

                    AttachmentMode.TEXT_FULL -> {
                        if (remainingTextCharsBudget <= 1000) {
                            PreparedAttachment(
                                record = record,
                                textContext = "Arquivo de texto/código resumido: \"${record.displayName}\" (${record.sizeFormatted}, ${record.mimeType}). Limite agregado de texto do turno atingido.",
                            )
                        } else {
                            val bytes = readBoundedBytes(uri, TEXT_FULL_MAX_BYTES.toInt() + 1024)
                            val rawText = bytes?.toString(Charsets.UTF_8).orEmpty()
                            val allowed = minOf(perTextFileCharCap, remainingTextCharsBudget)
                            val clipped = rawText.length > allowed
                            val body = if (clipped) rawText.take(allowed) + "\n… [truncado no lote para caber com os outros arquivos]" else rawText
                            remainingTextCharsBudget = (remainingTextCharsBudget - body.length).coerceAtLeast(0)
                            val statusLabel = if (clipped) "trecho principal lido (${body.length} caracteres)" else "lido INTEGRALMENTE"
                            PreparedAttachment(
                                record = record,
                                textContext = buildString {
                                    appendLine("Arquivo de texto/código: \"${record.displayName}\" (${record.sizeFormatted}, ${record.mimeType}, ${if (record.canWrite) "editável" else "somente leitura"}) — $statusLabel:")
                                    appendLine("```")
                                    appendLine(body)
                                    append("```")
                                },
                            )
                        }
                    }

                    AttachmentMode.TEXT_STREAM -> {
                        if (remainingTextCharsBudget <= 1000) {
                            PreparedAttachment(
                                record = record,
                                textContext = "Arquivo grande resumido: \"${record.displayName}\" (${record.sizeFormatted}, ${record.mimeType}). Limite agregado de texto do turno atingido.",
                            )
                        } else {
                            val sampledRaw = streamSampleTextFile(uri, record, userQuery)
                            val allowed = minOf(perTextFileCharCap, remainingTextCharsBudget)
                            val sampled = if (sampledRaw.length > allowed) sampledRaw.take(allowed) + "\n… [amostra limitada para o lote]" else sampledRaw
                            remainingTextCharsBudget = (remainingTextCharsBudget - sampled.length).coerceAtLeast(0)
                            PreparedAttachment(record = record, textContext = sampled)
                        }
                    }

                    AttachmentMode.ARCHIVE -> {
                        val listingRaw = inspectZipDirectoryForAi(uri, record)
                        val allowed = minOf(perTextFileCharCap, remainingTextCharsBudget.coerceAtLeast(1200))
                        val listing = if (listingRaw.length > allowed) listingRaw.take(allowed) + "\n… [listagem reduzida]" else listingRaw
                        remainingTextCharsBudget = (remainingTextCharsBudget - listing.length).coerceAtLeast(0)
                        PreparedAttachment(record = record, textContext = listing)
                    }

                    else -> {
                        buildMetadataOnlyAttachment(record, uri, record.strategyNote)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SecurityException) {
                Log.w(TAG, "Lost URI access for ${record.displayName}", e)
                PreparedAttachment(
                    record = record,
                    textContext = "Arquivo \"${record.displayName}\" (${record.sizeFormatted}): permissão de leitura expirada no sistema.",
                )
            } catch (e: Exception) {
                Log.w(TAG, "Error preparing attachment ${record.displayName}", e)
                PreparedAttachment(
                    record = record,
                    textContext = "Arquivo \"${record.displayName}\" (${record.sizeFormatted}): falha ao ler (${e.localizedMessage ?: "erro desconhecido"}).",
                )
            }
        }
    }

    /**
     * Reads any 64 KB (configurable) window of a file up to 512 MB with UTF-8 boundary safety.
     */
    suspend fun readFileWindow(
        record: AttachmentRecord,
        pageIndex: Int,
        windowSizeBytes: Int = DEFAULT_WINDOW_BYTES,
    ): FileWindow = withContext(Dispatchers.IO) {
        val uri = Uri.parse(record.uriString)
        val total = maxOf(record.sizeBytes, queryFileMetadata(uri)?.sizeBytes ?: record.sizeBytes)
        val safeWindow = windowSizeBytes.coerceIn(1024, 256 * 1024)
        val totalPages = if (total <= 0L) 1 else ((total + safeWindow - 1L) / safeWindow).toInt().coerceAtLeast(1)
        val clampedPage = pageIndex.coerceIn(0, totalPages - 1)
        val offset = clampedPage.toLong() * safeWindow.toLong()

        val rawBytes = readRangeBytes(uri, offset, safeWindow)
        val looksBinary = detectBinary(rawBytes)
        val decoded = if (looksBinary) {
            formatHexDump(rawBytes, offset)
        } else {
            decodeUtf8SafeWindow(rawBytes, isStart = offset == 0L, isEnd = offset + rawBytes.size >= total)
        }

        FileWindow(
            offsetBytes = offset,
            lengthBytes = rawBytes.size,
            totalBytes = total,
            content = decoded,
            isBinary = looksBinary,
            pageIndex = clampedPage,
            totalPages = totalPages,
            windowSizeBytes = safeWindow,
        )
    }

    /**
     * Reads a formatted hexadecimal + ASCII view of any byte window (for ANY file up to 512 MB).
     */
    suspend fun readBinaryHexWindow(
        record: AttachmentRecord,
        pageIndex: Int,
        windowSizeBytes: Int = DEFAULT_HEX_WINDOW_BYTES,
    ): FileWindow = withContext(Dispatchers.IO) {
        val uri = Uri.parse(record.uriString)
        val total = maxOf(record.sizeBytes, queryFileMetadata(uri)?.sizeBytes ?: record.sizeBytes)
        val safeWindow = windowSizeBytes.coerceIn(512, 16 * 1024)
        val totalPages = if (total <= 0L) 1 else ((total + safeWindow - 1L) / safeWindow).toInt().coerceAtLeast(1)
        val clampedPage = pageIndex.coerceIn(0, totalPages - 1)
        val offset = clampedPage.toLong() * safeWindow.toLong()

        val rawBytes = readRangeBytes(uri, offset, safeWindow)
        FileWindow(
            offsetBytes = offset,
            lengthBytes = rawBytes.size,
            totalBytes = total,
            content = if (rawBytes.isEmpty()) "(Arquivo vazio ou sem dados neste intervalo)" else formatHexDump(rawBytes, offset),
            isBinary = true,
            pageIndex = clampedPage,
            totalPages = totalPages,
            windowSizeBytes = safeWindow,
        )
    }

    /**
     * Streams through up to the entire 512 MB file searching for case-insensitive text matches,
     * returning byte offsets & page indexes so the viewer can jump directly to any occurrence.
     */
    suspend fun searchInFile(
        record: AttachmentRecord,
        query: String,
        windowSizeBytes: Int = DEFAULT_WINDOW_BYTES,
        maxMatches: Int = 80,
        scanCapBytes: Long = MAX_ATTACHMENT_BYTES,
    ): FileSearchResult = withContext(Dispatchers.IO) {
        val needle = query.trim()
        if (needle.isEmpty()) {
            return@withContext FileSearchResult(needle, emptyList(), 0L, record.sizeBytes, false)
        }
        val uri = Uri.parse(record.uriString)
        val lowerNeedle = needle.lowercase()
        val matches = mutableListOf<FileSearchMatch>()
        var scanned = 0L
        var lineNumber = 1L
        val lineBuf = StringBuilder()
        var lineStartOffset = 0L
        var reachedLimit = false

        context.contentResolver.openInputStream(uri)?.use { raw ->
            val buf = ByteArray(STREAM_COPY_BUFFER_BYTES)
            while (scanned < scanCapBytes && matches.size < maxMatches) {
                currentCoroutineContext().ensureActive()
                val toRead = minOf(buf.size.toLong(), scanCapBytes - scanned).toInt()
                val n = raw.read(buf, 0, toRead)
                if (n <= 0) break
                val chunkStartOffset = scanned
                scanned += n.toLong()

                val chunkText = String(buf, 0, n, Charsets.ISO_8859_1)
                var i = 0
                while (i < chunkText.length) {
                    val ch = chunkText[i]
                    if (ch == '\n' || lineBuf.length >= 2048) {
                        val lineStr = lineBuf.toString()
                        val hitIdx = lineStr.lowercase().indexOf(lowerNeedle)
                        if (hitIdx >= 0) {
                            val matchOffset = lineStartOffset + hitIdx.toLong()
                            val snippetStart = (hitIdx - 48).coerceAtLeast(0)
                            val snippetEnd = (hitIdx + needle.length + 80).coerceAtMost(lineStr.length)
                            val cleanSnippet = lineStr.substring(snippetStart, snippetEnd)
                                .replace('\r', ' ')
                                .replace('\t', ' ')
                            matches.add(
                                FileSearchMatch(
                                    offsetBytes = matchOffset,
                                    pageIndex = (matchOffset / windowSizeBytes.toLong()).toInt().coerceAtLeast(0),
                                    lineNumber = lineNumber,
                                    snippet = cleanSnippet,
                                )
                            )
                            if (matches.size >= maxMatches) {
                                reachedLimit = true
                                break
                            }
                        }
                        lineBuf.setLength(0)
                        lineNumber++
                        lineStartOffset = chunkStartOffset + i.toLong() + 1L
                    } else {
                        lineBuf.append(ch)
                    }
                    i++
                }
            }
            if (!reachedLimit && matches.size < maxMatches && lineBuf.isNotEmpty()) {
                val lineStr = lineBuf.toString()
                val hitIdx = lineStr.lowercase().indexOf(lowerNeedle)
                if (hitIdx >= 0) {
                    val matchOffset = lineStartOffset + hitIdx.toLong()
                    val snippetStart = (hitIdx - 48).coerceAtLeast(0)
                    val snippetEnd = (hitIdx + needle.length + 80).coerceAtMost(lineStr.length)
                    matches.add(
                        FileSearchMatch(
                            offsetBytes = matchOffset,
                            pageIndex = (matchOffset / windowSizeBytes.toLong()).toInt().coerceAtLeast(0),
                            lineNumber = lineNumber,
                            snippet = lineStr.substring(snippetStart, snippetEnd).replace('\r', ' '),
                        )
                    )
                }
            }
        }

        FileSearchResult(
            query = needle,
            matches = matches,
            scannedBytes = scanned,
            totalBytes = maxOf(record.sizeBytes, scanned),
            reachedLimit = reachedLimit,
        )
    }

    /**
     * Edits any byte window inside a file up to 512 MB using OOM-safe atomic temp-file splicing.
     * Falls back gracefully if the SAF provider is read-only so the UI can offer "Salvar cópia".
     */
    suspend fun saveEditedWindow(
        record: AttachmentRecord,
        offsetBytes: Long,
        originalByteLength: Int,
        newText: String,
    ): SaveFileResult = withContext(Dispatchers.IO) {
        val uri = Uri.parse(record.uriString)
        val replacementBytes = newText.toByteArray(Charsets.UTF_8)
        val total = maxOf(record.sizeBytes, queryFileMetadata(uri)?.sizeBytes ?: record.sizeBytes)

        if (total + replacementBytes.size.toLong() - originalByteLength.toLong() > MAX_ATTACHMENT_BYTES) {
            return@withContext SaveFileResult.Error(
                "A edição faria o arquivo ultrapassar o limite de 512 MB."
            )
        }

        // Fast path for small/medium files edited completely
        if (offsetBytes == 0L && originalByteLength.toLong() >= total && total <= MAX_EDIT_INLINE_WRITE_BYTES) {
            return@withContext try {
                val out = context.contentResolver.openOutputStream(uri, "wt")
                    ?: return@withContext SaveFileResult.ReadOnlyFallbackRequired(
                        "Este local é somente leitura. Salve uma cópia editada."
                    )
                out.use { it.write(replacementBytes); it.flush() }
                val updated = refreshRecordMetadata(record.copy(canWrite = true), replacementBytes.size.toLong())
                SaveFileResult.Success(
                    updatedRecord = updated,
                    bytesWritten = replacementBytes.size.toLong(),
                    message = "Alterações salvas diretamente em ${updated.displayName}.",
                )
            } catch (e: SecurityException) {
                SaveFileResult.ReadOnlyFallbackRequired("Sem permissão de escrita no arquivo original. Salve uma cópia.")
            } catch (e: Exception) {
                Log.w(TAG, "Direct write failed, offering copy fallback", e)
                SaveFileResult.ReadOnlyFallbackRequired(e.localizedMessage ?: "Não foi possível sobrescrever o arquivo.")
            }
        }

        // Streaming splice via temp file (OOM-safe up to 512 MB!)
        val tempFile = File(editTempDir, "splice_${UUID.randomUUID()}.tmp")
        try {
            val newTotal = buildSplicedTempFile(
                sourceUri = uri,
                tempFile = tempFile,
                offsetBytes = offsetBytes.coerceAtLeast(0L),
                originalByteLength = originalByteLength.coerceAtLeast(0),
                replacementBytes = replacementBytes,
            )

            val out = try {
                context.contentResolver.openOutputStream(uri, "wt")
            } catch (_: Exception) {
                null
            } ?: return@withContext SaveFileResult.ReadOnlyFallbackRequired(
                "O arquivo original não permite escrita direta. Salve uma cópia editada."
            )

            out.use { dest ->
                FileInputStream(tempFile).use { src ->
                    src.copyTo(dest, STREAM_COPY_BUFFER_BYTES)
                }
                dest.flush()
            }

            val updated = refreshRecordMetadata(record.copy(canWrite = true), newTotal)
            SaveFileResult.Success(
                updatedRecord = updated,
                bytesWritten = newTotal,
                message = "Janela salva com segurança (${updated.sizeFormatted}).",
            )
        } catch (e: SecurityException) {
            SaveFileResult.ReadOnlyFallbackRequired("Sem permissão de escrita no arquivo original. Salve uma cópia.")
        } catch (e: Exception) {
            Log.e(TAG, "Streaming splice failed for ${record.displayName}", e)
            SaveFileResult.Error(e.localizedMessage ?: "Falha ao salvar alterações no arquivo.")
        } finally {
            runCatching { tempFile.delete() }
        }
    }

    /**
     * Streams a copy (with optional in-memory window edit spliced in) directly to a user-selected SAF URI.
     */
    suspend fun exportCopyToUri(
        record: AttachmentRecord,
        targetUri: Uri,
        pendingEditOffset: Long? = null,
        pendingOriginalLength: Int = 0,
        pendingNewText: String? = null,
    ): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            val sourceUri = Uri.parse(record.uriString)
            val destStream = context.contentResolver.openOutputStream(targetUri, "wt")
                ?: throw IllegalStateException("Não foi possível abrir o destino para gravação.")

            destStream.use { dest ->
                if (pendingEditOffset != null && pendingNewText != null) {
                    val replacement = pendingNewText.toByteArray(Charsets.UTF_8)
                    val written = streamSplice(
                        sourceUri = sourceUri,
                        destStream = dest,
                        offsetBytes = pendingEditOffset.coerceAtLeast(0L),
                        originalByteLength = pendingOriginalLength.coerceAtLeast(0),
                        replacementBytes = replacement,
                    )
                    dest.flush()
                    written
                } else {
                    val srcStream = context.contentResolver.openInputStream(sourceUri)
                        ?: throw IllegalStateException("Não foi possível ler o arquivo original.")
                    srcStream.use { src ->
                        val copied = copyStreamCounting(src, dest)
                        dest.flush()
                        copied
                    }
                }
            }
        }
    }

    suspend fun listZipEntries(record: AttachmentRecord): List<ZipEntryItem> = withContext(Dispatchers.IO) {
        val uri = Uri.parse(record.uriString)
        val result = mutableListOf<ZipEntryItem>()
        runCatching {
            context.contentResolver.openInputStream(uri)?.use { raw ->
                ZipInputStream(BufferedInputStream(raw, 16 * 1024)).use { zis ->
                    while (result.size < MAX_ZIP_ENTRIES_UI) {
                        currentCoroutineContext().ensureActive()
                        val entry = zis.nextEntry ?: break
                        val cleanName = sanitizeZipPath(entry.name) ?: continue
                        result.add(
                            ZipEntryItem(
                                path = cleanName,
                                sizeBytes = entry.size,
                                isDirectory = entry.isDirectory,
                            )
                        )
                        zis.closeEntry()
                    }
                }
            }
        }
        result
    }

    suspend fun readZipEntryWindow(
        record: AttachmentRecord,
        entryPath: String,
    ): FileWindow = withContext(Dispatchers.IO) {
        val uri = Uri.parse(record.uriString)
        val safeTarget = sanitizeZipPath(entryPath)
            ?: return@withContext FileWindow(0L, 0, 0L, "Caminho inválido no pacote.", false, 0, 1, DEFAULT_WINDOW_BYTES, entryPath)

        var bytes = ByteArray(0)
        var actualSize = 0L
        runCatching {
            context.contentResolver.openInputStream(uri)?.use { raw ->
                ZipInputStream(BufferedInputStream(raw, 16 * 1024)).use { zis ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val entry = zis.nextEntry ?: break
                        val clean = sanitizeZipPath(entry.name)
                        if (clean == safeTarget) {
                            actualSize = entry.size.coerceAtLeast(0L)
                            bytes = readUpTo(zis, MAX_ZIP_ENTRY_READ_BYTES)
                            zis.closeEntry()
                            break
                        }
                        zis.closeEntry()
                    }
                }
            }
        }

        val isBin = detectBinary(bytes)
        val text = if (bytes.isEmpty()) {
            "(Entrada vazia ou não legível)"
        } else if (isBin) {
            formatHexDump(bytes.copyOf(minOf(bytes.size, DEFAULT_HEX_WINDOW_BYTES)), 0L)
        } else {
            val truncatedNote = if (bytes.size >= MAX_ZIP_ENTRY_READ_BYTES) {
                "\n\n… (exibindo os primeiros ${formatFileSize(MAX_ZIP_ENTRY_READ_BYTES.toLong())})"
            } else ""
            bytes.toString(Charsets.UTF_8) + truncatedNote
        }

        FileWindow(
            offsetBytes = 0L,
            lengthBytes = bytes.size,
            totalBytes = maxOf(actualSize, bytes.size.toLong()),
            content = text,
            isBinary = isBin,
            pageIndex = 0,
            totalPages = 1,
            windowSizeBytes = MAX_ZIP_ENTRY_READ_BYTES,
            archiveEntryPath = safeTarget,
        )
    }

    suspend fun loadPreviewBitmap(record: AttachmentRecord): Bitmap? = withContext(Dispatchers.IO) {
        record.localThumbPath?.let { mediaStore.loadBitmap(it) }
            ?: runCatching { decodeScaledBitmapFromUri(Uri.parse(record.uriString)) }.getOrNull()
    }

    private fun refreshRecordMetadata(record: AttachmentRecord, newSizeBytes: Long): AttachmentRecord {
        val ext = record.displayName.substringAfterLast('.', "").lowercase()
        val (mode, note) = classifyAttachment(record.mimeType, ext, newSizeBytes)
        return record.copy(
            sizeBytes = newSizeBytes,
            mode = mode,
            strategyNote = note,
        )
    }

    private suspend fun buildSplicedTempFile(
        sourceUri: Uri,
        tempFile: File,
        offsetBytes: Long,
        originalByteLength: Int,
        replacementBytes: ByteArray,
    ): Long {
        FileOutputStream(tempFile).use { dest ->
            return streamSplice(sourceUri, dest, offsetBytes, originalByteLength, replacementBytes)
        }
    }

    private suspend fun streamSplice(
        sourceUri: Uri,
        destStream: java.io.OutputStream,
        offsetBytes: Long,
        originalByteLength: Int,
        replacementBytes: ByteArray,
    ): Long {
        var totalWritten = 0L
        val buf = ByteArray(STREAM_COPY_BUFFER_BYTES)

        context.contentResolver.openInputStream(sourceUri)?.use { src ->
            // 1. Copy prefix [0 .. offsetBytes)
            var remainingPrefix = offsetBytes
            while (remainingPrefix > 0L) {
                currentCoroutineContext().ensureActive()
                val toRead = minOf(buf.size.toLong(), remainingPrefix).toInt()
                val n = src.read(buf, 0, toRead)
                if (n <= 0) break
                destStream.write(buf, 0, n)
                totalWritten += n.toLong()
                remainingPrefix -= n.toLong()
            }

            // 2. Write replacement bytes
            destStream.write(replacementBytes)
            totalWritten += replacementBytes.size.toLong()

            // 3. Skip replaced byte span
            var toSkip = originalByteLength.toLong()
            while (toSkip > 0L) {
                currentCoroutineContext().ensureActive()
                val skipped = src.skip(toSkip)
                if (skipped > 0L) {
                    toSkip -= skipped
                } else {
                    val toRead = minOf(buf.size.toLong(), toSkip).toInt()
                    val n = src.read(buf, 0, toRead)
                    if (n <= 0) break
                    toSkip -= n.toLong()
                }
            }

            // 4. Copy suffix [offsetBytes + originalByteLength .. EOF)
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = src.read(buf)
                if (n <= 0) break
                destStream.write(buf, 0, n)
                totalWritten += n.toLong()
            }
        } ?: throw IllegalStateException("Não foi possível abrir o arquivo original para leitura.")

        return totalWritten
    }

    private suspend fun copyStreamCounting(src: InputStream, dest: java.io.OutputStream): Long {
        val buf = ByteArray(STREAM_COPY_BUFFER_BYTES)
        var total = 0L
        while (true) {
            currentCoroutineContext().ensureActive()
            val n = src.read(buf)
            if (n <= 0) break
            dest.write(buf, 0, n)
            total += n.toLong()
        }
        return total
    }

    private fun readRangeBytes(uri: Uri, offsetBytes: Long, maxBytes: Int): ByteArray {
        // Fast random-access via FileChannel when seekable
        val channelResult = runCatching {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                FileInputStream(pfd.fileDescriptor).channel.use { ch ->
                    val fileLen = ch.size()
                    if (offsetBytes >= fileLen) return@use ByteArray(0)
                    val toRead = minOf(maxBytes.toLong(), fileLen - offsetBytes).toInt()
                    val bb = ByteBuffer.allocate(toRead)
                    var readTotal = 0
                    while (readTotal < toRead) {
                        val n = ch.read(bb, offsetBytes + readTotal.toLong())
                        if (n <= 0) break
                        readTotal += n
                    }
                    if (readTotal == toRead) bb.array() else bb.array().copyOf(readTotal)
                }
            }
        }.getOrNull()

        if (channelResult != null) return channelResult

        // Fallback for non-seekable providers (stream skip)
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                var remaining = offsetBytes
                val skipBuf = ByteArray(32 * 1024)
                while (remaining > 0L) {
                    val skipped = input.skip(remaining)
                    if (skipped > 0L) {
                        remaining -= skipped
                    } else {
                        val n = input.read(skipBuf, 0, minOf(skipBuf.size.toLong(), remaining).toInt())
                        if (n <= 0) return@use ByteArray(0)
                        remaining -= n.toLong()
                    }
                }
                readUpTo(input, maxBytes)
            } ?: ByteArray(0)
        }.getOrDefault(ByteArray(0))
    }

    private fun classifyAttachment(mime: String, ext: String, sizeBytes: Long): Pair<String, String> {
        val lowerMime = mime.lowercase()
        return when {
            lowerMime.startsWith("image/") && sizeBytes <= MAX_SINGLE_INLINE_BYTES ->
                AttachmentMode.IMAGE to "Imagem otimizada"
            lowerMime.startsWith("image/") ->
                AttachmentMode.METADATA to "Visualizador + metadados"
            isTextLike(lowerMime, ext) && sizeBytes in 0L..TEXT_FULL_MAX_BYTES ->
                AttachmentMode.TEXT_FULL to "Leitura e edição completa"
            isTextLike(lowerMime, ext) ->
                AttachmentMode.TEXT_STREAM to "Leitura/edição por janelas"
            (lowerMime in INLINE_GEMINI_EXACT_MIMES || INLINE_GEMINI_MIME_PREFIXES.any { lowerMime.startsWith(it) }) &&
                sizeBytes in 1L..MAX_SINGLE_INLINE_BYTES ->
                AttachmentMode.INLINE_MEDIA to "Leitura nativa completa"
            (lowerMime in INLINE_GEMINI_EXACT_MIMES || INLINE_GEMINI_MIME_PREFIXES.any { lowerMime.startsWith(it) }) ->
                AttachmentMode.METADATA to "Metadados + modo Hex"
            ext in ARCHIVE_EXTENSIONS || lowerMime.contains("zip") ->
                AttachmentMode.ARCHIVE to "Explorador do pacote"
            else ->
                AttachmentMode.METADATA to "Visualizador Hex + metadados"
        }
    }

    private fun isTextLike(lowerMime: String, ext: String): Boolean {
        if (ext in TEXT_EXTENSIONS) return true
        return lowerMime.startsWith("text/") ||
            lowerMime.contains("json") ||
            lowerMime.contains("xml") ||
            lowerMime.contains("javascript") ||
            lowerMime.contains("ecmascript") ||
            lowerMime.contains("csv") ||
            lowerMime.contains("yaml") ||
            lowerMime.contains("sql")
    }

    private fun streamSampleTextFile(
        uri: Uri,
        record: AttachmentRecord,
        userQuery: String,
    ): String {
        val headBytes = readRangeBytes(uri, 0L, HEAD_SAMPLE_BYTES)
        val headText = headBytes.toString(Charsets.UTF_8)
        var totalLinesSampled = 0
        var avgBytesPerLine = 0.0
        val lines = headText.count { it == '\n' }
        if (lines > 0) {
            totalLinesSampled = lines
            avgBytesPerLine = headBytes.size.toDouble() / lines.toDouble()
        }

        val total = record.sizeBytes
        val q25Text = if (total > HEAD_SAMPLE_BYTES * 3L) {
            readRangeBytes(uri, total / 4L, QUARTER_SAMPLE_BYTES).toString(Charsets.UTF_8)
        } else ""
        val midText = if (total > HEAD_SAMPLE_BYTES * 2L) {
            readRangeBytes(uri, total / 2L, MID_SAMPLE_BYTES).toString(Charsets.UTF_8)
        } else ""
        val q75Text = if (total > HEAD_SAMPLE_BYTES * 3L) {
            readRangeBytes(uri, (total * 3L) / 4L, QUARTER_SAMPLE_BYTES).toString(Charsets.UTF_8)
        } else ""
        val tailText = if (total > TAIL_SAMPLE_BYTES + HEAD_SAMPLE_BYTES) {
            readRangeBytes(uri, (total - TAIL_SAMPLE_BYTES).coerceAtLeast(0L), TAIL_SAMPLE_BYTES).toString(Charsets.UTF_8)
        } else ""

        // Bounded keyword scan across up to first 64 MB for user query terms
        val queryTerms = userQuery.lowercase()
            .split(Regex("[^a-z0-9_áàâãéêíóôõúç]+"))
            .filter { it.length >= 3 }
            .distinct()
            .take(8)
        val matchedLines = mutableListOf<String>()
        var bytesScanned = 0L
        if (queryTerms.isNotEmpty()) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { raw ->
                    val reader = raw.bufferedReader(Charsets.UTF_8)
                    var lineNum = 0
                    while (bytesScanned < MAX_AI_SEARCH_SCAN_BYTES && matchedLines.size < 40) {
                        val line = reader.readLine() ?: break
                        lineNum++
                        bytesScanned += line.length.toLong() + 1L
                        val lower = line.lowercase()
                        if (queryTerms.any { it in lower }) {
                            matchedLines.add("L$lineNum: ${line.take(260)}")
                        }
                    }
                }
            }
        }

        val approxLines = if (avgBytesPerLine > 1.0 && total > 0L) {
            "~${String.format(Locale("pt", "BR"), "%,d", (total / avgBytesPerLine).toLong())} linhas estimadas"
        } else {
            "$totalLinesSampled+ linhas no início"
        }

        val pageCount = ((total + DEFAULT_WINDOW_BYTES - 1L) / DEFAULT_WINDOW_BYTES).coerceAtLeast(1L)

        return buildString {
            appendLine("Arquivo de texto/código grande (limite 512 MB): \"${record.displayName}\" (${record.sizeFormatted}, ${record.mimeType}, $approxLines, ~$pageCount janelas de 64 KB, ${if (record.canWrite) "editável" else "cópia editável disponível"}). ")
            appendLine("Amostragem multi-janela lida por streaming seguro:")
            appendLine()
            appendLine("--- INÍCIO (${formatFileSize(headBytes.size.toLong())}) ---")
            appendLine(headText)
            if (q25Text.isNotBlank()) {
                appendLine()
                appendLine("--- AMOSTRA ~25% ---")
                appendLine(q25Text)
            }
            if (midText.isNotBlank()) {
                appendLine()
                appendLine("--- AMOSTRA ~50% ---")
                appendLine(midText)
            }
            if (q75Text.isNotBlank()) {
                appendLine()
                appendLine("--- AMOSTRA ~75% ---")
                appendLine(q75Text)
            }
            if (tailText.isNotBlank()) {
                appendLine()
                appendLine("--- FINAL DO ARQUIVO ---")
                appendLine(tailText)
            }
            if (matchedLines.isNotEmpty()) {
                appendLine()
                appendLine("--- TRECHOS RELACIONADOS ENCONTRADOS (varredura até ${formatFileSize(bytesScanned)}) ---")
                matchedLines.forEach { appendLine(it) }
            }
        }
    }

    private fun inspectZipDirectoryForAi(uri: Uri, record: AttachmentRecord): String {
        val entries = mutableListOf<String>()
        var totalEntriesCount = 0
        var uncompressedTotal = 0L
        runCatching {
            context.contentResolver.openInputStream(uri)?.use { raw ->
                ZipInputStream(BufferedInputStream(raw, 16 * 1024)).use { zis ->
                    while (true) {
                        val entry = zis.nextEntry ?: break
                        totalEntriesCount++
                        val sz = entry.size.coerceAtLeast(0L)
                        uncompressedTotal += sz
                        if (entries.size < MAX_ZIP_ENTRIES_AI) {
                            val szLabel = if (entry.size >= 0L) formatFileSize(entry.size) else "?"
                            entries.add("- ${entry.name} ($szLabel)")
                        }
                        zis.closeEntry()
                        if (totalEntriesCount >= 1200) break
                    }
                }
            }
        }
        return buildString {
            appendLine("Arquivo compactado/pacote: \"${record.displayName}\" (${record.sizeFormatted}, ${record.mimeType}).")
            if (entries.isEmpty()) {
                appendLine("Não foi possível listar entradas internas (pode estar criptografado ou em formato alternativo).")
            } else {
                appendLine("Entradas encontradas: $totalEntriesCount${if (totalEntriesCount >= 1200) "+" else ""} | tamanho declarado somado: ${formatFileSize(uncompressedTotal)}.")
                entries.forEach { appendLine(it) }
                appendLine("O usuário também pode abrir o pacote no visualizador do app para ler qualquer arquivo interno.")
            }
        }
    }

    private fun buildMetadataOnlyAttachment(
        record: AttachmentRecord,
        uri: Uri,
        reason: String,
    ): PreparedAttachment {
        var headerHex = ""
        var sampleSha256 = ""
        var hashedBytes = 0L
        runCatching {
            context.contentResolver.openInputStream(uri)?.use { raw ->
                val md = MessageDigest.getInstance("SHA-256")
                val buf = ByteArray(16 * 1024)
                val firstChunk = raw.read(buf)
                if (firstChunk > 0) {
                    val sigLen = minOf(firstChunk, 32)
                    headerHex = buf.take(sigLen).joinToString(" ") { "%02X".format(it) }
                    md.update(buf, 0, firstChunk)
                    hashedBytes += firstChunk.toLong()
                }
                while (hashedBytes < HEADER_HASH_MAX_BYTES) {
                    val toRead = minOf(buf.size.toLong(), HEADER_HASH_MAX_BYTES - hashedBytes).toInt()
                    val n = raw.read(buf, 0, toRead)
                    if (n <= 0) break
                    md.update(buf, 0, n)
                    hashedBytes += n.toLong()
                }
                sampleSha256 = md.digest().joinToString("") { "%02x".format(it) }.take(24) + "…"
            }
        }

        val ctx = buildString {
            appendLine("Arquivo anexado (limite até 512 MB): \"${record.displayName}\"")
            appendLine("Tamanho real: ${record.sizeFormatted} (${record.sizeBytes} bytes) | MIME: ${record.mimeType}")
            if (headerHex.isNotBlank()) appendLine("Assinatura inicial (hex): $headerHex")
            if (sampleSha256.isNotBlank()) {
                appendLine("SHA-256 da amostra inicial (${formatFileSize(hashedBytes)}): $sampleSha256")
            }
            appendLine("Modo de leitura: $reason")
            append("Seja transparente sobre o que pôde ser lido (metadados e amostra inicial) e lembre que o usuário pode inspecionar qualquer trecho no modo Hex do visualizador.")
        }
        return PreparedAttachment(record = record, textContext = ctx)
    }

    private fun isUriWritable(uri: Uri): Boolean {
        return runCatching {
            val perms = context.contentResolver.persistedUriPermissions
            perms.any { it.uri == uri && it.isWritePermission }
        }.getOrDefault(false)
    }

    private data class FileMeta(val name: String, val mimeType: String, val sizeBytes: Long)

    private fun queryFileMetadata(uri: Uri): FileMeta? {
        var name = "arquivo"
        var size = -1L
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0) {
                    cursor.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { name = it }
                }
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                    size = cursor.getLong(sizeIdx)
                }
            }
        }

        if (size < 0L) {
            runCatching {
                context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                    val st = pfd.statSize
                    if (st >= 0L) size = st
                }
            }
        }

        val mime = context.contentResolver.getType(uri).orEmpty()
        return FileMeta(name = name, mimeType = mime, sizeBytes = size.coerceAtLeast(0L))
    }

    private fun readBoundedBytes(uri: Uri, maxBytes: Int): ByteArray? {
        return context.contentResolver.openInputStream(uri)?.use { input ->
            readUpTo(input, maxBytes)
        }
    }

    private fun readUpTo(input: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (total < maxBytes) {
            val read = input.read(buf, 0, minOf(buf.size, maxBytes - total))
            if (read <= 0) break
            out.write(buf, 0, read)
            total += read
        }
        return out.toByteArray()
    }

    private fun decodeScaledBitmapFromUri(uri: Uri, maxDim: Int = MAX_IMAGE_DIM): Bitmap? {
        val raw = readBoundedBytes(uri, MAX_SINGLE_INLINE_BYTES.toInt()) ?: return null
        return LocalMediaStore.decodeSampledBytes(raw, maxDim = maxDim)
    }

    private fun detectBinary(bytes: ByteArray): Boolean {
        if (bytes.isEmpty()) return false
        val inspectLen = minOf(bytes.size, 4096)
        var controlCount = 0
        for (i in 0 until inspectLen) {
            val b = bytes[i].toInt() and 0xFF
            if (b == 0) return true
            if (b < 0x09 || (b in 0x0E..0x1F)) controlCount++
        }
        return controlCount.toDouble() / inspectLen.toDouble() > 0.12
    }

    private fun decodeUtf8SafeWindow(bytes: ByteArray, isStart: Boolean, isEnd: Boolean): String {
        if (bytes.isEmpty()) return ""
        var start = 0
        if (!isStart) {
            // Skip up to 3 leading continuation bytes (10xxxxxx)
            var skipped = 0
            while (start < bytes.size && skipped < 3 && (bytes[start].toInt() and 0xC0) == 0x80) {
                start++
                skipped++
            }
        }
        var end = bytes.size
        if (!isEnd && end > start) {
            // Drop incomplete trailing UTF-8 multibyte sequence if cut mid-codepoint
            var check = end - 1
            var trail = 0
            while (check >= start && trail < 4) {
                val b = bytes[check].toInt() and 0xFF
                if ((b and 0x80) == 0) break // ASCII
                if ((b and 0xC0) == 0xC0) {
                    val expected = when {
                        (b and 0xF8) == 0xF0 -> 4
                        (b and 0xF0) == 0xE0 -> 3
                        (b and 0xE0) == 0xC0 -> 2
                        else -> 1
                    }
                    if (end - check < expected) end = check
                    break
                }
                check--
                trail++
            }
        }
        return String(bytes, start, (end - start).coerceAtLeast(0), Charsets.UTF_8)
    }

    private fun formatHexDump(bytes: ByteArray, baseOffset: Long): String {
        if (bytes.isEmpty()) return ""
        val sb = StringBuilder(bytes.size * 5)
        var i = 0
        while (i < bytes.size) {
            val rowOffset = baseOffset + i.toLong()
            sb.append("%08X  ".format(rowOffset))
            val ascii = StringBuilder(16)
            for (j in 0 until 16) {
                if (i + j < bytes.size) {
                    val v = bytes[i + j].toInt() and 0xFF
                    sb.append("%02X ".format(v))
                    ascii.append(if (v in 32..126) v.toChar() else '.')
                } else {
                    sb.append("   ")
                    ascii.append(' ')
                }
                if (j == 7) sb.append(' ')
            }
            sb.append(" |").append(ascii).append("|\n")
            i += 16
        }
        return sb.toString().trimEnd()
    }

    private fun sanitizeZipPath(raw: String): String? {
        val normalized = raw.replace('\\', '/').trimStart('/')
        if (normalized.isEmpty()) return null
        val parts = normalized.split('/').filter { it.isNotEmpty() }
        if (parts.any { it == ".." }) return null
        return parts.joinToString("/") + if (raw.endsWith('/')) "/" else ""
    }

    private fun guessMimeFromExtension(ext: String): String = when (ext) {
        "txt", "log", "md", "markdown" -> "text/plain"
        "csv" -> "text/csv"
        "json", "jsonl" -> "application/json"
        "xml" -> "application/xml"
        "pdf" -> "application/pdf"
        "zip" -> "application/zip"
        "apk" -> "application/vnd.android.package-archive"
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "webp" -> "image/webp"
        "mp3" -> "audio/mpeg"
        "wav" -> "audio/wav"
        "mp4" -> "video/mp4"
        "kt", "kts", "java", "py", "js", "ts", "html", "css", "sql", "sh" -> "text/plain"
        else -> "application/octet-stream"
    }
}
