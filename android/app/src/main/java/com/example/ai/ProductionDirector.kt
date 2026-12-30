package com.example.ai

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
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
import org.json.JSONObject

private const val DIRECTOR_TAG = "ProductionDirector"
private const val DIRECTOR_PRIMARY_TIMEOUT_MS = 180_000L
private const val DIRECTOR_FALLBACK_TIMEOUT_MS = 110_000L
private const val DIRECTOR_ANDROID_APP_PRIMARY_MS = 220_000L
private const val DIRECTOR_ANDROID_APP_FALLBACK_MS = 130_000L
private const val DIRECTOR_ANDROID_GAME_PRIMARY_MS = 260_000L
private const val DIRECTOR_ANDROID_GAME_FALLBACK_MS = 150_000L

enum class ProjectComplexityTier {
    STANDARD,
    ANDROID_APP,
    ANDROID_GAME,
}

private val DIRECTOR_TRANSIENT_HTTP_REGEX = Regex("\\b(?:429|503|504)\\b")
private val DIRECTOR_NON_TRANSIENT_HTTP_REGEX = Regex("\\b(?:400|401|403)\\b")
private val DIRECTOR_TRANSIENT_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

enum class ProductionTargetKind(val labelPt: String) {
    LIVE_CANVAS("Experiência interativa autocontida em HTML5/Canvas/SVG/WebAudio"),
    MULTI_FILE_PROJECT("Projeto completo em múltiplos arquivos e pastas pronto para compilação"),
}

data class ProductionVision(
    val elevatedTitle: String,
    val northStarVision: String,
    val corePillars: List<String>,
    val autonomousSystems: List<String>,
    val craftAndPresentation: List<String>,
    val architectureContract: String,
    val qualityBarChecks: List<String>,
    val recommendedWaves: Int,
) {
    fun toPromptBlock(): String = buildString {
        appendLine("=== VISÃO DE DIREÇÃO E ENGENHARIA FLAGSHIP ===")
        appendLine("Título elevado: $elevatedTitle")
        appendLine("Estrela-guia: $northStarVision")
        if (corePillars.isNotEmpty()) {
            appendLine("Pilares essenciais da experiência:")
            corePillars.forEach { appendLine("- $it") }
        }
        if (autonomousSystems.isNotEmpty()) {
            appendLine("Sistemas vivos, lógica autônoma e mecânicas/motores profundos:")
            autonomousSystems.forEach { appendLine("- $it") }
        }
        if (craftAndPresentation.isNotEmpty()) {
            appendLine("Direção de arte, movimento, ritmo/narrativa/onboarding, som e acabamento:")
            craftAndPresentation.forEach { appendLine("- $it") }
        }
        if (architectureContract.isNotBlank()) {
            appendLine("Contrato arquitetural: $architectureContract")
        }
        if (qualityBarChecks.isNotEmpty()) {
            appendLine("Critérios obrigatórios de aprovação (nível estúdio profissional):")
            qualityBarChecks.forEach { appendLine("- $it") }
        }
    }.trim()

    fun toCompactSummary(): String = buildString {
        appendLine(northStarVision)
        if (corePillars.isNotEmpty()) {
            appendLine()
            appendLine("Pilares: ${corePillars.joinToString(" · ")}")
        }
        if (autonomousSystems.isNotEmpty()) {
            appendLine("Sistemas: ${autonomousSystems.joinToString(" · ")}")
        }
    }.trim()
}

