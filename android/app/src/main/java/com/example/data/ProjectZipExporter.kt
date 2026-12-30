package com.example.data

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object ProjectZipExporter {

    /**
     * Prevents Zip Slip / path traversal and ensures portable POSIX forward slashes.
     */
    fun sanitizeRelativePath(rawPath: String): String {
        val normalized = rawPath.trim()
            .replace('\\', '/')
            .trimStart('/')
            .split('/')
            .filter { segment ->
                segment.isNotBlank() && segment != "." && segment != ".."
            }
            .map { segment ->
                segment.replace(Regex("[\u0000-\u001F<>:\"|?*]"), "_")
            }
            .joinToString("/")
        return normalized.ifEmpty { "src/main.txt" }
    }

    fun sanitizeRootFolder(raw: String): String {
        val cleaned = raw.trim()
            .lowercase()
            .replace(Regex("[^a-z0-9_-]+"), "-")
            .trim('-', '_')
            .take(40)
        return cleaned.ifEmpty { "omnicria-project" }
    }

    suspend fun exportProjectToZip(
        context: Context,
        project: ProjectEntity,
        files: List<ProjectFileEntity>,
    ): File = withContext(Dispatchers.IO) {
        val exportDir = File(context.cacheDir, "shared").apply { if (!exists()) mkdirs() }
        val rootFolder = sanitizeRootFolder(project.rootFolderName)
        val zipFile = File(exportDir, "${rootFolder}.zip")
        if (zipFile.exists()) zipFile.delete()

        val writtenEntries = mutableSetOf<String>()
        ZipOutputStream(BufferedOutputStream(FileOutputStream(zipFile))).use { zos ->
            files.sortedBy { it.relativePath }.forEach { file ->
                val safeRel = sanitizeRelativePath(file.relativePath)
                val entryPath = "$rootFolder/$safeRel"
                if (writtenEntries.add(entryPath)) {
                    val entry = ZipEntry(entryPath)
                    zos.putNextEntry(entry)
                    zos.write(file.content.toByteArray(Charsets.UTF_8))
                    zos.closeEntry()
                }
            }
        }
        zipFile
    }

    fun buildShareZipIntent(
        context: Context,
        zipFile: File,
        projectName: String,
    ): Intent {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            zipFile,
        )
        return Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "$projectName.zip")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
