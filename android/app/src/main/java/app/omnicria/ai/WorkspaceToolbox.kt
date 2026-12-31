package app.omnicria.ai

import app.omnicria.core.GeneratedFile
import org.json.JSONArray
import org.json.JSONObject

internal data class WorkspaceStep(
    val recognized: Boolean,
    val finished: Boolean = false,
    val observation: String = "",
    val answer: String = "",
    val projectName: String = "",
    val tests: List<String> = emptyList(),
)

/**
 * Restricted file-workspace tools for the coding agent.
 *
 * The model can inspect and edit a bounded virtual workspace. It cannot execute shell commands,
 * access arbitrary Android files, make network requests, or escape this workspace.
 */
internal class WorkspaceToolbox {
    private val files = linkedMapOf<String, GeneratedFile>()
    private var totalBytes = 0L

    fun handle(raw: String): WorkspaceStep {
        val jsonText = extractJson(raw) ?: return WorkspaceStep(recognized = false)
        val json = try {
            JSONObject(jsonText)
        } catch (_: Exception) {
            return WorkspaceStep(recognized = false)
        }
        val action = json.optString("tool", json.optString("action", "")).trim().lowercase()

        if (action.isBlank()) {
            // Backward compatibility with providers that return the complete-file JSON contract.
            val legacyFiles = json.optJSONArray("files")
            if (legacyFiles != null) {
                val rejected = mutableListOf<String>()
                for (index in 0 until legacyFiles.length()) {
                    val item = legacyFiles.optJSONObject(index) ?: continue
                    runCatching {
                        write(item.optString("path"), item.optString("content"), item.optString("purpose"))
                    }.onFailure { rejected += "${item.optString("path")}: ${it.message ?: "arquivo inválido"}" }
                }
                return WorkspaceStep(
                    recognized = true,
                    finished = true,
                    observation = if (rejected.isEmpty()) "" else "Alguns arquivos foram rejeitados:\n" + rejected.take(20).joinToString("\n"),
                    answer = json.optString("answer"),
                    projectName = json.optString("projectName"),
                    tests = parseTests(json.optJSONArray("tests")),
                )
            }
            return WorkspaceStep(recognized = false)
        }

        return runCatching {
            when (action) {
                "list_files" -> WorkspaceStep(
                    recognized = true,
                    observation = if (files.isEmpty()) {
                        "Workspace vazio."
                    } else {
                        files.values.joinToString("\n") { "${it.path} (${it.content.length} caracteres)" }
                    },
                )

                "read_file" -> {
                    val path = safePath(json.optString("path"))
                    val file = files[path]
                    WorkspaceStep(
                        recognized = true,
                        observation = file?.content?.take(MAX_READ_CHARS)
                            ?: "Arquivo não encontrado: $path",
                    )
                }

                "write_file" -> {
                    val path = safePath(json.optString("path"))
                    val body = json.optString("content")
                    write(path, body, json.optString("purpose"))
                    WorkspaceStep(
                        recognized = true,
                        observation = "Arquivo salvo: $path. Total: ${files.size} arquivos, $totalBytes bytes.",
                    )
                }

                "delete_file" -> {
                    val path = safePath(json.optString("path"))
                    val removed = files.remove(path)
                    if (removed != null) totalBytes -= removed.content.toByteArray(Charsets.UTF_8).size
                    WorkspaceStep(
                        recognized = true,
                        observation = if (removed == null) "Arquivo não encontrado: $path" else "Arquivo removido: $path",
                    )
                }

                "search_files" -> {
                    val query = json.optString("query").trim()
                    require(query.isNotBlank()) { "Informe o texto que deseja pesquisar." }
                    val matches = buildList {
                        files.values.forEach { file ->
                            file.content.lines().forEachIndexed { index, line ->
                                if (line.contains(query, ignoreCase = true)) {
                                    add("${file.path}:${index + 1}: ${line.take(240)}")
                                }
                            }
                        }
                    }.take(MAX_SEARCH_RESULTS)
                    WorkspaceStep(
                        recognized = true,
                        observation = if (matches.isEmpty()) "Nenhuma ocorrência encontrada." else matches.joinToString("\n"),
                    )
                }

                "inspect_workspace" -> WorkspaceStep(
                    recognized = true,
                    observation = inspect(),
                )

                "finish" -> WorkspaceStep(
                    recognized = true,
                    finished = true,
                    answer = json.optString("answer"),
                    projectName = json.optString("projectName"),
                    tests = parseTests(json.optJSONArray("tests")),
                )

                else -> WorkspaceStep(
                    recognized = true,
                    observation = "Ferramenta desconhecida: $action. Use list_files, read_file, write_file, delete_file, search_files, inspect_workspace ou finish.",
                )
            }
        }.getOrElse {
            WorkspaceStep(recognized = true, observation = "Ação rejeitada: ${it.message ?: "entrada inválida"}.")
        }
    }

