package com.example.ai

import com.example.data.ToolConnectorEntity
import org.json.JSONArray
import java.util.Locale

enum class MoeExpert(val code: String, val label: String) {
    VISION("VISION", "Visão"),
    AUDIO_VOICE("AUDIO_VOICE", "Áudio/Fala"),
    MATH_LOGIC("MATH_LOGIC", "Lógica/Matemática"),
    TRANSLATION("TRANSLATION", "Tradução/Semântica"),
    MEMORY_RAG("MEMORY_RAG", "Memória/RAG"),
    AGENT_CODE("AGENT_CODE", "Agente/Código"),
    VISUAL_3D("VISUAL_3D", "Visual/3D"),
    SOUND_MUSIC("SOUND_MUSIC", "Música/SFX"),
    AFFECTIVE_TOM("AFFECTIVE_TOM", "Emocional/ToM"),
    SYNTHETIC_SIM("SYNTHETIC_SIM", "Simulação"),
    TOOLS_IOT("TOOLS_IOT", "APIs/IoT"),
}

data class AffectiveReading(
    val state: String,       // calma, frustração, urgência, tristeza, empolgação, ironia, neutra
    val confidence: Int,     // 0..100
    val signalNote: String,
    val theoryOfMindNote: String,
    val responsePosture: String,
    val sourcesFused: List<String> = listOf("texto"),
)

data class MoeDispatchPlan(
    val activeExperts: List<MoeExpert>,
    val expertWeights: Map<MoeExpert, Int>, // 0..100 activation confidence
    val domainKey: String,
    val affective: AffectiveReading,
    val is3DRequested: Boolean,
    val isProceduralMusicRequested: Boolean,
    val suggestedConnector: ToolConnectorEntity? = null,
    val suggestedPayloadJson: String = "{}",
    val suggestedActionSummary: String = "",
    val runSyntheticCheck: Boolean = false,
    val recommendedDepthBoost: Boolean = false,
    val codingFocus: String = "",
) {
    fun expertsJson(): String {
        val arr = JSONArray()
        activeExperts
            .sortedByDescending { expertWeights[it] ?: 50 }
            .forEach { expert ->
                val weight = expertWeights[expert] ?: 0
                if (weight > 0) {
                    arr.put("${expert.label} ($weight%)")
                } else {
                    arr.put(expert.label)
                }
            }
        return arr.toString()
    }
}

/**
 * Upgraded selective Mixture-of-Experts (MoE) router with:
 * - Weighted activation confidence per specialist (0..100)
 * - Negation-aware detection (e.g., "sem 3d", "não quero código")
 * - Multimodal affective fusion (text + voice prosody + camera facial expression)
 * - Artificial Theory of Mind posture adaptation
 * - Multi-field weighted IoT/Webhook connector matching
 */
class MoeOrchestrator {

