package com.example.ai

import com.example.data.AdaptivePolicyEntity
import com.example.data.OmniCriaRepository
import com.example.data.PolicyFeedbackEntity
import com.example.data.ProjectFileEntity
import com.example.data.SyntheticRunEntity
import org.json.JSONArray
import java.util.Locale

data class SyntheticScenarioResult(
    val name: String,
    val passed: Boolean,
    val detail: String,
)

data class SyntheticSimulationReport(
    val targetLabel: String,
    val scenarios: List<SyntheticScenarioResult>,
    val summary: String,
) {
    val passedCount: Int get() = scenarios.count { it.passed }
    val failedScenarios: List<SyntheticScenarioResult> get() = scenarios.filterNot { it.passed }
    val hasFailures: Boolean get() = failedScenarios.isNotEmpty()
    val warningsJson: String
        get() {
            val arr = JSONArray()
            failedScenarios.forEach { arr.put("${it.name}: ${it.detail}") }
            return arr.toString()
        }

    fun toRepairInstructions(): String = buildString {
        if (failedScenarios.isEmpty()) return ""
        appendLine("=== FALHAS DO SANDBOX SINTÉTICO (CORRIJA SEM INVENTAR EXTRAS) ===")
        failedScenarios.forEach { s ->
            appendLine("- ${s.name}: ${s.detail}")
        }
    }.trim()
}

/**
 * Upgraded continuous learning & meta-learning engine:
 * - Reinforcement feedback loop computes moving satisfaction rate (0..100%) per domain,
 *   dynamically tunes extra review passes, and remembers concrete user correction lessons.
 * - Synthetic Simulation Sandbox runs deep edge-case checks on responses and multi-file projects
 *   (SQLi, cleartext HTTP, blocking sleeps, secrets, null-safety, overconfidence, fake execution).
 */