    fun snapshot(): List<GeneratedFile> = files.values.toList()

    fun snapshotJson(answer: String, projectName: String, tests: List<String>): String {
        val array = JSONArray()
        files.values.forEach { file ->
            array.put(
                JSONObject()
                    .put("path", file.path)
                    .put("content", file.content)
                    .put("purpose", file.purpose)
            )
        }
        val testArray = JSONArray()
        tests.forEach(testArray::put)
        return JSONObject()
            .put("answer", answer)
            .put("projectName", projectName)
            .put("files", array)
            .put("tests", testArray)
            .toString()
    }

    private fun write(rawPath: String, content: String, purpose: String) {
        val path = safePath(rawPath)
        require(content.isNotEmpty()) { "Não é permitido gravar arquivos vazios." }
        val size = content.toByteArray(Charsets.UTF_8).size
        require(size <= MAX_FILE_BYTES) { "O arquivo excede o limite de $MAX_FILE_BYTES bytes." }

        val previous = files[path]
        val previousSize = previous?.content?.toByteArray(Charsets.UTF_8)?.size ?: 0
        val nextTotal = totalBytes - previousSize + size
        require(files.containsKey(path) || files.size < MAX_FILES) { "Limite de $MAX_FILES arquivos atingido." }
        require(nextTotal <= MAX_WORKSPACE_BYTES) { "Limite de tamanho total do workspace atingido." }

        files[path] = GeneratedFile(path, content, purpose.take(300))
        totalBytes = nextTotal
    }

    private fun inspect(): String {
        if (files.isEmpty()) return "Workspace vazio. Nenhum arquivo foi produzido ainda."
        val emptyFiles = files.values.filter { it.content.isBlank() }.map { it.path }
        val placeholders = files.values.flatMap { file ->
            file.content.lines().mapIndexedNotNull { index, line ->
                if (Regex("(?i)TODO|FIXME|IMPLEMENT ME|YOUR_API_KEY").containsMatchIn(line)) {
                    "${file.path}:${index + 1}: ${line.trim().take(160)}"
                } else null
            }
        }.take(80)
        val secretPattern = Regex("(?i)(sk-[A-Za-z0-9_-]{20,}|AIza[0-9A-Za-z_-]{25,}|-----BEGIN (RSA |EC )?PRIVATE KEY-----)")
        val possibleSecrets = files.values.filter { secretPattern.containsMatchIn(it.content) }.map { it.path }
        return buildString {
            appendLine("Arquivos: ${files.size}")
            appendLine("Tamanho total UTF-8: $totalBytes bytes")
            appendLine("Arquivos vazios: ${emptyFiles.size}")
            emptyFiles.forEach { appendLine("- $it") }
            appendLine("Marcadores pendentes: ${placeholders.size}")
            placeholders.forEach { appendLine("- $it") }
            appendLine("Arquivos com possível segredo embutido: ${possibleSecrets.size}")
            possibleSecrets.forEach { appendLine("- $it") }
            append("Esta é uma inspeção estática. Nenhum compilador ou teste de runtime foi executado.")
        }
    }

    private fun safePath(raw: String): String {
        val normalized = raw.trim().replace('\\', '/')
        require(normalized.isNotBlank() && normalized.length <= MAX_PATH_LENGTH) { "Caminho de arquivo inválido." }
        require(!normalized.startsWith('/') && !normalized.contains(':') && !normalized.contains('\u0000')) {
            "Caminhos absolutos ou especiais são proibidos."
        }
        val segments = normalized.split('/')
        require(segments.none { it.isBlank() || it == "." || it == ".." }) {
            "Tentativa de sair do workspace rejeitada."
        }
        require(segments.all { it.length <= 100 }) { "Nome de arquivo muito longo." }
        return segments.joinToString("/")
    }

    private fun parseTests(array: JSONArray?): List<String> {
        if (array == null) return emptyList()
        return buildList {
            for (index in 0 until minOf(array.length(), MAX_TESTS)) {
                array.optString(index).takeIf { it.isNotBlank() }?.let(::add)
            }
        }
    }

    private fun extractJson(raw: String): String? {
        val text = raw.trim()
            .removePrefix("\uFEFF")
            .removePrefix("```json")
            .removePrefix("```JSON")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        return if (start >= 0 && end > start) text.substring(start, end + 1) else null
    }

    companion object {
        const val MAX_FILES = 200
        const val MAX_FILE_BYTES = 2_000_000
        const val MAX_WORKSPACE_BYTES = 24_000_000L
        private const val MAX_PATH_LENGTH = 220
        private const val MAX_READ_CHARS = 60_000
        private const val MAX_SEARCH_RESULTS = 80
        private const val MAX_TESTS = 40
    }
}