    fun route(
        prompt: String,
        activeModeName: String,
        hasImages: Boolean,
        hasAudio: Boolean,
        enabledConnectors: List<ToolConnectorEntity>,
        isResearchEnabled: Boolean,
        wantsProjectOrCode: Boolean,
        perceptionToneHint: String? = null,
    ): MoeDispatchPlan {
        val lower = prompt.lowercase(Locale.ROOT)
        val weights = linkedMapOf<MoeExpert, Int>()

        fun activate(expert: MoeExpert, score: Int) {
            val prev = weights[expert] ?: 0
            weights[expert] = maxOf(prev, score.coerceIn(10, 100))
        }

        // Memory/RAG activation score
        if (isResearchEnabled) {
            activate(MoeExpert.MEMORY_RAG, 94)
        } else if (containsAny(lower, "lembra", "antes", "anterior", "mês passado", "semana passada", "combinamos")) {
            activate(MoeExpert.MEMORY_RAG, 92)
        } else if (lower.length > 14) {
            activate(MoeExpert.MEMORY_RAG, 64)
        }

        // Vision
        if (hasImages || activeModeName == "IMAGE") {
            activate(MoeExpert.VISION, 96)
        } else if (containsAny(lower, "imagem", "foto", "camera", "câmera", "enxerg", "ocr", "ler texto", "vídeo", "video", "cena")) {
            activate(MoeExpert.VISION, 84)
        }

        // Audio/Voice
        if (hasAudio || activeModeName == "AUDIO") {
            activate(MoeExpert.AUDIO_VOICE, 95)
        } else if (containsAny(lower, "áudio", "audio", "voz", "fale", "narre", "microfone", "ouvir", "transcrev", "pronúnci")) {
            activate(MoeExpert.AUDIO_VOICE, 82)
        }

        // Math & Logic
        val hasEquation = Regex("""\d+\s*[\+\-\*/\^%=]\s*\d+""").containsMatchIn(lower)
        val mathTerms = countMatches(
            lower,
            "calcule", "calculo", "cálculo", "equação", "equacao", "derivada", "integral",
            "probabilidade", "estatística", "estatistica", "algoritmo", "complexidade", "big o",
            "prove", "lógica", "logica", "otimize", "otimização", "financeir", "juros",
            "matriz", "vetor", "fórmula", "formula", "passo a passo", "estratégia", "estrategia",
        )
        if (hasEquation || mathTerms > 0) {
            activate(MoeExpert.MATH_LOGIC, (66 + mathTerms * 12 + if (hasEquation) 20 else 0).coerceAtMost(98))
        }

        // Translation / Semantics
        if (containsAny(
                lower,
                "traduza", "traduz", "tradução", "traducao", "translate", "em inglês", "em ingles",
                "em espanhol", "em francês", "em japones", "em japonês", "para português", "para portugues",
                "resuma em", "reescreva em",
            )
        ) {
            activate(MoeExpert.TRANSLATION, 88)
        }

        // 3D Visual (negation-aware!)
        val negates3D = Regex("""\b(sem|não|nao|nada de)\s+(3d|webgl|three\.?js)\b""").containsMatchIn(lower)
        val is3DRequested = !negates3D && containsAny(
            lower,
            "3d", "three.js", "threejs", "webgl", "esfera", "cubo girando", "cena 3d",
            "modelo 3d", "órbita", "orbita", "planeta 3d", "malha 3d", "isométric", "shader",
        )
        if (is3DRequested) {
            activate(MoeExpert.VISUAL_3D, 95)
        } else if (activeModeName == "CANVAS" || activeModeName == "IMAGE") {
            activate(MoeExpert.VISUAL_3D, 78)
        }

        // Procedural Music / SFX
        val negatesAudio = Regex("""\b(sem|não|nao)\s+(música|musica|som|áudio|audio|trilha)\b""").containsMatchIn(lower)
        val isProceduralMusicRequested = !negatesAudio && containsAny(
            lower,
            "música", "musica", "trilha", "beat", "batida", "melodia", "som ambiente",
            "lo-fi", "lofi", "synthwave", "cyberpunk", "orquestra", "cinemat", "efeito sonoro",
            "sfx", "alarme", "sintetizador", "synth", "acorde", "chime", "chiptune", "8-bit", "8bit", "campainha",
        )
        if (isProceduralMusicRequested) {
            activate(MoeExpert.SOUND_MUSIC, 94)
            activate(MoeExpert.AUDIO_VOICE, 80)
        }

        // Code / Agent (negation-aware!)
        val negatesCode = Regex("""\b(sem|não|nao)\s+(código|codigo|programar|app)\b""").containsMatchIn(lower)
        val codeTerms = countMatches(
            lower,
            "código", "codigo", "kotlin", "python", "javascript", "typescript", "html", "css",
            "app", "api", "função", "funcao", "bug", "erro", "sql", "banco de dados", "compose", "gradle",
            "arquitetura", "refator", "debug", "depur", "stack trace", "room", "react", "node", "rust",
            "golang", "endpoint", "schema", "teste unitário", "teste unitario", "unit test", "algoritmo",
            "classe", "viewmodel", "coroutine", "corrotina", "regex", "json", "webhook", "segurança",
        )
        val isAgentOrCode = wantsProjectOrCode || activeModeName == "PROJECT" || activeModeName == "CANVAS" || (!negatesCode && codeTerms > 0)
        if (isAgentOrCode) {
            activate(
                MoeExpert.AGENT_CODE,
                if (activeModeName == "PROJECT" || wantsProjectOrCode) 96 else (68 + codeTerms * 9).coerceAtMost(95),
            )
        }
        val codingFocus = if (isAgentOrCode) detectCodingFocus(lower) else ""

        // Synthetic Simulation Sandbox (auto-active for projects and strong coding requests)
        val runSyntheticCheck = wantsProjectOrCode || activeModeName == "PROJECT" ||
            (weights[MoeExpert.AGENT_CODE] ?: 0) >= 82 ||
            containsAny(lower, "teste", "simule", "simulação", "simulacao", "caso de borda", "edge case", "cenário", "cenario", "estresse", "valide")
        if (runSyntheticCheck) {
            activate(MoeExpert.SYNTHETIC_SIM, if (activeModeName == "PROJECT" || wantsProjectOrCode) 92 else 82)
        }

        // External Tools / IoT
        val matchedConnector = matchConnectorScored(lower, enabledConnectors)
        if (matchedConnector != null) {
            activate(MoeExpert.TOOLS_IOT, 92)
        } else if (containsAny(lower, "webhook", "home assistant", "iot", "lâmpada", "lampada", "luz da sala", "dispositivo", "automação", "automacao")) {
            activate(MoeExpert.TOOLS_IOT, 72)
        }

        // Multimodal Affective Computing & Theory of Mind
        val affective = analyzeAffectAndToM(
            prompt = prompt,
            hasAudio = hasAudio,
            hasImages = hasImages,
            perceptionToneHint = perceptionToneHint,
        )
        activate(MoeExpert.AFFECTIVE_TOM, affective.confidence.coerceIn(60, 95))

        val domainKey = when {
            activeModeName == "PROJECT" || wantsProjectOrCode -> "projeto_codigo"
            is3DRequested -> "visual_3d"
            isProceduralMusicRequested -> "musica_sfx"
            activeModeName == "CANVAS" -> "canvas_interativo"
            activeModeName == "IMAGE" -> "geracao_visual"
            activeModeName == "AUDIO" -> "audio_voz"
            (weights[MoeExpert.MATH_LOGIC] ?: 0) >= 75 -> "logica_matematica"
            (weights[MoeExpert.TRANSLATION] ?: 0) >= 80 -> "traducao_semantica"
            isResearchEnabled -> "pesquisa_rag"
            matchedConnector != null -> "ferramentas_iot"
            else -> "conversa_geral"
        }

        val depthBoost = (weights[MoeExpert.MATH_LOGIC] ?: 0) >= 82 ||
            (weights[MoeExpert.AGENT_CODE] ?: 0) >= 90 ||
            (weights[MoeExpert.SYNTHETIC_SIM] ?: 0) >= 88

        val payloadJson = if (matchedConnector != null) {
            buildSuggestedPayload(matchedConnector, prompt)
        } else {
            "{}"
        }
        val actionSummary = if (matchedConnector != null) {
            "Chamar ${matchedConnector.httpMethod} em '${matchedConnector.name}'"
        } else {
            ""
        }

        return MoeDispatchPlan(
            activeExperts = weights.keys.sortedByDescending { weights[it] ?: 0 },
            expertWeights = weights,
            domainKey = domainKey,
            affective = affective,
            is3DRequested = is3DRequested,
            isProceduralMusicRequested = isProceduralMusicRequested,
            suggestedConnector = matchedConnector,
            suggestedPayloadJson = payloadJson,
            suggestedActionSummary = actionSummary,
            runSyntheticCheck = runSyntheticCheck,
            recommendedDepthBoost = depthBoost,
            codingFocus = codingFocus,
        )
    }