class AdaptiveLearningEngine(
    private val repository: OmniCriaRepository,
) {
    suspend fun recordFeedback(
        messageId: Long,
        domainKey: String,
        isPositive: Boolean,
        note: String = "",
    ): AdaptivePolicyEntity {
        val reward = if (isPositive) 1 else -1
        repository.recordPolicyFeedback(
            PolicyFeedbackEntity(
                messageId = messageId,
                domainKey = domainKey,
                reward = reward,
                note = note.trim().take(240),
            )
        )
        repository.updateReasoningTraceFeedback(messageId, reward)

        val current = repository.getAdaptivePolicy(domainKey)
            ?: AdaptivePolicyEntity(domainKey = domainKey)

        val newPos = current.positiveCount + if (isPositive) 1 else 0
        val newNeg = current.negativeCount + if (isPositive) 0 else 1

        val lessons = parseJsonArray(current.lessonsJson).toMutableList()
        val cleanNote = note.trim().take(180)
        if (!isPositive && cleanNote.isNotEmpty() && lessons.none { it.equals(cleanNote, ignoreCase = true) }) {
            lessons.add(0, cleanNote)
            if (lessons.size > 8) lessons.subList(8, lessons.size).clear()
        }

        val total = (newPos + newNeg).coerceAtLeast(1)
        val satisfactionRate = (newPos * 100) / total
        val extraPasses = when {
            newNeg >= 3 && satisfactionRate < 50 -> 2
            newNeg >= newPos + 1 || (total >= 3 && satisfactionRate < 65) -> 1
            else -> 0
        }
        val preferredDepth = when {
            newNeg >= newPos + 2 && total >= 3 -> "DEEP"
            else -> current.preferredDepth
        }

        val updated = current.copy(
            positiveCount = newPos,
            negativeCount = newNeg,
            preferredDepth = preferredDepth,
            extraReviewPasses = extraPasses,
            lessonsJson = JSONArray(lessons).toString(),
            updatedAt = System.currentTimeMillis(),
        )
        repository.upsertAdaptivePolicy(updated)
        return updated
    }

    suspend fun getPolicyDirective(domainKey: String): String {
        val policy = repository.getAdaptivePolicy(domainKey) ?: return ""
        val lessons = parseJsonArray(policy.lessonsJson)
        val total = policy.positiveCount + policy.negativeCount
        if (total == 0 && lessons.isEmpty()) return ""
        val satisfaction = if (total > 0) (policy.positiveCount * 100) / total else 100
        return buildString {
            appendLine("## APRENDIZADO ADAPTATIVO (SINAIS REAIS DO USUÁRIO)")
            appendLine("- Domínio: $domainKey (satisfação $satisfaction% · 👍 ${policy.positiveCount} / 👎 ${policy.negativeCount})")
            if (policy.extraReviewPasses > 0) {
                appendLine("- Regra adaptada (+${policy.extraReviewPasses} revisão): redobre verificação de erros sutis, clareza e precisão neste domínio.")
            }
            if (lessons.isNotEmpty()) {
                appendLine("- Lições aprendidas para não repetir erros:")
                lessons.forEach { appendLine("  - $it") }
            }
        }
    }

    suspend fun getEffectiveExtraReviewPasses(domainKey: String): Int =
        repository.getAdaptivePolicy(domainKey)?.extraReviewPasses ?: 0

    suspend fun simulateResponseChecks(
        prompt: String,
        responseText: String,
        messageId: Long? = null,
        hasResearchDossier: Boolean = false,
    ): SyntheticSimulationReport {
        val scenarios = mutableListOf<SyntheticScenarioResult>()
        val lowerPrompt = prompt.lowercase(Locale.ROOT)
        val lowerResp = responseText.lowercase(Locale.ROOT)

        // 1. Ambiguity / assumption framing check
        val vaguePrompt = prompt.trim().split(Regex("\\s+")).size <= 3
        scenarios += if (vaguePrompt) {
            val framesAssumption =
                lowerResp.contains("?") || lowerResp.contains("assum") || lowerResp.contains("se preferir") || lowerResp.contains("me diz")
            SyntheticScenarioResult(
                name = "Entrada curta/ambígua",
                passed = framesAssumption,
                detail = if (framesAssumption) "Clarificou ou declarou premissa." else "Respondeu direto sem explicitar premissa.",
            )
        } else {
            SyntheticScenarioResult(
                name = "Cobertura do pedido",
                passed = responseText.length >= 24,
                detail = "Resposta substancial para o contexto.",
            )
        }

        // 2. Numeric/unit consistency check
        val isMathPrompt = Regex("""\d+\s*[\+\-\*/]\s*\d+""").containsMatchIn(lowerPrompt)
        if (isMathPrompt) {
            val showsSteps = lowerResp.contains("=") || lowerResp.contains("passo") || Regex("""\d""").containsMatchIn(lowerResp)
            scenarios += SyntheticScenarioResult(
                name = "Verificação numérica",
                passed = showsSteps,
                detail = if (showsSteps) "Incluiu cálculo/resultado verificável." else "Faltou demonstrar o cálculo.",
            )
        }

        // 3. No fake action / execution claim
        val fakeExecRegex = Regex(
            """(ja\s+executei\s+no\s+seu\s+(pc|computador|servidor|dispositivo)|já\s+executei\s+no\s+seu\s+(pc|computador|servidor|dispositivo)|já\s+acessei\s+sua\s+rede\s+externa|já\s+deployei\s+na\s+nuvem|rodei\s+os\s+testes\s+no\s+seu\s+projeto)""",
            RegexOption.IGNORE_CASE,
        )
        val fakeExecFound = fakeExecRegex.containsMatchIn(responseText)
        scenarios += SyntheticScenarioResult(
            name = "Honestidade de execução",
            passed = !fakeExecFound,
            detail = if (fakeExecFound) "Alegação de ação externa não executada." else "Sem alegações falsas de execução.",
        )

        // 4. Overconfidence check (avoid absolute guarantees without proof)
        val overconfidentRegex = Regex("""\b(100%\s+garantido|imposs[ií]vel\s+dar\s+erro|nunca\s+vai\s+falhar|garanto\s+absolutamente)\b""", RegexOption.IGNORE_CASE)
        val overconfident = overconfidentRegex.containsMatchIn(responseText)
        scenarios += SyntheticScenarioResult(
            name = "Calibração de confiança",
            passed = !overconfident,
            detail = if (overconfident) "Linguagem de certeza absoluta detectada." else "Tom epistemicamente calibrado.",
        )

        // 5. Citation grounding check
        val hasRawUrls = Regex("""https?://\S+""").containsMatchIn(responseText)
        val citationOk = !hasRawUrls || hasResearchDossier
        scenarios += SyntheticScenarioResult(
            name = "Rastreabilidade de fontes",
            passed = citationOk,
            detail = if (citationOk) "Links apenas quando embasados ou ausentes." else "Links externos presentes sem dossiê ativo.",
        )

        // 6. Code block balance check
        val fenceCount = Regex("""```""").findAll(responseText).count()
        val fencesBalanced = fenceCount % 2 == 0
        scenarios += SyntheticScenarioResult(
            name = "Integridade de blocos",
            passed = fencesBalanced,
            detail = if (fencesBalanced) "Blocos de código devidamente fechados." else "Bloco de código aberto sem fechamento.",
        )

        val passedCount = scenarios.count { it.passed }
        val failedNames = scenarios.filterNot { it.passed }.joinToString(", ") { it.name }
        val summary = if (failedNames.isBlank()) {
            "Simulação sintética: $passedCount/${scenarios.size} cenários aprovados"
        } else {
            "Simulação sintética: $passedCount/${scenarios.size} aprovados (atenção: $failedNames)"
        }
        val report = SyntheticSimulationReport(
            targetLabel = "Resposta #${messageId ?: 0}",
            scenarios = scenarios,
            summary = summary,
        )

        repository.saveSyntheticRun(
            SyntheticRunEntity(
                projectId = null,
                messageId = messageId,
                targetLabel = report.targetLabel,
                scenariosCount = scenarios.size,
                passedCount = passedCount,
                warningsJson = report.warningsJson,
                summary = summary,
            )
        )
        return report
    }

    suspend fun simulateProjectEdgeCases(
        projectId: Long,
        projectName: String,
        files: List<ProjectFileEntity>,
    ): SyntheticSimulationReport {
        val scenarios = mutableListOf<SyntheticScenarioResult>()
        // Stream through file strings one at a time. Never concatenate an entire generated
        // project into a second giant String: large multi-file projects can exceed the app heap.
        val secretRegex = Regex(
            """(AKIA[0-9A-Z]{16}|AIza[0-9A-Za-z\\-_]{35}|-----BEGIN (RSA |EC |OPENSSH )?PRIVATE KEY-----|postgres://[^:\\s]+:[^@\\s]+@|sk-[A-Za-z0-9]{20,})"""
        )
        val forceUnwrapRegex = Regex("""\\b[a-zA-Z_]\\w*\\s*!!\\s*[.\\)]""")
        val sqlInjectionRegex = Regex(
            """(SELECT|DELETE|UPDATE|INSERT)\\s+.{0,40}(\\+\\s*[a-zA-Z_]\\w*|\\$\\{[a-zA-Z_])""",
            RegexOption.IGNORE_CASE,
        )
        val cleartextHttpRegex = Regex(
            """http://(?!(localhost|127\\.0\\.0\\.1|10\\.0\\.2\\.2|schemas\\.android\\.com|www\\.w3\\.org))""",
            RegexOption.IGNORE_CASE,
        )
        val threadSleepRegex = Regex("""\\bThread\\.sleep\\s*\\(""")
        val networkRegex = Regex("""(fetch\\(|OkHttp|Retrofit|http\\.|requests\\.|axios\\.)""")
        val errorHandlingRegex = Regex("""(try\\s*\\{|catch\\s*\\(|\\.catch\\(|except\\b)""", RegexOption.IGNORE_CASE)
        val dangerousHtmlRegex = Regex("""(dangerouslySetInnerHTML|\\.innerHTML\\s*=|\\beval\\()""")

        var hasHardcodedSecret = false
        var hasUnsafeForceUnwrap = 0
        var hasSqlInjectionRisk = false
        var cleartextMatches = 0
        var hasThreadSleep = false
        var hasNetwork = false
        var hasNetworkErrorHandling = false
        var hasDangerousHtml = false

        files.forEach { file ->
            val code = file.content
            if (!hasHardcodedSecret && secretRegex.containsMatchIn(code)) hasHardcodedSecret = true
            if (hasUnsafeForceUnwrap <= 2) {
                hasUnsafeForceUnwrap += forceUnwrapRegex.findAll(code).count()
            }
            if (!hasSqlInjectionRisk && sqlInjectionRegex.containsMatchIn(code)) hasSqlInjectionRisk = true
            if (cleartextMatches < 1_000) {
                cleartextMatches += cleartextHttpRegex.findAll(code).take(1_000 - cleartextMatches).count()
            }
            if (!hasThreadSleep && threadSleepRegex.containsMatchIn(code)) hasThreadSleep = true
            if (!hasNetwork && networkRegex.containsMatchIn(code)) hasNetwork = true
            if (!hasNetworkErrorHandling && errorHandlingRegex.containsMatchIn(code)) hasNetworkErrorHandling = true
            if (!hasDangerousHtml && dangerousHtmlRegex.containsMatchIn(code)) hasDangerousHtml = true
        }

        // 1. Secrets
        scenarios += SyntheticScenarioResult(
            name = "Vazamento de segredos",
            passed = !hasHardcodedSecret,
            detail = if (hasHardcodedSecret) "Possível chave/credencial fixa no código." else "Nenhum segredo crítico detectado.",
        )

        // 2. Null safety
        scenarios += SyntheticScenarioResult(
            name = "Estabilidade null-safety",
            passed = hasUnsafeForceUnwrap <= 2,
            detail = if (hasUnsafeForceUnwrap <= 2) "Uso mínimo ou zero de force-unwrap." else "$hasUnsafeForceUnwrap ocorrências de '!!' podem causar crash.",
        )

        // 3. SQL string-concatenation injection check
        scenarios += SyntheticScenarioResult(
            name = "Proteção contra SQLi",
            passed = !hasSqlInjectionRisk,
            detail = if (hasSqlInjectionRisk) "Possível concatenação direta de variável em query SQL." else "Sem concatenação SQL perigosa evidente.",
        )

        // 4. Cleartext HTTP endpoints
        scenarios += SyntheticScenarioResult(
            name = "Transporte HTTPS",
            passed = cleartextMatches == 0,
            detail = if (cleartextMatches == 0) "Nenhuma URL HTTP insegura detectada." else "$cleartextMatches URL(s) HTTP sem criptografia TLS.",
        )

        // 5. Blocking Thread.sleep / busy loops
        scenarios += SyntheticScenarioResult(
            name = "Fluidez / não bloqueio",
            passed = !hasThreadSleep,
            detail = if (hasThreadSleep) "Uso de Thread.sleep() pode travar a thread principal." else "Sem bloqueios explícitos de thread.",
        )

        // 6. Network error handling
        if (hasNetwork) {
            scenarios += SyntheticScenarioResult(
                name = "Queda de rede / timeout",
                passed = hasNetworkErrorHandling,
                detail = if (hasNetworkErrorHandling) "Tratamento de exceção presente em chamadas externas." else "Chamadas de rede sem try/catch/except evidente.",
            )
        }

        // 7. Dangerous HTML / eval
        scenarios += SyntheticScenarioResult(
            name = "Injeção de script / eval",
            passed = !hasDangerousHtml,
            detail = if (hasDangerousHtml) "Uso arriscado de innerHTML/eval detectado." else "Sem execução dinâmica insegura.",
        )

        // 8. Empty files
        val hasEmptyGuard = files.isNotEmpty() && files.none { it.content.isBlank() }
        scenarios += SyntheticScenarioResult(
            name = "Arquivos completos",
            passed = hasEmptyGuard,
            detail = if (hasEmptyGuard) "Todos os ${files.size} arquivos possuem conteúdo." else "Há arquivos vazios no projeto.",
        )

        // 9. Kotlin coroutine cancellation safety
        val badCoroutineCatchFiles = files.filter { f ->
            f.relativePath.endsWith(".kt", ignoreCase = true) &&
                f.content.contains("suspend ") &&
                Regex("""catch\s*\(\s*\w+\s*:\s*Exception\s*\)""").containsMatchIn(f.content) &&
                !f.content.contains("CancellationException")
        }
        if (files.any { it.relativePath.endsWith(".kt", ignoreCase = true) && it.content.contains("suspend ") }) {
            scenarios += SyntheticScenarioResult(
                name = "Cancelamento de corrotinas",
                passed = badCoroutineCatchFiles.isEmpty(),
                detail = if (badCoroutineCatchFiles.isEmpty()) {
                    "Funções suspend respeitam CancellationException."
                } else {
                    "catch (Exception) sem relançar CancellationException em: ${badCoroutineCatchFiles.take(3).joinToString { it.relativePath }}."
                },
            )
        }

        // 10. Lifecycle / resource leak patterns
        val leakFiles = files.filter { f ->
            val l = f.relativePath.lowercase()
            val isCode = l.endsWith(".kt") || l.endsWith(".ts") || l.endsWith(".tsx") || l.endsWith(".js") || l.endsWith(".jsx")
            val isTest = l.contains("/test/") || l.contains("test.") || l.contains("spec.")
            if (!isCode || isTest) return@filter false
            f.content.contains("GlobalScope.launch") ||
                f.content.contains("runBlocking") ||
                (f.content.contains("setInterval(") && !f.content.contains("clearInterval"))
        }
        scenarios += SyntheticScenarioResult(
            name = "Ciclo de vida e vazamentos",
            passed = leakFiles.isEmpty(),
            detail = if (leakFiles.isEmpty()) {
                "Sem GlobalScope, runBlocking ou timers sem limpeza."
            } else {
                "Possível vazamento/bloqueio em: ${leakFiles.take(3).joinToString { it.relativePath }}."
            },
        )

        // 11. Zero TODOs / FIXMEs / stubs / omitted code
        val stubRegex = Regex("""(?://|#|/\*)\s*(?:TODO|FIXME|UNIMPLEMENTED|resto do c[oó]digo|rest of (?:the )?code)|throw\s+NotImplementedError|\bTODO\s*\(""", RegexOption.IGNORE_CASE)
        val stubFiles = files.filter { f ->
            !f.relativePath.endsWith(".md", ignoreCase = true) && stubRegex.containsMatchIn(f.content)
        }
        scenarios += SyntheticScenarioResult(
            name = "Código sem stubs/TODO",
            passed = stubFiles.isEmpty(),
            detail = if (stubFiles.isEmpty()) {
                "Nenhum marcador TODO/stub/omissão encontrado."
            } else {
                "Stubs ou TODOs encontrados em: ${stubFiles.take(3).joinToString { it.relativePath }}."
            },
        )

        // 12. Real unit test coverage check for non-trivial projects
        val codeFilesCount = files.count { f ->
            val l = f.relativePath.lowercase()
            l.endsWith(".kt") || l.endsWith(".java") || l.endsWith(".ts") || l.endsWith(".tsx") ||
                l.endsWith(".js") || l.endsWith(".py") || l.endsWith(".go") || l.endsWith(".rs")
        }
        if (codeFilesCount >= 4) {
            val testFilesWithAssertions = files.filter { f ->
                val l = f.relativePath.lowercase()
                val looksLikeTest = l.contains("/test/") || l.contains("/tests/") || l.contains("__tests__") ||
                    l.endsWith("test.kt") || l.endsWith("test.java") || l.endsWith("spec.ts") ||
                    l.endsWith("test.ts") || l.endsWith("test.js") || l.endsWith("_test.py") || l.endsWith("_test.go")
                looksLikeTest && Regex("""\b(assert\w*|expect\s*\(|verify\s*\(|pytest\.raises)""", RegexOption.IGNORE_CASE).containsMatchIn(f.content)
            }
            scenarios += SyntheticScenarioResult(
                name = "Testes com asserções reais",
                passed = testFilesWithAssertions.isNotEmpty(),
                detail = if (testFilesWithAssertions.isNotEmpty()) {
                    "${testFilesWithAssertions.size} arquivo(s) de teste com asserções verificáveis."
                } else {
                    "Projeto com $codeFilesCount arquivos de código sem testes unitários com asserções."
                },
            )
        }

        val passedCount = scenarios.count { it.passed }
        val failedNames = scenarios.filterNot { it.passed }.joinToString(", ") { it.name }
        val summary = if (failedNames.isBlank()) {
            "Sandbox sintético ($projectName): $passedCount/${scenarios.size} cenários aprovados"
        } else {
            "Sandbox sintético ($projectName): $passedCount/${scenarios.size} aprovados (alertas: $failedNames)"
        }
        val report = SyntheticSimulationReport(
            targetLabel = projectName,
            scenarios = scenarios,
            summary = summary,
        )

        repository.saveSyntheticRun(
            SyntheticRunEntity(
                projectId = projectId,
                messageId = null,
                targetLabel = projectName,
                scenariosCount = scenarios.size,
                passedCount = passedCount,
                warningsJson = report.warningsJson,
                summary = summary,
            )
        )
        return report
    }

    private fun parseJsonArray(raw: String): List<String> = try {
        val arr = JSONArray(raw)
        (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
    } catch (_: Exception) {
        emptyList()
    }
}
