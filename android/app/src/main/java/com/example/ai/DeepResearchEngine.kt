package com.example.ai

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetAddress
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

private const val RESEARCH_TAG = "DeepResearchEngine"
private const val TARGET_UNIQUE_SITES = 100
private const val MAX_UNIQUE_SITES_POOL = 130
private const val MAX_PAGE_BYTES = 96 * 1024
private const val FETCH_CONCURRENCY = 16
private const val QUERY_PLAN_TIMEOUT_MS = 60_000L
private const val SYNTHESIS_TIMEOUT_MS = 180_000L
private const val BATCH_DIGEST_TIMEOUT_MS = 120_000L
private const val FALLBACK_TIMEOUT_MS = 95_000L
private const val BROWSER_USER_AGENT =
    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36 OmniCriaResearch/1.0"

data class ResearchedSource(
    val url: String,
    val title: String,
    val domain: String,
    val snippet: String,
    val extractedText: String = "",
    val originChannel: String,
    val fetchSucceeded: Boolean = false,
)

data class DeepResearchProgress(
    val phaseLabel: String,
    val sitesVisited: Int,
    val targetSites: Int,
    val uniqueDomains: Int,
)

data class DeepResearchReport(
    val goal: String,
    val queriesUsed: List<String>,
    val sources: List<ResearchedSource>,
    val uniqueDomainsCount: Int,
    val fetchedPagesCount: Int,
    val dossierMarkdown: String,
) {
    val totalSourcesCount: Int
        get() = sources.size

    fun toPromptBlock(): String = buildString {
        appendLine("=== DOSSIÊ DE PESQUISA PROFUNDA VERIFICADA (DADOS REAIS DA WEB) ===")
        appendLine("Objetivo pesquisado: $goal")
        appendLine("Fontes reais coletadas: ${sources.size} (${uniqueDomainsCount} domínios únicos · $fetchedPagesCount páginas lidas integralmente/trechos)")
        appendLine("REGRA DE INTEGRIDADE: cite apenas URLs e fatos presentes abaixo; nunca invente links, números ou estudos.")
        appendLine()
        appendLine(dossierMarkdown.take(24_000))
        appendLine()
        appendLine("=== ÍNDICE DE FONTES REAIS VERIFICADAS ===")
        sources.take(100).forEachIndexed { idx, src ->
            val tag = if (src.fetchSucceeded) "lido" else "resumo"
            appendLine("${idx + 1}. [${src.title.take(90)}](${src.url}) — ${src.domain} ($tag)")
        }
    }.trim()
}

/**
 * Real, multi-channel web research engine using OkHttp + parallel page extraction
 * + multi-stage AI map-reduce cross-verification. Zero mock sources, zero extra API keys.
 */