    private fun detectCodingFocus(lower: String): String = when {
        containsAny(lower, "bug", "erro", "crash", "exception", "stack trace", "quebrou", "não funciona", "nao funciona", "debug", "depur", "corrig") ->
            "Depuração de causa raiz multi-hipótese com patch mínimo e checagem de regressão."
        containsAny(lower, "refator", "limpe", "simplifiq", "melhorar código", "melhorar codigo", "otimize", "otimizar", "performance") ->
            "Refatoração segura preservando contratos existentes, legibilidade e desempenho."
        containsAny(lower, "teste", "unit test", "caso de borda", "edge case", "qa", "cobertura", "robolectric", "junit") ->
            "Escrever testes reais com asserções úteis cobrindo caminhos felizes, erros e casos de borda."
        containsAny(lower, "segurança", "seguranca", "sqli", "xss", "auth", "jwt", "token", "criptograf", "auditoria") ->
            "Engenharia defensiva: validação estrita, queries parametrizadas, zero segredos fixos e checagem de permissões."
        containsAny(lower, "arquitetura", "módulo", "modulo", "projeto", "app", "api", "banco", "room", "clean", "mvvm") ->
            "Arquitetura modular com contratos explícitos entre camadas, estado imutável e tratamento completo de erros."
        else ->
            "Código completo, compilável, sem stubs e com tratamento defensivo de bordas."
    }

