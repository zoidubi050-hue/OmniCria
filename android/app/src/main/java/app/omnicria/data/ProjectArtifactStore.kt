package app.omnicria.data

import android.content.Context
import app.omnicria.core.GeneratedFile
import app.omnicria.core.ProjectSummary
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Stores generated source as ordinary files under the app's private directory.
 * Paths are normalized and constrained to the selected project directory.
 */
class ProjectArtifactStore(context: Context) {
    private val root = File(context.filesDir, "workspaces_v2").apply { mkdirs() }

    @Synchronized
    fun save(name: String, files: List<GeneratedFile>): ProjectSummary {
        require(files.isNotEmpty()) { "O agente não retornou arquivos para salvar." }
        require(files.size <= MAX_FILES) { "O projeto excede o limite de $MAX_FILES arquivos." }

        val safeName = safeProjectName(name.ifBlank { "Projeto OmniCria" })
        val id = "project_${System.currentTimeMillis()}"
        val directory = File(root, id).canonicalFile
        require(directory.parentFile == root.canonicalFile) { "Diretório de projeto inválido." }
        directory.mkdirs()

        var totalBytes = 0L
        val storedPaths = JSONArray()
        files.forEach { item ->
            val relative = safeRelativePath(item.path)
            val output = File(directory, relative).canonicalFile
            require(output.path.startsWith(directory.path + File.separator)) { "Caminho fora do projeto rejeitado." }
            val bytes = item.content.toByteArray(Charsets.UTF_8)
            totalBytes += bytes.size
            require(bytes.size <= MAX_FILE_BYTES) { "Arquivo muito grande: $relative" }
            require(totalBytes <= MAX_PROJECT_BYTES) { "O projeto excede o limite de armazenamento por geração." }
            output.parentFile?.mkdirs()
            output.writeBytes(bytes)
            storedPaths.put(relative)
        }

        val manifest = JSONObject()
            .put("id", id)
            .put("name", safeName)
            .put("updatedAt", System.currentTimeMillis())
            .put("files", storedPaths)
        File(directory, "omnicria-project.json").writeText(manifest.toString(2), Charsets.UTF_8)

        return ProjectSummary(id, safeName, files.size, System.currentTimeMillis(), directory.absolutePath)
    }

    @Synchronized
    fun list(): List<ProjectSummary> = root.listFiles()
        .orEmpty()
        .filter { it.isDirectory }
        .mapNotNull { dir ->
            runCatching {
                val manifest = File(dir, "omnicria-project.json")
                if (!manifest.isFile) return@runCatching null
                val json = JSONObject(manifest.readText(Charsets.UTF_8))
                ProjectSummary(
                    id = json.optString("id", dir.name),
                    name = json.optString("name", dir.name),
                    fileCount = json.optJSONArray("files")?.length() ?: 0,
                    updatedAt = json.optLong("updatedAt", dir.lastModified()),
                    directory = dir.absolutePath,
                )
            }.getOrNull()
        }
        .sortedByDescending { it.updatedAt }

    @Synchronized
    fun exportZip(projectId: String, cacheDir: File): File {
        require(projectId.matches(Regex("project_[0-9]+"))) { "Identificador de projeto inválido." }
        val directory = File(root, projectId).canonicalFile
        require(directory.parentFile == root.canonicalFile && directory.isDirectory) { "Projeto não encontrado." }

        val zipFolder = File(cacheDir, "exports").apply { mkdirs() }
        val zipFile = File(zipFolder, "$projectId.zip")
        ZipOutputStream(BufferedOutputStream(FileOutputStream(zipFile))).use { zip ->
            directory.walkTopDown()
                .filter { it.isFile && it.name != ".DS_Store" }
                .forEach { file ->
                    val relative = file.relativeTo(directory).invariantSeparatorsPath
                    val entry = ZipEntry(relative)
                    zip.putNextEntry(entry)
                    BufferedInputStream(FileInputStream(file)).use { input -> input.copyTo(zip) }
                    zip.closeEntry()
                }
        }
        return zipFile
    }

    private fun safeProjectName(value: String): String =
        value.replace(Regex("[^\\p{L}\\p{N} _.-]"), "")
            .trim().take(72).ifBlank { "Projeto OmniCria" }

    private fun safeRelativePath(value: String): String {
        val normalized = value.trim().replace('\\', '/')
        require(normalized.isNotBlank() && normalized.length <= 220) { "Caminho de arquivo inválido." }
        require(!normalized.startsWith("/") && !normalized.contains(':')) { "Caminho absoluto não permitido." }
        val parts = normalized.split('/')
        require(parts.none { it.isBlank() || it == "." || it == ".." }) { "Caminho relativo inválido." }
        require(parts.all { it.length <= 100 }) { "Nome de arquivo muito longo." }
        return parts.joinToString("/")
    }

    companion object {
        private const val MAX_FILES = 200
        private const val MAX_FILE_BYTES = 2_000_000
        private const val MAX_PROJECT_BYTES = 24_000_000L
    }
}
