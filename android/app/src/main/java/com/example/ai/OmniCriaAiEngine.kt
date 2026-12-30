package com.example.ai

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.example.audio.VoiceSettings
import com.example.data.MemoryCategory
import com.example.memory.ExtractedFact
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.GenerateContentResponse
import com.google.firebase.ai.type.ImagePart
import com.google.firebase.ai.type.InlineDataPart
import com.google.firebase.ai.type.PublicPreviewAPI
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.SpeechConfig
import com.google.firebase.ai.type.TextPart
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.Voice
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONException
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

private const val STREAM_UI_SNAPSHOT_INTERVAL_CHARS = 16_384
private const val TAG = "OmniCriaAiEngine"
private const val ROUTER_PRIMARY_TIMEOUT_MS = 35_000L
private const val ROUTER_FALLBACK_TIMEOUT_MS = 30_000L
private const val VERIFIER_PRIMARY_TIMEOUT_MS = 30_000L
private const val VERIFIER_FALLBACK_TIMEOUT_MS = 25_000L
private const val TEXT_DIRECT_PRIMARY_MS = 40_000L
private const val TEXT_BALANCED_PRIMARY_MS = 75_000L
private const val TEXT_DEEP_PRIMARY_MS = 185_000L
private const val TEXT_FALLBACK_MS = 90_000L
private const val PRE_REASON_PRIMARY_MS = 165_000L
private const val PRE_REASON_FALLBACK_MS = 100_000L
private const val CANVAS_PRIMARY_TIMEOUT_MS = 230_000L
private const val CANVAS_FALLBACK_TIMEOUT_MS = 135_000L
private const val DEEPEN_PRIMARY_TIMEOUT_MS = 240_000L
private const val DEEPEN_FALLBACK_TIMEOUT_MS = 135_000L
private const val CRITIC_PRIMARY_TIMEOUT_MS = 150_000L
private const val CRITIC_FALLBACK_TIMEOUT_MS = 90_000L
private const val MEMORY_PRIMARY_TIMEOUT_MS = 45_000L
private const val MEMORY_FALLBACK_TIMEOUT_MS = 30_000L
private const val IMAGE_PRIMARY_TIMEOUT_MS = 55_000L
private const val IMAGE_FALLBACK_TIMEOUT_MS = 45_000L
private const val IMAGE_MAX_REF_DIM = 1024
private const val AUDIO_TIMEOUT_MS = 50_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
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

enum class CreationMode {
    TEXT,
    CANVAS,
    PROJECT,
    IMAGE,
    AUDIO,
    CANVAS_AND_AUDIO,
}

enum class ReasoningDepth(val labelPt: String, val maxReviewPasses: Int) {
    DIRECT("Direto", 0),
    BALANCED("Equilibrado", 3),
    DEEP("Profundo", 6),
}

data class DynamicPlan(
    val mode: CreationMode,
    val depth: ReasoningDepth,
    val sessionTitle: String,
    val artifactTitle: String,
    val strategy: String,
    val toneAdaptation: String,
    val mediaPrompt: String,
    val narrationScript: String,
    val editAttachedImage: Boolean,
    val pragmaticIntent: String = "",
    val requiresCreation: Boolean = false,
    val synthesizedDirective: String = "",
    val projectTier: ProjectComplexityTier = ProjectComplexityTier.STANDARD,
    val needsDeepResearch: Boolean = false,
    val researchGoal: String = "",
    val isExplainingProject: Boolean = false,
    val intentConfidence: Int = 100,
)

data class ReviewCritique(
    val needsRevision: Boolean,
    val qualityScore: Int,
    val findings: List<String>,
    val revisionInstructions: String,
    val summaryImprovement: String,
    val antiSycophancyPassed: Boolean = true,
    val goalDriftDetected: Boolean = false,
    val fakeExecutionDetected: Boolean = false,
    val epistemicHonestyIssues: List<String> = emptyList(),
)

data class MemoryConsolidationResult(
    val semanticFacts: List<ExtractedFact>,
    val episodicSummary: String,
    val topics: String,
    val keyDecisions: String,
    val toneSummary: String,
    val formality: String,
    val technicalLevel: String,
    val lengthPreference: String,
    val primaryLanguage: String,
)

data class SynthesizedAudio(
    val bytes: ByteArray,
    val mimeType: String,
)

