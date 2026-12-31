package app.omnicria.ai

import app.omnicria.core.AgentProgress
import app.omnicria.core.AgentResult
import app.omnicria.core.GeneratedFile
import app.omnicria.core.ProviderConfig
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject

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
            history.takeLast(AgentPrompt.MAX_HISTORY_MESSAGES).forEachIndexed { index, item ->
                appendLine(item.take(8_000))
            }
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

        onProgress(AgentProgress("building", "Produzindo a solução e os arquivos necessários."))
        val draft = provider.complete(
            config,
            system,
            AgentPrompt.drafting(prompt, context, plan),
            maxTokens = 12_000,
        )

        onProgress(AgentProgress("reviewing", "Executando revisão independente da resposta."))
        val reviewRaw = try {
            provider.complete(
                config,
                "Você é um revisor técnico independente. Seja rigoroso e objetivo.",
                AgentPrompt.review(draft),
                maxTokens = 1200,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // A primary answer is still useful when the optional review call is unavailable.
            ""
        }

        val review = parseReview(reviewRaw)
        val finalRaw = if (!review.approved && (review.findings.isNotBlank() || review.changes.isNotBlank())) {
            onProgress(AgentProgress("repairing", "Aplicando correções encontradas na revisão.", 1))
            provider.complete(
                config,
                system,
                AgentPrompt.refinement(draft, review.findings, review.changes),
                maxTokens = 12_000,
            )
        } else {
            draft
        }

        onProgress(AgentProgress("saving", "Validando a estrutura dos arquivos recebidos."))
        return parseResult(finalRaw, review.findings)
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
                for (i in 0 until filesJson.length()) {
                    val item = filesJson.optJSONObject(i) ?: continue
                    val path = item.optString("path").trim()
                    val content = item.optString("content")
                    if (path.isNotBlank() && content.isNotEmpty() && content.length <= 2_000_000) {
                        add(GeneratedFile(path, content, item.optString("purpose").take(300)))
                    }
                }
            }.take(200)
            val testsJson = obj.optJSONArray("tests") ?: JSONArray()
            val tests = buildList {
                for (i in 0 until minOf(testsJson.length(), 40)) {
                    testsJson.optString(i).takeIf { it.isNotBlank() }?.let(::add)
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
            .removePrefix("﻿")
            .removePrefix("```json")
            .removePrefix("```JSON")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return text.substring(start, end + 1)
    }
}
