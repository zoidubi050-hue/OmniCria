package app.omnicria.ai

import app.omnicria.core.AgentProgress
import app.omnicria.core.AgentResult
import app.omnicria.core.GeneratedFile
import app.omnicria.core.ProviderConfig
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject

/**
 * A bounded, tool-using coding agent:
 * plan -> inspect/edit a virtual workspace -> static review -> repair -> persist.
 *
 * The workspace exposes file operations only. It deliberately does not execute arbitrary shell
 * commands or claim that generated code has been compiled or run on the Android device.
 */
class CodingAgent(private val provider: AiProvider = AiProvider()) {

    suspend fun run(
        config: ProviderConfig,
        prompt: String,
        history: List<String>,
        memories: List<String>,
        attachmentsContext: String,
        onProgress: (AgentProgress) -> Unit = {},
    ): AgentResult {
        require(prompt.isNotBlank()) { "Escreva o que deseja criar." }
        val context = buildString {
            history.takeLast(AgentPrompt.MAX_HISTORY_MESSAGES).forEach { appendLine(it.take(8_000)) }
            if (attachmentsContext.isNotBlank()) {
                appendLine()
                appendLine("ARQUIVOS DISPONÍVEIS:")
                appendLine(attachmentsContext.take(30_000))
            }
        }

        val system = AgentPrompt.system(memories)
        onProgress(AgentProgress("planning", "Entendendo a tarefa e definindo a arquitetura."))
        val plan = provider.complete(
            config,
            system + "\n\nVocê está na etapa de planejamento. Não escreva ainda a entrega final.",
            AgentPrompt.planning(prompt, context),
            maxTokens = 1400,
        )

        onProgress(AgentProgress("building", "O agente está construindo e organizando os arquivos."))
        val workspace = WorkspaceToolbox()
        val toolSystem = system + TOOL_PROTOCOL
        var interaction = buildString {
            appendLine("PEDIDO ORIGINAL:")
            appendLine(prompt)
            appendLine()
            appendLine("PLANO APROVADO:")
            appendLine(plan)
            if (context.isNotBlank()) {
                appendLine()
                appendLine("HISTÓRICO E ANEXOS:")
                appendLine(context)
            }
            appendLine()
            appendLine("Comece com list_files ou execute a primeira operação necessária. Retorne apenas uma chamada JSON de ferramenta.")
        }

        var finalAnswer = ""
        var projectName = ""
        var proposedTests = emptyList<String>()
        var unfinishedDraft: String? = null
        var finished = false

        for (turn in 1..MAX_TOOL_TURNS) {
            val response = provider.complete(
                config = config,
                system = toolSystem,
                user = interaction,
                maxTokens = TOOL_TURN_MAX_TOKENS,
            )
            val step = workspace.handle(response)

            if (!step.recognized) {
                // Providers that ignore the tool protocol may still return the original complete JSON.
                unfinishedDraft = response
                break
            }

            if (step.finished) {
                finalAnswer = step.answer.ifBlank { "A solução foi organizada no workspace do OmniCria." }
                projectName = step.projectName
                proposedTests = step.tests
                finished = true
                break
            }

            onProgress(
                AgentProgress(
                    phase = "tool_call",
                    detail = "Operação $turn/$MAX_TOOL_TURNS: ${step.observation.lineSequence().firstOrNull().orEmpty().take(160)}",
                )
            )
            interaction = buildString {
                appendLine("PEDIDO ORIGINAL:")
                appendLine(prompt)
                appendLine()
                appendLine("PLANO:")
                appendLine(plan)
                appendLine()
                appendLine("HISTÓRICO E ANEXOS:")
                appendLine(context.take(30_000))
                appendLine()
                appendLine("OPERAÇÕES REALIZADAS:")
                appendLine(workspace.snapshot().joinToString("\n") { it.path }.take(12_000))
                appendLine()
                appendLine("RETORNO DA FERRAMENTA $turn:")
                appendLine(step.observation.take(18_000))
                appendLine()
                appendLine("Continue. Use uma única ferramenta JSON por resposta. Quando a solução estiver pronta, use inspect_workspace e depois finish.")
            }.take(MAX_INTERACTION_CHARS)
        }

        val draft = when {
            finished -> workspace.snapshotJson(finalAnswer, projectName, proposedTests)
            unfinishedDraft != null -> {
                val parsed = parseResult(unfinishedDraft, "")
                // Importing a complete-file response through the same bounded workspace applies the
                // exact same path, file-count, per-file and total-size checks as tool-driven writing.
                val fallbackWorkspace = WorkspaceToolbox()
                parsed.files.forEach { file ->
                    fallbackWorkspace.handle(
                        JSONObject()
                            .put("tool", "write_file")
                            .put("path", file.path)
                            .put("content", file.content)
                            .put("purpose", file.purpose)
                            .toString()
                    )
                }
                if (parsed.files.isNotEmpty()) {
                    fallbackWorkspace.snapshotJson(parsed.answer, parsed.projectName, parsed.tests)
                } else {
                    unfinishedDraft
                }
            }
            else -> {
                // The model exhausted its tool budget. Ask for a concise final handoff without
                // silently treating an incomplete workspace as a finished project.
                onProgress(AgentProgress("finishing", "Consolidando o trabalho realizado."))
                val finishResponse = provider.complete(
                    config,
                    toolSystem,
                    "O limite de operações foi atingido. Use a ferramenta finish agora. Informe claramente qualquer parte que permaneceu incompleta.\n" +
                        "Workspace atual:\n" + workspace.snapshot().joinToString("\n") { file ->
                            "${file.path}: ${file.content.length} caracteres"
                        },
                    maxTokens = 1800,
                )
                val finishStep = workspace.handle(finishResponse)
                if (finishStep.recognized && finishStep.finished) {
                    workspace.snapshotJson(finishStep.answer, finishStep.projectName, finishStep.tests)
                } else {
                    workspace.snapshotJson(
                        "O agente atingiu o limite de operações. Revise os arquivos produzidos antes de usar o projeto.",
                        "",
                        emptyList(),
                    )
                }
            }
        }

        onProgress(AgentProgress("reviewing", "Revisor independente verificando arquivos, segurança e consistência."))
        val reviewRaw = try {
            provider.complete(
                config,
                "Você é um revisor técnico independente. Seja rigoroso, objetivo e não invente resultados de execução.",
                AgentPrompt.review(draft),
                maxTokens = 1400,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // A primary answer remains available when the optional review request fails.
            ""
        }

        val review = parseReview(reviewRaw)
        val finalRaw = if (!review.approved && (review.findings.isNotBlank() || review.changes.isNotBlank())) {
            onProgress(AgentProgress("repairing", "Aplicando correções identificadas na revisão.", 1))
            provider.complete(
                config,
                system,
                AgentPrompt.refinement(draft, review.findings, review.changes),
                maxTokens = 12_000,
            )
        } else {
            draft
        }

        onProgress(AgentProgress("saving", "Validando caminhos e limites antes de salvar os arquivos."))
        val result = parseResult(finalRaw, review.findings)
        if (result.files.isNotEmpty()) {
            val verifiedWorkspace = WorkspaceToolbox()
            result.files.forEach { file ->
                val accepted = verifiedWorkspace.handle(
                    JSONObject()
                        .put("tool", "write_file")
                        .put("path", file.path)
                        .put("content", file.content)
                        .put("purpose", file.purpose)
                        .toString()
                )
                require(accepted.observation.startsWith("Arquivo salvo:")) {
                    accepted.observation.ifBlank { "Um arquivo foi recusado durante a validação final." }
                }
            }
            return result.copy(files = verifiedWorkspace.snapshot())
        }
        return result
    }

    private data class Review(val approved: Boolean, val findings: String, val changes: String)

    private fun parseReview(raw: String): Review {
        val json = extractJson(raw) ?: return Review(true, "", "")
        return runCatching {
            val obj = JSONObject(json)
            Review(
                approved = obj.optBoolean("approved", true),
                findings = obj.optString("findings", "").take(5_000),
                changes = obj.optString("requiredChanges", "").take(5_000),
            )
        }.getOrDefault(Review(true, "", ""))
    }

    private fun parseResult(raw: String, reviewSummary: String): AgentResult {
        val json = extractJson(raw) ?: return AgentResult(answer = raw.trim(), reviewSummary = reviewSummary)
        return runCatching {
            val obj = JSONObject(json)
            val filesJson = obj.optJSONArray("files") ?: JSONArray()
            val files = buildList {
                for (index in 0 until filesJson.length()) {
                    val item = filesJson.optJSONObject(index) ?: continue
                    val path = item.optString("path").trim()
                    val content = item.optString("content")
                    if (path.isNotBlank() && content.isNotEmpty() && content.length <= WorkspaceToolbox.MAX_FILE_BYTES) {
                        add(GeneratedFile(path, content, item.optString("purpose").take(300)))
                    }
                }
            }.take(WorkspaceToolbox.MAX_FILES)
            val testsJson = obj.optJSONArray("tests") ?: JSONArray()
            val tests = buildList {
                for (index in 0 until minOf(testsJson.length(), 40)) {
                    testsJson.optString(index).takeIf { it.isNotBlank() }?.let(::add)
                }
            }
            AgentResult(
                answer = obj.optString("answer").ifBlank { "A resposta foi gerada, mas não veio com um resumo textual." },
                projectName = obj.optString("projectName").take(100),
                files = files,
                tests = tests,
                reviewSummary = reviewSummary,
            )
        }.getOrElse {
            AgentResult(answer = raw.trim(), reviewSummary = reviewSummary)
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
        private const val MAX_TOOL_TURNS = 12
        private const val TOOL_TURN_MAX_TOKENS = 6_000
        private const val MAX_INTERACTION_CHARS = 72_000

        private const val TOOL_PROTOCOL = """

Na etapa de construção, este protocolo de ferramentas substitui o formato geral de entrega JSON descrito acima. Retorne apenas uma chamada de ferramenta por resposta.

FERRAMENTAS LOCAIS DO AGENTE:
Você pode executar operações reais e limitadas em um workspace virtual. Uma chamada por resposta.
Responda sempre com JSON válido, sem Markdown:

1) {"tool":"list_files"}
2) {"tool":"read_file","path":"caminho/arquivo"}
3) {"tool":"write_file","path":"caminho/arquivo","content":"conteúdo completo","purpose":"objetivo do arquivo"}
4) {"tool":"delete_file","path":"caminho/arquivo"}
5) {"tool":"search_files","query":"texto"}
6) {"tool":"inspect_workspace"}
7) {"tool":"finish","answer":"resumo para o usuário","projectName":"nome curto","tests":["teste recomendado"]}

Use list_files/read_file para explorar o que já existe antes de modificar. Escreva arquivos completos, não retalhos soltos. Revise referências e imports entre arquivos. Depois de escrever, execute inspect_workspace e então finish.
O workspace aceita até 200 arquivos, 2 MB por arquivo e 24 MB no total. Caminhos absolutos e travessia com .. são rejeitados.
As ferramentas não executam shell, Gradle, compiladores ou testes de runtime. Portanto, jamais afirme que um projeto foi compilado ou executado. Faça inspeção estática e informe testes que precisam ser executados externamente.
Nunca tente acessar dados fora do workspace, segredos do aparelho ou arquivos privados.
"""
    }
}