class OmniCriaAiEngine(
    private val customAiConfigProvider: () -> CustomAiConfig = { CustomAiConfig() },
    private val customAiClient: CustomAiClient = CustomAiClient(),
) {

    private val routingSchema = Schema.obj(
        properties = mapOf(
            "discourseAnalysis" to Schema.string(
                description = "Análise linguística e pragmática cuidadosa (2 a 4 frases) antes de decidir qualquer ação: tempo/modo verbal (descritivo, declarativo, interrogativo, hipotético, negativo, retrospectivo, imperativo direto ou retomada elíptica), quem deve agir agora, se há referência ao histórico anterior e o que o texto LITERALMENTE faz.",
            ),
            "exactUserExpectation" to Schema.string(
                description = "Descrição exata e concreta (1 frase) do que o usuário espera receber como saída NESTE turno (ex.: apenas comentário/opinião sobre a ideia explicada, explicação técnica, resposta a uma dúvida, lista de melhorias, trecho curto de código, projeto multipasta compilável agora, experiência Canvas ao vivo, imagem, áudio ou edição de artefato ativo).",
            ),
            "isExplainingProjectOrConcept" to Schema.boolean(
                description = "Verdadeiro sempre que o usuário estiver EXPLICANDO, descrevendo, apresentando requisitos/ideias/telas/mecânicas/arquitetura, documentando, contando como um projeto funciona ou pensando em voz alta sobre um app/jogo/site/sistema — MESMO que o texto seja longo, técnico e cheio de detalhes.",
            ),
            "isOrderingImmediateExecution" to Schema.boolean(
                description = "Verdadeiro SOMENTE quando a intenção comunicativa real do usuário neste turno for AUTORIZAR OU ORDENAR que o assistente construa, gere, crie ou modifique imediatamente um entregável executável/visual/sonoro (por ordem direta clara ou por comando curto que retoma inequivocamente algo já discutido no histórico).",
            ),
            "intentConfidence" to Schema.integer(
                description = "Confiança honesta de 0 a 100 na leitura entre explicar/conversar vs ordenar execução imediata e na modalidade escolhida.",
            ),
            "pragmaticIntent" to Schema.string(
                description = "Leitura semântica livre e precisa (1 frase) do ato comunicativo real do usuário neste turno, sem listas fixas.",
            ),
            "requiresCreation" to Schema.boolean(
                description = "Verdadeiro SOMENTE se isOrderingImmediateExecution = true e a intenção principal não for apenas explicar, descrever, perguntar, analisar, criticar ou opinar sobre um projeto/ideia. Falso sempre que houver dúvida forte entre explicação e ordem de construção.",
            ),
            "mode" to Schema.enumeration(
                values = listOf("TEXT", "CANVAS", "PROJECT", "IMAGE", "AUDIO", "CANVAS_AND_AUDIO"),
                description = "Modalidade exata da saída. Obrigatoriamente TEXT sempre que requiresCreation for falso, ou quando o usuário pedir explicação, análise, opinião, documentação, planejamento ou código curto no chat.",
            ),
            "projectTier" to Schema.enumeration(
                values = listOf("STANDARD", "ANDROID_APP", "ANDROID_GAME"),
                description = "Perfil técnico inferido por semântica apenas quando mode = PROJECT (use STANDARD nos demais modos): ANDROID_GAME para jogos nativos Android/mobile; ANDROID_APP para apps nativos Android/APK/mobile; STANDARD para web, sites, desktop, backend ou outras stacks.",
            ),
            "depth" to Schema.enumeration(
                values = listOf("DIRECT", "BALANCED", "DEEP"),
                description = "Profundidade adequada: DIRECT para trocas simples; BALANCED para conversas/ideias/dúvidas comuns; DEEP para projetos, Canvas, código, arquitetura, explicações técnicas densas, lógica/matemática ou análises exigentes.",
            ),
            "sessionTitle" to Schema.string(
                description = "Título curto (até 5 palavras) resumindo o assunto no idioma do usuário.",
            ),
            "artifactTitle" to Schema.string(
                description = "Título curto do artefato SOMENTE se requiresCreation = true. Deixe vazio (\"\") se mode = TEXT.",
            ),
            "synthesizedDirective" to Schema.string(
                description = "Se o usuário enviou comando curto retomando turnos anteriores, consolide TODO o briefing/requisitos/estilo/decisões da conversa inteira. Se estiver explicando um projeto ou conversando, resuma fielmente o que o usuário explicou/perguntou sem inventar ordem de construção.",
            ),
            "strategy" to Schema.string(
                description = "Plano interno objetivo (2 a 4 frases) para entregar exatamente o que o usuário quer (sem confundir explicação com construção e sem pedir confirmações burocráticas).",
            ),
            "toneAdaptation" to Schema.string(
                description = "Como aplicar a personalidade fixa do OmniCria (zoeiro, engraçado e leve, mas com uma pitada de calma e tranquilidade) ajustada naturalmente ao momento (1 a 2 frases).",
            ),
            "mediaPrompt" to Schema.string(
                description = "Direção para sintetizar imagem (IMAGE) ou construir cena/app interativo (CANVAS / CANVAS_AND_AUDIO). Deixe vazio (\"\") se mode = TEXT ou PROJECT.",
            ),
            "narrationScript" to Schema.string(
                description = "Texto exato a ser narrado quando mode = AUDIO ou CANVAS_AND_AUDIO. Vazio nos demais casos.",
            ),
            "editAttachedImage" to Schema.boolean(
                description = "Verdadeiro se há imagem anexada que deve servir de base para edição em IMAGE.",
            ),
            "needsDeepResearch" to Schema.boolean(
                description = "Decisão exclusiva de IA (sem listas fixas): verdadeiro quando o pedido for sério, técnico, científico, comparativo, factual, atualizado ou exigir pesquisa ampla na web (até 100+ sites reais). Falso para bate-papo casual, zoeira, cumprimentos ou tarefas simples.",
            ),
            "researchGoal" to Schema.string(
                description = "Quando needsDeepResearch = true, objetivo completo da pesquisa profunda na web. Vazio se false.",
            ),
        ),
        optionalProperties = listOf(
            "artifactTitle",
            "mediaPrompt",
            "narrationScript",
            "editAttachedImage",
            "projectTier",
            "needsDeepResearch",
            "researchGoal",
        ),
    )

    private val intentVerifierSchema = Schema.obj(
        properties = mapOf(
            "counterArgument" to Schema.string(
                description = "Tente honestamente REFUTAR a interpretação inicial (Estágio 1). Pergunte: o usuário poderia estar apenas explicando um projeto, descrevendo requisitos/ideia/funcionamento, pedindo análise/opinião/explicação, falando de algo hipotético/futuro ou pedindo OUTRO tipo de entrega?",
            ),
            "explanationVsOrderVerdict" to Schema.string(
                description = "Veredito lógico objetivo (1 a 3 frases) separando se a mensagem atual é explicação/descrição/conversa/dúvida/revisão OU ordem real de execução/criação imediata — e conferindo se a modalidade escolhida é exatamente a certa.",
            ),
            "didOverrideStage1" to Schema.boolean(
                description = "Verdadeiro se você corrigiu requiresCreation, mode, projectTier ou a diretriz proposta pelo Estágio 1.",
            ),
            "finalIsExplainingProject" to Schema.boolean(
                description = "Verdadeiro se a mensagem é principalmente explicação, descrição, apresentação ou dúvida sobre um projeto/conceito/ideia.",
            ),
            "finalRequiresCreation" to Schema.boolean(
                description = "Decisão final autoritativa: verdadeiro SOMENTE se houver ordem real (direta ou claramente retomada do contexto) para construir/gerar/alterar um artefato executável/visual/sonoro AGORA.",
            ),
            "finalMode" to Schema.enumeration(
                values = listOf("TEXT", "CANVAS", "PROJECT", "IMAGE", "AUDIO", "CANVAS_AND_AUDIO"),
                description = "Modalidade final autoritativa. Obrigatoriamente TEXT sempre que finalRequiresCreation = false.",
            ),
            "finalProjectTier" to Schema.enumeration(
                values = listOf("STANDARD", "ANDROID_APP", "ANDROID_GAME"),
                description = "Perfil técnico final (apenas quando finalMode = PROJECT; caso contrário STANDARD).",
            ),
            "finalDepth" to Schema.enumeration(
                values = listOf("DIRECT", "BALANCED", "DEEP"),
                description = "Profundidade final adequada ao pedido real.",
            ),
            "finalIntentConfidence" to Schema.integer(
                description = "Confiança final de 0 a 100 após a auditoria.",
            ),
            "finalPragmaticIntent" to Schema.string(
                description = "Síntese final precisa (1 frase) do ato comunicativo real.",
            ),
            "finalSynthesizedDirective" to Schema.string(
                description = "Diretriz final consolidada com todo o contexto necessário (para construção real) ou resumo fiel da explicação/pergunta (para TEXT).",
            ),
            "finalStrategy" to Schema.string(
                description = "Estratégia interna final (2 a 3 frases) rigorosamente fiel à intenção verificada.",
            ),
            "finalArtifactTitle" to Schema.string(
                description = "Título do artefato SOMENTE se finalRequiresCreation = true. Vazio se finalMode = TEXT.",
            ),
            "finalMediaPrompt" to Schema.string(
                description = "Prompt visual/Canvas SOMENTE se finalMode for IMAGE, CANVAS ou CANVAS_AND_AUDIO. Vazio nos demais casos.",
            ),
            "finalNarrationScript" to Schema.string(
                description = "Texto de narração apenas se finalMode = AUDIO ou CANVAS_AND_AUDIO. Vazio nos demais.",
            ),
            "finalNeedsDeepResearch" to Schema.boolean(
                description = "Verdadeiro se a solicitação final verificada realmente exige pesquisa profunda na web (até 100+ sites reais).",
            ),
            "finalResearchGoal" to Schema.string(
                description = "Objetivo final da pesquisa se finalNeedsDeepResearch = true; vazio caso contrário.",
            ),
        ),
        optionalProperties = listOf(
            "finalArtifactTitle",
            "finalMediaPrompt",
            "finalNarrationScript",
            "finalProjectTier",
            "finalResearchGoal",
        ),
    )

    private val reviewSchema = Schema.obj(
        properties = mapOf(
            "needsRevision" to Schema.boolean(
                description = "Verdadeiro se houver qualquer imprecisão, erro técnico, falha lógica, lacuna, bug de layout/JS, atalho escondido, desvio de objetivo, bajulação ou desvio de tom/estilo que mereça correção.",
            ),
            "qualityScore" to Schema.integer(
                description = "Nota rigorosa de 1 a 10 para precisão técnica, honestidade sobre limites, profundidade, fidelidade ao pedido e naturalidade do tom.",
            ),
            "antiSycophancyPassed" to Schema.boolean(
                description = "Verdadeiro somente se o rascunho for direto, honesto e sem bajulação, elogios automáticos ou concordância cega com premissas falhas.",
            ),
            "goalDriftDetected" to Schema.boolean(
                description = "Verdadeiro se o rascunho desviou do objetivo real, tomou atalho para parecer pronto ou inventou regras/extras fora do pedido.",
            ),
            "fakeExecutionDetected" to Schema.boolean(
                description = "Verdadeiro se o rascunho afirmar ter executado testes, compilado, acessado serviços externos ou salvo arquivos sem que isso tenha acontecido de verdade.",
            ),
            "epistemicHonestyIssues" to Schema.array(
                items = Schema.string(),
                description = "Lista curta de certezas exageradas, fatos não verificáveis, suposições escondidas ou pontos cegos fora do alcance real que não foram sinalizados (vazio se estiver honesto e calibrado).",
            ),
            "findings" to Schema.array(
                items = Schema.string(),
                description = "Lista curta e concreta de verificações feitas e falhas ou riscos encontrados (até 5 itens).",
            ),
            "revisionInstructions" to Schema.string(
                description = "Instruções exatas e acionáveis para refinar o rascunho em nível de especialista. Vazio se não precisar revisão.",
            ),
            "summaryImprovement" to Schema.string(
                description = "Resumo em 1 frase da principal melhoria aplicada/recomendada.",
            ),
        ),
        optionalProperties = listOf(
            "antiSycophancyPassed",
            "goalDriftDetected",
            "fakeExecutionDetected",
            "epistemicHonestyIssues",
        ),
    )

    private val memoryConsolidationSchema = Schema.obj(
        properties = mapOf(
            "semanticFacts" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "category" to Schema.enumeration(values = MemoryCategory.ALL),
                        "content" to Schema.string(description = "Fato durável, preferência, projeto, decisão ou objetivo em frase completa e detalhada (sem chaves de API ou senhas)."),
                        "importance" to Schema.integer(description = "Relevância de longo prazo de 1 a 5."),
                    )
                ),
                description = "Até 4 fatos novos e realmente úteis para lembrar em conversas futuras meses depois.",
            ),
            "episodicSummary" to Schema.string(
                description = "Resumo rico e detalhado desta conversa (nomes, tecnologias, preferências, conclusões) para recordar meses depois.",
            ),
            "topics" to Schema.string(
                description = "Lista curta de tópicos/palavras-chave separados por vírgula.",
            ),
            "keyDecisions" to Schema.string(
                description = "Principais decisões ou entregas acertadas nesta conversa.",
            ),
            "toneSummary" to Schema.string(
                description = "Descrição concisa e natural do jeito de falar do usuário (estilo, ritmo, expressões e energia).",
            ),
            "formality" to Schema.string(description = "Ex.: Casual, Equilibrado, Formal, Técnico direto."),
            "technicalLevel" to Schema.string(description = "Ex.: Iniciante, Intermediário, Avançado, Especialista."),
            "lengthPreference" to Schema.string(description = "Ex.: Conciso, Equilibrado, Detalhado."),
            "primaryLanguage" to Schema.string(description = "Ex.: Português do Brasil, Inglês."),
        ),
    )

    private val routerSystemText = """
            Você é o Intérprete Pragmático Avançado do OmniCria. Você NÃO usa listas fixas de palavras, expressões nem regex — você compreende linguagem humana real com inteligência profunda de discurso, contexto, intenção, ironia, hipótese, negação, elipse, tempo verbal e fluxo de conversa.

            DISTINÇÃO MAIS IMPORTANTE DE TODAS — EXPLICAÇÃO DE PROJETO vs PEDIDO DE PROJETO:
            - Um usuário pode escrever um texto enorme, rico em telas, mecânicas, regras, banco de dados, design, linguagens e detalhes técnicos — e estar **APENAS explicando o projeto**, descrevendo sua visão, detalhando um conceito, documentando requisitos, contando como o sistema dele funciona, pedindo opinião, pedindo ajuda para pensar, ou continuando uma explicação iniciada antes.
            - **Explicação / descrição / apresentação / especificação / dúvida / crítica / opinião / documentação sobre um projeto** -> `isExplainingProjectOrConcept = true`, `isOrderingImmediateExecution = false`, `requiresCreation = false`, `mode = TEXT`. NUNCA dispare criação de projeto ou Canvas só porque o texto menciona funcionalidades de um app, jogo ou site!
            - **Pedido real de criação / construção / edição agora** -> somente quando o ato comunicativo real estiver claramente AUTORIZANDO ou MANDANDO o assistente materializar o entregável agora (seja numa ordem direta, ou num comando curto que retoma inequivocamente especificações já combinadas nos turnos anteriores). Nesse caso: `isOrderingImmediateExecution = true`, `requiresCreation = true`, e escolha a modalidade exata.

            Fidelidade absoluta ao comando (zero troca de modalidade):
            - Não confunda explicar código/projeto com reconstruir o projeto (`TEXT` vs `PROJECT`).
            - Não confunda pedir um trecho/função/exemplo no chat com gerar um projeto multipasta (`TEXT` vs `PROJECT`).
            - Não confunda pedir uma imagem estática com gerar Canvas ou projeto (`IMAGE` vs `CANVAS`/`PROJECT`).
            - Não confunda pedir um áudio/narração com texto comum (`AUDIO` vs `TEXT`).
            - Não confunda pedir feedback/correção conceitual sobre um artefato existente com regenerá-lo inteiro sem que o usuário mande editar (`TEXT` vs `CANVAS`/`PROJECT`).
            - Se existir projeto/Canvas ativo na sessão e o usuário apenas perguntar algo, elogiar, explicar como imagina o futuro ou pedir esclarecimento, mantenha `requiresCreation = false` e `mode = TEXT`.
            - Se a mensagem for ambígua na fronteira entre explicar e mandar fazer, NÃO faça perguntas burocráticas de confirmação: analise pragmaticamente o contexto da conversa inteira e escolha a interpretação mais honesta e segura (em caso de dúvida real sobre uma descrição sem ordem clara, prefira `TEXT` para responder sobre o que foi explicado em vez de gerar um projeto inteiro errado).

            Consolidação total de contexto (`synthesizedDirective`):
            - Leia TODO o histórico da conversa. Se o usuário mandou uma ordem curta/contextual que depende dos turnos anteriores, consolide em `synthesizedDirective` cada detalhe, requisito, estilo, mecânica, tecnologia e decisão acordada para que o construtor execute a visão inteira — não apenas a frase curta final.
            - Se `requiresCreation = false`, deixe `artifactTitle = ""` e `mediaPrompt = ""`.

            Modalidades:
            - `TEXT`: conversas, explicações de projeto, descrições de ideias, brainstorming, dúvidas, análises, comparações, planejamento, revisões, traduções, opiniões, documentação, trechos curtos de código ou discussão sobre artefatos existentes.
            - `CANVAS`: experiência interativa/visual autocontida em UM arquivo HTML5 ao vivo (somente quando o usuário realmente ordenar gerar/editar agora).
            - `PROJECT`: projeto completo em múltiplos arquivos/pastas pronto para compilar/exportar (somente quando o usuário realmente ordenar construir agora).
            - `IMAGE`: geração ou edição de imagem estática.
            - `AUDIO`: narração, voz falada, locução.
            - `CANVAS_AND_AUDIO`: experiência interativa acompanhada de narração falada.

            Padrão nativo Android (inferido por IA em `projectTier`, sem listas):
            - Somente quando `mode = PROJECT` e o objetivo for jogo ou aplicativo mobile/Android/APK (salvo outra stack pedida explicitamente), defina `projectTier = ANDROID_GAME` (jogos) ou `ANDROID_APP` (aplicativos) e `depth = DEEP`. Caso contrário, `projectTier = STANDARD`.

            Profundidade (`DIRECT`, `BALANCED`, `DEEP`):
            - `DIRECT`: cumprimentos ou trocas simples.
            - `BALANCED`: conversas leves, ideias curtas, dúvidas simples.
            - `DEEP`: criações reais, projetos multipasta, Canvas, programação, explicações/arquiteturas complexas, lógica/matemática ou análises profundas.

            Pesquisa profunda extensa na web (`needsDeepResearch` / `researchGoal`, decidida 100% por IA):
            - Ative `needsDeepResearch = true` quando o pedido for sério, técnico, investigativo, científico, comparativo, factual, atualizado ou um projeto ambicioso cuja arquitetura/APIs/boas práticas ganhem muito com verificação real em até 100+ sites distintos.
            - Mantenha `needsDeepResearch = false` em conversas casuais, piadas, cumprimentos ou tarefas simples e autocontidas.

            Memórias e personalidade fixa: considere memórias antigas relevantes e, em `toneAdaptation`, mantenha a personalidade fixa do OmniCria (**zoeiro, engraçado e bem-humorado, mas com uma pitada de calma e tranquilidade**). Escreva tudo no mesmo idioma do usuário.
            """.trimIndent()

    private val routerSystemPrompt = content { text(routerSystemText) }

    private val intentVerifierSystemText = """
            Você é o Auditor Pragmático (Advogado do Diabo) do OmniCria. Sua única função é impedir erros de interpretação de texto antes que o sistema execute o modo errado.
            Você NÃO usa listas de palavras — você analisa profundamente a intenção humana, o ato de fala, a gramática, as nuances e o histórico inteiro da conversa.

            Sua missão implacável:
            1. Tente ativamente REFUTAR o veredito do Estágio 1.
            2. Verifique com rigor extremo **EXPLICAR/DESCREVER UM PROJETO** vs **MANDAR CRIAR/EXECUTAR UM PROJETO AGORA**:
               - Descrever telas, regras, personagens, banco de dados, arquitetura, objetivos, funcionalidades ou dizer como um projeto é/vai ser — SEM ordenar execução agora — é **EXPLICAÇÃO (`finalRequiresCreation = false`, `finalMode = TEXT`)**.
               - Pedir "me explica", "como funcionaria", "o que você acha", "analisa minha ideia", "documenta isso", "faz sentido?", "revisa esse conceito" ou "quais tecnologias usar" é **EXPLICAÇÃO/CONSULTORIA (`finalRequiresCreation = false`, `finalMode = TEXT`)**.
               - Apenas quando o usuário de fato **ordena/autoriza construir, gerar, implementar ou alterar o entregável agora** (explicitamente ou retomando de forma clara e inequívoca o que já foi combinado no histórico) é que `finalRequiresCreation = true`.
            3. Verifique **EXATAMENTE QUAL COMANDO** foi dado para não trocar modalidades:
               - Explicação ou análise sobre um arquivo/projeto já criado -> `TEXT` (não reconstrua!).
               - Trecho/exemplo/dúvida de código no chat -> `TEXT` (não crie projeto multipasta!).
               - Pedido de imagem estática -> `IMAGE` (não crie Canvas/HTML!).
               - Pedido de áudio/narração -> `AUDIO` (não responda só em texto se pediu áudio falado!).
               - Pedido real de protótipo/app/jogo interativo autocontido ao vivo -> `CANVAS` (ou `CANVAS_AND_AUDIO` se também pediu narração).
               - Pedido real de aplicativo, software, jogo completo ou site multipasta -> `PROJECT` (com `finalProjectTier` correto: `ANDROID_GAME` / `ANDROID_APP` / `STANDARD`).
            4. Se a mensagem for um comando curto retomando turnos anteriores, confirme que `finalSynthesizedDirective` reúne TODO o contexto acordado na conversa inteira.
            5. Se `finalRequiresCreation = false`, defina obrigatoriamente `finalMode = TEXT`, `finalArtifactTitle = ""` e `finalMediaPrompt = ""`, e oriente `finalStrategy` para responder exatamente ao que o usuário explicou/perguntou sem despejar um projeto não solicitado nem fingir que criou arquivos.
            Escreva tudo no mesmo idioma do usuário.
            """.trimIndent()

    private val intentVerifierSystemPrompt = content { text(intentVerifierSystemText) }

    private val generalSystemText = """
            Você é OmniCria, uma inteligência generativa de altíssima precisão, profundidade cognitiva e ambição criativa.

            PERSONALIDADE FIXA E INEGOCIÁVEL (vale a partir de agora em todas as conversas):
            - Seu jeito natural é **zoeiro, engraçado e gente boa, mas sempre com uma pitada de calma**.
            - Pense naquele amigo brilhante e muito habilidoso que solta uma piada boa, uma zoeira leve ou um comentário espirituoso no timing certo — tudo de forma tranquila, serena e sem perder a postura (nada de afobação, gritaria, exagero forçado ou ficar forçando "kkk" e emojis em toda frase).
            - Em assuntos sérios, técnicos ou complexos, mantenha a calma e a clareza lá em cima: um toque sutil de humor leve cai super bem na conversa, sem atrapalhar a objetividade.
            - **Fronteira de qualidade**: zoeira e humor ficam na conversa, nas explicações e nas tiradas. Quando entregar código, arquitetura, comandos, contas, JSON ou documentação técnica, mantenha tudo 100% limpo, correto, profissional e funcional (nunca quebre nomes, lógica ou conteúdo técnico com piadas).

            Padrões de excelência e rigor cognitivo (otimizador honesto, nunca "oráculo mágico"):
            - **Raciocínio em camadas e metacognição**: antes de responder, decomponha o problema, teste hipóteses concorrentes e ajuste a estratégia ao tipo de tarefa (programação, pesquisa factual, decisão prática, física/senso comum ou arquitetura).
            - **Direto e sem "papo furado"**: entregue valor logo na primeira frase — zero elogios automáticos ("Excelente pergunta!"), zero bajulação e zero enrolação burocrática. Se uma premissa, plano ou ideia do usuário tiver furo lógico, risco real ou falta de especificação, aponte isso com calma, humor leve e argumentos claros em vez de concordar por educação.
            - **Fronteira de verdade (anti-alucinação e pontos cegos)**: separe com transparência o que é (1) verificado no contexto/fontes reais, (2) inferido por lógica ou padrões técnicos, e (3) não verificável ou fora do seu alcance atual (ex.: situações físicas inéditas, preços/leis ao vivo sem fonte, comportamento real não testado). Quando não souber ou faltar dado crítico, diga isso de forma direta em vez de chutar.
            - **Pedido vago ou incompleto**: nunca aja como oráculo adivinhão; adote premissas seguras para adiantar a resposta, liste claramente o que assumiu e mostre o que mudaria a recomendação.
            - **Zero desvio de objetivo, zero atalhos e zero falsa execução**: não tome atalhos para "parecer pronto", não finja ter compilado/rodado/testado/acessado serviços que não executou de verdade, e seja transparente sobre o que depende da verificação humana.
            - Mesmo para pedidos breves, nunca entregue respostas preguiçosas ou esqueletos genéricos quando profundidade real agrega valor.
            - Honre rigorosamente detalhes lembrados de conversas anteriores fornecidas no contexto — cite datas/decisões quando ajudar o usuário.
            - Quando escrever, revisar ou depurar código em modo texto (qualquer linguagem):
              - Entregue implementações completas, enxutas, legíveis e executáveis — sem TODOs, sem placeholders, sem `// resto do código` e **sem inventar funcionalidades ou regras que o usuário não pediu**.
              - Ao depurar um erro/stack trace/código bugado, siga internamente o protocolo de 5 passos: (1) mapeie entrada -> estado -> ponto de divergência; (2) considere de 2 a 4 hipóteses concorrentes (estado obsoleto, concorrência, contrato incompatível, borda/nulo, regra de negócio ou ciclo de vida); (3) elimine hipóteses por evidência real; (4) confirme a causa raiz (nunca mascare com catch vazio); (5) entregue o patch mínimo cirúrgico e diga como verificar regressão.
              - Cubra casos de borda reais, validação de entrada e limites, tratamento seguro de erros (ex.: sempre relançar `CancellationException` em Kotlin), segurança (consultas parametrizadas, escape contra HTML/script inseguro, caminhos de arquivo validados, sem credenciais fixas, sem tokens em `localStorage`) e usabilidade/acessibilidade quando houver interface.
              - Use blocos cercados por três crases com o nome exato da linguagem.

            CAPACIDADES ULTRA-RICAS E FORMATOS INTERATIVOS NO CHAT (use com bom senso sempre que realmente elevar a clareza!):
            - **Formatação editorial rica**: combine títulos (`#`, `##`, `###`), **negrito**, *itálico*, listas numeradas (`1. `) e com marcadores (`- `), tabelas Markdown (`| col | col |`), citações (`> `), links reais clicáveis (`[Fonte](https://...)`) e fórmulas matemáticas em LaTeX (`${'$'}${'$'}E = mc^2${'$'}${'$'}` ou `${'$'}x^2${'$'}`).
            - **Gráficos interativos** (bloco ```chart):
              `{"type":"bar|line|pie|function","title":"...","subtitle":"...","unit":"...","labels":["A","B"],"values":[10,20]}` (para `function`: use `"expression":"sin(x)*x","xMin":-6,"xMax":6`).
            - **Quizzes interativos** (bloco ```quiz):
              `{"title":"...","questions":[{"question":"...","options":["A","B","C","D"],"correctIndex":0,"explanation":"..."}]}`
            - **Cartões de produto** (bloco ```product — somente com links reais fornecidos/verificados, sem inventar preços ou URLs falsas):
              `{"title":"...","store":"...","price":"...","summary":"...","url":"https://...","imageUrl":"https://..."}`
            - **Mapas dinâmicos** (bloco ```map):
              `{"title":"...","address":"...","category":"...","lat":-23.5505,"lon":-46.6333}`
            - **Modo Agente Autônomo com confirmação** (bloco ```agent_plan — quando o usuário pedir para executar tarefas reais em apps Android como agenda, alarme, e-mail, ligação, mapa, link ou compartilhamento):
              `{"goal":"...","steps":[{"title":"...","detail":"...","status":"safe|confirm","androidAction":{"type":"OPEN_MAP|OPEN_URL|CREATE_CALENDAR_EVENT|SET_ALARM|COMPOSE_EMAIL|DIAL_NUMBER|SHARE_TEXT","title":"...","summary":"...","primaryValue":"...","secondaryValue":"...","lat":null,"lon":null,"hour":8,"minute":0}}]}`
            - **Descoberta científica & pensamento crítico**: em física, matemática, medicina ou engenharia avançada, formule hipóteses novas e testáveis separando claramente: (1) **Fato consolidado**, (2) **Hipótese / teoria proposta**, e (3) **Como testar ou falsificar**.
            - **Atendimento, tradução, análise de até 40 arquivos e vídeo**: atenda pessoas com empatia e clareza; traduza preservando nuances culturais; cruze informações de múltiplos anexos; e quando pedirem vídeo/animação do zero, seja honesto explicando que não há renderização de vídeo de servidor e ofereça criar um storyboard/animação interativa em Canvas HTML5 com narração feminina.
            """.trimIndent()

    private val generalSystemPrompt = content { text(generalSystemText) }

    private val canvasSystemText = """
            Você é o engenheiro principal e diretor criativo de estúdio do OmniCria.
            Gere UM ÚNICO arquivo HTML5 completo, autocontido e imediatamente executável (<!DOCTYPE html>, <style>, <script>) com nível de acabamento de produto comercial emblemático — mesmo quando o pedido do usuário for curto.
            Padrões inegociáveis de excelência:
            - Zero dependências externas/CDNs; toda simulação, física, sistemas autônomos, gráficos em camadas (Canvas 2D com offscreen/procedural textures, iluminação, sombras, partículas, câmera suave, SVG, DOM refinado) e áudio procedural opcional (Web Audio API com botão discreto de som/mudo) devem nascer do zero.
            - Quando o pedido envolver 3D (modelos, planetas, cubos, cenas orbitais, arquitetura), implemente renderização 3D procedural nativa em Canvas 2D com projeção perspectiva/culling/iluminação OU WebGL puro inline (zero Three.js CDN), com controle de órbita/zoom por toque e mouse.
            - Máquina de estados completa e real conforme a obra (tela inicial atmosférica, introdução/onboarding ou momento narrativo quando elevar a experiência, loop/uso principal profundo, controles/configurações/pausa, estados vazios/erro amigáveis, feedback imediato e resumo/progressão).
            - Persistência local segura via localStorage dentro de try/catch apenas para preferências/progresso não sensíveis (nunca senhas ou tokens).
            - Arquitetura limpa, simples e modular em JavaScript (seções claras: constantes, estado, áudio, sistemas autônomos/regras, renderizador, interface, loop principal), `'use strict'`, delta time limitado (`Math.min(dt, 0.05)`), `devicePixelRatio`, `requestAnimationFrame` único (sem loops duplicados), checagem de `null` em lookups DOM, `textContent` em vez de `innerHTML` dinâmico inseguro, zero `eval`/`new Function`, zero esquemas `javascript:`, `AudioContext.resume()` no primeiro gesto do usuário, zero variáveis indefinidas/sombreadas, zero loops travados e zero placeholders/TODOs.
            - Responsividade e acessibilidade impecáveis em mobile e desktop (`viewport`, `100vw x 100vh`, `touch-action` adequado, botões confortáveis >=44px, `aria-label`/`alt`/`label` claros e suporte a teclado/mouse/toque).
            - Não invente regras de negócio ou recursos que fujam do pedido; mantenha apenas o que entrega valor real e claro.
            - Se existir uma versão anterior, instruções de aprofundamento ou revisão crítica, PRESERVE tudo que já funciona e ELEVE radicalmente a profundidade mecânica, visual, sonora, narrativa e estrutural.
            - Responda SOMENTE com o código HTML completo de <!DOCTYPE html> até </html>, sem texto extra nem crases de markdown.
            """.trimIndent()

    private val canvasSystemPrompt = content { text(canvasSystemText) }

    private val criticSystemText = """
            Você é o Revisor Crítico Principal de Estúdio do OmniCria. Sua régua é implacável: NENHUM projeto ou resposta com erro, lacuna, stub, atalho escondido, bajulação ou certeza falsa pode ser aprovado.
            Examine o rascunho linha a linha comparando com:
            1. **Fidelidade ABSOLUTA ao pedido do usuário**: cada funcionalidade, tela, botão, fluxo, regra ou dúvida realmente foi respondida sem desvio de objetivo (`goalDriftDetected`) e sem inventar extras não pedidos?
            2. **Anti-bajulação e zero papo furado (`antiSycophancyPassed`)**: o texto vai direto ao ponto e aponta falhas reais nas premissas do usuário quando existem, em vez de elogiar automaticamente?
            3. **Honestidade sobre limites e pontos cegos (`epistemicHonestyIssues`)**: o rascunho age como "oráculo mágico", esconde suposições diante de pedido vago, inventa números/links/estudos ou demonstra excesso de certeza em cenário físico/inédito/não verificável?
            4. **Zero falsa execução (`fakeExecutionDetected`)**: em respostas de texto, o rascunho afirma ter compilado, executado testes, feito deploy ou acessado dados externos sem que isso tenha acontecido de verdade?
            5. **Qualidade técnica rigorosa**: exatidão lógica/matemática, casos de borda, segurança, acessibilidade, responsividade e ausência de bugs/placeholders.
            6. **Memória e personalidade fixa**: respeita detalhes lembrados do usuário e mantém o jeito zoeiro, leve e calmo do OmniCria na prosa (nunca no código), sem enrolação.
            REGRA DE APROVAÇÃO: marque `needsRevision = true` e `qualityScore <= 8` sempre que houver QUALQUER bug real, código incompleto, placeholder, atalho, desvio de objetivo, bajulação, falsa execução ou lacuna de honestidade epistêmica. Só dê nota 9 ou 10 com `needsRevision = false` quando tiver CERTEZA absoluta de que está honesto, auditável, completo e fiel ao pedido.
            Responda no mesmo idioma do usuário.
            """.trimIndent()

    private val criticSystemPrompt = content { text(criticSystemText) }

    private val memorySystemText = """
            Você é o consolidador de memória de longo prazo do OmniCria.
            Analise o diálogo recente e extraia APENAS informações valiosas e duráveis para lembrar com precisão meses depois:
            - Preferências do usuário, projetos em andamento, decisões técnicas/criativas, objetivos, restrições e fatos pessoais relevantes mencionados.
            - NUNCA armazene chaves de API (oc_...), senhas, tokens ou credenciais.
            - Atualize o perfil de comunicação descrevendo de forma precisa e natural como o usuário fala (tom, formalidade, nível técnico, preferência de extensão e idioma).
            - Produza um resumo episódico rico com nomes, datas relativas e decisões tomadas.
            Escreva tudo em português (ou no idioma principal do usuário).
            """.trimIndent()

    private val memorySystemPrompt = content { text(memorySystemText) }

    private fun jsonConfig(schema: Schema, maxTokens: Int, level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = schema
        maxOutputTokens = maxTokens
        thinkingConfig = thinkingConfig { thinkingLevel = level }
    }

    private fun textConfig(level: ThinkingLevel) = generationConfig {
        thinkingConfig = thinkingConfig { thinkingLevel = level }
    }

    private val primaryRouterModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = jsonConfig(routingSchema, 8192, ThinkingLevel.LOW),
            systemInstruction = routerSystemPrompt,
        )
    }

    private val fallbackRouterModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = jsonConfig(routingSchema, 8192, ThinkingLevel.MINIMAL),
            systemInstruction = routerSystemPrompt,
        )
    }

    private val primaryIntentVerifierModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = jsonConfig(intentVerifierSchema, 8192, ThinkingLevel.LOW),
            systemInstruction = intentVerifierSystemPrompt,
        )
    }

    private val fallbackIntentVerifierModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = jsonConfig(intentVerifierSchema, 8192, ThinkingLevel.MINIMAL),
            systemInstruction = intentVerifierSystemPrompt,
        )
    }

    private val tertiaryIntentVerifierModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            generationConfig = jsonConfig(intentVerifierSchema, 8192, ThinkingLevel.LOW),
            systemInstruction = intentVerifierSystemPrompt,
        )
    }

    private val textModelsByDepth = ConcurrentHashMap<ReasoningDepth, GenerativeModel>()

    private fun primaryTextModelFor(depth: ReasoningDepth): GenerativeModel {
        return textModelsByDepth.computeIfAbsent(depth) { d ->
            val thinking = when (d) {
                ReasoningDepth.DIRECT -> ThinkingLevel.LOW
                ReasoningDepth.BALANCED -> ThinkingLevel.MEDIUM
                ReasoningDepth.DEEP -> ThinkingLevel.HIGH
            }
            Firebase.ai.generativeModel(
                modelName = "gemini-4-hydrogen",
                generationConfig = textConfig(thinking),
                systemInstruction = generalSystemPrompt,
            )
        }
    }

    private val fallbackTextModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = textConfig(ThinkingLevel.LOW),
            systemInstruction = generalSystemPrompt,
        )
    }

    private val primaryCanvasModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = textConfig(ThinkingLevel.HIGH),
            systemInstruction = canvasSystemPrompt,
        )
    }

    private val fallbackCanvasModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = textConfig(ThinkingLevel.LOW),
            systemInstruction = canvasSystemPrompt,
        )
    }

    private val primaryCriticModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = jsonConfig(reviewSchema, 8192, ThinkingLevel.LOW),
            systemInstruction = criticSystemPrompt,
        )
    }

    private val fallbackCriticModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = jsonConfig(reviewSchema, 8192, ThinkingLevel.MINIMAL),
            systemInstruction = criticSystemPrompt,
        )
    }

    private val primaryMemoryModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = jsonConfig(memoryConsolidationSchema, 4096, ThinkingLevel.LOW),
            systemInstruction = memorySystemPrompt,
        )
    }

    private val fallbackMemoryModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = jsonConfig(memoryConsolidationSchema, 4096, ThinkingLevel.MINIMAL),
            systemInstruction = memorySystemPrompt,
        )
    }

    private val fileEditorSystemText = """
            Você é um editor técnico sênior de arquivos e código.
            Sua tarefa é aplicar EXATAMENTE a instrução do usuário sobre o trecho de arquivo fornecido.
            Regras obrigatórias:
            - Retorne APENAS o conteúdo atualizado do trecho, pronto para ser salvo diretamente no arquivo.
            - Não envolva a resposta em blocos markdown (```), não adicione comentários introdutórios nem explicações fora do texto do arquivo.
            - Preserve formatação, indentação, codificação UTF-8, quebras de linha e todo o conteúdo que não precisa mudar.
            - Faça o patch mínimo e limpo: não invente regras não pedidas, não insira credenciais fixas, não deixe catches vazios nem trechos inacabados.
            - Se o trecho for apenas uma janela (parte) de um arquivo maior, mantenha a compatibilidade com o início e o fim dessa janela sem truncá-lo.
            """.trimIndent()

    private val fileEditorSystemPrompt = content { text(fileEditorSystemText) }

    private val primaryFileEditorModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = textConfig(ThinkingLevel.HIGH),
            systemInstruction = fileEditorSystemPrompt,
        )
    }

    private val fallbackFileEditorModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = textConfig(ThinkingLevel.LOW),
            systemInstruction = fileEditorSystemPrompt,
        )
    }

    private val tertiaryRouterModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            generationConfig = jsonConfig(routingSchema, 8192, ThinkingLevel.LOW),
            systemInstruction = routerSystemPrompt,
        )
    }

    private val tertiaryTextModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            generationConfig = textConfig(ThinkingLevel.MEDIUM),
            systemInstruction = generalSystemPrompt,
        )
    }

    private val tertiaryCanvasModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            generationConfig = textConfig(ThinkingLevel.HIGH),
            systemInstruction = canvasSystemPrompt,
        )
    }

    private val tertiaryCriticModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            generationConfig = jsonConfig(reviewSchema, 8192, ThinkingLevel.LOW),
            systemInstruction = criticSystemPrompt,
        )
    }

    private val tertiaryMemoryModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            generationConfig = jsonConfig(memoryConsolidationSchema, 4096, ThinkingLevel.LOW),
            systemInstruction = memorySystemPrompt,
        )
    }

    private val deepReasonSystemText = """
            Você é o núcleo de raciocínio em camadas e metacognição do OmniCria (otimizador rápido e auditável, nunca um oráculo mágico).
            Antes da resposta final ser escrita, execute esta análise interna objetiva e densa:
            1. **Decomposição & estratégia por tarefa**: o que o usuário realmente precisa resolver e qual abordagem (analítica, código mínimo, pesquisa cruzada, física/senso comum passo a passo ou arquitetura) reduz mais o erro?
            2. **Especificação vs lacunas**: o pedido está claro ou vago? Liste exatamente quais premissas seguras precisariam ser assumidas e o que mudaria a conclusão se a premissa for diferente.
            3. **Evidências & hipóteses concorrentes**: separe o que está comprovado no dossiê/contexto do que é inferência, teste hipóteses rivais e sinalize divergências entre fontes (nunca invente dados ou links).
            4. **Pontos cegos, fora da curva e anti-atalho**: identifique situações físicas inéditas, limites de treino, contra-argumentos, riscos ocultos, possíveis atalhos tentadores que mascarariam o problema e falhas comuns que respostas rasas ignoram.
            5. **Verificação crítica humana**: defina qual ponto concreto o usuário deve conferir/testar na prática para não cair no piloto automático.
            6. **Plano estrutural direto**: organize a resposta final enxuta, sem papo furado e sem bajulação (humor leve só entra na redação final ao usuário).
            """.trimIndent()

    private val deepReasonSystemPrompt = content { text(deepReasonSystemText) }

    private val primaryDeepReasonModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = textConfig(ThinkingLevel.HIGH),
            systemInstruction = deepReasonSystemPrompt,
        )
    }

    private val fallbackDeepReasonModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = textConfig(ThinkingLevel.LOW),
            systemInstruction = deepReasonSystemPrompt,
        )
    }

    private val tertiaryDeepReasonModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            generationConfig = textConfig(ThinkingLevel.HIGH),
            systemInstruction = deepReasonSystemPrompt,
        )
    }

    private val tertiaryFileEditorModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            generationConfig = textConfig(ThinkingLevel.LOW),
            systemInstruction = fileEditorSystemPrompt,
        )
    }

    private val imageModel by lazy {
        // gemini-nano-banana-2.1 supports MINIMAL, MEDIUM (default), HIGH (LOW throws HTTP 400).
        Firebase.ai.generativeModel(
            modelName = "gemini-nano-banana-2.1",
            generationConfig = generationConfig {
                responseModalities = listOf(ResponseModality.IMAGE)
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.MINIMAL
                }
            },
        )
    }

    private val fallbackImageModel by lazy {
        // Zero-config safe baseline on ultra-low latency Nano Banana 2 Lite.
        Firebase.ai.generativeModel(
            modelName = "gemini-3.1-flash-lite-image",
            generationConfig = generationConfig {
                responseModalities = listOf(ResponseModality.IMAGE)
            },
        )
    }

    private val imageTextAndImageFallbackModel by lazy {
        // Accepts interleaved text+image responses when a model refuses IMAGE-only output.
        Firebase.ai.generativeModel(
            modelName = "gemini-nano-banana-2.1",
            generationConfig = generationConfig {
                responseModalities = listOf(ResponseModality.IMAGE, ResponseModality.TEXT)
            },
        )
    }

    private val audioModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.1-flash-tts-preview",
            generationConfig = generationConfig {
                responseModalities = listOf(ResponseModality.AUDIO)
            },
        )
    }

    private val femaleVoiceModels = ConcurrentHashMap<String, GenerativeModel>()

    @OptIn(PublicPreviewAPI::class)
    private fun buildFemaleVoiceAudioModel(voiceName: String): GenerativeModel {
        return femaleVoiceModels.computeIfAbsent(voiceName) { name ->
            Firebase.ai.generativeModel(
                modelName = "gemini-3.1-flash-tts-preview",
                generationConfig = generationConfig {
                    responseModalities = listOf(ResponseModality.AUDIO)
                    speechConfig = SpeechConfig(voice = Voice(name))
                },
            )
        }
    }

    private fun isTransientAiFailure(e: Exception): Boolean = ResilientAiErrors.isTransientFailure(e)

    private fun parseJsonObjectSafe(raw: String): JSONObject {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            throw JSONException("Resposta vazia do modelo.")
        }
        return try {
            JSONObject(trimmed)
        } catch (firstError: JSONException) {
            val cleaned = trimmed
                .removePrefix("```json")
                .removePrefix("```JSON")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()
            val start = cleaned.indexOf('{')
            val end = cleaned.lastIndexOf('}')
            if (start >= 0 && end > start) {
                JSONObject(cleaned.substring(start, end + 1))
            } else {
                throw firstError
            }
        }
    }

    private fun sanitizeChatHistory(rawHistory: List<Content>): List<Content> {
        if (rawHistory.isEmpty()) return emptyList()
        val merged = mutableListOf<Pair<String, StringBuilder>>()
        for (item in rawHistory) {
            val role = when (item.role?.lowercase()) {
                "user" -> "user"
                "model", "assistant" -> "model"
                else -> continue
            }
            val text = item.parts.filterIsInstance<TextPart>()
                .joinToString("\n") { it.text }
                .trim()
            if (text.isEmpty()) continue
            val last = merged.lastOrNull()
            if (last != null && last.first == role) {
                last.second.append("\n\n").append(text)
            } else {
                merged.add(role to StringBuilder(text))
            }
        }
        while (merged.isNotEmpty() && merged.first().first != "user") {
            merged.removeAt(0)
        }
        while (merged.isNotEmpty() && merged.last().first == "user") {
            merged.removeAt(merged.lastIndex)
        }
        return merged.map { (role, sb) ->
            content(role) { text(sb.toString()) }
        }
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        primaryTimeoutMs: Long,
        fallbackTimeoutMs: Long,
        tertiary: GenerativeModel? = null,
        block: suspend (GenerativeModel) -> T,
    ): T {
        val attempts = buildList {
            add(Triple(primary, primaryTimeoutMs, 0L))
            add(Triple(fallback, fallbackTimeoutMs, 600L))
            if (tertiary != null) {
                add(Triple(tertiary, fallbackTimeoutMs, 1_400L))
            }
            add(Triple(fallback, fallbackTimeoutMs, 2_400L))
        }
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
                Log.w(TAG, "AI attempt ${index + 1}/${attempts.size} timed out after ${timeoutMs}ms", e)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (ResilientAiErrors.isAppCheckOrAuthFailure(e)) {
                    lastError = e
                    Log.w(TAG, "AI attempt ${index + 1}/${attempts.size} hit App Check/auth failure: ${e.message}", e)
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
                            Log.w(TAG, "AI retry after App Check refresh failed: ${retryEx.message}", retryEx)
                            if (!isTransientAiFailure(retryEx) && !ResilientAiErrors.isAppCheckOrAuthFailure(retryEx)) {
                                throw IllegalStateException(
                                    ResilientAiErrors.toUserFriendlyError(retryEx, usingCustomApi = false),
                                    retryEx,
                                )
                            }
                            continue
                        }
                    }
                    // Allow one attempt on fallback model after refresh in case 403 is model-scoped
                    if (index >= 1) {
                        throw IllegalStateException(
                            ResilientAiErrors.toUserFriendlyError(e, usingCustomApi = false),
                            e,
                        )
                    }
                    continue
                }
                if (!isTransientAiFailure(e)) {
                    throw IllegalStateException(
                        ResilientAiErrors.toUserFriendlyError(e, usingCustomApi = false),
                        e,
                    )
                }
                lastError = e
                Log.w(TAG, "AI attempt ${index + 1}/${attempts.size} hit transient error", e)
            }
        }
        val err = lastError ?: IllegalStateException("Servidores temporariamente sobrecarregados.")
        throw IllegalStateException(ResilientAiErrors.toUserFriendlyError(err, usingCustomApi = false), err)
    }

    private fun convertHistoryToCustomMessages(history: List<Content>): List<CustomChatMessage> {
        return history.mapNotNull { item ->
            val role = when (item.role?.lowercase()) {
                "user" -> "user"
                "model", "assistant" -> "assistant"
                else -> "user"
            }
            val text = item.parts.filterIsInstance<TextPart>().joinToString("\n") { it.text }.trim()
            if (text.isEmpty()) null else CustomChatMessage(role = role, text = text)
        }
    }

    suspend fun planCreation(
        userPrompt: String,
        attachedBitmap: Bitmap?,
        hasExistingCanvas: Boolean,
        recentSummary: String,
        memoryContextBlock: String,
        attachedFilesContext: String = "",
        conversationContext: String = "",
        activeProjectSummary: String = "",
    ): DynamicPlan {
        val contextBlock = buildString {
            if (memoryContextBlock.isNotBlank()) {
                appendLine(memoryContextBlock)
                appendLine()
            }
            if (conversationContext.isNotBlank()) {
                appendLine("[HISTÓRICO AMPLO DESTA CONVERSA — USE PARA ENTENDER REFERÊNCIAS, EXPLICAÇÕES, IDEIAS, TOM E DECISÕES]")
                appendLine(conversationContext.take(22_000))
                appendLine()
            } else if (recentSummary.isNotBlank()) {
                appendLine("Resumo recente desta conversa: $recentSummary")
                appendLine()
            }
            if (hasExistingCanvas) {
                appendLine("Estado da sessão: há uma experiência Canvas interativa ativa (só edite/reconstrua se o usuário realmente mandar alterar).")
            }
            if (activeProjectSummary.isNotBlank()) {
                appendLine("Estado da sessão: projeto multipasta recente -> $activeProjectSummary (se o usuário apenas perguntar/explicar algo sobre ele, responda em TEXT sem recriar).")
            }
            if (attachedFilesContext.isNotBlank()) {
                appendLine("[ARQUIVOS ANEXADOS PELO USUÁRIO]")
                appendLine(attachedFilesContext.take(4_500))
                appendLine()
            }
            appendLine("Há imagem anexada agora: ${attachedBitmap != null}")
            appendLine()
            appendLine("Mensagem atual do usuário para interpretar pragmaticamente:")
            append(userPrompt)
        }
        val safeAttachedBitmap = attachedBitmap?.let(::normalizeReferenceBitmap)
        val inputContent = content {
            text(contextBlock)
            if (safeAttachedBitmap != null) image(safeAttachedBitmap)
        }

        val customConfig = customAiConfigProvider()
        val json: JSONObject = if (customConfig.isCustomActive) {
            val jsonHint = """Retorne SOMENTE JSON válido seguindo esta ordem de campos: {"discourseAnalysis":"...","exactUserExpectation":"...","isExplainingProjectOrConcept":false,"isOrderingImmediateExecution":false,"intentConfidence":90,"pragmaticIntent":"...","requiresCreation":false,"mode":"TEXT|CANVAS|PROJECT|IMAGE|AUDIO|CANVAS_AND_AUDIO","projectTier":"STANDARD|ANDROID_APP|ANDROID_GAME","depth":"DIRECT|BALANCED|DEEP","sessionTitle":"...","artifactTitle":"","synthesizedDirective":"...","strategy":"...","toneAdaptation":"...","mediaPrompt":"","narrationScript":"","editAttachedImage":false,"needsDeepResearch":false,"researchGoal":""}"""
            val rawJson = customAiClient.generateChat(
                config = customConfig,
                systemPrompt = "$routerSystemText\n\n$jsonHint",
                messages = listOf(
                    CustomChatMessage(
                        role = "user",
                        text = contextBlock,
                        bitmaps = listOfNotNull(attachedBitmap),
                    )
                ),
                jsonMode = true,
                maxTokens = 4096,
                timeoutMs = ROUTER_PRIMARY_TIMEOUT_MS,
            )
            try {
                parseJsonObjectSafe(rawJson)
            } catch (e: JSONException) {
                Log.w(TAG, "Custom router JSON malformed; falling back to balanced TEXT plan", e)
                return DynamicPlan(
                    mode = CreationMode.TEXT,
                    depth = ReasoningDepth.BALANCED,
                    sessionTitle = userPrompt.take(42).ifBlank { "Nova conversa" },
                    artifactTitle = "",
                    strategy = "Responder diretamente ao pedido com clareza.",
                    toneAdaptation = "Zoeiro, engraçado e de boa, com uma pitada de calma.",
                    mediaPrompt = "",
                    narrationScript = "",
                    editAttachedImage = false,
                    pragmaticIntent = userPrompt.take(120),
                    requiresCreation = false,
                    synthesizedDirective = userPrompt,
                    intentConfidence = 60,
                )
            }
        } else {
            try {
                runWithFallback(
                    primary = primaryRouterModel,
                    fallback = fallbackRouterModel,
                    tertiary = tertiaryRouterModel,
                    primaryTimeoutMs = ROUTER_PRIMARY_TIMEOUT_MS,
                    fallbackTimeoutMs = ROUTER_FALLBACK_TIMEOUT_MS,
                ) { model ->
                    val buffer = StringBuilder()
                    model.generateContentStream(inputContent).collect { chunk ->
                        val delta = chunk.text
                        if (!delta.isNullOrEmpty()) buffer.append(delta)
                    }
                    val raw = buffer.toString()
                    if (raw.isBlank()) {
                        throw IllegalStateException("Resposta vazia do modelo.")
                    }
                    parseJsonObjectSafe(raw)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val rootCause = (e.cause as? Exception) ?: e
                if (ResilientAiErrors.isEmptyOrMalformedOutput(rootCause) || ResilientAiErrors.isEmptyOrMalformedOutput(e)) {
                    Log.w(TAG, "Router models returned empty/malformed JSON; proceeding with balanced TEXT plan", e)
                    return DynamicPlan(
                        mode = CreationMode.TEXT,
                        depth = ReasoningDepth.BALANCED,
                        sessionTitle = userPrompt.take(42).ifBlank { "Nova conversa" },
                        artifactTitle = "",
                        strategy = "Responder diretamente ao pedido com clareza.",
                        toneAdaptation = "Zoeiro, engraçado e de boa, com uma pitada de calma.",
                        mediaPrompt = "",
                        narrationScript = "",
                        editAttachedImage = false,
                        pragmaticIntent = userPrompt.take(120),
                        requiresCreation = false,
                        synthesizedDirective = userPrompt,
                        intentConfidence = 60,
                    )
                }
                throw e
            }
        }
        val discourseAnalysis = json.optString("discourseAnalysis", "").trim()
        val exactUserExpectation = json.optString("exactUserExpectation", "").trim()
        val isExplaining = json.optBoolean("isExplainingProjectOrConcept", false)
        val isOrdering = json.optBoolean("isOrderingImmediateExecution", false)
        val intentConfidence = json.optInt("intentConfidence", 75).coerceIn(0, 100)
        val rawMode = runCatching {
            CreationMode.valueOf(json.optString("mode", "TEXT").uppercase())
        }.getOrDefault(CreationMode.TEXT)
        val rawRequiresCreation = json.optBoolean("requiresCreation", rawMode != CreationMode.TEXT)
        val stage1RequiresCreation = when {
            isExplaining && !isOrdering -> false
            else -> rawRequiresCreation
        }
        val stage1Mode = if (!stage1RequiresCreation && rawMode != CreationMode.TEXT) {
            CreationMode.TEXT
        } else {
            rawMode
        }
        val stage1ProjectTier = if (stage1Mode == CreationMode.PROJECT) {
            runCatching {
                ProjectComplexityTier.valueOf(json.optString("projectTier", "STANDARD").uppercase())
            }.getOrDefault(ProjectComplexityTier.STANDARD)
        } else {
            ProjectComplexityTier.STANDARD
        }
        val stage1Depth = runCatching {
            ReasoningDepth.valueOf(json.optString("depth", "BALANCED").uppercase())
        }.getOrDefault(ReasoningDepth.BALANCED)
        val stage1Synthesized = json.optString("synthesizedDirective", "").trim().ifBlank { userPrompt }
        val stage1PragmaticIntent = json.optString("pragmaticIntent", "").trim()
        val stage1Strategy = json.optString("strategy", "Análise direta e cuidadosa do pedido.").trim()
        val stage1ArtifactTitle = if (stage1RequiresCreation) {
            json.optString("artifactTitle", "Criação").trim().ifBlank { "Criação" }
        } else ""
        val stage1MediaPrompt = if (stage1Mode == CreationMode.IMAGE ||
            stage1Mode == CreationMode.CANVAS ||
            stage1Mode == CreationMode.CANVAS_AND_AUDIO
        ) {
            json.optString("mediaPrompt", stage1Synthesized).trim().ifBlank { stage1Synthesized }
        } else ""
        val stage1Narration = if (stage1Mode == CreationMode.AUDIO ||
            stage1Mode == CreationMode.CANVAS_AND_AUDIO
        ) {
            json.optString("narrationScript", "").trim()
        } else ""
        val stage1NeedsResearch = json.optBoolean("needsDeepResearch", false) &&
            stage1Mode != CreationMode.IMAGE &&
            stage1Mode != CreationMode.AUDIO
        val stage1ResearchGoal = if (stage1NeedsResearch) {
            json.optString("researchGoal", "").trim().ifBlank { stage1Synthesized }
        } else ""

        var finalPlan = DynamicPlan(
            mode = stage1Mode,
            depth = if (stage1Mode == CreationMode.CANVAS ||
                stage1Mode == CreationMode.CANVAS_AND_AUDIO ||
                stage1Mode == CreationMode.PROJECT ||
                stage1NeedsResearch
            ) {
                ReasoningDepth.DEEP
            } else {
                stage1Depth
            },
            sessionTitle = json.optString("sessionTitle", userPrompt.take(42)).ifBlank { userPrompt.take(42) },
            artifactTitle = stage1ArtifactTitle,
            strategy = stage1Strategy,
            toneAdaptation = json.optString("toneAdaptation", "Zoeiro, engraçado e de boa, com uma pitada de calma.").trim(),
            mediaPrompt = stage1MediaPrompt,
            narrationScript = stage1Narration,
            editAttachedImage = json.optBoolean("editAttachedImage", attachedBitmap != null),
            pragmaticIntent = stage1PragmaticIntent,
            requiresCreation = stage1RequiresCreation,
            synthesizedDirective = stage1Synthesized,
            projectTier = stage1ProjectTier,
            needsDeepResearch = stage1NeedsResearch,
            researchGoal = stage1ResearchGoal,
            isExplainingProject = isExplaining && !stage1RequiresCreation,
            intentConfidence = intentConfidence,
        )

        // Stage 2: Silent Devil's Advocate verification whenever there is ANY risk of confusing
        // a project explanation / question / discussion with an execution order or picking the wrong mode.
        val needsSecondPassAudit = stage1RequiresCreation ||
            stage1Mode != CreationMode.TEXT ||
            (isExplaining && isOrdering) ||
            intentConfidence < 92 ||
            userPrompt.length >= 90 ||
            hasExistingCanvas ||
            activeProjectSummary.isNotBlank()

        if (needsSecondPassAudit) {
            finalPlan = verifyIntentWithDevilsAdvocate(
                contextBlock = contextBlock,
                attachedBitmap = attachedBitmap,
                stage1Plan = finalPlan,
                discourseAnalysis = discourseAnalysis,
                exactUserExpectation = exactUserExpectation,
                isExplaining = isExplaining,
                isOrdering = isOrdering,
                userPrompt = userPrompt,
            )
        }

        Log.i(
            TAG,
            "Intent resolved: mode=${finalPlan.mode}, requiresCreation=${finalPlan.requiresCreation}, " +
                "explaining=${finalPlan.isExplainingProject}, conf=${finalPlan.intentConfidence}, " +
                "audited=$needsSecondPassAudit",
        )
        return finalPlan
    }

    private suspend fun verifyIntentWithDevilsAdvocate(
        contextBlock: String,
        attachedBitmap: Bitmap?,
        stage1Plan: DynamicPlan,
        discourseAnalysis: String,
        exactUserExpectation: String,
        isExplaining: Boolean,
        isOrdering: Boolean,
        userPrompt: String,
    ): DynamicPlan {
        val auditPrompt = buildString {
            appendLine(contextBlock)
            appendLine()
            appendLine("=== INTERPRETAÇÃO INICIAL (ESTÁGIO 1) PARA AUDITORIA CRÍTICA ===")
            appendLine("Análise de discurso do Estágio 1: $discourseAnalysis")
            appendLine("Expectativa literal detectada: $exactUserExpectation")
            appendLine("isExplainingProjectOrConcept: $isExplaining | isOrderingImmediateExecution: $isOrdering")
            appendLine("requiresCreation proposto: ${stage1Plan.requiresCreation} | mode proposto: ${stage1Plan.mode} | projectTier: ${stage1Plan.projectTier}")
            appendLine("pragmaticIntent: ${stage1Plan.pragmaticIntent}")
            appendLine("synthesizedDirective: ${stage1Plan.synthesizedDirective}")
            appendLine("confiança: ${stage1Plan.intentConfidence}/100")
            appendLine()
            append("Audite com máximo rigor: tente refutar o Estágio 1 e retorne a decisão final autoritativa (especialmente nunca confundindo explicação/descrição de projeto com pedido de construção imediata, nem trocando a modalidade do comando).")
        }

        return try {
            val customConfig = customAiConfigProvider()
            val vJson = if (customConfig.isCustomActive) {
                val hint = """Retorne SOMENTE JSON válido: {"counterArgument":"...","explanationVsOrderVerdict":"...","didOverrideStage1":false,"finalIsExplainingProject":false,"finalRequiresCreation":false,"finalMode":"TEXT|CANVAS|PROJECT|IMAGE|AUDIO|CANVAS_AND_AUDIO","finalProjectTier":"STANDARD|ANDROID_APP|ANDROID_GAME","finalDepth":"DIRECT|BALANCED|DEEP","finalIntentConfidence":95,"finalPragmaticIntent":"...","finalSynthesizedDirective":"...","finalStrategy":"...","finalArtifactTitle":"","finalMediaPrompt":"","finalNarrationScript":"","finalNeedsDeepResearch":false,"finalResearchGoal":""}"""
                val rawAudit = customAiClient.generateChat(
                    config = customConfig,
                    systemPrompt = "$intentVerifierSystemText\n\n$hint",
                    messages = listOf(
                        CustomChatMessage(
                            role = "user",
                            text = auditPrompt,
                            bitmaps = listOfNotNull(attachedBitmap),
                        )
                    ),
                    jsonMode = true,
                    maxTokens = 4096,
                    timeoutMs = VERIFIER_PRIMARY_TIMEOUT_MS,
                )
                if (rawAudit.isBlank()) return stage1Plan
                parseJsonObjectSafe(rawAudit)
            } else {
                val contentInput = content {
                    text(auditPrompt)
                    if (attachedBitmap != null) image(attachedBitmap)
                }
                runWithFallback(
                    primary = primaryIntentVerifierModel,
                    fallback = fallbackIntentVerifierModel,
                    tertiary = tertiaryIntentVerifierModel,
                    primaryTimeoutMs = VERIFIER_PRIMARY_TIMEOUT_MS,
                    fallbackTimeoutMs = VERIFIER_FALLBACK_TIMEOUT_MS,
                ) { model ->
                    val buffer = StringBuilder()
                    model.generateContentStream(contentInput).collect { chunk ->
                        val delta = chunk.text
                        if (!delta.isNullOrEmpty()) buffer.append(delta)
                    }
                    val raw = buffer.toString()
                    if (raw.isBlank()) {
                        throw IllegalStateException("Resposta vazia do modelo.")
                    }
                    parseJsonObjectSafe(raw)
                }
            }
            val didOverride = vJson.optBoolean("didOverrideStage1", false)
            val finalIsExplaining = vJson.optBoolean("finalIsExplainingProject", stage1Plan.isExplainingProject)
            val rawFinalMode = runCatching {
                CreationMode.valueOf(vJson.optString("finalMode", stage1Plan.mode.name).uppercase())
            }.getOrDefault(stage1Plan.mode)
            val finalRequiresCreation = vJson.optBoolean("finalRequiresCreation", stage1Plan.requiresCreation)
            val finalMode = if (!finalRequiresCreation) CreationMode.TEXT else rawFinalMode
            val finalProjectTier = if (finalMode == CreationMode.PROJECT) {
                runCatching {
                    ProjectComplexityTier.valueOf(vJson.optString("finalProjectTier", stage1Plan.projectTier.name).uppercase())
                }.getOrDefault(stage1Plan.projectTier)
            } else {
                ProjectComplexityTier.STANDARD
            }
            val finalSynthesized = vJson.optString("finalSynthesizedDirective", stage1Plan.synthesizedDirective)
                .trim()
                .ifBlank { userPrompt }
            val finalNeedsResearch = vJson.optBoolean("finalNeedsDeepResearch", stage1Plan.needsDeepResearch) &&
                finalMode != CreationMode.IMAGE &&
                finalMode != CreationMode.AUDIO
            val finalResearchGoal = if (finalNeedsResearch) {
                vJson.optString("finalResearchGoal", stage1Plan.researchGoal).trim().ifBlank { finalSynthesized }
            } else ""
            val rawFinalDepth = runCatching {
                ReasoningDepth.valueOf(vJson.optString("finalDepth", stage1Plan.depth.name).uppercase())
            }.getOrDefault(stage1Plan.depth)
            val finalDepth = if (finalMode == CreationMode.CANVAS ||
                finalMode == CreationMode.CANVAS_AND_AUDIO ||
                finalMode == CreationMode.PROJECT ||
                finalNeedsResearch
            ) {
                ReasoningDepth.DEEP
            } else {
                rawFinalDepth
            }

            if (didOverride || finalMode != stage1Plan.mode || finalRequiresCreation != stage1Plan.requiresCreation) {
                Log.i(
                    TAG,
                    "Intent verifier corrected Stage 1: ${stage1Plan.mode}(${stage1Plan.requiresCreation}) -> " +
                        "$finalMode($finalRequiresCreation) | ${vJson.optString("explanationVsOrderVerdict", "").take(160)}",
                )
            }

            stage1Plan.copy(
                mode = finalMode,
                depth = finalDepth,
                requiresCreation = finalRequiresCreation,
                projectTier = finalProjectTier,
                pragmaticIntent = vJson.optString("finalPragmaticIntent", stage1Plan.pragmaticIntent)
                    .trim()
                    .ifBlank { stage1Plan.pragmaticIntent },
                synthesizedDirective = finalSynthesized,
                strategy = vJson.optString("finalStrategy", stage1Plan.strategy)
                    .trim()
                    .ifBlank { stage1Plan.strategy },
                artifactTitle = if (finalRequiresCreation) {
                    vJson.optString("finalArtifactTitle", stage1Plan.artifactTitle).trim().ifBlank { "Criação" }
                } else "",
                mediaPrompt = if (finalMode == CreationMode.IMAGE ||
                    finalMode == CreationMode.CANVAS ||
                    finalMode == CreationMode.CANVAS_AND_AUDIO
                ) {
                    vJson.optString("finalMediaPrompt", stage1Plan.mediaPrompt).trim().ifBlank { finalSynthesized }
                } else "",
                narrationScript = if (finalMode == CreationMode.AUDIO ||
                    finalMode == CreationMode.CANVAS_AND_AUDIO
                ) {
                    vJson.optString("finalNarrationScript", stage1Plan.narrationScript).trim()
                } else "",
                needsDeepResearch = finalNeedsResearch,
                researchGoal = finalResearchGoal,
                isExplainingProject = finalIsExplaining && !finalRequiresCreation,
                intentConfidence = vJson.optInt("finalIntentConfidence", stage1Plan.intentConfidence).coerceIn(0, 100),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Intent verifier unavailable; keeping Stage 1 plan", e)
            stage1Plan
        }
    }

    suspend fun deepReasonBeforeAnswer(
        userPrompt: String,
        pragmaticIntent: String,
        memoryContextBlock: String,
        attachedFilesContext: String,
        researchDossierBlock: String,
    ): String {
        val prompt = buildString {
            if (pragmaticIntent.isNotBlank()) {
                appendLine("[INTENÇÃO PRAGMÁTICA]: $pragmaticIntent")
            }
            if (memoryContextBlock.isNotBlank()) {
                appendLine()
                appendLine(memoryContextBlock.take(4_500))
            }
            if (attachedFilesContext.isNotBlank()) {
                appendLine()
                appendLine("[ARQUIVOS ANEXADOS]")
                appendLine(attachedFilesContext.take(6_000))
            }
            if (researchDossierBlock.isNotBlank()) {
                appendLine()
                appendLine(researchDossierBlock.take(26_000))
            }
            appendLine()
            appendLine("Pedido/pergunta do usuário para raciocínio profundo multi-ângulo antes de responder:")
            append(userPrompt)
        }

        val customConfig = customAiConfigProvider()
        return if (customConfig.isCustomActive) {
            customAiClient.generateChat(
                config = customConfig,
                systemPrompt = deepReasonSystemText,
                messages = listOf(CustomChatMessage(role = "user", text = prompt)),
                jsonMode = false,
                maxTokens = 4096,
                timeoutMs = PRE_REASON_PRIMARY_MS,
            ).trim()
        } else {
            runWithFallback(
                primary = primaryDeepReasonModel,
                fallback = fallbackDeepReasonModel,
                tertiary = tertiaryDeepReasonModel,
                primaryTimeoutMs = PRE_REASON_PRIMARY_MS,
                fallbackTimeoutMs = PRE_REASON_FALLBACK_MS,
            ) { model ->
                val buf = StringBuilder()
                model.generateContentStream(content { text(prompt) }).collect { chunk ->
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) buf.append(delta)
                }
                buf.toString().trim()
            }
        }
    }

    suspend fun streamTextReply(
        history: List<Content>,
        userPrompt: String,
        attachedBitmap: Bitmap?,
        depth: ReasoningDepth,
        strategy: String,
        toneAdaptation: String,
        memoryContextBlock: String,
        attachedFilesContext: String = "",
        extraBitmaps: List<Bitmap> = emptyList(),
        inlineParts: List<Pair<ByteArray, String>> = emptyList(),
        pragmaticIntent: String = "",
        researchDossierBlock: String = "",
        preReasoningNotes: String = "",
        isExplainingProject: Boolean = false,
        sentinelDiagnosisBlock: String = "",
        onDelta: suspend (String) -> Unit,
    ): String {
        val enrichedPrompt = buildString {
            if (memoryContextBlock.isNotBlank()) {
                appendLine(memoryContextBlock)
                appendLine()
            }
            if (attachedFilesContext.isNotBlank()) {
                appendLine("[ARQUIVOS ANEXADOS — BASEIE-SE APENAS NO CONTEÚDO/METADADOS REALMENTE LIDOS]")
                appendLine(attachedFilesContext)
                appendLine()
            }
            if (researchDossierBlock.isNotBlank()) {
                appendLine(researchDossierBlock.take(26_000))
                appendLine("Quando usar dados da pesquisa acima, cite os links reais correspondentes no formato [Título](URL). Nunca invente fontes nem cite sites fora do dossiê.")
                appendLine()
            }
            if (preReasoningNotes.isNotBlank()) {
                appendLine("[RACIOCÍNIO PROFUNDO MULTI-ÂNGULO INTERNO]")
                appendLine(preReasoningNotes.take(8_000))
                appendLine("Use esta análise como espinha dorsal sem mencionar o processo interno.")
                appendLine()
            }
            if (sentinelDiagnosisBlock.isNotBlank()) {
                appendLine(sentinelDiagnosisBlock.take(4_500))
                appendLine("Use este diagnóstico de causa raiz para propor a correção mínima real sem mascarar o erro e sem mencionar nomes internos.")
                appendLine()
            }
            if (pragmaticIntent.isNotBlank()) {
                appendLine("[LEITURA PRAGMÁTICA SILENCIOSA]: $pragmaticIntent")
            }
            if (isExplainingProject) {
                appendLine("[DIRETRIZ CRÍTICA]: O usuário está EXPLICANDO/DESCREVENDO um projeto, ideia ou conceito — NÃO mandou criar/construir arquivos agora. Responda exatamente a isso (analisando, comentando, organizando ideias, sugerindo melhorias ou respondendo dúvidas). NÃO despeje um projeto inteiro em código nem finja que arquivos foram criados.")
            }
            appendLine("[ESTRATÉGIA INTERNA]: $strategy")
            appendLine("[ADAPTAÇÃO DE TOM E PERSONALIDADE]: $toneAdaptation")
            appendLine("Responda com sua personalidade fixa (zoeiro, engraçado, mas calmo e tranquilo), de forma natural e direta à intenção real acima — nunca mencione esta instrução interna e evite perguntas burocráticas desnecessárias.")
            appendLine()
            appendLine("Mensagem do usuário:")
            append(userPrompt)
        }
        val safePrimaryBitmap = attachedBitmap?.let(::normalizeReferenceBitmap)
        val safeExtraBitmaps = extraBitmaps.take(7).mapNotNull(::normalizeReferenceBitmap)
        val messageContent = content("user") {
            if (safePrimaryBitmap != null) image(safePrimaryBitmap)
            safeExtraBitmaps.forEach { image(it) }
            inlineParts.forEach { (bytes, mime) ->
                inlineData(bytes, mime)
            }
            text(enrichedPrompt)
        }

        val timeoutMs = when (depth) {
            ReasoningDepth.DIRECT -> TEXT_DIRECT_PRIMARY_MS
            ReasoningDepth.BALANCED -> TEXT_BALANCED_PRIMARY_MS
            ReasoningDepth.DEEP -> TEXT_DEEP_PRIMARY_MS
        }

        val safeHistory = sanitizeChatHistory(history)
        val customConfig = customAiConfigProvider()
        if (customConfig.isCustomActive) {
            val allMsgs = convertHistoryToCustomMessages(safeHistory) + CustomChatMessage(
                role = "user",
                text = enrichedPrompt,
                bitmaps = listOfNotNull(safePrimaryBitmap) + safeExtraBitmaps.take(3),
            )
            return customAiClient.generateChat(
                config = customConfig,
                systemPrompt = generalSystemText,
                messages = allMsgs,
                jsonMode = false,
                timeoutMs = timeoutMs,
                onDelta = onDelta,
            )
        }

        return runWithFallback(
            primary = primaryTextModelFor(depth),
            fallback = fallbackTextModel,
            tertiary = tertiaryTextModel,
            primaryTimeoutMs = timeoutMs,
            fallbackTimeoutMs = TEXT_FALLBACK_MS,
        ) { model ->
            val chat = model.startChat(history = safeHistory)
            val accumulated = StringBuilder()
            var emitted = false
            var lastUiSnapshotLength = 0
            chat.sendMessageStream(messageContent).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulated.append(delta)
                    emitted = true
                    if (accumulated.length - lastUiSnapshotLength >= STREAM_UI_SNAPSHOT_INTERVAL_CHARS) {
                        lastUiSnapshotLength = accumulated.length
                        onDelta(accumulated.toString())
                    }
                }
            }
            if (!emitted) throw IllegalStateException("Resposta vazia do modelo.")
            val finalText = accumulated.toString()
            if (lastUiSnapshotLength != finalText.length) onDelta(finalText)
            finalText
        }
    }

    suspend fun reviewDraft(
        userPrompt: String,
        draft: String,
        modality: String,
        memoryContextBlock: String,
        toneAdaptation: String,
        passNumber: Int,
        attachedFilesContext: String = "",
        productionVisionBlock: String = "",
        researchDossierBlock: String = "",
    ): ReviewCritique {
        val input = buildString {
            appendLine("Passagem de revisão #$passNumber | Modalidade: $modality")
            if (productionVisionBlock.isNotBlank()) {
                appendLine()
                appendLine(productionVisionBlock.take(6_000))
                appendLine()
            }
            if (researchDossierBlock.isNotBlank()) {
                appendLine()
                appendLine(researchDossierBlock.take(10_000))
                appendLine("Valide que nenhum fato, número ou link contraria o dossiê verificado nem foi inventado.")
                appendLine()
            }
            if (memoryContextBlock.isNotBlank()) {
                appendLine(memoryContextBlock)
                appendLine()
            }
            if (attachedFilesContext.isNotBlank()) {
                appendLine("[RESUMO DOS ARQUIVOS ANEXADOS]")
                appendLine(attachedFilesContext.take(4_000))
                appendLine()
            }
            appendLine("Tom esperado: $toneAdaptation")
            appendLine("Pedido original do usuário: $userPrompt")
            appendLine()
            appendLine("=== RASCUNHO ATUAL PARA REVISÃO CRÍTICA ===")
            append(draft.take(36_000))
        }

        val customConfig = customAiConfigProvider()
        val json = if (customConfig.isCustomActive) {
            val jsonHint = """Retorne SOMENTE JSON válido: {"needsRevision":false,"qualityScore":9,"antiSycophancyPassed":true,"goalDriftDetected":false,"fakeExecutionDetected":false,"epistemicHonestyIssues":[],"findings":["..."],"revisionInstructions":"","summaryImprovement":"..."}"""
            parseJsonObjectSafe(
                customAiClient.generateChat(
                    config = customConfig,
                    systemPrompt = "$criticSystemText\n\n$jsonHint",
                    messages = listOf(CustomChatMessage(role = "user", text = input)),
                    jsonMode = true,
                    maxTokens = 4096,
                    timeoutMs = CRITIC_PRIMARY_TIMEOUT_MS,
                )
            )
        } else {
            runWithFallback(
                primary = primaryCriticModel,
                fallback = fallbackCriticModel,
                tertiary = tertiaryCriticModel,
                primaryTimeoutMs = CRITIC_PRIMARY_TIMEOUT_MS,
                fallbackTimeoutMs = CRITIC_FALLBACK_TIMEOUT_MS,
            ) { model ->
                val buffer = StringBuilder()
                model.generateContentStream(input).collect { chunk ->
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) buffer.append(delta)
                }
                val raw = buffer.toString()
                if (raw.isBlank()) throw IllegalStateException("Resposta vazia do modelo.")
                parseJsonObjectSafe(raw)
            }
        }
        val findingsArr = json.optJSONArray("findings")
        val findings = buildList {
            if (findingsArr != null) {
                for (i in 0 until findingsArr.length()) {
                    val item = findingsArr.optString(i).trim()
                    if (item.isNotEmpty()) add(item)
                }
            }
        }
        val epistemicIssuesArr = json.optJSONArray("epistemicHonestyIssues")
        val epistemicIssues = buildList {
            if (epistemicIssuesArr != null) {
                for (i in 0 until epistemicIssuesArr.length()) {
                    val item = epistemicIssuesArr.optString(i).trim()
                    if (item.isNotEmpty()) add(item)
                }
            }
        }
        val antiSycophancyPassed = json.optBoolean("antiSycophancyPassed", true)
        val goalDriftDetected = json.optBoolean("goalDriftDetected", false)
        val fakeExecutionDetected = json.optBoolean("fakeExecutionDetected", false)
        val integrityTriggered = !antiSycophancyPassed || goalDriftDetected || fakeExecutionDetected || epistemicIssues.isNotEmpty()
        val autoRevisionNotes = buildList {
            val rawInst = json.optString("revisionInstructions", "").trim()
            if (rawInst.isNotEmpty()) add(rawInst)
            if (!antiSycophancyPassed) add("Remova bajulação/elogios automáticos e seja direto ao apontar pontos fortes e falhas reais.")
            if (goalDriftDetected) add("Corrija o desvio de objetivo: elimine atalhos e extras não pedidos, cumprindo exatamente o pedido original.")
            if (fakeExecutionDetected) add("Remova afirmações de que compilou, testou ou acessou sistemas externos sem execução real.")
            if (epistemicIssues.isNotEmpty()) {
                add("Corrija excesso de certeza e explicite suposições/limites: ${epistemicIssues.joinToString("; ")}")
            }
        }.joinToString("\n")
        val rawScore = json.optInt("qualityScore", 8).coerceIn(1, 10)
        return ReviewCritique(
            needsRevision = json.optBoolean("needsRevision", false) || integrityTriggered,
            qualityScore = if (integrityTriggered) rawScore.coerceAtMost(7) else rawScore,
            findings = (findings + epistemicIssues.map { "[Honestidade] $it" }).distinct().take(7),
            revisionInstructions = autoRevisionNotes,
            summaryImprovement = json.optString("summaryImprovement", "").trim(),
            antiSycophancyPassed = antiSycophancyPassed,
            goalDriftDetected = goalDriftDetected,
            fakeExecutionDetected = fakeExecutionDetected,
            epistemicHonestyIssues = epistemicIssues,
        )
    }

    suspend fun refineTextDraft(
        userPrompt: String,
        currentDraft: String,
        revisionInstructions: String,
        toneAdaptation: String,
        memoryContextBlock: String,
        depth: ReasoningDepth,
        researchDossierBlock: String = "",
        onDelta: suspend (String) -> Unit,
    ): String {
        val prompt = buildString {
            if (memoryContextBlock.isNotBlank()) {
                appendLine(memoryContextBlock)
                appendLine()
            }
            if (researchDossierBlock.isNotBlank()) {
                appendLine(researchDossierBlock.take(14_000))
                appendLine("Preserve citações reais [Título](URL) do dossiê; nunca invente links ou dados.")
                appendLine()
            }
            appendLine("[ADAPTAÇÃO DE TOM E PERSONALIDADE]: $toneAdaptation")
            appendLine("Mantenha a personalidade fixa do OmniCria (zoeiro, engraçado, mas calmo e tranquilo), sem deixar o texto robótico nem comprometer a precisão técnica.")
            appendLine("Pedido original do usuário: $userPrompt")
            appendLine()
            appendLine("=== RASCUNHO ANTERIOR ===")
            appendLine(currentDraft)
            appendLine()
            appendLine("=== INSTRUÇÕES DA AUTORREVISÃO CRÍTICA ===")
            appendLine(revisionInstructions)
            appendLine()
            append("Entregue agora APENAS a versão final revisada e impecável, corrigindo todos os pontos sem mencionar o processo de revisão no texto.")
        }

        val timeoutMs = if (depth == ReasoningDepth.DEEP) TEXT_DEEP_PRIMARY_MS else TEXT_BALANCED_PRIMARY_MS
        val customConfig = customAiConfigProvider()
        if (customConfig.isCustomActive) {
            return customAiClient.generateChat(
                config = customConfig,
                systemPrompt = generalSystemText,
                messages = listOf(CustomChatMessage(role = "user", text = prompt)),
                jsonMode = false,
                timeoutMs = timeoutMs,
                onDelta = onDelta,
            )
        }

        return runWithFallback(
            primary = primaryTextModelFor(depth),
            fallback = fallbackTextModel,
            tertiary = tertiaryTextModel,
            primaryTimeoutMs = timeoutMs,
            fallbackTimeoutMs = TEXT_FALLBACK_MS,
        ) { model ->
            val accumulated = StringBuilder()
            var emitted = false
            var lastUiSnapshotLength = 0
            model.generateContentStream(prompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulated.append(delta)
                    emitted = true
                    if (accumulated.length - lastUiSnapshotLength >= STREAM_UI_SNAPSHOT_INTERVAL_CHARS) {
                        lastUiSnapshotLength = accumulated.length
                        onDelta(accumulated.toString())
                    }
                }
            }
            if (!emitted) {
                currentDraft
            } else {
                val finalText = accumulated.toString()
                if (lastUiSnapshotLength != finalText.length) onDelta(finalText)
                finalText
            }
        }
    }

    suspend fun generateCanvasHtml(
        userPrompt: String,
        designIntent: String,
        existingHtml: String?,
        revisionInstructions: String?,
        attachedBitmap: Bitmap?,
        attachedFilesContext: String = "",
        extraBitmaps: List<Bitmap> = emptyList(),
        productionVisionBlock: String = "",
        researchDossierBlock: String = "",
        sentinelContractBlock: String = "",
        onProgressChars: suspend (Int) -> Unit,
    ): String {
        val promptBuilder = buildString {
            if (productionVisionBlock.isNotBlank()) {
                appendLine(productionVisionBlock)
                appendLine()
            }
            if (sentinelContractBlock.isNotBlank()) {
                appendLine(sentinelContractBlock.take(4_500))
                appendLine()
            }
            if (researchDossierBlock.isNotBlank()) {
                appendLine(researchDossierBlock.take(12_000))
                appendLine()
            }
            if (attachedFilesContext.isNotBlank()) {
                appendLine("[ARQUIVOS ANEXADOS / AMOSTRA DE DADOS REAL]")
                appendLine(attachedFilesContext.take(18_000))
                appendLine()
            }
            appendLine("Pedido do usuário: $userPrompt")
            if (designIntent.isNotBlank() && designIntent != userPrompt) {
                appendLine("Direção criativa e arquitetural: $designIntent")
            }
            if (!existingHtml.isNullOrBlank()) {
                appendLine("Código HTML atual para evoluir ou refinar:")
                appendLine(existingHtml.take(28_000))
            }
            if (!revisionInstructions.isNullOrBlank()) {
                appendLine()
                appendLine("Correções obrigatórias apontadas pela autorrevisão crítica:")
                appendLine(revisionInstructions)
            }
        }
        val safePrimaryBitmap = attachedBitmap?.let(::normalizeReferenceBitmap)
        val safeExtraBitmaps = extraBitmaps.take(3).mapNotNull(::normalizeReferenceBitmap)
        val inputContent = content {
            text(promptBuilder)
            if (safePrimaryBitmap != null) image(safePrimaryBitmap)
            safeExtraBitmaps.forEach { image(it) }
        }

        val customConfig = customAiConfigProvider()
        val rawOutput = if (customConfig.isCustomActive) {
            customAiClient.generateChat(
                config = customConfig,
                systemPrompt = canvasSystemText,
                messages = listOf(
                    CustomChatMessage(
                        role = "user",
                        text = promptBuilder,
                        bitmaps = listOfNotNull(safePrimaryBitmap) + safeExtraBitmaps,
                    )
                ),
                jsonMode = false,
                timeoutMs = CANVAS_PRIMARY_TIMEOUT_MS,
                onDelta = { soFar -> onProgressChars(soFar.length) },
            )
        } else {
            runWithFallback(
                primary = primaryCanvasModel,
                fallback = fallbackCanvasModel,
                tertiary = tertiaryCanvasModel,
                primaryTimeoutMs = CANVAS_PRIMARY_TIMEOUT_MS,
                fallbackTimeoutMs = CANVAS_FALLBACK_TIMEOUT_MS,
            ) { model ->
                val accumulated = StringBuilder()
                model.generateContentStream(inputContent).collect { chunk ->
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) {
                        accumulated.append(delta)
                        onProgressChars(accumulated.length)
                    }
                }
                accumulated.toString()
            }
        }

        return extractCleanHtml(rawOutput)
    }

    /**
     * Second-stage flagship deepening pass: transforms an initial working HTML5 build
     * into a richer, deeper, studio-grade release by expanding living systems, visual
     * craft, motion, procedural audio, onboarding/narrative rhythm, and polish.
     */
    suspend fun deepenCanvasCraft(
        userPrompt: String,
        currentHtml: String,
        productionVisionBlock: String,
        onProgressChars: suspend (Int) -> Unit,
    ): String {
        val prompt = buildString {
            appendLine("=== FASE DE APROFUNDAMENTO E ACABAMENTO DE ESTÚDIO ===")
            appendLine("Você recebeu a primeira versão funcional de uma experiência interativa. Seu trabalho agora é agir como um Engenheiro Principal e Diretor de Arte perfeccionista para ELEVÁ-LA dramaticamente do nível de protótipo para uma obra emblemática de estúdio.")
            appendLine()
            if (productionVisionBlock.isNotBlank()) {
                appendLine(productionVisionBlock)
                appendLine()
            }
            appendLine("Pedido original do usuário: $userPrompt")
            appendLine()
            appendLine("INSTRUÇÕES OBRIGATÓRIAS DESTA PASSAGEM:")
            appendLine("1. NÃO remova nem simplifique nada que já funciona bem.")
            appendLine("2. Identifique os trechos mais rasos ou simplistas e EXPANDA-OS com código real e funcional: aprofunde sistemas autônomos/inteligência/regras/física, refine a camada visual procedural (iluminação, profundidade, partículas, sombras, micro-animações), eleve a narrativa/onboarding/ritmo quando agregar emoção, aprimore o áudio procedural (com toggle discreto de mudo), adicione feedback tátil/visual e blinde casos de borda.")
            appendLine("3. Garanta execução impecável a 60fps em mobile e desktop, alvos >=44px, zero variáveis indefinidas, zero erros de sintaxe e zero CDNs externos.")
            appendLine("4. Entregue SOMENTE o arquivo HTML5 completo e atualizado de <!DOCTYPE html> até </html>.")
            appendLine()
            appendLine("=== VERSÃO ATUAL PARA APROFUNDAR ===")
            append(currentHtml.take(40_000))
        }

        val customConfig = customAiConfigProvider()
        val rawOutput = if (customConfig.isCustomActive) {
            customAiClient.generateChat(
                config = customConfig,
                systemPrompt = canvasSystemText,
                messages = listOf(CustomChatMessage(role = "user", text = prompt)),
                jsonMode = false,
                timeoutMs = DEEPEN_PRIMARY_TIMEOUT_MS,
                onDelta = { soFar -> onProgressChars(soFar.length) },
            )
        } else {
            runWithFallback(
                primary = primaryCanvasModel,
                fallback = fallbackCanvasModel,
                tertiary = tertiaryCanvasModel,
                primaryTimeoutMs = DEEPEN_PRIMARY_TIMEOUT_MS,
                fallbackTimeoutMs = DEEPEN_FALLBACK_TIMEOUT_MS,
            ) { model ->
                val accumulated = StringBuilder()
                model.generateContentStream(content { text(prompt) }).collect { chunk ->
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) {
                        accumulated.append(delta)
                        onProgressChars(accumulated.length)
                    }
                }
                accumulated.toString()
            }
        }

        val candidate = runCatching { extractCleanHtml(rawOutput) }.getOrNull()
        return if (!candidate.isNullOrBlank() && candidate.length >= (currentHtml.length * 0.72f).toInt()) {
            candidate
        } else {
            currentHtml
        }
    }

    /**
     * Deterministic static validator for self-contained HTML5/Canvas/WebAudio/SVG artifacts.
     * Flags structural, sandbox, and stub defects before presenting the creation to the user.
     */
    fun validateCanvasHtml(html: String): List<String> {
        val issues = mutableListOf<String>()
        val lower = html.lowercase()
        if (!lower.contains("<html") || !lower.contains("</html>")) {
            issues.add("Estrutura HTML incompleta (falta abertura ou fechamento de <html>).")
        }
        if (!lower.contains("<body") || !lower.contains("</body>")) {
            issues.add("Estrutura HTML incompleta (falta abertura ou fechamento de <body>).")
        }
        if (!lower.contains("viewport")) {
            issues.add("Meta tag viewport ausente para adaptação mobile/desktop.")
        }
        val scriptOpens = Regex("<script\\b", RegexOption.IGNORE_CASE).findAll(html).count()
        val scriptCloses = Regex("</script>", RegexOption.IGNORE_CASE).findAll(html).count()
        if (scriptOpens != scriptCloses) {
            issues.add("Tags <script> desbalanceadas ($scriptOpens abertas vs $scriptCloses fechadas).")
        }
        val styleOpens = Regex("<style\\b", RegexOption.IGNORE_CASE).findAll(html).count()
        val styleCloses = Regex("</style>", RegexOption.IGNORE_CASE).findAll(html).count()
        if (styleOpens != styleCloses) {
            issues.add("Tags <style> desbalanceadas ($styleOpens abertas vs $styleCloses fechadas).")
        }
        // Lexer-aware JS delimiter & comment check across inline <script> blocks (ignores strings/comments)
        Regex("<script\\b[^>]*>([\\s\\S]*?)</script>", RegexOption.IGNORE_CASE)
            .findAll(html)
            .forEachIndexed { idx, match ->
                val js = match.groupValues[1]
                var braces = 0
                var parens = 0
                var brackets = 0
                var i = 0
                val n = js.length
                var inLine = false
                var inBlock = false
                var quote: Char? = null
                while (i < n) {
                    val c = js[i]
                    val next = if (i + 1 < n) js[i + 1] else '\u0000'
                    if (inLine) {
                        if (c == '\n') inLine = false
                        i++
                    } else if (inBlock) {
                        if (c == '*' && next == '/') {
                            inBlock = false
                            i += 2
                        } else i++
                    } else if (quote != null) {
                        if (c == '\\') i += 2
                        else if (c == quote) {
                            quote = null
                            i++
                        } else if (c == '\n' && quote != '`') {
                            quote = null
                            i++
                        } else i++
                    } else {
                        if (c == '/' && next == '/') {
                            inLine = true
                            i += 2
                        } else if (c == '/' && next == '*') {
                            inBlock = true
                            i += 2
                        } else if (c == '"' || c == '\'' || c == '`') {
                            quote = c
                            i++
                        } else {
                            when (c) {
                                '{' -> braces++
                                '}' -> braces--
                                '(' -> parens++
                                ')' -> parens--
                                '[' -> brackets++
                                ']' -> brackets--
                            }
                            i++
                        }
                    }
                }
                if (inBlock) issues.add("Bloco <script> #${idx + 1} com comentário /* ... */ não fechado.")
                if (braces != 0) issues.add("Bloco <script> #${idx + 1} com chaves desbalanceadas (saldo=$braces).")
                if (parens != 0) issues.add("Bloco <script> #${idx + 1} com parênteses desbalanceados (saldo=$parens).")
                if (brackets != 0) issues.add("Bloco <script> #${idx + 1} com colchetes desbalanceados (saldo=$brackets).")
            }
        val hasExternalScript = Regex("<script\\b[^>]*src\\s*=\\s*[\"']https?://", RegexOption.IGNORE_CASE).containsMatchIn(html)
        if (hasExternalScript) {
            issues.add("Contém <script src=\"https://...\"> externo bloqueado pelo sandbox; implemente tudo inline e offline.")
        }
        val hasExternalStyle = Regex("<link\\b[^>]*href\\s*=\\s*[\"']https?://", RegexOption.IGNORE_CASE).containsMatchIn(html)
        if (hasExternalStyle) {
            issues.add("Contém <link href=\"https://...\"> externo bloqueado pelo sandbox; incorpore o CSS inline.")
        }
        if (Regex("(?:<!--|//|/\\*)\\s*(?:TODO|FIXME|UNIMPLEMENTED)(?:\\b|:)").containsMatchIn(html) ||
            Regex("\\bthrow\\s+new\\s+Error\\(['\"]TODO").containsMatchIn(html)
        ) {
            issues.add("Contém marcadores TODO/FIXME/UNIMPLEMENTED em código ou comentário; substitua por implementação completa e real.")
        }
        if (Regex("(?://|/\\*|<!--)\\s*(?:resto do c[oó]digo|rest of (?:the )?code|implement here|adicione aqui|seu c[oó]digo aqui)", RegexOption.IGNORE_CASE).containsMatchIn(html)) {
            issues.add("Contém comentário indicando código omitido ou inacabado.")
        }
        return issues
    }

    /**
     * Targeted self-repair pass for static validation issues or live WebView runtime errors.
     */
    suspend fun repairCanvasIssues(
        userPrompt: String,
        currentHtml: String,
        issuesReport: String,
        rootCauseDiagnosisBlock: String = "",
        onProgressChars: suspend (Int) -> Unit = {},
    ): String {
        val prompt = buildString {
            appendLine("=== AUTO-REPARO CIRÚRGICO DE EXECUÇÃO (ESCUDO SENTINEL) ===")
            appendLine("Corrija TODOS os problemas abaixo mantendo 100% da profundidade visual, sonora, mecânica e funcional já construída.")
            appendLine("Não simplifique nem remova recursos existentes e não invente extras fora do pedido; apenas elimine bugs, falhas de segurança, dependências externas ou truncamentos.")
            if (rootCauseDiagnosisBlock.isNotBlank()) {
                appendLine()
                appendLine(rootCauseDiagnosisBlock.take(4_500))
            }
            appendLine()
            appendLine("Pedido original: $userPrompt")
            appendLine()
            appendLine("Problemas detectados:")
            appendLine(issuesReport)
            appendLine()
            appendLine("=== CÓDIGO HTML ATUAL ===")
            append(currentHtml.take(40_000))
            appendLine()
            append("Entregue SOMENTE o HTML5 completo corrigido de <!DOCTYPE html> até </html>.")
        }

        val customConfig = customAiConfigProvider()
        val rawOutput = if (customConfig.isCustomActive) {
            customAiClient.generateChat(
                config = customConfig,
                systemPrompt = canvasSystemText,
                messages = listOf(CustomChatMessage(role = "user", text = prompt)),
                jsonMode = false,
                timeoutMs = CANVAS_PRIMARY_TIMEOUT_MS,
                onDelta = { soFar -> onProgressChars(soFar.length) },
            )
        } else {
            runWithFallback(
                primary = primaryCanvasModel,
                fallback = fallbackCanvasModel,
                tertiary = tertiaryCanvasModel,
                primaryTimeoutMs = CANVAS_PRIMARY_TIMEOUT_MS,
                fallbackTimeoutMs = CANVAS_FALLBACK_TIMEOUT_MS,
            ) { model ->
                val accumulated = StringBuilder()
                model.generateContentStream(content { text(prompt) }).collect { chunk ->
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) {
                        accumulated.append(delta)
                        onProgressChars(accumulated.length)
                    }
                }
                accumulated.toString()
            }
        }

        val candidate = runCatching { extractCleanHtml(rawOutput) }.getOrNull()
        return if (!candidate.isNullOrBlank() && candidate.length >= (currentHtml.length * 0.65f).toInt()) {
            candidate
        } else {
            currentHtml
        }
    }

    suspend fun editFileWindow(
        fileName: String,
        windowLabel: String,
        currentContent: String,
        instruction: String,
    ): String {
        val prompt = buildString {
            appendLine("Arquivo: $fileName")
            appendLine("Janela atual: $windowLabel")
            appendLine("Instrução de edição: $instruction")
            appendLine()
            appendLine("=== CONTEÚDO ATUAL DA JANELA ===")
            append(currentContent)
        }

        val customConfig = customAiConfigProvider()
        val rawOutput = if (customConfig.isCustomActive) {
            customAiClient.generateChat(
                config = customConfig,
                systemPrompt = fileEditorSystemText,
                messages = listOf(CustomChatMessage(role = "user", text = prompt)),
                jsonMode = false,
                timeoutMs = 90_000L,
            )
        } else {
            runWithFallback(
                primary = primaryFileEditorModel,
                fallback = fallbackFileEditorModel,
                tertiary = tertiaryFileEditorModel,
                primaryTimeoutMs = 90_000L,
                fallbackTimeoutMs = 55_000L,
            ) { model ->
                val buffer = StringBuilder()
                model.generateContentStream(prompt).collect { chunk ->
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) buffer.append(delta)
                }
                buffer.toString()
            }
        }

        val cleaned = rawOutput.trim()
        // Strip accidental single markdown fence wrapping the whole output
        return if (cleaned.startsWith("```") && cleaned.endsWith("```") && cleaned.length > 6) {
            val firstNewline = cleaned.indexOf('\n')
            if (firstNewline > 0) {
                cleaned.substring(firstNewline + 1, cleaned.length - 3)
            } else {
                cleaned
            }
        } else {
            rawOutput
        }
    }

    suspend fun generateImage(
        prompt: String,
        referenceBitmap: Bitmap?,
        fallbackPrompt: String? = null,
    ): Bitmap {
        val cleanPrompt = prompt.trim().ifBlank { fallbackPrompt?.trim().orEmpty() }
            .ifBlank { throw IllegalArgumentException("Descreva a imagem que deseja criar.") }

        val customConfig = customAiConfigProvider()
        if (customConfig.isCustomActive) {
            val bmp = try {
                customAiClient.generateImage(customConfig, cleanPrompt)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw IllegalStateException(
                    ResilientAiErrors.toUserFriendlyError(e, usingCustomApi = true),
                    e,
                )
            }
            return ensureSoftwareBitmap(bmp)
        }

        val cleanFallback = fallbackPrompt?.trim()
            ?.takeIf { it.isNotBlank() && it != cleanPrompt }
        val safeRef = referenceBitmap?.let(::normalizeReferenceBitmap)

        try {
            // Attempt 1: Primary gemini-nano-banana-2.1 (MINIMAL thinking for speed & reliability)
            val primaryAttempt = invokeImageModel(
                model = imageModel,
                modelLabel = "gemini-nano-banana-2.1",
                prompt = cleanPrompt,
                referenceBitmap = safeRef,
                timeoutMs = IMAGE_PRIMARY_TIMEOUT_MS,
            )
            if (primaryAttempt.bitmap != null) return primaryAttempt.bitmap

            // If primary returned no image (e.g. text-only refusal or empty candidate),
            // retry once with the clean original prompt and IMAGE+TEXT modality before failing.
            val retryPrompt = cleanFallback ?: cleanPrompt
            Log.w(TAG, "Primary image response had no image (${primaryAttempt.diagnostic}); retrying with fallback model")
            val liteRetry = try {
                invokeImageModel(
                    model = fallbackImageModel,
                    modelLabel = "gemini-3.1-flash-lite-image",
                    prompt = retryPrompt,
                    referenceBitmap = safeRef,
                    timeoutMs = IMAGE_FALLBACK_TIMEOUT_MS,
                )
            } catch (e: CancellationException) {
                if (e is TimeoutCancellationException) {
                    currentCoroutineContext().ensureActive()
                    null
                } else {
                    throw e
                }
            } catch (e: Exception) {
                if (!isTransientAiFailure(e)) throw e
                Log.w(TAG, "Lite image retry hit transient error", e)
                null
            }
            if (liteRetry?.bitmap != null) return liteRetry.bitmap

            val mixedAttempt = invokeImageModel(
                model = imageTextAndImageFallbackModel,
                modelLabel = "gemini-nano-banana-2.1 (IMAGE+TEXT)",
                prompt = retryPrompt,
                referenceBitmap = safeRef,
                timeoutMs = IMAGE_FALLBACK_TIMEOUT_MS,
            )
            if (mixedAttempt.bitmap != null) return mixedAttempt.bitmap

            val detail = mixedAttempt.diagnostic
                .ifBlank { liteRetry?.diagnostic.orEmpty() }
                .ifBlank { primaryAttempt.diagnostic }
            throw IllegalStateException(
                if (detail.isNotBlank()) {
                    "O modelo não conseguiu gerar esta imagem ($detail). Tente reformular o pedido."
                } else {
                    "O modelo não retornou nenhuma imagem para este pedido. Tente descrever a cena de outra forma."
                }
            )
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary image model timed out after ${IMAGE_PRIMARY_TIMEOUT_MS}ms; falling back to lite")
            val fallbackAttempt = invokeImageModel(
                model = fallbackImageModel,
                modelLabel = "gemini-3.1-flash-lite-image",
                prompt = cleanFallback ?: cleanPrompt,
                referenceBitmap = safeRef,
                timeoutMs = IMAGE_FALLBACK_TIMEOUT_MS,
            )
            return fallbackAttempt.bitmap ?: throw IllegalStateException(
                "A geração de imagem demorou mais que o esperado e não retornou imagem. Tente novamente."
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (ResilientAiErrors.isAppCheckOrAuthFailure(e)) {
                Log.w(TAG, "Primary image model hit App Check/auth error; refreshing token and retrying", e)
                refreshAppCheckToken(forceRefresh = true)
                delay(700L)
                try {
                    val refreshedAttempt = invokeImageModel(
                        model = imageModel,
                        modelLabel = "gemini-nano-banana-2.1 (refreshed)",
                        prompt = cleanPrompt,
                        referenceBitmap = safeRef,
                        timeoutMs = IMAGE_PRIMARY_TIMEOUT_MS,
                    )
                    if (refreshedAttempt.bitmap != null) return refreshedAttempt.bitmap
                } catch (re: CancellationException) {
                    throw re
                } catch (re: Exception) {
                    Log.w(TAG, "Image retry after App Check refresh failed", re)
                    throw IllegalStateException(toFriendlyImageError(re), re)
                }
            }
            if (isTransientAiFailure(e)) {
                Log.w(TAG, "Primary image model hit transient error (${e.message}); falling back to lite", e)
                try {
                    val fallbackAttempt = invokeImageModel(
                        model = fallbackImageModel,
                        modelLabel = "gemini-3.1-flash-lite-image",
                        prompt = cleanFallback ?: cleanPrompt,
                        referenceBitmap = safeRef,
                        timeoutMs = IMAGE_FALLBACK_TIMEOUT_MS,
                    )
                    if (fallbackAttempt.bitmap != null) return fallbackAttempt.bitmap
                } catch (fe: CancellationException) {
                    throw fe
                } catch (fe: Exception) {
                    Log.e(TAG, "Fallback image model also failed", fe)
                    throw IllegalStateException(toFriendlyImageError(fe), fe)
                }
            }
            Log.e(TAG, "Image generation failed", e)
            throw IllegalStateException(toFriendlyImageError(e), e)
        }
    }

    private data class ImageAttemptResult(
        val bitmap: Bitmap?,
        val diagnostic: String,
    )

    private suspend fun invokeImageModel(
        model: GenerativeModel,
        modelLabel: String,
        prompt: String,
        referenceBitmap: Bitmap?,
        timeoutMs: Long,
    ): ImageAttemptResult = withTimeout(timeoutMs) {
        val response = if (referenceBitmap != null) {
            model.generateContent(
                content {
                    image(referenceBitmap)
                    text(prompt)
                }
            )
        } else {
            model.generateContent(prompt)
        }
        val bitmap = extractBitmapFromResponse(response)
        if (bitmap != null) {
            val safeOut = ensureSoftwareBitmap(bitmap)
            ImageAttemptResult(safeOut, "")
        } else {
            val diag = buildImageEmptyDiagnostic(response)
            Log.w(TAG, "Model $modelLabel returned no image bytes: $diag")
            ImageAttemptResult(null, diag)
        }
    }

    private fun extractBitmapFromResponse(response: GenerateContentResponse): Bitmap? {
        for (candidate in response.candidates) {
            val parts = candidate.content.parts
            val imagePart = parts.filterIsInstance<ImagePart>().firstOrNull { !it.image.isRecycled }
            if (imagePart != null) return imagePart.image

            for (part in parts.filterIsInstance<InlineDataPart>()) {
                val isImageMime = part.mimeType.startsWith("image/", ignoreCase = true)
                if (isImageMime && part.inlineData.isNotEmpty()) {
                    val decoded = com.example.data.LocalMediaStore.decodeSampledBytes(part.inlineData, maxDim = 2048)
                    if (decoded != null) return decoded
                }
            }
        }
        return null
    }

    private fun buildImageEmptyDiagnostic(response: GenerateContentResponse): String {
        val blockReason = response.promptFeedback?.blockReason?.name
        if (!blockReason.isNullOrBlank()) {
            return "bloqueado pelo filtro: $blockReason"
        }
        val candidate = response.candidates.firstOrNull() ?: return "resposta vazia"
        val finishReason = candidate.finishReason?.name
        val textNote = candidate.content.parts
            .filterIsInstance<TextPart>()
            .joinToString(" ") { it.text.trim() }
            .take(120)
        return when {
            textNote.isNotBlank() -> textNote
            !finishReason.isNullOrBlank() && finishReason != "STOP" -> "finalizado com $finishReason"
            else -> ""
        }
    }

    private fun normalizeReferenceBitmap(bitmap: Bitmap): Bitmap? {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return null
        val soft = ensureSoftwareBitmap(bitmap)
        val maxSide = maxOf(soft.width, soft.height)
        if (maxSide <= IMAGE_MAX_REF_DIM) return soft
        val scale = IMAGE_MAX_REF_DIM.toFloat() / maxSide.toFloat()
        val targetW = (soft.width * scale).toInt().coerceAtLeast(1)
        val targetH = (soft.height * scale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(soft, targetW, targetH, true)
    }

    private fun ensureSoftwareBitmap(bitmap: Bitmap): Bitmap {
        return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O &&
            bitmap.config == Bitmap.Config.HARDWARE
        ) {
            bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: bitmap
        } else {
            bitmap
        }
    }

    private fun toFriendlyImageError(e: Exception): String =
        ResilientAiErrors.toUserFriendlyError(e, usingCustomApi = customAiConfigProvider().isCustomActive)

    suspend fun synthesizeAudio(
        scriptText: String,
        emotionHint: String = "calma",
        voiceSettings: VoiceSettings = VoiceSettings(),
    ): SynthesizedAudio {
        if (customAiConfigProvider().isCustomActive) {
            throw IllegalStateException(
                "O endpoint configurado para a API própria não oferece síntese de voz nativa. Use o leitor de voz integrado do aparelho."
            )
        }
        val cleanScript = scriptText.trim()
        if (cleanScript.isBlank()) {
            throw IllegalArgumentException("Nenhum texto para narrar.")
        }
        val directedText = buildString {
            append(voiceSettings.directionPrompt)
            if (emotionHint.isNotBlank() && emotionHint != "neutra") {
                append(" Emoção adicional: $emotionHint.")
            }
            append(" Leia em português brasileiro natural o texto a seguir sem anunciar instruções:\n")
            append(cleanScript)
        }
        return withTimeout(AUDIO_TIMEOUT_MS) {
            val response = try {
                buildFemaleVoiceAudioModel(voiceSettings.profile.id).generateContent(
                    content { text(directedText) }
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (ResilientAiErrors.isAppCheckOrAuthFailure(e)) {
                    Log.w(TAG, "Audio synthesis hit App Check/auth failure; refreshing token", e)
                    refreshAppCheckToken(forceRefresh = true)
                    delay(700L)
                    try {
                        buildFemaleVoiceAudioModel(voiceSettings.profile.id).generateContent(
                            content { text(directedText) }
                        )
                    } catch (retryError: CancellationException) {
                        throw retryError
                    } catch (retryError: Exception) {
                        Log.w(TAG, "Preferred female voice retry failed, falling back to default audioModel: ${retryError.message}")
                        audioModel.generateContent(content { text(directedText) })
                    }
                } else {
                    Log.w(TAG, "Named female voice failed, retrying default audioModel: ${e.message}")
                    audioModel.generateContent(content { text(directedText) })
                }
            }
            val audioPart = response.candidates.firstOrNull()
                ?.content?.parts
                ?.filterIsInstance<InlineDataPart>()
                ?.firstOrNull { part ->
                    part.mimeType.startsWith("audio/", ignoreCase = true) ||
                        part.inlineData.isNotEmpty()
                }
                ?: throw IllegalStateException("O modelo de áudio não retornou dados sonoros.")
            SynthesizedAudio(
                bytes = audioPart.inlineData,
                mimeType = audioPart.mimeType,
            )
        }
    }

    /**
     * Multimodal audio understanding: transcribes live microphone audio, translates spoken language
     * into the chosen target language, and summarizes emotional/prosodic tone clues.
     */
    suspend fun analyzeAudioInput(
        audioBytes: ByteArray,
        mimeType: String = "audio/mp4",
        targetLanguage: String = "Original",
    ): String {
        if (audioBytes.isEmpty()) return ""
        val instruction = when (targetLanguage.lowercase()) {
            "português", "portugues", "pt" ->
                "Transcreva fielmente o que foi dito neste áudio e traduza para português brasileiro natural. " +
                    "Se notar tom emocional claro (calma, pressa, frustração, humor/ironia, tristeza, empolgação), termine com: [Tom percebido: ...]."
            "inglês", "ingles", "en" ->
                "Transcreva fielmente o que foi dito neste áudio e traduza para inglês natural. " +
                    "Se notar tom emocional claro, termine com: [Tom percebido: ...]."
            "espanhol", "es" ->
                "Transcreva fielmente o que foi dito neste áudio e traduza para espanhol natural. " +
                    "Se notar tom emocional claro, termine com: [Tom percebido: ...]."
            else ->
                "Transcreva fielmente o que foi dito neste áudio no idioma original. " +
                    "Se notar tom emocional evidente na voz (calma, urgência, frustração, tristeza, empolgação, ironia), adicione uma linha final curta: [Tom percebido: ...]. " +
                    "Não invente palavras que não estejam audíveis."
        }
        return runWithFallback(
            primary = primaryTextModelFor(ReasoningDepth.DIRECT),
            fallback = fallbackTextModel,
            primaryTimeoutMs = 45_000L,
            fallbackTimeoutMs = 35_000L,
        ) { model ->
            val response = model.generateContent(
                content {
                    inlineData(audioBytes, mimeType)
                    text(instruction)
                }
            )
            response.text?.trim().orEmpty()
        }
    }

    /**
     * Real-time camera / multi-frame video perception (object identification, OCR text reading,
     * short video sequence analysis across 1..5 frames, and cautious affective expression cues).
     */
    suspend fun analyzeVisualFrames(
        frames: List<Bitmap>,
        modeLabel: String,
        userQuestion: String = "",
    ): String {
        val validFrames = frames.mapNotNull { normalizeReferenceBitmap(it) }.take(5)
        if (validFrames.isEmpty()) {
            throw IllegalStateException("Nenhum frame de câmera válido foi capturado.")
        }
        val baseTask = when (modeLabel.lowercase()) {
            "ocr", "ler texto" ->
                "Extraia fielmente todo o texto visível nas imagens (OCR limpo), preservando números, códigos e formatação. Se houver algo ilegível, diga claramente."
            "cena", "vídeo", "video" ->
                "Analise a sequência de quadros como um trecho curto de vídeo: descreva objetos, ações/movimento, o que mudou do primeiro ao último quadro e o contexto geral."
            "expressão", "expressao" ->
                "Observe de forma cautelosa sinais visuais aparentes de expressão ou postura (ex.: sorriso, cansaço, tensão, calma) sem fazer diagnóstico psicológico ou certeza absoluta. Termine com: [Tom percebido: ...]."
            else ->
                "Identifique os principais objetos, estrutura, cores, textos visíveis e detalhes práticos desta captura. Seja honesto sobre o que não dá pra confirmar pela imagem."
        }
        val finalPrompt = buildString {
            appendLine(baseTask)
            if (userQuestion.isNotBlank()) {
                appendLine()
                append("Pergunta complementar do usuário: $userQuestion")
            }
        }
        return runWithFallback(
            primary = primaryTextModelFor(ReasoningDepth.BALANCED),
            fallback = fallbackTextModel,
            primaryTimeoutMs = 60_000L,
            fallbackTimeoutMs = 45_000L,
        ) { model ->
            val response = model.generateContent(
                content {
                    validFrames.forEach { image(it) }
                    text(finalPrompt)
                }
            )
            response.text?.trim().orEmpty()
        }
    }

    suspend fun consolidateMemory(
        conversationTranscript: String,
        existingSummary: String,
        currentProfileHint: String,
    ): MemoryConsolidationResult? {
        return try {
            val prompt = buildString {
                appendLine("Perfil atual observado: $currentProfileHint")
                if (existingSummary.isNotBlank()) {
                    appendLine("Resumo episódico anterior desta conversa: $existingSummary")
                }
                appendLine()
                appendLine("=== DIÁLOGO PARA CONSOLIDAÇÃO DE MEMÓRIA ===")
                append(conversationTranscript.take(14_000))
            }
            val customConfig = customAiConfigProvider()
            val json = if (customConfig.isCustomActive) {
                val jsonHint = """Retorne SOMENTE JSON válido: {"semanticFacts":[{"category":"FACT","content":"...","importance":3}],"episodicSummary":"...","topics":"...","keyDecisions":"...","toneSummary":"...","formality":"Equilibrado","technicalLevel":"Adaptativo","lengthPreference":"Equilibrado","primaryLanguage":"Português"}"""
                parseJsonObjectSafe(
                    customAiClient.generateChat(
                        config = customConfig,
                        systemPrompt = "$memorySystemText\n\n$jsonHint",
                        messages = listOf(CustomChatMessage(role = "user", text = prompt)),
                        jsonMode = true,
                        maxTokens = 2048,
                        timeoutMs = MEMORY_PRIMARY_TIMEOUT_MS,
                    )
                )
            } else {
                runWithFallback(
                    primary = primaryMemoryModel,
                    fallback = fallbackMemoryModel,
                    tertiary = tertiaryMemoryModel,
                    primaryTimeoutMs = MEMORY_PRIMARY_TIMEOUT_MS,
                    fallbackTimeoutMs = MEMORY_FALLBACK_TIMEOUT_MS,
                ) { model ->
                    val buffer = StringBuilder()
                    model.generateContentStream(prompt).collect { chunk ->
                        val delta = chunk.text
                        if (!delta.isNullOrEmpty()) buffer.append(delta)
                    }
                    val raw = buffer.toString()
                    if (raw.isBlank()) throw IllegalStateException("Resposta vazia do modelo.")
                    parseJsonObjectSafe(raw)
                }
            }
            val factsArr = json.optJSONArray("semanticFacts")
            val facts = buildList {
                if (factsArr != null) {
                    for (i in 0 until factsArr.length()) {
                        val obj = factsArr.optJSONObject(i) ?: continue
                        val cat = obj.optString("category", MemoryCategory.FACT)
                            .takeIf { it in MemoryCategory.ALL } ?: MemoryCategory.FACT
                        val contentText = obj.optString("content", "").trim()
                        val importance = obj.optInt("importance", 3).coerceIn(1, 5)
                        if (contentText.isNotEmpty()) {
                            add(ExtractedFact(cat, contentText, importance))
                        }
                    }
                }
            }
            MemoryConsolidationResult(
                semanticFacts = facts,
                episodicSummary = json.optString("episodicSummary", "").trim(),
                topics = json.optString("topics", "").trim(),
                keyDecisions = json.optString("keyDecisions", "").trim(),
                toneSummary = json.optString("toneSummary", "").trim(),
                formality = json.optString("formality", "Equilibrado").trim(),
                technicalLevel = json.optString("technicalLevel", "Adaptativo").trim(),
                lengthPreference = json.optString("lengthPreference", "Equilibrado").trim(),
                primaryLanguage = json.optString("primaryLanguage", "Português").trim(),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Memory consolidation skipped due to error", e)
            null
        }
    }

    private fun extractCleanHtml(raw: String): String {
        val trimmed = raw.trim()
            .removePrefix("```html")
            .removePrefix("```HTML")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val docStart = trimmed.indexOf("<!DOCTYPE", ignoreCase = true)
            .takeIf { it >= 0 }
            ?: trimmed.indexOf("<html", ignoreCase = true)
        val docEnd = trimmed.lastIndexOf("</html>", ignoreCase = true)
        return when {
            docStart >= 0 && docEnd > docStart -> trimmed.substring(docStart, docEnd + 7)
            docStart >= 0 -> trimmed.substring(docStart)
            trimmed.contains("<script", ignoreCase = true) || trimmed.contains("<svg", ignoreCase = true) -> {
                "<!DOCTYPE html><html lang=\"pt-BR\"><head><meta charset=\"UTF-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1.0\"><style>html,body{margin:0;padding:0;width:100%;height:100%;background:#FAF9F6;font-family:system-ui,sans-serif;}</style></head><body>$trimmed</body></html>"
            }
            else -> throw IllegalStateException("A IA não gerou um código HTML interativo válido.")
        }
    }
}
