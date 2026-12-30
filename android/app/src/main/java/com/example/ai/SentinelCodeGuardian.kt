package com.example.ai

import android.util.Log
import com.example.data.ProjectFileEntity
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject

private const val SENTINEL_TAG = "SentinelCodeGuardian"
private const val CONTRACT_PRIMARY_TIMEOUT_MS = 110_000L
private const val CONTRACT_FALLBACK_TIMEOUT_MS = 70_000L
private const val ADVERSARIAL_PRIMARY_TIMEOUT_MS = 150_000L
private const val ADVERSARIAL_FALLBACK_TIMEOUT_MS = 95_000L
private const val DIAGNOSIS_PRIMARY_TIMEOUT_MS = 140_000L
private const val DIAGNOSIS_FALLBACK_TIMEOUT_MS = 85_000L

enum class SentinelSeverity {
    BLOCKING,
    WARNING,
}

enum class SentinelCategory(val labelPt: String) {
    SECURITY("Segurança"),
    LOGIC("Lógica"),
    MAINTAINABILITY("Manutenção"),
    UX_ACCESSIBILITY("UX e acessibilidade"),
    SCOPE("Escopo"),
}

data class SentinelFinding(
    val category: SentinelCategory,
    val severity: SentinelSeverity,
    val filePath: String,
    val lineHint: Int? = null,
    val message: String,
    val fixGuidance: String,
) {
    fun toCompactLine(): String {
        val loc = if (lineHint != null && lineHint > 0) "$filePath:$lineHint" else filePath
        val level = if (severity == SentinelSeverity.BLOCKING) "BLOQUEANTE" else "AVISO"
        return "[$level · ${category.labelPt}] $loc — $message"
    }
}

data class SentinelScanResult(
    val findings: List<SentinelFinding>,
) {
    val blockingFindings: List<SentinelFinding>
        get() = findings.filter { it.severity == SentinelSeverity.BLOCKING }

    val warnings: List<SentinelFinding>
        get() = findings.filter { it.severity == SentinelSeverity.WARNING }

    val hasBlocking: Boolean
        get() = blockingFindings.isNotEmpty()

    fun toPromptReport(maxItems: Int = 28): String {
        if (findings.isEmpty()) return ""
        return buildString {
            appendLine("=== ACHADOS DETERMINÍSTICOS DO ESCUDO SENTINEL ===")
            val ordered = blockingFindings + warnings
            ordered.take(maxItems).forEach { f ->
                appendLine("- ${f.toCompactLine()} | Correção: ${f.fixGuidance}")
            }
        }.trim()
    }
}

data class SentinelProductContract(
    val businessRules: List<String> = emptyList(),
    val validationRules: List<String> = emptyList(),
    val requiredStates: List<String> = emptyList(),
    val accessibilityRules: List<String> = emptyList(),
    val assumptions: List<String> = emptyList(),
    val outOfScopeGuard: List<String> = emptyList(),
    val designWhy: String = "",
    val reviewQuestions: List<String> = emptyList(),
) {
    fun toPromptBlock(): String {
        if (businessRules.isEmpty() && validationRules.isEmpty() && assumptions.isEmpty()) return ""
        return buildString {
            appendLine("=== CONTRATO DE PRODUTO, SEGURANÇA E ESCOPO (ESCUDO SENTINEL) ===")
            if (businessRules.isNotEmpty()) {
                appendLine("Regras de negócio assumidas:")
                businessRules.take(6).forEach { appendLine("- $it") }
            }
            if (validationRules.isNotEmpty()) {
                appendLine("Validações e limites obrigatórios:")
                validationRules.take(6).forEach { appendLine("- $it") }
            }
            if (requiredStates.isNotEmpty()) {
                appendLine("Estados obrigatórios de experiência:")
                requiredStates.take(5).forEach { appendLine("- $it") }
            }
            if (accessibilityRules.isNotEmpty()) {
                appendLine("Acessibilidade e usabilidade:")
                accessibilityRules.take(5).forEach { appendLine("- $it") }
            }
            if (assumptions.isNotEmpty()) {
                appendLine("Suposições seguras adotadas (não invente extras escondidos):")
                assumptions.take(6).forEach { appendLine("- $it") }
            }
            if (outOfScopeGuard.isNotEmpty()) {
                appendLine("FORA DE ESCOPO (PROIBIDO inventar ou adicionar sem pedido):")
                outOfScopeGuard.take(6).forEach { appendLine("- $it") }
            }
            append("Mantenha o código simples, enxuto, legível e estritamente fiel ao pedido + regras acima.")
        }.trim()
    }
}