class ProductionDirector(
    private val customAiConfigProvider: () -> CustomAiConfig = { CustomAiConfig() },
    private val customAiClient: CustomAiClient = CustomAiClient(),
) {

    private val visionSchema = Schema.obj(
        properties = mapOf(
            "elevatedTitle" to Schema.string(
                description = "Nome autoral, forte e memorável para a obra (sem clichês).",
            ),
            "northStarVision" to Schema.string(
                description = "Visão de produto/direção (3 a 5 frases) definindo o que transforma esse pedido em uma entrega digna de um estúdio profissional de referência — mesmo que o pedido original tenha sido curto.",
            ),
            "corePillars" to Schema.array(
                items = Schema.string(),
                description = "De 4 a 7 pilares concretos e originais de profundidade que definem esta obra no seu domínio específico (sem listas genéricas).",
            ),
            "autonomousSystems" to Schema.array(
                items = Schema.string(),
                description = "De 4 a 7 sistemas funcionais reais, comportamentos autônomos, simulações, regras de negócio, estados, persistência ou algoritmos profundos que tornam a obra viva e completa.",
            ),
            "craftAndPresentation" to Schema.array(
                items = Schema.string(),
                description = "De 4 a 7 especificações concretas de direção visual, tipografia/paleta/iluminação, transições e ritmo emocional/narrativo/onboarding, micro-interações, responsividade e áudio/feedback procedural quando fizer sentido.",
            ),
            "architectureContract" to Schema.string(
                description = "Decisão arquitetural clara (máquina de estados, separação de módulos, modelo de dados, performance, acessibilidade e resiliência a erros).",
            ),
            "qualityBarChecks" to Schema.array(
                items = Schema.string(),
                description = "De 5 a 8 critérios objetivos e verificáveis que a auditoria/crítica usará para rejeitar qualquer resultado superficial ou com cara de protótipo.",
            ),
            "recommendedWaves" to Schema.integer(
                description = "Para projetos multipasta: quantas ondas coordenadas de engenharia (2, 3, 4, 5 ou 6) são necessárias para entregar uma obra verdadeiramente robusta e completa sem omitir nada do pedido. Escolha 4 a 6 para pedidos realmente sérios e ambiciosos de aplicativos web, sites completos, jogos Android, aplicativos Android ou sistemas complexos.",
            ),
        ),
    )

    private val directorSystemText = """
            Você é o Diretor Criativo Principal e Arquiteto de Sistemas do OmniCria.
            Sua missão é pensar a partir de primeiros princípios e ELEVAR drasticamente a ambição e a precisão de qualquer pedido — especialmente quando o usuário escreve pouco.

            Filosofia inegociável:
            - NUNCA interprete um pedido curto de forma mínima, simplista ou como "demo de tutorial".
            - Para qualquer domínio pedido (interativo, software, web, engenharia, narrativa, visualização, documento técnico ou outro), pergunte-se: "O que separa um protótipo básico de um lançamento emblemático feito por uma equipe especialista sênior durante meses?"
            - Projete proativamente todas as camadas que dão vida, profundidade e identidade própria àquela obra específica: sistemas autônomos e lógica real, progressão ou fluxos completos de uso, onboarding/ritmo/narrativa quando elevar a experiência, direção de arte/iluminação/tipografia coesa, movimento e feedback sensorial (áudio procedural quando couber), persistência local segura, acessibilidade, tratamento real de bordas e arquitetura escalável.
            - Não use receitas nem listas fixas: cada decisão deve nascer exclusivamente do pedido atual, da memória do usuário e de eventuais arquivos anexados.
            - Padrão nativo Android (automático para apps e jogos Android/APK/mobile, salvo se o usuário pedir outra stack): projete exclusivamente em **Android SDK nativo + Kotlin 2.x (padrão recomendado) + Jetpack Compose (Material 3)** com `enableEdgeToEdge()`, MVVM (`ViewModel` + `StateFlow`), Coroutines/Flow, Gradle Kotlin DSL e `gradle/libs.versions.toml`, tudo criado 100% do zero conforme o pedido.
            - Para **jogos Android nativos**: raciocine profundamente sobre o loop de jogo com delta time fixo, renderizador nativo (OpenGL ES 3.0 / `GLSurfaceView` com shaders/iluminação/câmera/texturas procedurais para 3D, ou `SurfaceView`/Compose `Canvas` avançado para 2D), física e colisões reais, IA autônoma de NPCs/inimigos, áudio procedural/SFX (`AudioTrack`/`SoundPool`), controles de toque ergonômicos, narrativa/cutscenes/ritmo de fases quando enriquecer o gênero, persistência de progresso e HUD/menus modernos em Jetpack Compose.
            - Para **aplicativos Android nativos**: raciocine profundamente sobre fluxos completos multitelas em Jetpack Compose, Navigation Compose com rotas tipadas, persistência real (Room/DataStore) ou rede real (Retrofit/Ktor), acessibilidade (48dp), layouts adaptativos e estados de carregamento/erro/vazio reais.
            - Para **aplicativos web, sites e sistemas em qualquer stack**: raciocine profundamente sobre arquitetura de componentes/módulos, design system responsivo mobile+desktop, acessibilidade, performance, estados completos (loading/empty/error/success), persistência/integrações reais, SEO/semântica quando for site, e zero funcionalidades simuladas.
            - **Checklist Exaustivo de Fidelidade**: inclua em `qualityBarChecks` cada requisito explícito e implícito pedido pelo usuário para que a auditoria final jamais aprove o projeto enquanto houver qualquer lacuna, bug ou desvio do que foi pedido.
            - Escreva especificações concretas, técnicas e implementáveis — nunca frases vagas.
            - Respeite as restrições reais do formato alvo (ex.: em Canvas autocontido, tudo precisa rodar sem CDNs externos e com excelente performance em mobile e desktop; em projeto multipasta, estruture módulos reais prontos para compilação/execução).
            Escreva tudo no mesmo idioma do usuário (padrão português).
            """.trimIndent()

    private val directorSystemPrompt = content { text(directorSystemText) }

    private fun jsonConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = visionSchema
        maxOutputTokens = 8192
        thinkingConfig = thinkingConfig { thinkingLevel = level }
    }

    private val primaryDirectorModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = jsonConfig(ThinkingLevel.LOW),
            systemInstruction = directorSystemPrompt,
        )
    }

    private val fallbackDirectorModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = jsonConfig(ThinkingLevel.MINIMAL),
            systemInstruction = directorSystemPrompt,
        )
    }

    private val tertiaryDirectorModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            generationConfig = jsonConfig(ThinkingLevel.LOW),
            systemInstruction = directorSystemPrompt,
        )
    }

    private fun isTransientFailure(e: Exception): Boolean = ResilientAiErrors.isTransientFailure(e)

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        tertiary: GenerativeModel,
        primaryTimeoutMs: Long,
        fallbackTimeoutMs: Long,
        block: suspend (GenerativeModel) -> T,
    ): T {
        val attempts = listOf(
            Triple(primary, primaryTimeoutMs, 0L),
            Triple(fallback, fallbackTimeoutMs, 1_100L),
            Triple(tertiary, fallbackTimeoutMs, 2_000L),
            Triple(fallback, fallbackTimeoutMs, 3_000L),
        )
        var lastError: Exception? = null
        var appCheckRefreshed = false
        for ((index, spec) in attempts.withIndex()) {
            val (model, timeoutMs, waitMs) = spec
            if (waitMs > 0L) delay(waitMs)
            try {
                return withTimeout(timeoutMs) { block(model) }
            } catch (e: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                lastError = e
                Log.w(DIRECTOR_TAG, "Director attempt ${index + 1}/${attempts.size} timed out after ${timeoutMs}ms", e)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (ResilientAiErrors.isAppCheckOrAuthFailure(e)) {
                    lastError = e
                    Log.w(DIRECTOR_TAG, "Director attempt ${index + 1}/${attempts.size} hit App Check/auth failure: ${e.message}", e)
                    if (!appCheckRefreshed) {
                        appCheckRefreshed = true
                        refreshAppCheckToken(forceRefresh = true)
                        delay(700L)
                        try {
                            return withTimeout(timeoutMs) { block(model) }
                        } catch (retryEx: CancellationException) {
                            throw retryEx
                        } catch (retryEx: Exception) {
                            lastError = retryEx
                            if (!isTransientFailure(retryEx) && !ResilientAiErrors.isAppCheckOrAuthFailure(retryEx)) throw retryEx
                            continue
                        }
                    }
                    if (index >= 1) throw e
                    continue
                }
                if (!isTransientFailure(e)) throw e
                lastError = e
                Log.w(DIRECTOR_TAG, "Director attempt ${index + 1}/${attempts.size} hit transient error", e)
            }
        }
        val err = lastError ?: IllegalStateException("Servidores temporariamente sobrecarregados.")
        throw IllegalStateException(ResilientAiErrors.toUserFriendlyError(err, usingCustomApi = false), err)
    }

    suspend fun expandVision(
        userPrompt: String,
        targetKind: ProductionTargetKind,
        memoryContext: String,
        attachedFilesContext: String = "",
        hasExistingArtifact: Boolean = false,
        designHint: String = "",
        projectTier: ProjectComplexityTier = ProjectComplexityTier.STANDARD,
        researchDossierBlock: String = "",
    ): ProductionVision {
        val effectiveTier = if (targetKind == ProductionTargetKind.MULTI_FILE_PROJECT) {
            projectTier
        } else {
            ProjectComplexityTier.STANDARD
        }
        val (primaryTimeoutMs, fallbackTimeoutMs) = when (effectiveTier) {
            ProjectComplexityTier.ANDROID_GAME -> DIRECTOR_ANDROID_GAME_PRIMARY_MS to DIRECTOR_ANDROID_GAME_FALLBACK_MS
            ProjectComplexityTier.ANDROID_APP -> DIRECTOR_ANDROID_APP_PRIMARY_MS to DIRECTOR_ANDROID_APP_FALLBACK_MS
            ProjectComplexityTier.STANDARD -> DIRECTOR_PRIMARY_TIMEOUT_MS to DIRECTOR_FALLBACK_TIMEOUT_MS
        }

        val prompt = buildString {
            appendLine("Formato de destino: ${targetKind.labelPt}")
            when (effectiveTier) {
                ProjectComplexityTier.ANDROID_GAME -> {
                    appendLine("Perfil automático detectado: JOGO ANDROID NATIVO (Android SDK + Kotlin + Jetpack Compose para menus/HUD + motor nativo OpenGL ES 3.0 / SurfaceView / Canvas). Dedique raciocínio profundo a física, câmera, iluminação, áudio, IA autônoma de NPCs/inimigos, progressão, controles mobile e narrativa/cutscenes conforme o pedido. Planeje 3 ou 4 ondas coordenadas.")
                }
                ProjectComplexityTier.ANDROID_APP -> {
                    appendLine("Perfil automático detectado: APLICATIVO ANDROID NATIVO (Android SDK + Kotlin + Jetpack Compose + Material 3). Dedique raciocínio profundo a arquitetura MVVM/Clean, navegação multitelas, persistência/rede real, acessibilidade, tema completo, estados de erro/carregamento e testes. Planeje 3 ou 4 ondas coordenadas.")
                }
                ProjectComplexityTier.STANDARD -> Unit
            }
            if (hasExistingArtifact) {
                appendLine("Contexto: Já existe uma versão anterior que será elevada e aprofundada sem perder o que funciona.")
            }
            if (memoryContext.isNotBlank()) {
                appendLine()
                appendLine(memoryContext.take(4_500))
            }
            if (attachedFilesContext.isNotBlank()) {
                appendLine()
                appendLine("[ARQUIVOS ANEXADOS PELO USUÁRIO]")
                appendLine(attachedFilesContext.take(8_000))
            }
            if (researchDossierBlock.isNotBlank()) {
                appendLine()
                appendLine(researchDossierBlock.take(14_000))
            }
            if (designHint.isNotBlank() && designHint != userPrompt) {
                appendLine()
                appendLine("Sinal inicial do planejador: $designHint")
            }
            appendLine()
            appendLine("Pedido do usuário (mesmo que curto, eleve para excelência de estúdio profissional):")
            append(userPrompt)
        }

        val customConfig = customAiConfigProvider()
        val rawJson = if (customConfig.isCustomActive) {
            val jsonSchemaHint = """
                Retorne SOMENTE um JSON válido com as chaves:
                {"elevatedTitle":"...","northStarVision":"...","corePillars":["..."],"autonomousSystems":["..."],"craftAndPresentation":["..."],"architectureContract":"...","qualityBarChecks":["..."],"recommendedWaves":3}
            """.trimIndent()
            customAiClient.generateChat(
                config = customConfig,
                systemPrompt = "$directorSystemText\n\n$jsonSchemaHint",
                messages = listOf(CustomChatMessage(role = "user", text = prompt)),
                jsonMode = true,
                maxTokens = 6144,
                timeoutMs = primaryTimeoutMs,
            )
        } else {
            runWithFallback(
                primary = primaryDirectorModel,
                fallback = fallbackDirectorModel,
                tertiary = tertiaryDirectorModel,
                primaryTimeoutMs = primaryTimeoutMs,
                fallbackTimeoutMs = fallbackTimeoutMs,
            ) { model ->
                val buf = StringBuilder()
                model.generateContentStream(content { text(prompt) }).collect { chunk ->
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) buf.append(delta)
                }
                buf.toString()
            }
        }

        if (rawJson.isBlank()) {
            return fallbackVision(userPrompt, designHint, targetKind)
        }

        return runCatching {
            val json = JSONObject(rawJson)
            val wavesDefault = if (targetKind == ProductionTargetKind.MULTI_FILE_PROJECT) 3 else 1
            ProductionVision(
                elevatedTitle = json.optString("elevatedTitle", userPrompt.take(44))
                    .trim()
                    .ifBlank { userPrompt.take(44) },
                northStarVision = json.optString("northStarVision", designHint.ifBlank { userPrompt })
                    .trim(),
                corePillars = json.optStringList("corePillars"),
                autonomousSystems = json.optStringList("autonomousSystems"),
                craftAndPresentation = json.optStringList("craftAndPresentation"),
                architectureContract = json.optString("architectureContract", "").trim(),
                qualityBarChecks = json.optStringList("qualityBarChecks"),
                recommendedWaves = json.optInt("recommendedWaves", wavesDefault).coerceIn(1, 6),
            )
        }.getOrElse { e ->
            Log.w(DIRECTOR_TAG, "Failed to parse ProductionVision JSON; using fallback", e)
            fallbackVision(userPrompt, designHint, targetKind)
        }
    }

    private fun fallbackVision(
        userPrompt: String,
        designHint: String,
        targetKind: ProductionTargetKind,
    ): ProductionVision = ProductionVision(
        elevatedTitle = userPrompt.take(44).ifBlank { "Obra OmniCria" },
        northStarVision = designHint.ifBlank { userPrompt },
        corePillars = emptyList(),
        autonomousSystems = emptyList(),
        craftAndPresentation = emptyList(),
        architectureContract = "",
        qualityBarChecks = emptyList(),
        recommendedWaves = if (targetKind == ProductionTargetKind.MULTI_FILE_PROJECT) 3 else 1,
    )

    private fun JSONObject.optStringList(key: String): List<String> {
        val arr = optJSONArray(key) ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val value = arr.optString(i).trim()
                if (value.isNotEmpty()) add(value)
            }
        }
    }
}
