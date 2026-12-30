package com.example.ai

import java.net.URI

data class CognitiveIntegrityIssue(
    val kind: String,
    val message: String,
    val fixGuidance: String,
)

data class CognitiveIntegrityReport(
    val cleanedText: String,
    val strippedUnverifiedUrls: Int,
    val strippedSycophancy: Boolean,
    val issues: List<CognitiveIntegrityIssue>,
) {
    val requiresRevision: Boolean
        get() = issues.isNotEmpty()
}

/**
 * Pure deterministic guardrail for text replies.
 * Reduces hallucinated citations, fake-execution claims, sycophantic filler,
 * shortcut overconfidence, and blind over-reliance without adding UI clutter.
 */
object CognitiveIntegrityGuard {

    fun auditAndSanitize(
        reply: String,
        researchDossierBlock: String = "",
        hasExecutionOccurred: Boolean = false,
        stripOpener: Boolean = true,
    ): CognitiveIntegrityReport {
        if (reply.isBlank()) {
            return CognitiveIntegrityReport(
                cleanedText = reply,
                strippedUnverifiedUrls = 0,
                strippedSycophancy = false,
                issues = emptyList(),
            )
        }

        var text = reply
        var strippedUrls = 0
        var strippedSycophancy = false
        val issues = mutableListOf<CognitiveIntegrityIssue>()

        // 1. Strip sycophantic boilerplate openers while keeping natural personality
        if (stripOpener) {
            val cleaned = stripSycophanticOpener(text)
            if (cleaned != text) {
                text = cleaned
                strippedSycophancy = true
            }
        }

        // 2. Deterministic anti-fabricated-URL gate whenever a research dossier was provided
        if (researchDossierBlock.isNotBlank()) {
            val allowedKeys = extractNormalizedUrls(researchDossierBlock)
            if (allowedKeys.isNotEmpty()) {
                val (sanitized, count) = stripFabricatedUrls(text, allowedKeys)
                text = sanitized
                strippedUrls = count
            }
        }

        // 3. Anti-fake-execution & opacity check (prohibit pretending an action/test ran in TEXT mode)
        if (!hasExecutionOccurred) {
            FAKE_EXECUTION_REGEX.find(text)?.let { match ->
                issues += CognitiveIntegrityIssue(
                    kind = "FAKE_EXECUTION",
                    message = "A resposta afirma ter executado/testado/salvo algo sem execução real: \"${match.value.trim()}\".",
                    fixGuidance = "Deixe explícito que você analisou/revisou o texto ou código sem executar no ambiente real, e indique o que o usuário deve rodar para confirmar.",
                )
            }
        }

        // 4. Anti-overconfidence / magic-oracle claim check
        OVERCONFIDENT_CLAIM_REGEX.find(text)?.let { match ->
            issues += CognitiveIntegrityIssue(
                kind = "OVERCONFIDENCE",
                message = "Promessa absoluta ou certeza irrestrita sem lastro verificável: \"${match.value.trim()}\".",
                fixGuidance = "Substitua certezas absolutas por linguagem honesta e calibrada, explicando condições, limites e o que precisa ser testado.",
            )
        }

        // 5. Detect remaining sycophantic praise if embedded mid-paragraph
        if (EMBEDDED_SYCOPHANCY_REGEX.containsMatchIn(text.take(260))) {
            issues += CognitiveIntegrityIssue(
                kind = "SYCOPHANCY",
                message = "Abertura bajuladora ou elogio genérico detectado no início da resposta.",
                fixGuidance = "Remova elogios automáticos e vá direto à análise objetiva (incluindo falhas reais, riscos ou premissas fracas se existirem).",
            )
        }

        return CognitiveIntegrityReport(
            cleanedText = text,
            strippedUnverifiedUrls = strippedUrls,
            strippedSycophancy = strippedSycophancy,
            issues = issues,
        )
    }

    /**
     * Removes pure sycophantic opening sentences (e.g., "Excelente pergunta!") only when
     * substantive text follows immediately.
     */
    fun stripSycophanticOpener(text: String): String {
        val trimmed = text.trimStart()
        val match = SYCOPHANTIC_OPENER_REGEX.find(trimmed) ?: return text
        if (match.range.first != 0) return text
        val rest = trimmed.substring(match.range.last + 1).trimStart()
        return if (rest.length >= 24) rest else text
    }

    /**
     * Returns a compact 1-2 line verification reminder ONLY for deep/high-stakes text replies
     * or when unverified links/claims were caught — never for trivial casual chats.
     */
    fun buildEpistemicCheckNote(
        isDeepOrExplanatory: Boolean,
        hadResearchDossier: Boolean,
        strippedUnverifiedUrls: Int,
        hadCodeReviewCard: Boolean,
    ): String {
        if (hadCodeReviewCard) return ""
        val notes = mutableListOf<String>()
        if (strippedUnverifiedUrls > 0) {
            notes += "$strippedUnverifiedUrls link(s) não confirmado(s) na pesquisa foram removidos automaticamente."
        }
        if (isDeepOrExplanatory) {
            notes += if (hadResearchDossier) {
                "Separar o que veio das fontes citadas do que é recomendação nossa; se o cenário for crítico ou fora do comum, valide com dados e testes reais antes de decidir."
            } else {
                "Isso acelera a análise, mas não substitui validação no mundo real: revise as premissas assumidas e confirme os detalhes críticos (ambiente, regras e restrições) antes de executar."
            }
        }
        if (notes.isEmpty()) return ""
        return "\n\n**Checagem rápida:** ${notes.joinToString(" ")}"
    }

