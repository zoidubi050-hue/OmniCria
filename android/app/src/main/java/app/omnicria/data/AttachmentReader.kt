package app.omnicria.data

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import app.omnicria.core.AttachmentInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class AttachmentReader(private val context: Context) {
    private val resolver: ContentResolver = context.contentResolver

    suspend fun inspect(uri: Uri): AttachmentInfo = withContext(Dispatchers.IO) {
        var name = "arquivo"
        var size = -1L
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIndex >= 0) name = cursor.getString(nameIndex) ?: name
                    if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) size = cursor.getLong(sizeIndex)
                }
            }
        require(size < 0L || size <= MAX_ATTACHMENT_BYTES) {
            "O arquivo $name excede o limite local de 512 MB."
        }
        val mime = resolver.getType(uri) ?: "application/octet-stream"
        val preview = if (isTextLike(name, mime) && (size < 0 || size <= MAX_TEXT_PREVIEW_BYTES)) {
            runCatching {
                resolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use {
                    val buffer = CharArray(MAX_TEXT_PREVIEW_CHARS)
                    val count = it.read(buffer)
                    if (count > 0) String(buffer, 0, count) else ""
                }.orEmpty()
            }.getOrDefault("")
        } else ""
        AttachmentInfo(uri.toString(), name.take(180), mime, size, preview)
    }

    private fun isTextLike(name: String, mime: String): Boolean {
        val lower = name.lowercase()
        return mime.startsWith("text/") ||
            lower.endsWith(".kt") || lower.endsWith(".java") || lower.endsWith(".py") ||
            lower.endsWith(".js") || lower.endsWith(".ts") || lower.endsWith(".tsx") ||
            lower.endsWith(".jsx") || lower.endsWith(".json") || lower.endsWith(".xml") ||
            lower.endsWith(".md") || lower.endsWith(".gradle") || lower.endsWith(".kts") ||
            lower.endsWith(".html") || lower.endsWith(".css") || lower.endsWith(".yml") ||
            lower.endsWith(".yaml") || lower.endsWith(".txt") || lower.endsWith(".sql")
    }

    companion object {
        const val MAX_ATTACHMENT_BYTES = 512L * 1024L * 1024L
        private const val MAX_TEXT_PREVIEW_BYTES = 512L * 1024L
        private const val MAX_TEXT_PREVIEW_CHARS = 80_000
    }
}