    private fun analyzeAffectAndToM(
        prompt: String,
        hasAudio: Boolean,
        hasImages: Boolean,
        perceptionToneHint: String?,
    ): AffectiveReading {
        val combined = listOfNotNull(prompt, perceptionToneHint?.takeIf(String::isNotBlank)).joinToString(" ")
        val lower = combined.lowercase(Locale.ROOT)
        val sources = buildList {
            add("texto")
            if (hasAudio || !perceptionToneHint.isNullOrBlank() && lower.contains("tom percebido")) add("voz")
            if (hasImages) add("visão")
        }

        val exclamationCount = prompt.count { it == '!' }
        val capsLetters = prompt.count { it.isLetter() && it.isUpperCase() }
        val totalLetters = prompt.count { it.isLetter() }.coerceAtLeast(1)
        val capsRatio = capsLetters.toFloat() / totalLetters.toFloat()
        val hintBoost = if (!perceptionToneHint.isNullOrBlank()) 8 else 0

        val state: String
        val confidence: Int
        val signal: String
        val tomNote: String
        val posture: String

        when {
            containsAny(lower, "que maravilha", "adoro quando dá erro", "genial quebrou", "ótimo só que não", "sqn", "parabéns viu", "ironia", "sarcasmo") -> {
                state = "ironia"
                confidence = (76 + hintBoost).coerceAtMost(95)
                signal = "Contraste semântico ou prosódia de humor ácido (${sources.joinToString("+")})."
                tomNote = "O usuário provavelmente está apontando um incômodo real com humor ácido, querendo solução prática sem sermão."
                posture = "Entra na piada de leve, acolhe o perrengue com calma e resolve logo o problema."
            }
            containsAny(lower, "raiva", "ódio", "odio", "ridículo", "ridiculo", "não funciona", "nao funciona", "quebrou tudo", "droga", "saco", "frustra", "irrita") || capsRatio > 0.55f -> {
                state = "frustração"
                confidence = ((if (capsRatio > 0.55f) 84 else 78) + hintBoost).coerceAtMost(96)
                signal = "Léxico de irritação, caixa alta ou tom tenso (${sources.joinToString("+")})."
                tomNote = "Usuário provavelmente já tentou resolver antes e perdeu tempo; quer resposta objetiva que funcione de primeira."
                posture = "Zero piadinha fora de hora — mantém calma, valida em 1 linha e entrega o caminho mais direto."
            }
            containsAny(lower, "urgente", "agora", "rápido", "rapido", "correndo", "prazo", "emergência", "emergencia", "pressa", "ajuda já") || exclamationCount >= 2 -> {
                state = "urgência"
                confidence = (80 + hintBoost).coerceAtMost(95)
                signal = "Marcadores temporais de pressa ou pontuação enfática (${sources.joinToString("+")})."
                tomNote = "Usuário tem restrição de tempo e prefere passos curtos e acionáveis antes de detalhes teóricos."
                posture = "Vai direto ao ponto, em passos enxutos e serenos, sem enrolação."
            }
            containsAny(lower, "triste", "desanimad", "cansad", "sozinh", "perdido", "ansios", "medo", "preocupad", "chatead") -> {
                state = "tristeza"
                confidence = (74 + hintBoost).coerceAtMost(94)
                signal = "Sinais de vulnerabilidade ou cansaço emocional (${sources.joinToString("+")})."
                tomNote = "Usuário busca clareza acolhedora e alívio mental, não excesso de cobrança técnica."
                posture = "Tom calmo, acolhedor, leve e gentil, reduzindo pressão."
            }
            containsAny(lower, "bora", "show", "massa", "demais", "top", "sensacional", "amei", "perfeito", "uhu", "mandou bem", "empolg", "animad") -> {
                state = "empolgação"
                confidence = (75 + hintBoost).coerceAtMost(94)
                signal = "Alta energia positiva detectada (${sources.joinToString("+")})."
                tomNote = "Usuário está em fluxo criativo e aberto a ideias ousadas e iterativas."
                posture = "Acompanha a vibe boa, zoeiro na medida, com um pé no chão pra não perder qualidade."
            }
            else -> {
                state = "calma"
                confidence = (68 + hintBoost).coerceAtMost(90)
                signal = "Tom equilibrado/neutro (${sources.joinToString("+")})."
                tomNote = "Usuário espera precisão, clareza e colaboração natural sem rodeios desnecessários."
                posture = "Personalidade padrão: zoeiro, engraçado, de boa e com uma pitada de calma."
            }
        }

        return AffectiveReading(
            state = state,
            confidence = confidence,
            signalNote = signal,
            theoryOfMindNote = tomNote,
            responsePosture = posture,
            sourcesFused = sources,
        )
    }