data class SentinelDiagnosis(
    val symptomMapping: String = "",
    val hypotheses: List<String> = emptyList(),
    val eliminatedHypotheses: List<String> = emptyList(),
    val confirmedRootCause: String = "",
    val minimalPatchPlan: String = "",
    val regressionTargets: List<String> = emptyList(),
    val edgeCaseTests: List<String> = emptyList(),
) {
    fun toPromptBlock(): String {
        if (confirmedRootCause.isBlank() && minimalPatchPlan.isBlank()) return ""
        return buildString {
            appendLine("=== DIAGNÓSTICO DE CAUSA RAIZ (DEPURAÇÃO MULTI-HIPÓTESE SENTINEL) ===")
            if (symptomMapping.isNotBlank()) appendLine("Fluxo mapeado: $symptomMapping")
            if (hypotheses.isNotEmpty()) {
                appendLine("Hipóteses avaliadas:")
                hypotheses.take(4).forEach { appendLine("- $it") }
            }
            if (eliminatedHypotheses.isNotEmpty()) {
                appendLine("Descartadas por evidência:")
                eliminatedHypotheses.take(3).forEach { appendLine("- $it") }
            }
            if (confirmedRootCause.isNotBlank()) {
                appendLine("Causa raiz confirmada: $confirmedRootCause")
            }
            if (minimalPatchPlan.isNotBlank()) {
                appendLine("Plano de patch mínimo cirúrgico (sem reescrita desnecessária): $minimalPatchPlan")
            }
            if (regressionTargets.isNotEmpty()) {
                appendLine("Arquivos/fluxos para checar regressão: ${regressionTargets.take(5).joinToString(", ")}")
            }
            if (edgeCaseTests.isNotEmpty()) {
                appendLine("Testes de borda recomendados:")
                edgeCaseTests.take(4).forEach { appendLine("- $it") }
            }
        }.trim()
    }
}

data class SentinelAuditReport(
    val blockingFindings: List<SentinelFinding>,
    val warnings: List<SentinelFinding>,
    val summary: String,
    val passed: Boolean,
    val healthScore: Int = computeHealthScore(blockingFindings, warnings),
) {
    companion object {
        fun computeHealthScore(
            blocking: List<SentinelFinding>,
            warnings: List<SentinelFinding>,
        ): Int {
            var penalty = 0
            blocking.forEach { f ->
                penalty += if (f.category == SentinelCategory.SECURITY) 28 else 20
            }
            warnings.forEach { f ->
                penalty += when (f.category) {
                    SentinelCategory.SECURITY -> 8
                    SentinelCategory.LOGIC -> 6
                    else -> 4
                }
            }
            return (100 - penalty).coerceIn(0, 100)
        }
    }
}