    private fun extractNormalizedUrls(source: String): Set<String> {
        val keys = mutableSetOf<String>()
        ANY_HTTP_URL_REGEX.findAll(source).forEach { m ->
            val raw = m.value.trimEnd('.', ',', ';', ':', ')', ']', '>', '"', '\'')
            normalizeUrlKey(raw)?.let(keys::add)
        }
        return keys
    }

    private fun stripFabricatedUrls(
        markdown: String,
        allowedKeys: Set<String>,
    ): Pair<String, Int> {
        var stripped = 0
        // First handle markdown links [label](https://...)
        var result = MARKDOWN_LINK_REGEX.replace(markdown) { m ->
            val label = m.groupValues[1]
            val url = m.groupValues[2].trim()
            val key = normalizeUrlKey(url)
            if (key != null && key in allowedKeys) {
                m.value
            } else {
                stripped++
                label
            }
        }
        // Then catch bare URLs outside markdown links and outside fenced code blocks
        val segments = result.split("```")
        val rebuilt = segments.mapIndexed { idx, segment ->
            if (idx % 2 == 1) {
                segment
            } else {
                BARE_HTTP_URL_REGEX.replace(segment) { m ->
                    val before = if (m.range.first >= 2) segment.substring(m.range.first - 2, m.range.first) else ""
                    if (before.endsWith("](")) {
                        m.value
                    } else {
                        val cleaned = m.value.trimEnd('.', ',', ';', ':', ')', ']', '>')
                        val trailing = m.value.removePrefix(cleaned)
                        val key = normalizeUrlKey(cleaned)
                        if (key != null && key in allowedKeys) {
                            m.value
                        } else {
                            stripped++
                            "[fonte não confirmada]$trailing"
                        }
                    }
                }
            }
        }
        result = rebuilt.joinToString("```")
        return result to stripped
    }

    private fun normalizeUrlKey(url: String): String? = runCatching {
        val uri = URI(url)
        val host = uri.host?.lowercase()?.removePrefix("www.") ?: return null
        val path = (uri.path ?: "").trimEnd('/')
        val cleanQuery = uri.rawQuery
            ?.split('&')
            ?.map { it.trim() }
            ?.filter { param ->
                if (param.isEmpty()) return@filter false
                val key = param.substringBefore('=').lowercase()
                !key.startsWith("utm_") && key !in TRACKING_PARAMS
            }
            ?.sorted()
            ?.joinToString("&")
            .orEmpty()
        if (cleanQuery.isNotEmpty()) "$host$path?$cleanQuery" else "$host$path"
    }.getOrNull()

    private val TRACKING_PARAMS = setOf("fbclid", "gclid", "msclkid", "ref", "mc_cid", "mc_eid", "igshid")
    private val MARKDOWN_LINK_REGEX = Regex("""\[([^\]]{1,120})\]\((https?://[^)\s]+)\)""")
    private val ANY_HTTP_URL_REGEX = Regex("""https?://[^\s)\]>]+""")
    private val BARE_HTTP_URL_REGEX = Regex("""https?://[^\s)\]>]+""")

    private val SYCOPHANTIC_OPENER_REGEX = Regex(
        """^(?:(?:excelente|ótim[ao]|brilhante|incrível|fantástic[ao]|maravilhos[ao]|genial)\s+(?:pergunta|ideia|observação|colocação|ponto|visão)[!.,:\s—-]*|(?:com\s+certeza|sem\s+dúvida)[!,.]?\s+(?:você\s+(?:está|tem)\s+(?:absolutamente\s+)?(?:cert[ao]|razão))[!.,:\s—-]*|(?:que\s+(?:ideia|pergunta|projeto|visão)\s+(?:incrível|genial|sensacional|fantástic[ao]))[!.,:\s—-]*)""",
        RegexOption.IGNORE_CASE,
    )
    private val EMBEDDED_SYCOPHANCY_REGEX = Regex(
        """(?i)(?:você\s+está\s+absolutamente\s+cert[ao]|concordo\s+100%\s+com\s+tudo|não\s+há\s+nenhuma\s+falha\s+na\s+sua\s+ideia)"""
    )
    private val FAKE_EXECUTION_REGEX = Regex(
        """(?i)\b(?:executei\s+os\s+testes\s+e\s+(?:todos\s+)?passaram|rodei\s+os\s+testes\s+e\s+(?:todos\s+)?passaram|compilei\s+(?:o\s+projeto|o\s+apk|o\s+app)\s+e\s+(?:funcionou|passou)|testei\s+(?:no\s+dispositivo|em\s+produção|no\s+servidor)\s+e\s+funcionou|fiz\s+o\s+deploy\s+(?:com\s+sucesso|em\s+produção)|acessei\s+sua\s+conta|verifiquei\s+em\s+tempo\s+real\s+no\s+seu\s+servidor)\b"""
    )
    private val OVERCONFIDENT_CLAIM_REGEX = Regex(
        """(?i)\b(?:100%\s+garantido\s+que\s+não\s+(?:vai\s+)?falh(?:a|ar)|zero\s+chance\s+de\s+erro|impossível\s+(?:dar\s+erro|falhar)|sem\s+nenhum\s+risco\s+em\s+produção|absolutamente\s+livre\s+de\s+erros|com\s+certeza\s+absoluta\s+vai\s+funcionar)\b"""
    )
}