class DeepResearchEngine(
    private val customAiConfigProvider: () -> CustomAiConfig = { CustomAiConfig() },
    private val customAiClient: CustomAiClient = CustomAiClient(),
) {
    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(7, TimeUnit.SECONDS)
            .writeTimeout(5, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(true)
            .build()
    }

    private val queryPlanSchema = Schema.obj(
        properties = mapOf(
            "queries" to Schema.array(
                items = Schema.string(),
                description = "De 12 a 16 consultas de busca distintas, estratégicas e complementares (em português e inglês quando útil) cobrindo fundamentos, documentação oficial, pesquisas/estudos, benchmarks, comparações, armadilhas comuns, atualizações recentes e melhores práticas.",
            ),
            "researchFocus" to Schema.string(
                description = "Lista curta dos critérios que a verificação cruzada deve checar entre os sites.",
            ),
        ),
    )

    private val querySystemText = """
        Você é o Estrategista de Pesquisa Profunda do OmniCria.
        Decomponha o tema em 12 a 16 consultas de busca realmente distintas e precisas para varrer até 100+ sites reais e cobrir TODOS os ângulos do problema:
        - documentação oficial e especificações técnicas
        - estudos, benchmarks, artigos acadêmicos e dados verificáveis
        - comparações críticas e trade-offs reais
        - bugs conhecidos, falhas de segurança, limitações e armadilhas de produção
        - tendências e atualizações recentes
        - misture consultas em português e inglês quando ampliar a cobertura técnica/científica.
        Sem palavras vazias ou consultas repetidas.
    """.trimIndent()

    private val digestSystemText = """
        Você é o Analista de Evidências do OmniCria.
        Leia o lote de fontes reais coletadas da web e extraia APENAS fatos, números, datas, requisitos, padrões técnicos, recomendações comprovadas, alertas/riscos e contradições reais.
        Regras absolutas:
        - Não invente nenhuma informação nem URL que não esteja no lote.
        - Destaque divergências entre fontes.
        - Preserve links reais no formato [Título](URL) para as evidências mais importantes.
        - Escreva de forma densa, objetiva e verificável em português.
    """.trimIndent()

    private val synthesisSystemText = """
        Você é o Pesquisador-Chefe e Revisor Crítico do OmniCria.
        Consolide todas as notas de evidências extraídas de dezenas a mais de 100 sites reais em um **Dossiê de Pesquisa Profunda** rigoroso, estruturado e pronto para embasar decisões sérias, código, projetos completos ou respostas definitivas.
        Inclua:
        1. **Síntese Executiva & Consenso** (o que múltiplas fontes independentes confirmam).
        2. **Achados Técnicos, Dados e Melhores Práticas** (concretos, com citações `[Título](URL)`).
        3. **Contradições, Armadilhas e Pontos de Atenção** (erros comuns, limitações ou divergências encontradas entre fontes).
        4. **Lacunas / Incertezas** (seja honesto sobre o que não pôde ser confirmado).
        5. **Recomendações Acionáveis** (passo a passo fundamentado nas evidências).
        Regra absoluta: cite SOMENTE URLs e fatos realmente presentes nos lotes fornecidos. Nunca fabrique dados ou números.
    """.trimIndent()

    private val primaryQueryModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = queryPlanSchema
                maxOutputTokens = 8192
                thinkingConfig = thinkingConfig { thinkingLevel = ThinkingLevel.LOW }
            },
            systemInstruction = content { text(querySystemText) },
        )
    }

    private val fallbackQueryModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = queryPlanSchema
                maxOutputTokens = 8192
                thinkingConfig = thinkingConfig { thinkingLevel = ThinkingLevel.MINIMAL }
            },
            systemInstruction = content { text(querySystemText) },
        )
    }

    private val primaryDigestModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig { thinkingLevel = ThinkingLevel.HIGH }
            },
            systemInstruction = content { text(digestSystemText) },
        )
    }

    private val fallbackDigestModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig { thinkingLevel = ThinkingLevel.LOW }
            },
            systemInstruction = content { text(digestSystemText) },
        )
    }

    private val primarySynthesisModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig { thinkingLevel = ThinkingLevel.HIGH }
            },
            systemInstruction = content { text(synthesisSystemText) },
        )
    }

    private val fallbackSynthesisModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig { thinkingLevel = ThinkingLevel.LOW }
            },
            systemInstruction = content { text(synthesisSystemText) },
        )
    }

    private val tertiarySynthesisModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig { thinkingLevel = ThinkingLevel.HIGH }
            },
            systemInstruction = content { text(synthesisSystemText) },
        )
    }

    suspend fun conductDeepResearch(
        goal: String,
        targetSites: Int = TARGET_UNIQUE_SITES,
        onProgress: suspend (DeepResearchProgress) -> Unit = {},
    ): DeepResearchReport = coroutineScope {
        val safeTarget = targetSites.coerceIn(20, MAX_UNIQUE_SITES_POOL)
        onProgress(DeepResearchProgress("Planejando frente de pesquisa profunda…", 0, safeTarget, 0))

        // Step 1: Decompose the research goal into 12-16 orthogonal queries (PT + EN)
        val (queries, focus) = planResearchQueries(goal)
        val effectiveQueries = queries.ifEmpty { listOf(goal.take(120)) }
        Log.i(RESEARCH_TAG, "Deep research started: ${effectiveQueries.size} queries targeting $safeTarget real sites")

        // Step 2: Parallel discovery across multiple real public web/academic/dev engines
        onProgress(DeepResearchProgress("Buscando fontes reais na web…", 0, safeTarget, 0))
        val discoveredMap = LinkedHashMap<String, ResearchedSource>()
        val searchSemaphore = Semaphore(6)
        val discoveredBatches = effectiveQueries.mapIndexed { idx, query ->
            async(Dispatchers.IO) {
                searchSemaphore.withPermit {
                    currentCoroutineContext().ensureActive()
                    val found = mutableListOf<ResearchedSource>()
                    found += searchDuckDuckGoHtml(query)
                    if (idx < 8) found += searchDuckDuckGoLite(query)
                    if (idx < 6) found += searchWikipedia(query, "pt")
                    if (idx < 6) found += searchWikipedia(query, "en")
                    if (idx < 5) found += searchOpenAlex(query)
                    if (idx < 5) found += searchHackerNews(query)
                    if (idx < 4) found += searchStackOverflow(query)
                    if (idx < 4) found += searchGitHubRepos(query)
                    found
                }
            }
        }.awaitAll()

        for (batch in discoveredBatches) {
            for (src in batch) {
                if (discoveredMap.size >= MAX_UNIQUE_SITES_POOL) break
                val normKey = normalizeUrlKey(src.url) ?: continue
                if (normKey !in discoveredMap) {
                    discoveredMap[normKey] = src
                }
            }
        }

        // If we are still under targetSites, run a second wave with broadened query variants
        if (discoveredMap.size < safeTarget && effectiveQueries.isNotEmpty()) {
            val extraQueries = effectiveQueries.take(6).map { "$it guide overview documentation" } +
                effectiveQueries.take(4).map { "$it analysis research benchmark" }
            val extraBatches = extraQueries.map { q ->
                async(Dispatchers.IO) {
                    searchSemaphore.withPermit {
                        currentCoroutineContext().ensureActive()
                        searchDuckDuckGoHtml(q) + searchOpenAlex(q) + searchWikipedia(q, "en")
                    }
                }
            }.awaitAll()
            for (batch in extraBatches) {
                for (src in batch) {
                    if (discoveredMap.size >= MAX_UNIQUE_SITES_POOL) break
                    val normKey = normalizeUrlKey(src.url) ?: continue
                    if (normKey !in discoveredMap) {
                        discoveredMap[normKey] = src
                    }
                }
            }
        }

        val candidates = discoveredMap.values.toList().take(safeTarget.coerceAtLeast(100))
        val uniqueDomainsBefore = candidates.map { it.domain }.toSet().size
        onProgress(
            DeepResearchProgress(
                phaseLabel = "Coletando conteúdo de ${candidates.size} sites reais…",
                sitesVisited = 0,
                targetSites = candidates.size.coerceAtLeast(1),
                uniqueDomains = uniqueDomainsBefore,
            )
        )

        if (candidates.isEmpty()) {
            return@coroutineScope DeepResearchReport(
                goal = goal,
                queriesUsed = effectiveQueries,
                sources = emptyList(),
                uniqueDomainsCount = 0,
                fetchedPagesCount = 0,
                dossierMarkdown = "Não foi possível alcançar fontes externas da web neste momento (sem conexão ou bloqueio temporário de busca). O raciocínio seguirá com verificação interna rigorosa.",
            )
        }

        // Step 3: Fetch real page text concurrently across up to 100 unique real URLs
        val fetchSemaphore = Semaphore(FETCH_CONCURRENCY)
        val visitedCounter = AtomicInteger(0)
        val enrichedSources = candidates.map { src ->
            async(Dispatchers.IO) {
                fetchSemaphore.withPermit {
                    currentCoroutineContext().ensureActive()
                    val enriched = fetchAndExtractPage(src)
                    val done = visitedCounter.incrementAndGet()
                    if (done % 5 == 0 || done == candidates.size) {
                        onProgress(
                            DeepResearchProgress(
                                phaseLabel = "Lendo e validando sites reais ($done/${candidates.size})…",
                                sitesVisited = done,
                                targetSites = candidates.size,
                                uniqueDomains = uniqueDomainsBefore,
                            )
                        )
                    }
                    enriched
                }
            }
        }.awaitAll()

        val fetchedCount = enrichedSources.count { it.fetchSucceeded }
        val uniqueDomains = enrichedSources.map { it.domain }.toSet().size
        Log.i(
            RESEARCH_TAG,
            "Research crawl finished: ${enrichedSources.size} real sources, $uniqueDomains unique domains, $fetchedCount pages fetched",
        )

        // Step 4: Multi-stage Map-Reduce AI Evidence Extraction across all collected sites (2 concurrent batches)
        val batches = enrichedSources.chunked(20)
        val digestSemaphore = Semaphore(2)
        val digestDoneCounter = AtomicInteger(0)
        val batchDigests = batches.mapIndexed { bIdx, batch ->
            async {
                digestSemaphore.withPermit {
                    currentCoroutineContext().ensureActive()
                    val digest = try {
                        digestSourceBatch(goal, focus, bIdx + 1, batches.size, batch)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(RESEARCH_TAG, "Digest batch ${bIdx + 1} skipped", e)
                        batch.joinToString("\n") { "- [${it.title}](${it.url}): ${it.snippet.take(240)}" }
                    }
                    val done = digestDoneCounter.incrementAndGet()
                    onProgress(
                        DeepResearchProgress(
                            phaseLabel = "Analisando evidências ($done/${batches.size} lotes)…",
                            sitesVisited = enrichedSources.size,
                            targetSites = enrichedSources.size,
                            uniqueDomains = uniqueDomains,
                        )
                    )
                    digest
                }
            }
        }.awaitAll().filter { it.isNotBlank() }

        // Step 5: Final Deep Cross-Verification & Synthesis into Dossier
        onProgress(
            DeepResearchProgress(
                phaseLabel = "Cruzando fatos e sintetizando dossiê final…",
                sitesVisited = enrichedSources.size,
                targetSites = enrichedSources.size,
                uniqueDomains = uniqueDomains,
            )
        )
        val rawDossier = synthesizeDossier(
            goal = goal,
            focus = focus,
            totalSources = enrichedSources.size,
            uniqueDomains = uniqueDomains,
            fetchedPages = fetchedCount,
            digests = batchDigests,
        )
        val dossier = verifyDossierUrls(rawDossier, enrichedSources)

        DeepResearchReport(
            goal = goal,
            queriesUsed = effectiveQueries,
            sources = enrichedSources,
            uniqueDomainsCount = uniqueDomains,
            fetchedPagesCount = fetchedCount,
            dossierMarkdown = dossier,
        )
    }

    private suspend fun planResearchQueries(goal: String): Pair<List<String>, String> {
        val prompt = """
            Tema/pedido que exige pesquisa extensa e séria:
            $goal

            Gere de 12 a 16 consultas de busca distintas e complementares para cobrir o máximo possível de fontes reais independentes (incluindo português e inglês).
        """.trimIndent()
        val raw = try {
            val cfg = customAiConfigProvider()
            if (cfg.isCustomActive) {
                val hint = """Retorne SOMENTE JSON válido: {"queries":["..."],"researchFocus":"..."}"""
                customAiClient.generateChat(
                    config = cfg,
                    systemPrompt = "$querySystemText\n\n$hint",
                    messages = listOf(CustomChatMessage(role = "user", text = prompt)),
                    jsonMode = true,
                    maxTokens = 2048,
                    timeoutMs = QUERY_PLAN_TIMEOUT_MS,
                )
            } else {
                runModelWithRetry(primaryQueryModel, fallbackQueryModel, null, QUERY_PLAN_TIMEOUT_MS, 40_000L) { m ->
                    val sb = StringBuilder()
                    m.generateContentStream(prompt).collect { c -> c.text?.let(sb::append) }
                    sb.toString()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(RESEARCH_TAG, "Query planner fallback to goal directly", e)
            ""
        }
        if (raw.isBlank()) return listOf(goal.take(120)) to ""
        return runCatching {
            val obj = JSONObject(raw)
            val arr = obj.optJSONArray("queries")
            val qs = buildList {
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val q = arr.optString(i).trim()
                        if (q.length >= 3) add(q)
                    }
                }
            }.distinct().take(16)
            val focus = obj.optString("researchFocus", "").trim()
            qs to focus
        }.getOrElse { listOf(goal.take(120)) to "" }
    }

    private suspend fun digestSourceBatch(
        goal: String,
        focus: String,
        batchIndex: Int,
        totalBatches: Int,
        batch: List<ResearchedSource>,
    ): String {
        val batchText = buildString {
            appendLine("Objetivo da pesquisa: $goal")
            if (focus.isNotBlank()) appendLine("Critérios de checagem: $focus")
            appendLine("Lote $batchIndex/$totalBatches (${batch.size} fontes reais):")
            appendLine()
            batch.forEachIndexed { i, src ->
                appendLine("### Fonte ${i + 1}: ${src.title}")
                appendLine("URL: ${src.url} | Canal: ${src.originChannel}")
                val body = src.extractedText.ifBlank { src.snippet }.take(900)
                appendLine("Conteúdo real: $body")
                appendLine()
            }
        }
        val cfg = customAiConfigProvider()
        return if (cfg.isCustomActive) {
            customAiClient.generateChat(
                config = cfg,
                systemPrompt = digestSystemText,
                messages = listOf(CustomChatMessage(role = "user", text = batchText)),
                jsonMode = false,
                timeoutMs = BATCH_DIGEST_TIMEOUT_MS,
            )
        } else {
            runModelWithRetry(primaryDigestModel, fallbackDigestModel, null, BATCH_DIGEST_TIMEOUT_MS, FALLBACK_TIMEOUT_MS) { m ->
                val sb = StringBuilder()
                m.generateContentStream(batchText).collect { c -> c.text?.let(sb::append) }
                sb.toString()
            }
        }
    }

    private suspend fun synthesizeDossier(
        goal: String,
        focus: String,
        totalSources: Int,
        uniqueDomains: Int,
        fetchedPages: Int,
        digests: List<String>,
    ): String {
        val prompt = buildString {
            appendLine("Objetivo original: $goal")
            if (focus.isNotBlank()) appendLine("Foco de verificação cruzada: $focus")
            appendLine("Escopo real verificado: $totalSources fontes ($uniqueDomains domínios únicos, $fetchedPages páginas lidas diretamente).")
            appendLine()
            appendLine("=== NOTAS EXTRAÍDAS DOS LOTES DE PESQUISA ===")
            digests.forEachIndexed { idx, d ->
                appendLine("--- Lote #${idx + 1} ---")
                appendLine(d.take(5_500))
                appendLine()
            }
        }
        val cfg = customAiConfigProvider()
        return if (cfg.isCustomActive) {
            customAiClient.generateChat(
                config = cfg,
                systemPrompt = synthesisSystemText,
                messages = listOf(CustomChatMessage(role = "user", text = prompt)),
                jsonMode = false,
                timeoutMs = SYNTHESIS_TIMEOUT_MS,
            )
        } else {
            runModelWithRetry(
                primary = primarySynthesisModel,
                fallback = fallbackSynthesisModel,
                tertiary = tertiarySynthesisModel,
                primaryMs = SYNTHESIS_TIMEOUT_MS,
                fallbackMs = FALLBACK_TIMEOUT_MS,
            ) { m ->
                val sb = StringBuilder()
                m.generateContentStream(prompt).collect { c -> c.text?.let(sb::append) }
                sb.toString()
            }
        }
    }

    private suspend fun <T> runModelWithRetry(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        tertiary: GenerativeModel?,
        primaryMs: Long,
        fallbackMs: Long,
        block: suspend (GenerativeModel) -> T,
    ): T {
        val attempts = buildList {
            add(Triple(primary, primaryMs, 0L))
            add(Triple(fallback, fallbackMs, 900L))
            if (tertiary != null) add(Triple(tertiary, fallbackMs, 1_500L))
        }
        var last: Exception? = null
        var appCheckRefreshed = false
        for ((idx, spec) in attempts.withIndex()) {
            val (model, timeoutMs, waitMs) = spec
            if (waitMs > 0L) delay(waitMs)
            try {
                return withTimeout(timeoutMs) { block(model) }
            } catch (e: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                last = e
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (ResilientAiErrors.isAppCheckOrAuthFailure(e)) {
                    last = e
                    if (!appCheckRefreshed) {
                        appCheckRefreshed = true
                        refreshAppCheckToken(forceRefresh = true)
                        delay(700L)
                        try {
                            return withTimeout(timeoutMs) { block(model) }
                        } catch (retryEx: CancellationException) {
                            throw retryEx
                        } catch (retryEx: Exception) {
                            last = retryEx
                            if (!ResilientAiErrors.isTransientFailure(retryEx) && !ResilientAiErrors.isAppCheckOrAuthFailure(retryEx)) throw retryEx
                            continue
                        }
                    }
                    if (idx >= 1) throw e
                    continue
                }
                if (!ResilientAiErrors.isTransientFailure(e)) throw e
                last = e
            }
        }
        throw last ?: IllegalStateException("Falha temporária na síntese de pesquisa.")
    }

    // ---- Real Public Search Channels ----

    private fun searchDuckDuckGoHtml(query: String): List<ResearchedSource> = runCatching {
        val encoded = URLEncoder.encode(query, StandardCharsets.UTF_8.name())
        val req = Request.Builder()
            .url("https://html.duckduckgo.com/html/?q=$encoded")
            .header("User-Agent", BROWSER_USER_AGENT)
            .header("Accept-Language", "pt-BR,pt;q=0.9,en;q=0.8")
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val html = readLimitedBody(resp.body?.byteStream(), MAX_PAGE_BYTES * 2)
            val results = mutableListOf<ResearchedSource>()
            val linkRegex = Regex("<a[^>]*class=\"[^\"]*result__a[^\"]*\"[^>]*href=\"([^\"]+)\"[^>]*>([\\s\\S]*?)</a>", RegexOption.IGNORE_CASE)
            val snippetRegex = Regex("<a[^>]*class=\"[^\"]*result__snippet[^\"]*\"[^>]*>([\\s\\S]*?)</a>|<div[^>]*class=\"[^\"]*result__snippet[^\"]*\"[^>]*>([\\s\\S]*?)</div>", RegexOption.IGNORE_CASE)
            val snippets = snippetRegex.findAll(html).map { m ->
                cleanHtmlText(m.groupValues[1].ifBlank { m.groupValues[2] })
            }.toList()
            linkRegex.findAll(html).forEachIndexed { idx, match ->
                val rawUrl = match.groupValues[1]
                val realUrl = unwrapDuckDuckGoUrl(decodeHtmlEntities(rawUrl)) ?: return@forEachIndexed
                val domain = extractDomain(realUrl) ?: return@forEachIndexed
                if (isBlockedOrLowValueHost(domain)) return@forEachIndexed
                val title = cleanHtmlText(match.groupValues[2]).ifBlank { domain }
                val snippet = snippets.getOrNull(idx).orEmpty()
                results.add(ResearchedSource(realUrl, title, domain, snippet, originChannel = "Web/DDG"))
            }
            results.take(18)
        }
    }.getOrDefault(emptyList())

    private fun searchDuckDuckGoLite(query: String): List<ResearchedSource> = runCatching {
        val encoded = URLEncoder.encode(query, StandardCharsets.UTF_8.name())
        val req = Request.Builder()
            .url("https://lite.duckduckgo.com/lite/?q=$encoded")
            .header("User-Agent", BROWSER_USER_AGENT)
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val html = readLimitedBody(resp.body?.byteStream(), MAX_PAGE_BYTES)
            val linkRegex = Regex("<a[^>]*class=['\"]?result-link['\"]?[^>]*href=['\"]([^'\"]+)['\"][^>]*>([\\s\\S]*?)</a>", RegexOption.IGNORE_CASE)
            linkRegex.findAll(html).mapNotNull { match ->
                val realUrl = unwrapDuckDuckGoUrl(decodeHtmlEntities(match.groupValues[1])) ?: return@mapNotNull null
                val domain = extractDomain(realUrl) ?: return@mapNotNull null
                if (isBlockedOrLowValueHost(domain)) return@mapNotNull null
                val title = cleanHtmlText(match.groupValues[2]).ifBlank { domain }
                ResearchedSource(realUrl, title, domain, "", originChannel = "Web/Lite")
            }.take(12).toList()
        }
    }.getOrDefault(emptyList())

    private fun searchWikipedia(query: String, lang: String): List<ResearchedSource> = runCatching {
        val encoded = URLEncoder.encode(query, StandardCharsets.UTF_8.name())
        val url = "https://$lang.wikipedia.org/w/api.php?action=query&list=search&srsearch=$encoded&srlimit=6&format=json"
        val req = Request.Builder().url(url).header("User-Agent", BROWSER_USER_AGENT).get().build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val json = JSONObject(readLimitedBody(resp.body?.byteStream(), MAX_PAGE_BYTES))
            val arr = json.optJSONObject("query")?.optJSONArray("search") ?: return emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val title = obj.optString("title", "").trim()
                    if (title.isBlank()) continue
                    val pageSlug = URLEncoder.encode(title.replace(' ', '_'), StandardCharsets.UTF_8.name())
                    val pageUrl = "https://$lang.wikipedia.org/wiki/$pageSlug"
                    val snippet = cleanHtmlText(obj.optString("snippet", ""))
                    add(ResearchedSource(pageUrl, title, "$lang.wikipedia.org", snippet, originChannel = "Wikipedia-$lang"))
                }
            }
        }
    }.getOrDefault(emptyList())

    private fun searchOpenAlex(query: String): List<ResearchedSource> = runCatching {
        val encoded = URLEncoder.encode(query, StandardCharsets.UTF_8.name())
        val url = "https://api.openalex.org/works?search=$encoded&per-page=8&select=title,doi,primary_location,publication_year,abstract_inverted_index"
        val req = Request.Builder().url(url).header("User-Agent", BROWSER_USER_AGENT).get().build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val root = JSONObject(readLimitedBody(resp.body?.byteStream(), MAX_PAGE_BYTES * 2))
            val arr = root.optJSONArray("results") ?: return emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val title = obj.optString("title", "").trim()
                    val landing = obj.optJSONObject("primary_location")
                        ?.optString("landing_page_url", "")
                        .orEmpty()
                        .ifBlank { obj.optString("doi", "") }
                    if (title.isBlank() || !landing.startsWith("http")) continue
                    val domain = extractDomain(landing) ?: continue
                    if (isBlockedOrLowValueHost(domain)) continue
                    val year = obj.optInt("publication_year", 0)
                    val abstractText = reconstructOpenAlexAbstract(obj.optJSONObject("abstract_inverted_index"))
                    val snippet = buildString {
                        if (year > 0) append("($year) ")
                        append(abstractText.take(400))
                    }.trim()
                    add(ResearchedSource(landing, title, domain, snippet, extractedText = snippet, originChannel = "OpenAlex", fetchSucceeded = snippet.length > 80))
                }
            }
        }
    }.getOrDefault(emptyList())

    private fun searchHackerNews(query: String): List<ResearchedSource> = runCatching {
        val encoded = URLEncoder.encode(query, StandardCharsets.UTF_8.name())
        val url = "https://hn.algolia.com/api/v1/search?query=$encoded&tags=story&hitsPerPage=8"
        val req = Request.Builder().url(url).header("User-Agent", BROWSER_USER_AGENT).get().build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val hits = JSONObject(readLimitedBody(resp.body?.byteStream(), MAX_PAGE_BYTES)).optJSONArray("hits") ?: return emptyList()
            buildList {
                for (i in 0 until hits.length()) {
                    val obj = hits.optJSONObject(i) ?: continue
                    val itemUrl = obj.optString("url", "").trim()
                    if (!itemUrl.startsWith("http")) continue
                    val domain = extractDomain(itemUrl) ?: continue
                    if (isBlockedOrLowValueHost(domain)) continue
                    val title = obj.optString("title", domain).trim()
                    val points = obj.optInt("points", 0)
                    add(ResearchedSource(itemUrl, title, domain, "Discussão técnica ($points pts no HN)", originChannel = "HN"))
                }
            }
        }
    }.getOrDefault(emptyList())

    private fun searchStackOverflow(query: String): List<ResearchedSource> = runCatching {
        val encoded = URLEncoder.encode(query, StandardCharsets.UTF_8.name())
        val url = "https://api.stackexchange.com/2.3/search/excerpts?order=desc&sort=relevance&q=$encoded&site=stackoverflow&pagesize=6"
        val req = Request.Builder().url(url).header("User-Agent", BROWSER_USER_AGENT).get().build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val items = JSONObject(readLimitedBody(resp.body?.byteStream(), MAX_PAGE_BYTES)).optJSONArray("items") ?: return emptyList()
            buildList {
                for (i in 0 until items.length()) {
                    val obj = items.optJSONObject(i) ?: continue
                    val qid = obj.optLong("question_id", 0L)
                    if (qid <= 0L) continue
                    val link = "https://stackoverflow.com/questions/$qid"
                    val title = cleanHtmlText(obj.optString("title", "Stack Overflow #$qid"))
                    val excerpt = cleanHtmlText(obj.optString("excerpt", ""))
                    add(ResearchedSource(link, title, "stackoverflow.com", excerpt, originChannel = "StackOverflow"))
                }
            }
        }
    }.getOrDefault(emptyList())

    private fun searchGitHubRepos(query: String): List<ResearchedSource> = runCatching {
        val encoded = URLEncoder.encode(query, StandardCharsets.UTF_8.name())
        val url = "https://api.github.com/search/repositories?q=$encoded&sort=stars&per_page=6"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", BROWSER_USER_AGENT)
            .header("Accept", "application/vnd.github+json")
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val items = JSONObject(readLimitedBody(resp.body?.byteStream(), MAX_PAGE_BYTES)).optJSONArray("items") ?: return emptyList()
            buildList {
                for (i in 0 until items.length()) {
                    val obj = items.optJSONObject(i) ?: continue
                    val htmlUrl = obj.optString("html_url", "").trim()
                    if (!htmlUrl.startsWith("http")) continue
                    val fullName = obj.optString("full_name", "GitHub Repo")
                    val desc = obj.optString("description", "").take(300)
                    val stars = obj.optInt("stargazers_count", 0)
                    val lang = obj.optString("language", "")
                    val snippet = "$desc (${stars}★${if (lang.isNotBlank()) ", $lang" else ""})".trim()
                    add(ResearchedSource(htmlUrl, fullName, "github.com", snippet, extractedText = snippet, originChannel = "GitHub", fetchSucceeded = desc.isNotBlank()))
                }
            }
        }
    }.getOrDefault(emptyList())

    // ---- Real Page Fetch & Extraction ----

    private fun fetchAndExtractPage(source: ResearchedSource): ResearchedSource {
        // Keep already-rich API summaries (e.g., OpenAlex abstracts / GitHub) without unnecessary double download
        if (source.fetchSucceeded && source.extractedText.length >= 160) return source
        return runCatching {
            val response = executeSafePublicGet(source.url, maxRedirects = 3) ?: return source
            response.use { resp ->
                if (!resp.isSuccessful) return source
                val ct = resp.header("Content-Type").orEmpty().lowercase()
                if (ct.isNotBlank() && "text/" !in ct && "html" !in ct && "xml" !in ct && "json" !in ct) {
                    return source
                }
                val raw = readLimitedBody(resp.body?.byteStream(), MAX_PAGE_BYTES)
                if (raw.isBlank()) return source
                val pageTitle = Regex("<title[^>]*>([\\s\\S]*?)</title>", RegexOption.IGNORE_CASE)
                    .find(raw)?.groupValues?.get(1)?.let(::cleanHtmlText).orEmpty()
                val metaDesc = Regex("<meta[^>]+name=[\"']description[\"'][^>]+content=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
                    .find(raw)?.groupValues?.get(1)?.let(::decodeHtmlEntities).orEmpty()
                val bodyText = extractReadableProse(raw)
                val combined = buildString {
                    if (metaDesc.isNotBlank()) appendLine(metaDesc)
                    append(bodyText)
                }.trim().take(1_600)
                if (combined.length < 40) return source
                source.copy(
                    title = source.title.ifBlank { pageTitle }.ifBlank { source.domain },
                    extractedText = combined,
                    fetchSucceeded = true,
                )
            }
        }.getOrDefault(source)
    }

    /**
     * Executes a GET request validating every target URL (including redirects) against
     * loopback, private, link-local, multicast, and cloud metadata IP ranges.
     */
    private fun executeSafePublicGet(initialUrl: String, maxRedirects: Int): okhttp3.Response? {
        var currentUrl = initialUrl
        repeat(maxRedirects + 1) {
            if (!isSafePublicHttpUrl(currentUrl)) return null
            val req = Request.Builder()
                .url(currentUrl)
                .header("User-Agent", BROWSER_USER_AGENT)
                .header("Accept", "text/html,application/xhtml+xml,text/plain;q=0.9,*/*;q=0.5")
                .get()
                .build()
            val resp = httpClient.newCall(req).execute()
            try {
                if (resp.code in setOf(301, 302, 303, 307, 308)) {
                    val loc = resp.header("Location").orEmpty().trim()
                    resp.close()
                    if (loc.isBlank()) return null
                    currentUrl = runCatching { URI(currentUrl).resolve(loc).toString() }.getOrNull() ?: return null
                } else {
                    return resp
                }
            } catch (e: Exception) {
                runCatching { resp.close() }
                throw e
            }
        }
        return null
    }

    private fun isSafePublicHttpUrl(rawUrl: String): Boolean {
        val uri = runCatching { URI(rawUrl) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme != "http" && scheme != "https") return false
        val host = uri.host?.lowercase()?.trim() ?: return false
        if (host.isBlank() || host == "localhost" || host.endsWith(".local") ||
            host.endsWith(".internal") || host == "metadata.google.internal"
        ) {
            return false
        }
        val addresses = runCatching { InetAddress.getAllByName(host) }.getOrNull() ?: return false
        if (addresses.isEmpty()) return false
        return addresses.none { addr ->
            addr.isAnyLocalAddress ||
                addr.isLoopbackAddress ||
                addr.isLinkLocalAddress ||
                addr.isSiteLocalAddress ||
                addr.isMulticastAddress ||
                isCarrierGradeNatOrUniqueLocal(addr)
        }
    }

    private fun isCarrierGradeNatOrUniqueLocal(addr: InetAddress): Boolean {
        val b = addr.address
        if (b.size == 4) {
            val first = b[0].toInt() and 0xFF
            val second = b[1].toInt() and 0xFF
            if (first == 100 && second in 64..127) return true // 100.64.0.0/10
            if (first == 0) return true
        } else if (b.size == 16) {
            val first = b[0].toInt() and 0xFF
            if ((first and 0xFE) == 0xFC) return true // fc00::/7
        }
        return false
    }

    /**
     * Deterministically removes markdown URL links invented by the synthesis model that do not
     * match any actually collected source (keeps the visible label text intact).
     */
    private fun verifyDossierUrls(markdown: String, collectedSources: List<ResearchedSource>): String {
        if (markdown.isBlank()) return markdown
        val allowedKeys = collectedSources.mapNotNull { normalizeUrlKey(it.url) }.toSet()
        var strippedCount = 0
        val verified = MARKDOWN_LINK_REGEX.replace(markdown) { m ->
            val label = m.groupValues[1]
            val url = m.groupValues[2].trim()
            val key = normalizeUrlKey(url)
            if (key != null && key in allowedKeys) {
                m.value
            } else {
                strippedCount++
                label
            }
        }
        return if (strippedCount > 0) {
            "$verified\n\n*($strippedCount referência(s) externa(s) não confirmada(s) foram removidas automaticamente.)*"
        } else {
            verified
        }
    }

    // ---- Helpers ----

    private fun readLimitedBody(stream: java.io.InputStream?, maxBytes: Int): String {
        if (stream == null) return ""
        return stream.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(4096)
            var total = 0
            while (total < maxBytes) {
                val read = input.read(buf, 0, minOf(buf.size, maxBytes - total))
                if (read <= 0) break
                out.write(buf, 0, read)
                total += read
            }
            out.toString(StandardCharsets.UTF_8.name())
        }
    }

    private fun extractReadableProse(html: String): String {
        val stripped = html
            .replace(Regex("<script[\\s\\S]*?</script>", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("<style[\\s\\S]*?</style>", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("<noscript[\\s\\S]*?</noscript>", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("<svg[\\s\\S]*?</svg>", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("<!--[\\s\\S]*?-->"), " ")
            .replace(Regex("<nav[\\s\\S]*?</nav>", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("<header[\\s\\S]*?</header>", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("<aside[\\s\\S]*?</aside>", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("<form[\\s\\S]*?</form>", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("<iframe[\\s\\S]*?</iframe>", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("<footer[\\s\\S]*?</footer>", RegexOption.IGNORE_CASE), " ")
        return cleanHtmlText(stripped)
    }

    private fun cleanHtmlText(raw: String): String {
        val noTags = raw.replace(Regex("<[^>]+>"), " ")
        return decodeHtmlEntities(noTags)
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun decodeHtmlEntities(input: String): String {
        val named = input
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&nbsp;", " ")
            .replace("&ndash;", "–")
            .replace("&mdash;", "—")
            .replace("&hellip;", "…")
            .replace("&rsquo;", "’")
            .replace("&lsquo;", "‘")
            .replace("&rdquo;", "”")
            .replace("&ldquo;", "“")
        val withHex = HEX_ENTITY_REGEX.replace(named) { m ->
            val cp = m.groupValues[1].toIntOrNull(16)
            if (cp != null && cp in 32..0x10FFFF) String(Character.toChars(cp)) else m.value
        }
        return DEC_ENTITY_REGEX.replace(withHex) { m ->
            val cp = m.groupValues[1].toIntOrNull()
            if (cp != null && cp in 32..0x10FFFF) String(Character.toChars(cp)) else m.value
        }
    }

    private fun unwrapDuckDuckGoUrl(rawUrl: String): String? {
        val candidate = if (rawUrl.startsWith("//")) "https:$rawUrl" else rawUrl
        if ("duckduckgo.com/l/" in candidate) {
            val match = Regex("[?&]uddg=([^&]+)").find(candidate) ?: return null
            return runCatching { URLDecoder.decode(match.groupValues[1], StandardCharsets.UTF_8.name()) }
                .getOrNull()?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
        }
        return candidate.takeIf { it.startsWith("http://") || it.startsWith("https://") }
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
                !key.startsWith("utm_") && key !in TRACKING_QUERY_PARAMS
            }
            ?.sorted()
            ?.joinToString("&")
            .orEmpty()
        if (cleanQuery.isNotEmpty()) "$host$path?$cleanQuery" else "$host$path"
    }.getOrNull()

    private fun extractDomain(url: String): String? = runCatching {
        URI(url).host?.lowercase()?.removePrefix("www.")
    }.getOrNull()

    private fun isBlockedOrLowValueHost(domain: String): Boolean {
        return domain in setOf("duckduckgo.com", "google.com", "bing.com", "facebook.com", "instagram.com", "tiktok.com", "pinterest.com")
    }

    private fun reconstructOpenAlexAbstract(index: JSONObject?): String {
        if (index == null) return ""
        val words = sortedMapOf<Int, String>()
        val keys = index.keys()
        while (keys.hasNext()) {
            val word = keys.next()
            val posArr = index.optJSONArray(word) ?: continue
            for (i in 0 until posArr.length()) {
                val pos = posArr.optInt(i, -1)
                if (pos >= 0 && pos < 320) words[pos] = word
            }
        }
        return words.values.joinToString(" ")
    }

    companion object {
        private val MARKDOWN_LINK_REGEX = Regex("""\[([^\]]{1,120})\]\((https?://[^)\s]+)\)""")
        private val HEX_ENTITY_REGEX = Regex("""&#[xX]([0-9a-fA-F]{2,6});""")
        private val DEC_ENTITY_REGEX = Regex("""&#(\d{2,7});""")
        private val TRACKING_QUERY_PARAMS = setOf("fbclid", "gclid", "msclkid", "ref", "mc_cid", "mc_eid", "igshid")
    }
}