class SentinelCodeGuardian(
    private val customAiConfigProvider: () -> CustomAiConfig = { CustomAiConfig() },
    private val customAiClient: CustomAiClient = CustomAiClient(),
) {

    private val contractSchema = Schema.obj(
        properties = mapOf(
            "businessRules" to Schema.array(
                items = Schema.string(),
                description = "Até 5 regras prudentes de negócio deduzidas do pedido.",
            ),
            "validationRules" to Schema.array(
                items = Schema.string(),
                description = "Até 5 validações de entrada, limites e proteção de dados.",
            ),
            "requiredStates" to Schema.array(
                items = Schema.string(),
                description = "Estados de tela/fluxo necessários (ex.: carregando, vazio, erro amigável, sucesso, confirmação de exclusão).",
            ),
            "accessibilityRules" to Schema.array(
                items = Schema.string(),
                description = "Regras essenciais de usabilidade, leitura de tela, foco/teclado, responsividade e área confortável de toque.",
            ),
            "assumptions" to Schema.array(
                items = Schema.string(),
                description = "Lista curta e transparente (2 a 4 itens) das suposições seguras assumidas quando o pedido não detalhou tudo.",
            ),
            "outOfScopeGuard" to Schema.array(
                items = Schema.string(),
                description = "Até 5 coisas/regras/módulos que NÃO devem ser inventados sem o usuário pedir.",
            ),
            "designWhy" to Schema.string(
                description = "1 frase direta explicando o porquê principal da arquitetura/separação escolhida, em linguagem simples.",
            ),
            "reviewQuestions" to Schema.array(
                items = Schema.string(),
                description = "Exatamente 1 ou 2 perguntas curtas e práticas para o usuário revisar, testar casos de borda ou questionar decisões do código.",
            ),
        ),
    )

    private val adversarialSchema = Schema.obj(
        properties = mapOf(
            "summary" to Schema.string(
                description = "Resumo objetivo (1 a 2 frases) da auditoria adversarial em português simples.",
            ),
            "findings" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "category" to Schema.enumeration(
                            values = listOf("SECURITY", "LOGIC", "MAINTAINABILITY", "UX_ACCESSIBILITY", "SCOPE"),
                            description = "Categoria do achado.",
                        ),
                        "severity" to Schema.enumeration(
                            values = listOf("BLOCKING", "WARNING"),
                            description = "BLOCKING para falha real de segurança, bug lógico, validação ausente, código incompleto ou regra inventada fora do pedido; WARNING para melhoria não crítica.",
                        ),
                        "filePath" to Schema.string(
                            description = "Caminho relativo do arquivo afetado (ou 'geral' se transversal).",
                        ),
                        "message" to Schema.string(
                            description = "Descrição concreta em português simples, sem jargões obscuros.",
                        ),
                        "fixGuidance" to Schema.string(
                            description = "Correção cirúrgica mínima e clara.",
                        ),
                    ),
                ),
                description = "Até 14 achados concretos e verificáveis no código fornecido.",
            ),
        ),
    )

    private val diagnosisSchema = Schema.obj(
        properties = mapOf(
            "symptomMapping" to Schema.string(
                description = "Mapeamento curto do fluxo: entrada -> estado -> onde diverge do esperado.",
            ),
            "hypotheses" to Schema.array(
                items = Schema.string(),
                description = "De 2 a 4 hipóteses técnicas concorrentes para explicar a falha.",
            ),
            "eliminatedHypotheses" to Schema.array(
                items = Schema.string(),
                description = "Hipóteses descartadas com base nas evidências reais dos arquivos/erros.",
            ),
            "confirmedRootCause" to Schema.string(
                description = "Causa raiz mais provável confirmada por evidência real.",
            ),
            "minimalPatchPlan" to Schema.string(
                description = "Plano de correção mínima e cirúrgica (sem mascarar o sintoma com bloco vazio).",
            ),
            "regressionTargets" to Schema.array(
                items = Schema.string(),
                description = "Arquivos ou fluxos dependentes que precisam ser revalidados.",
            ),
            "edgeCaseTests" to Schema.array(
                items = Schema.string(),
                description = "Até 3 cenários de borda para testar e impedir que o erro volte.",
            ),
        ),
    )

    private val contractSystemText = """
        Você é o módulo de Contrato de Produto e Escopo do Escudo Sentinel.
        Sua função é evitar lacunas de negócio, UX e acessibilidade E impedir que a IA invente funcionalidades que o usuário não pediu.
        Regras:
        - Se o pedido não detalhar regras de negócio/UX/acessibilidade, assuma padrões seguros e práticos e liste claramente o que assumiu em `assumptions`.
        - Proteja o escopo: liste em `outOfScopeGuard` extras desnecessários que NÃO foram pedidos.
        - Escreva tudo em português simples, claro e direto, sem jargões técnicos pesados ou siglas crípticas.
        - Nunca mencione nomes internos de sistemas ou padrões de segurança por código.
    """.trimIndent()

    private val adversarialSystemText = """
        Você é o Auditor Adversarial do Escudo Sentinel.
        Examine o código real buscando erros que revisões otimistas costumam deixar passar:
        1. Segurança real: chaves/credenciais fixas, falta de validação de entrada e limites, consultas ou comandos montados com texto do usuário, renderização HTML dinâmica insegura, links ou caminhos de arquivo sem filtro, chamadas externas sem restrição de endereço, senhas/sessões mal protegidas, acesso a dados sem checagem de permissão e CORS aberto junto com credenciais.
        2. Bugs e lógica torta: nulabilidade, divisão por zero, índices fora de limite, estado obsoleto, condição de corrida, timers/listeners sem limpeza, tratamento de erro que esconde falha ou cancelamento engolido.
        3. Manutenção e simplicidade: verbosidade excessiva, abstrações inventadas, duplicação óbvia ou código difícil de manter.
        4. Escopo e regras inventadas: qualquer funcionalidade, cobrança, fluxo ou regra de negócio que o usuário NÃO pediu e não faz parte do contrato assumido.
        5. UX e acessibilidade: falta de estados de carregando/vazio/erro, falta de confirmação em ação destrutiva, falta de rótulos acessíveis, adaptação ruim para telas pequenas ou alvos de clique pequenos demais.
        Use `BLOCKING` somente para problemas reais e concretos que devem impedir a entrega. Use português simples e direto, sem siglas técnicas obscuras.
    """.trimIndent()

    private val diagnosisSystemText = """
        Você é o Depurador Multi-Hipótese do Escudo Sentinel.
        Quando há erro complexo ou achado bloqueante, execute rigorosamente os 5 passos:
        1. Mapeie entrada, estado, arquivos envolvidos e o ponto exato de divergência.
        2. Formule de 2 a 4 hipóteses concorrentes (estado obsoleto, concorrência, contrato incompatível entre arquivos, borda/nulo, regra de negócio ou ciclo de vida).
        3. Elimine hipóteses usando apenas evidências reais do código e do relato de erro.
        4. Confirme a causa raiz real (proibido sugerir try/catch vazio ou valor mágico para esconder sintoma).
        5. Defina o patch mínimo cirúrgico, os alvos de regressão cruzada e testes de borda.
        Escreva em português simples e objetivo.
    """.trimIndent()

    private fun jsonConfig(
        schema: Schema,
        maxTokens: Int = 8192,
        level: ThinkingLevel = ThinkingLevel.LOW,
    ) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = schema
        maxOutputTokens = maxTokens
        thinkingConfig = thinkingConfig { thinkingLevel = level }
    }

    private val primaryContractModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = jsonConfig(contractSchema, level = ThinkingLevel.LOW),
            systemInstruction = content { text(contractSystemText) },
        )
    }
    private val fallbackContractModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = jsonConfig(contractSchema, level = ThinkingLevel.MINIMAL),
            systemInstruction = content { text(contractSystemText) },
        )
    }
    private val tertiaryContractModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            generationConfig = jsonConfig(contractSchema, level = ThinkingLevel.LOW),
            systemInstruction = content { text(contractSystemText) },
        )
    }

    private val primaryAdversarialModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = jsonConfig(adversarialSchema, level = ThinkingLevel.LOW),
            systemInstruction = content { text(adversarialSystemText) },
        )
    }
    private val fallbackAdversarialModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = jsonConfig(adversarialSchema, level = ThinkingLevel.MINIMAL),
            systemInstruction = content { text(adversarialSystemText) },
        )
    }
    private val tertiaryAdversarialModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            generationConfig = jsonConfig(adversarialSchema, level = ThinkingLevel.LOW),
            systemInstruction = content { text(adversarialSystemText) },
        )
    }

    private val primaryDiagnosisModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = jsonConfig(diagnosisSchema, level = ThinkingLevel.LOW),
            systemInstruction = content { text(diagnosisSystemText) },
        )
    }
    private val fallbackDiagnosisModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = jsonConfig(diagnosisSchema, level = ThinkingLevel.MINIMAL),
            systemInstruction = content { text(diagnosisSystemText) },
        )
    }
    private val tertiaryDiagnosisModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            generationConfig = jsonConfig(diagnosisSchema, level = ThinkingLevel.LOW),
            systemInstruction = content { text(diagnosisSystemText) },
        )
    }

    private suspend fun invokeJson(
        systemText: String,
        jsonHint: String,
        prompt: String,
        primary: GenerativeModel,
        fallback: GenerativeModel,
        tertiary: GenerativeModel,
        primaryTimeoutMs: Long,
        fallbackTimeoutMs: Long,
    ): String {
        val customConfig = customAiConfigProvider()
        if (customConfig.isCustomActive) {
            return customAiClient.generateChat(
                config = customConfig,
                systemPrompt = "$systemText\n\n$jsonHint",
                messages = listOf(CustomChatMessage(role = "user", text = prompt)),
                jsonMode = true,
                maxTokens = 8192,
                timeoutMs = primaryTimeoutMs,
            )
        }
        val attempts = listOf(
            Triple(primary, primaryTimeoutMs, 0L),
            Triple(fallback, fallbackTimeoutMs, 1_000L),
            Triple(tertiary, fallbackTimeoutMs, 1_800L),
        )
        var lastError: Exception? = null
        var appCheckRefreshed = false
        for ((idx, spec) in attempts.withIndex()) {
            val (model, timeoutMs, waitMs) = spec
            if (waitMs > 0L) delay(waitMs)
            try {
                return withTimeout(timeoutMs) {
                    val buf = StringBuilder()
                    model.generateContentStream(content { text(prompt) }).collect { chunk ->
                        val delta = chunk.text
                        if (!delta.isNullOrEmpty()) buf.append(delta)
                    }
                    buf.toString()
                }
            } catch (e: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                lastError = e
                Log.w(SENTINEL_TAG, "Sentinel attempt ${idx + 1} timed out", e)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (ResilientAiErrors.isAppCheckOrAuthFailure(e)) {
                    lastError = e
                    Log.w(SENTINEL_TAG, "Sentinel attempt ${idx + 1} hit App Check/auth failure: ${e.message}", e)
                    if (!appCheckRefreshed) {
                        appCheckRefreshed = true
                        refreshAppCheckToken(forceRefresh = true)
                        delay(700L)
                        try {
                            return withTimeout(timeoutMs) {
                                val buf = StringBuilder()
                                model.generateContentStream(content { text(prompt) }).collect { chunk ->
                                    val delta = chunk.text
                                    if (!delta.isNullOrEmpty()) buf.append(delta)
                                }
                                buf.toString()
                            }
                        } catch (retryEx: CancellationException) {
                            throw retryEx
                        } catch (retryEx: Exception) {
                            lastError = retryEx
                            if (!ResilientAiErrors.isTransientFailure(retryEx) && !ResilientAiErrors.isAppCheckOrAuthFailure(retryEx)) throw retryEx
                            continue
                        }
                    }
                    if (idx >= 1) throw e
                    continue
                }
                if (!ResilientAiErrors.isTransientFailure(e)) throw e
                lastError = e
                Log.w(SENTINEL_TAG, "Sentinel attempt ${idx + 1} transient error", e)
            }
        }
        throw lastError ?: IllegalStateException("Escudo Sentinel temporariamente indisponível.")
    }

    /**
     * Layer 1: Builds a lean product, UX, accessibility, assumption, and anti-invention contract
     * before code generation begins.
     */
    suspend fun buildProductContract(
        userPrompt: String,
        targetKind: String,
        existingSummary: String = "",
    ): SentinelProductContract {
        val prompt = buildString {
            appendLine("Tipo de entrega: $targetKind")
            if (existingSummary.isNotBlank()) {
                appendLine("Contexto existente: ${existingSummary.take(2_000)}")
            }
            appendLine()
            appendLine("Pedido do usuário:")
            append(userPrompt.take(5_000))
        }
        val raw = runCatching {
            invokeJson(
                systemText = contractSystemText,
                jsonHint = """Retorne SOMENTE JSON válido: {"businessRules":["..."],"validationRules":["..."],"requiredStates":["..."],"accessibilityRules":["..."],"assumptions":["..."],"outOfScopeGuard":["..."],"designWhy":"...","reviewQuestions":["..."]}""",
                prompt = prompt,
                primary = primaryContractModel,
                fallback = fallbackContractModel,
                tertiary = tertiaryContractModel,
                primaryTimeoutMs = CONTRACT_PRIMARY_TIMEOUT_MS,
                fallbackTimeoutMs = CONTRACT_FALLBACK_TIMEOUT_MS,
            )
        }.onFailure { e ->
            if (e is CancellationException) throw e
            Log.w(SENTINEL_TAG, "Product contract fallback used", e)
        }.getOrNull()

        if (raw.isNullOrBlank()) {
            return SentinelProductContract(
                validationRules = listOf("Validar entradas vazias, formatos e limites antes de processar ou salvar."),
                requiredStates = listOf("Estados claros de carregando, vazio, erro amigável e sucesso."),
                accessibilityRules = listOf("Rótulos legíveis em controles, boa área de toque e adaptação a telas pequenas."),
                assumptions = listOf(
                    "Entradas inválidas exibem aviso amigável sem apagar o que você digitou.",
                    "Ações que apagam ou descartam dados pedem confirmação.",
                ),
                outOfScopeGuard = listOf("Não adicionar login, cobrança, painéis extras ou integrações não pedidas."),
                designWhy = "Separei a validação e a lógica principal da camada visual para facilitar manutenção e evitar que erros de tela gravem dados inválidos.",
                reviewQuestions = listOf(
                    "O que acontece se você enviar um campo vazio, negativo ou dois cliques seguidos no fluxo principal?",
                    "As regras de acesso e validação batem com o que o seu produto realmente precisa?",
                ),
            )
        }

        return runCatching {
            val json = JSONObject(raw)
            SentinelProductContract(
                businessRules = json.readStringList("businessRules", 6),
                validationRules = json.readStringList("validationRules", 6),
                requiredStates = json.readStringList("requiredStates", 5),
                accessibilityRules = json.readStringList("accessibilityRules", 5),
                assumptions = json.readStringList("assumptions", 6),
                outOfScopeGuard = json.readStringList("outOfScopeGuard", 6),
                designWhy = json.optString("designWhy", "").trim(),
                reviewQuestions = json.readStringList("reviewQuestions", 2),
            )
        }.getOrElse {
            SentinelProductContract(
                assumptions = listOf("Validação de entradas e confirmação em ações destrutivas aplicadas por padrão."),
                designWhy = "A lógica central ficou separada da interface para simplificar ajustes futuros.",
                reviewQuestions = listOf("Confira se os estados de erro e os limites de entrada atendem ao uso real do seu produto."),
            )
        }
    }

    /**
     * Layer 3 (deterministic, zero hallucination): scans a list of project files for concrete
     * security, logic, maintainability, and UX/accessibility defects.
     */
    fun scanDeterministically(files: List<ProjectFileEntity>): SentinelScanResult =
        SentinelStaticRules.scanFiles(files)

    /**
     * Deterministic scan for a single file, Canvas HTML artifact, or code block snippet.
     */
    fun scanSingleSnippet(path: String, code: String): SentinelScanResult =
        SentinelStaticRules.scanSnippet(path, code)

    /**
     * Layer 4: Independent adversarial AI audit checking security, logic, scope adherence
     * (anti-invention), maintainability bloat, and UX/accessibility.
     * Merges deterministic findings so AI optimism can never hide a real blocking issue.
     */
    suspend fun auditAdversarially(
        userPrompt: String,
        files: List<ProjectFileEntity>,
        contract: SentinelProductContract?,
        deterministicScan: SentinelScanResult,
    ): SentinelAuditReport {
        val mergedBlocking = deterministicScan.blockingFindings.toMutableList()
        val mergedWarnings = deterministicScan.warnings.toMutableList()

        val excerptBlock = buildString {
            var remaining = 26_000
            val prioritized = files.sortedByDescending { f ->
                val l = f.relativePath.lowercase()
                when {
                    l.contains("auth") || l.contains("security") || l.contains("api") || l.contains("server") || l.contains("route") -> 5
                    l.contains("db") || l.contains("dao") || l.contains("repository") || l.contains("sql") -> 4
                    l.contains("viewmodel") || l.contains("controller") || l.contains("service") || l.contains("engine") -> 3
                    l.endsWith(".html") || l.endsWith(".kt") || l.endsWith(".ts") || l.endsWith(".tsx") || l.endsWith(".js") || l.endsWith(".py") -> 2
                    else -> 1
                }
            }
            for (f in prioritized) {
                if (remaining <= 0) break
                val take = minOf(3_400, remaining)
                val snippet = addLineNumbers(f.content.take(take))
                appendLine("--- ${f.relativePath} ---")
                appendLine(snippet)
                appendLine()
                remaining -= snippet.length
            }
        }

        val prompt = buildString {
            appendLine("=== AUDITORIA ADVERSARIAL ESCUDO SENTINEL ===")
            appendLine("Pedido original do usuário:")
            appendLine(userPrompt.take(4_500))
            if (contract != null) {
                appendLine()
                appendLine(contract.toPromptBlock())
            }
            if (deterministicScan.findings.isNotEmpty()) {
                appendLine()
                appendLine(deterministicScan.toPromptReport(16))
            }
            appendLine()
            appendLine("=== TRECHOS REAIS DO CÓDIGO (${files.size} arquivos) ===")
            append(excerptBlock)
        }

        val raw = runCatching {
            invokeJson(
                systemText = adversarialSystemText,
                jsonHint = """Retorne SOMENTE JSON válido: {"summary":"...","findings":[{"category":"SECURITY|LOGIC|MAINTAINABILITY|UX_ACCESSIBILITY|SCOPE","severity":"BLOCKING|WARNING","filePath":"...","message":"...","fixGuidance":"..."}]}""",
                prompt = prompt,
                primary = primaryAdversarialModel,
                fallback = fallbackAdversarialModel,
                tertiary = tertiaryAdversarialModel,
                primaryTimeoutMs = ADVERSARIAL_PRIMARY_TIMEOUT_MS,
                fallbackTimeoutMs = ADVERSARIAL_FALLBACK_TIMEOUT_MS,
            )
        }.onFailure { e ->
            if (e is CancellationException) throw e
            Log.w(SENTINEL_TAG, "Adversarial audit fallback to deterministic scan", e)
        }.getOrNull()

        var summary = if (mergedBlocking.isEmpty()) {
            "Varredura automática sem bloqueios críticos encontrados."
        } else {
            "${mergedBlocking.size} ponto(s) bloqueante(s) encontrado(s) pelo Escudo Sentinel."
        }

        if (!raw.isNullOrBlank()) {
            runCatching {
                val json = JSONObject(raw)
                val aiSummary = json.optString("summary", "").trim()
                if (aiSummary.isNotBlank()) summary = aiSummary
                val arr = json.optJSONArray("findings")
                if (arr != null) {
                    for (i in 0 until arr.length().coerceAtMost(14)) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val msg = obj.optString("message", "").trim()
                        if (msg.isBlank()) continue
                        val cat = runCatching {
                            SentinelCategory.valueOf(obj.optString("category", "LOGIC").uppercase())
                        }.getOrDefault(SentinelCategory.LOGIC)
                        val sev = runCatching {
                            SentinelSeverity.valueOf(obj.optString("severity", "WARNING").uppercase())
                        }.getOrDefault(SentinelSeverity.WARNING)
                        val finding = SentinelFinding(
                            category = cat,
                            severity = sev,
                            filePath = obj.optString("filePath", "geral").trim().ifBlank { "geral" },
                            message = msg,
                            fixGuidance = obj.optString("fixGuidance", "Corrija de forma mínima e segura.").trim(),
                        )
                        val target = if (sev == SentinelSeverity.BLOCKING) mergedBlocking else mergedWarnings
                        val normPath = SentinelStaticRules.normalizePath(finding.filePath)
                        if (target.none {
                                SentinelStaticRules.normalizePath(it.filePath) == normPath &&
                                    it.message.equals(finding.message, ignoreCase = true)
                            }
                        ) {
                            target += finding
                        }
                    }
                }
            }
        }

        val finalBlocking = mergedBlocking.distinctBy {
            "${SentinelStaticRules.normalizePath(it.filePath)}|${it.message.lowercase()}"
        }
        val finalWarnings = mergedWarnings.distinctBy {
            "${SentinelStaticRules.normalizePath(it.filePath)}|${it.message.lowercase()}"
        }
        return SentinelAuditReport(
            blockingFindings = finalBlocking,
            warnings = finalWarnings,
            summary = summary,
            passed = finalBlocking.isEmpty(),
        )
    }

    /**
     * Layer 5: 5-step multi-hypothesis complex error debugger.
     */
    suspend fun diagnoseRootCause(
        errorReport: String,
        relevantCodeContext: String,
        userPrompt: String = "",
        alreadyTriedFixes: List<String> = emptyList(),
    ): SentinelDiagnosis {
        if (errorReport.isBlank() && relevantCodeContext.isBlank()) return SentinelDiagnosis()
        val prompt = buildString {
            appendLine("=== PROTOCOLO 5 PASSOS DE DEPURAÇÃO COMPLEXA ===")
            if (userPrompt.isNotBlank()) {
                appendLine("Objetivo original: ${userPrompt.take(2_000)}")
                appendLine()
            }
            if (alreadyTriedFixes.isNotEmpty()) {
                appendLine("=== TENTATIVAS ANTERIORES QUE NÃO RESOLVERAM (PROIBIDO REPETIR A MESMA ABORDAGEM) ===")
                alreadyTriedFixes.takeLast(8).forEach { appendLine("- $it") }
                appendLine()
            }
            appendLine("Erros / sintomas observados:")
            appendLine(errorReport.take(5_000))
            if (relevantCodeContext.isNotBlank()) {
                appendLine()
                appendLine("Código real envolvido e arquivos vizinhos (com números de linha):")
                append(addLineNumbers(relevantCodeContext.take(20_000)))
            }
        }
        val raw = runCatching {
            invokeJson(
                systemText = diagnosisSystemText,
                jsonHint = """Retorne SOMENTE JSON válido: {"symptomMapping":"...","hypotheses":["..."],"eliminatedHypotheses":["..."],"confirmedRootCause":"...","minimalPatchPlan":"...","regressionTargets":["..."],"edgeCaseTests":["..."]}""",
                prompt = prompt,
                primary = primaryDiagnosisModel,
                fallback = fallbackDiagnosisModel,
                tertiary = tertiaryDiagnosisModel,
                primaryTimeoutMs = DIAGNOSIS_PRIMARY_TIMEOUT_MS,
                fallbackTimeoutMs = DIAGNOSIS_FALLBACK_TIMEOUT_MS,
            )
        }.onFailure { e ->
            if (e is CancellationException) throw e
            Log.w(SENTINEL_TAG, "Root-cause diagnosis skipped", e)
        }.getOrNull() ?: return SentinelDiagnosis()

        return runCatching {
            val json = JSONObject(raw)
            SentinelDiagnosis(
                symptomMapping = json.optString("symptomMapping", "").trim(),
                hypotheses = json.readStringList("hypotheses", 4),
                eliminatedHypotheses = json.readStringList("eliminatedHypotheses", 3),
                confirmedRootCause = json.optString("confirmedRootCause", "").trim(),
                minimalPatchPlan = json.optString("minimalPatchPlan", "").trim(),
                regressionTargets = json.readStringList("regressionTargets", 5),
                edgeCaseTests = json.readStringList("edgeCaseTests", 3),
            )
        }.getOrElse { SentinelDiagnosis() }
    }

    /**
     * Builds the concise active-learning summary block ("Notas rápidas do Sentinel")
     * appended to code, Canvas, and project deliveries. Plain builder-friendly Portuguese.
     */
    fun buildActiveReviewCard(
        contract: SentinelProductContract?,
        blockingRemaining: List<SentinelFinding>,
        warnings: List<SentinelFinding>,
        filesChecked: Int = 0,
        blockingAutoFixed: Int = 0,
        requiresRealEnvTestNote: String = "integração com seu ambiente real, credenciais externas e testes em dispositivo final.",
    ): String {
        val why = contract?.designWhy?.takeIf { it.isNotBlank() }
            ?: "separei validação e regras principais da camada de apresentação para facilitar ajustes e evitar efeitos colaterais."
        val assumptionsList = contract?.assumptions?.takeIf { it.isNotEmpty() }?.take(3)
            ?: listOf("entradas inválidas mostram aviso amigável e ações destrutivas pedem confirmação.")
        val assumptionsText = assumptionsList.joinToString("; ")
        val healthScore = SentinelAuditReport.computeHealthScore(blockingRemaining, warnings)
        val scopeStats = buildList {
            add("nota automática $healthScore/100")
            if (filesChecked > 0) add("$filesChecked arquivo(s) checado(s)")
            if (blockingAutoFixed > 0) add("$blockingAutoFixed bloqueio(s) corrigido(s) automaticamente")
        }.joinToString(", ").let { if (it.isNotBlank()) " [$it]" else "" }
        val autoStatus = if (blockingRemaining.isEmpty()) {
            val warnPart = if (warnings.isNotEmpty()) {
                " (${warnings.size} sugestão(ões) leve(s) de melhoria)"
            } else ""
            "sem credenciais fixas, validação/fluxo revisados e nenhum bloqueio crítico$scopeStats$warnPart."
        } else {
            "**entrega parcial**$scopeStats — ainda restam ${blockingRemaining.size} ponto(s) para resolver: ${blockingRemaining.take(2).joinToString("; ") { "${it.filePath} (${it.message})" }}."
        }
        val questions = contract?.reviewQuestions?.filter { it.isNotBlank() }?.take(2).orEmpty().ifEmpty {
            listOf(
                "o que acontece se você enviar entrada vazia, valor limite ou duas ações seguidas?",
                "confira se as regras de validação e permissão batem exatamente com o seu produto.",
            )
        }
        val formattedQuestions = questions.mapIndexed { idx, q -> "*(${idx + 1})* $q" }.joinToString(" ")
        return buildString {
            appendLine()
            appendLine()
            appendLine("**Notas rápidas do Sentinel** *(o que realmente foi checado, sem enrolação)*")
            appendLine("- **Por que fiz assim:** $why")
            appendLine("- **O que assumi (ajuste se quiser):** $assumptionsText")
            appendLine("- **Verificado automaticamente:** $autoStatus *Requer seu teste real:* $requiresRealEnvTestNote")
            append("- **Para revisar e fortalecer seu domínio:** $formattedQuestions")
        }.trimEnd()
    }

    /**
     * Extracts fenced code blocks from markdown replies so text-mode code answers
     * can also pass through Sentinel's deterministic scanner.
     */
    fun extractFencedCodeBlocks(markdown: String): List<Pair<String, String>> {
        val result = mutableListOf<Pair<String, String>>()
        FENCED_CODE_REGEX.findAll(markdown).forEachIndexed { idx, m ->
            val lang = m.groupValues[1].trim().lowercase()
            val code = m.groupValues[2]
            if (code.trim().length < 25) return@forEachIndexed
            val ext = when (lang) {
                "kotlin", "kt" -> "kt"
                "kts", "gradle" -> "kts"
                "java" -> "java"
                "javascript", "js", "mjs" -> "js"
                "typescript", "ts" -> "ts"
                "tsx" -> "tsx"
                "jsx" -> "jsx"
                "html", "htm" -> "html"
                "vue" -> "vue"
                "svelte" -> "svelte"
                "python", "py" -> "py"
                "go" -> "go"
                "rust", "rs" -> "rs"
                "csharp", "cs" -> "cs"
                "c" -> "c"
                "cpp", "cc", "cxx" -> "cpp"
                "h", "hpp" -> "h"
                "php" -> "php"
                "ruby", "rb" -> "rb"
                "swift" -> "swift"
                "sql" -> "sql"
                "json" -> "json"
                "xml" -> "xml"
                "sh", "bash" -> "sh"
                "yaml", "yml" -> "yml"
                else -> if (lang.isBlank()) "txt" else lang
            }
            if (ext != "txt" && ext != "md") {
                result += "trecho_${idx + 1}.$ext" to code
            }
        }
        return result
    }

    private fun addLineNumbers(code: String): String {
        val lines = code.lines()
        if (lines.size <= 1) return code
        return lines.mapIndexed { idx, line -> "${idx + 1} | $line" }.joinToString("\n")
    }

    fun looksLikeDebuggingPrompt(prompt: String): Boolean {
        val lower = prompt.lowercase()
        return DEBUG_HINT_REGEX.containsMatchIn(lower)
    }

    private fun JSONObject.readStringList(key: String, maxItems: Int): List<String> {
        val arr: JSONArray = optJSONArray(key) ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length().coerceAtMost(maxItems)) {
                val item = arr.optString(i).trim()
                if (item.isNotEmpty()) add(item)
            }
        }
    }

    companion object {
        private val FENCED_CODE_REGEX = Regex("""```([A-Za-z0-9_+-]*)\n([\s\S]*?)```""")
        private val DEBUG_HINT_REGEX = Regex(
            """(?:\berro\b|\bbug\b|\bcrash\b|exception|stack\s*trace|traceback|undefined|nullpointer|não funciona|nao funciona|quebr(?:ou|ado)|falh(?:ou|ando)|consert(?:a|e|ar)|corrig(?:e|ir)|debug|depur)"""
        )
    }
}