    private fun matchConnectorScored(lowerPrompt: String, connectors: List<ToolConnectorEntity>): ToolConnectorEntity? {
        if (connectors.isEmpty()) return null
        val actionIntent = containsAny(
            lowerPrompt,
            "acione", "execute", "chame", "envie", "dispare", "ligue", "desligue", "controle",
            "atualize", "notifique", "webhook", "api", "iot", "casa", "luz", "alerta", "ative", "desative",
        )
        if (!actionIntent) return null

        val promptWords = lowerPrompt.split(Regex("[^a-z0-9áàâãéêíóôõúç]+")).filter { it.length >= 3 }.toSet()

        return connectors.mapNotNull { connector ->
            var score = 0
            val nameLower = connector.name.lowercase(Locale.ROOT).trim()
            if (nameLower.length >= 3 && lowerPrompt.contains(nameLower)) score += 10
            val nameTokens = nameLower.split(Regex("[^a-z0-9áàâãéêíóôõúç]+")).filter { it.length >= 3 }
            score += nameTokens.count { it in promptWords } * 4

            val descTokens = connector.description.lowercase(Locale.ROOT)
                .split(Regex("[^a-z0-9áàâãéêíóôõúç]+")).filter { it.length >= 4 }
            score += descTokens.count { it in promptWords } * 2

            when (connector.category) {
                "HOME_ASSISTANT", "IOT" -> if (containsAny(lowerPrompt, "luz", "lâmpada", "lampada", "casa", "sensor", "iot", "home assistant", "ar condicionado", "tomada", "portão")) score += 4
                "WEBHOOK" -> if (containsAny(lowerPrompt, "webhook", "notifique", "dispare", "avise")) score += 3
                "REST_API" -> if (containsAny(lowerPrompt, "rest", "endpoint", "api")) score += 2
            }
            if (score >= 4) connector to score else null
        }.maxByOrNull { it.second }?.first
    }

    private fun buildSuggestedPayload(connector: ToolConnectorEntity, prompt: String): String {
        val base = connector.defaultPayloadTemplate.trim()
        val safePrompt = prompt.take(240).replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ")
        return when {
            base.contains("{{prompt}}") -> base.replace("{{prompt}}", safePrompt)
            base.isBlank() || base == "{}" -> """{"source":"OmniCria","command":"$safePrompt"}"""
            else -> base
        }
    }

    fun formatContextBlock(plan: MoeDispatchPlan): String = buildString {
        appendLine("## ROTEAMENTO MoE & LEITURA SOCIAL (INTERNO — NÃO CITAR ESTE BLOCO)")
        val expertsLine = plan.activeExperts.joinToString(", ") { exp ->
            "${exp.label} (${plan.expertWeights[exp] ?: 50}%)"
        }
        appendLine("- Especialistas ativados: $expertsLine")
        appendLine("- Estado emocional estimado: ${plan.affective.state} (confiança ${plan.affective.confidence}%, fontes: ${plan.affective.sourcesFused.joinToString("+")}) — ${plan.affective.signalNote}")
        appendLine("- Teoria da mente (hipótese sobre intenção): ${plan.affective.theoryOfMindNote}")
        appendLine("- Postura recomendada: ${plan.affective.responsePosture}")
        if (plan.codingFocus.isNotBlank()) {
            appendLine("- Foco de engenharia: ${plan.codingFocus}")
        }
        if (plan.is3DRequested) {
            appendLine("- Modo 3D ativo: prefira cena procedural interativa WebGL/Canvas3D com rotação por toque, luzes e controle de câmera.")
        }
        if (plan.isProceduralMusicRequested) {
            appendLine("- Modo Música/SFX ativo: considere timbre, ritmo, atmosfera e duração.")
        }
    }

    private fun containsAny(text: String, vararg terms: String): Boolean =
        terms.any { text.contains(it) }

    private fun countMatches(text: String, vararg terms: String): Int =
        terms.count { text.contains(it) }
}
