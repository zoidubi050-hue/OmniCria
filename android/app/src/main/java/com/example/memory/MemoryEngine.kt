package com.example.memory

import com.example.data.CommunicationProfileEntity
import com.example.data.EpisodicMemoryEntity
import com.example.data.MessageEntity
import com.example.data.MessageRole
import com.example.data.OmniCriaRepository
import com.example.data.SemanticMemoryEntity
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class RecalledMemoryItem(
    val source: String, // "Semântica", "Episódica", "Histórico"
    val label: String,
    val content: String,
    val dateFormatted: String,
)

data class RecalledMemoryContext(
    val items: List<RecalledMemoryItem>,
    val semanticIdsUsed: List<Long>,
    val profile: CommunicationProfileEntity,
    val formattedPromptBlock: String,
)

private val STOP_WORDS = setOf(
    "de", "do", "da", "dos", "das", "em", "no", "na", "nos", "nas",
    "um", "uma", "uns", "umas", "o", "a", "os", "as", "e", "ou", "que",
    "por", "para", "com", "sem", "se", "ao", "aos", "eu", "voce", "ele",
    "ela", "isso", "isto", "esse", "essa", "aquele", "aquela", "como",
    "mais", "menos", "muito", "muita", "fazer", "faz", "fez", "quero",
    "preciso", "pode", "me", "te", "meu", "minha", "seu", "sua", "sobre",
    "the", "and", "for", "with", "that", "this", "from", "you", "your",
    "how", "what", "when", "where", "who", "was", "were", "are", "is",
)

private val TEMPORAL_CUES = listOf(
    "lembra", "lembro", "mes passado", "meses atras", "semana passada",
    "semanas atras", "ontem", "anterior", "antigo", "antes", "outro dia",
    "outra vez", "conversa passada", "conversa antiga", "haviamos", "combinamos",
    "definimos", "decidimos", "aquele projeto", "aquela ideia", "ultimo",
    "last month", "months ago", "remember", "earlier", "previously",
)

private val MONTH_NAMES_PT = mapOf(
    "janeiro" to Calendar.JANUARY,
    "fevereiro" to Calendar.FEBRUARY,
    "marco" to Calendar.MARCH,
    "abril" to Calendar.APRIL,
    "maio" to Calendar.MAY,
    "junho" to Calendar.JUNE,
    "julho" to Calendar.JULY,
    "agosto" to Calendar.AUGUST,
    "setembro" to Calendar.SEPTEMBER,
    "outubro" to Calendar.OCTOBER,
    "novembro" to Calendar.NOVEMBER,
    "dezembro" to Calendar.DECEMBER,
)

private val SECRET_PATTERN = Regex(
    "(oc_[a-f0-9]{12,}|AIza[0-9A-Za-z\\-_]{20,}|sk-[0-9A-Za-z\\-_]{16,}|bearer\\s+\\S{12,})",
    RegexOption.IGNORE_CASE,
)

class MemoryEngine(private val repository: OmniCriaRepository) {

    private val dateFormatter = SimpleDateFormat("dd/MM/yyyy", Locale("pt", "BR"))

    suspend fun recallRelevantContext(
        query: String,
        currentSessionId: Long,
    ): RecalledMemoryContext {
        val profile = repository.getCommunicationProfile()
        val normalizedQuery = normalize(query)
        val queryTokens = extractKeywords(query)
        val hasTemporalCue = TEMPORAL_CUES.any { it in normalizedQuery }
        val targetMonth = MONTH_NAMES_PT.entries.firstOrNull { (name, _) -> name in normalizedQuery }?.value

        val recalledItems = mutableListOf<RecalledMemoryItem>()
        val usedSemanticIds = mutableListOf<Long>()

        val queryVector = buildEmbeddingVector(query)

        // 1. Score Semantic Memories (always include pinned + highest hybrid keyword/vector relevance)
        val allSemantic = repository.getAllSemanticMemories()
        val scoredSemantic = allSemantic.map { memory ->
            val memText = "${memory.content} ${memory.keywords}"
            val memTokens = (extractKeywords(memory.content) + extractKeywords(memory.keywords)).toSet()
            val overlap = countTokenOverlap(queryTokens, memTokens)
            val vectorSim = cosineSimilarity(queryVector, buildEmbeddingVector(memText))
            val ageDays = ((System.currentTimeMillis() - memory.createdAt) / 86_400_000L).coerceAtLeast(0L)
            val recencyBoost = (1.5 / (1.0 + ageDays / 45.0)) // gentle decay keeps months-old facts alive
            val score = (if (memory.isPinned) 8.0 else 0.0) +
                (memory.importance * 0.65) +
                (overlap * 3.0) +
                (vectorSim * 5.2) +
                recencyBoost +
                (if (hasTemporalCue && ageDays > 7) 1.5 else 0.0)
            Triple(memory, score, overlap > 0 || vectorSim >= 0.24)
        }.filter { (mem, score, matched) ->
            mem.isPinned || matched || (mem.importance >= 4 && score >= 4.0)
        }.sortedByDescending { it.second }
            .let { candidates -> selectDiverseSemantic(candidates, limit = 8) }

        for ((mem, _, _) in scoredSemantic) {
            usedSemanticIds.add(mem.id)
            recalledItems.add(
                RecalledMemoryItem(
                    source = "Semântica",
                    label = mem.category.replaceFirstChar { it.uppercase() } + if (mem.isPinned) " ★" else "",
                    content = mem.content,
                    dateFormatted = dateFormatter.format(Date(mem.createdAt)),
                )
            )
        }

        if (usedSemanticIds.isNotEmpty()) {
            repository.markMemoriesRecalled(usedSemanticIds)
        }

        // 2. Score Episodic Memories (detailed summaries of past conversations from weeks/months ago)
        val allEpisodes = repository.getAllEpisodicMemories()
            .filter { it.sessionId != currentSessionId }
        val scoredEpisodes = allEpisodes.map { episode ->
            val epText = "${episode.sessionTitle} ${episode.summary} ${episode.topics} ${episode.keyDecisions}"
            val epTokens = (
                extractKeywords(episode.sessionTitle) +
                    extractKeywords(episode.summary) +
                    extractKeywords(episode.topics) +
                    extractKeywords(episode.keyDecisions)
                ).toSet()
            val overlap = countTokenOverlap(queryTokens, epTokens)
            val vectorSim = cosineSimilarity(queryVector, buildEmbeddingVector(epText))
            val cal = Calendar.getInstance().apply { timeInMillis = episode.sessionDate }
            val monthBoost = if (targetMonth != null && cal.get(Calendar.MONTH) == targetMonth) 6.0 else 0.0
            val temporalBoost = if (hasTemporalCue) 2.5 else 0.0
            val score = (overlap * 2.6) + (vectorSim * 4.8) + monthBoost + temporalBoost
            Triple(episode, score, overlap > 0 || vectorSim >= 0.24)
        }.filter { (_, score, matched) ->
            matched || score >= 5.0 || (hasTemporalCue && allEpisodes.size <= 5)
        }.sortedByDescending { it.second }
            .take(5)

        for ((ep, _, _) in scoredEpisodes) {
            val formattedContent = buildString {
                append(ep.summary)
                if (ep.keyDecisions.isNotBlank()) {
                    append(" | Decisões: ").append(ep.keyDecisions)
                }
            }
            recalledItems.add(
                RecalledMemoryItem(
                    source = "Episódica",
                    label = ep.sessionTitle,
                    content = formattedContent,
                    dateFormatted = dateFormatter.format(Date(ep.sessionDate)),
                )
            )
        }

        // 3. Direct cross-session excerpt search (catches exact quotes/details even months back)
        if (queryTokens.isNotEmpty() || hasTemporalCue) {
            val oldMessages = repository.getRecentMessagesAcrossOtherSessions(currentSessionId)
            val scoredMessages = oldMessages.mapNotNull { msg ->
                val msgTokens = extractKeywords(msg.content)
                val overlap = countTokenOverlap(queryTokens, msgTokens)
                val vectorSim = cosineSimilarity(queryVector, buildEmbeddingVector(msg.content))
                val cal = Calendar.getInstance().apply { timeInMillis = msg.createdAt }
                val monthMatch = targetMonth != null && cal.get(Calendar.MONTH) == targetMonth
                if (overlap == 0 && vectorSim < 0.25 && !monthMatch) return@mapNotNull null
                val score = (overlap * 1.9) + (vectorSim * 4.0) + (if (monthMatch) 4.0 else 0.0)
                msg to score
            }.sortedByDescending { it.second }
                .take(4)

            for ((msg, _) in scoredMessages) {
                val roleLabel = if (msg.role == MessageRole.USER) "Usuário disse" else "OmniCria respondeu"
                recalledItems.add(
                    RecalledMemoryItem(
                        source = "Histórico",
                        label = roleLabel,
                        content = msg.content.replace(Regex("\\s+"), " ").take(260),
                        dateFormatted = dateFormatter.format(Date(msg.createdAt)),
                    )
                )
            }
        }

        val formattedBlock = buildString {
            appendLine("[PERFIL DE COMUNICAÇÃO DO USUÁRIO — ESPELHE NATURALMENTE]")
            appendLine("Tom/Estilo: ${profile.toneSummary}")
            appendLine("Formalidade: ${profile.formality} | Nível técnico: ${profile.technicalLevel} | Extensão: ${profile.lengthPreference} | Idioma: ${profile.primaryLanguage}")
            if (recalledItems.isNotEmpty()) {
                appendLine()
                appendLine("[MEMÓRIA DE LONGO PRAZO E CONVERSAS ANTERIORES RELEVANTES]")
                recalledItems.forEach { item ->
                    appendLine("• [${item.source} · ${item.dateFormatted} · ${item.label}] ${item.content}")
                }
            }
        }.trim()

        return RecalledMemoryContext(
            items = recalledItems,
            semanticIdsUsed = usedSemanticIds,
            profile = profile,
            formattedPromptBlock = formattedBlock,
        )
    }

    suspend fun saveExtractedSemanticFacts(
        facts: List<ExtractedFact>,
        sourceSessionId: Long,
    ) {
        if (facts.isEmpty()) return
        val existing = repository.getAllSemanticMemories()
        for (fact in facts) {
            val cleaned = fact.content.trim()
            if (cleaned.length < 6 || containsSensitiveSecret(cleaned)) continue

            val newKeywords = extractKeywords(cleaned)
            val duplicate = existing.firstOrNull { old ->
                val oldTokens = extractKeywords(old.content)
                if (oldTokens.isEmpty() || newKeywords.isEmpty()) false
                else {
                    val shared = countTokenOverlap(newKeywords, oldTokens)
                    val ratio = shared.toDouble() / minOf(newKeywords.size, oldTokens.size).toDouble()
                    ratio >= 0.72
                }
            }

            if (duplicate != null) {
                if (!duplicate.isPinned && cleaned.length > duplicate.content.length) {
                    repository.updateSemanticMemory(
                        id = duplicate.id,
                        category = fact.category,
                        content = cleaned.take(360),
                        keywords = newKeywords.joinToString(" "),
                        importance = maxOf(duplicate.importance, fact.importance.coerceIn(1, 5)),
                    )
                }
            } else {
                repository.insertSemanticMemory(
                    SemanticMemoryEntity(
                        category = fact.category,
                        content = cleaned.take(360),
                        keywords = newKeywords.joinToString(" "),
                        importance = fact.importance.coerceIn(1, 5),
                        sourceSessionId = sourceSessionId,
                    )
                )
            }
        }
    }

    suspend fun saveEpisodicSummary(
        sessionId: Long,
        sessionTitle: String,
        summary: String,
        topics: String,
        keyDecisions: String,
        sessionDate: Long,
        messageCount: Int,
    ) {
        if (summary.isBlank() || containsSensitiveSecret(summary)) return
        val existing = repository.getEpisodicMemoryBySession(sessionId)
        repository.upsertEpisodicMemory(
            EpisodicMemoryEntity(
                id = existing?.id ?: 0L,
                sessionId = sessionId,
                sessionTitle = sessionTitle.take(80),
                summary = summary.take(800),
                topics = topics.take(240),
                keyDecisions = keyDecisions.take(400),
                sessionDate = existing?.sessionDate ?: sessionDate,
                messageCount = messageCount,
                updatedAt = System.currentTimeMillis(),
            )
        )
    }

    suspend fun updateCommunicationProfileIfAllowed(
        toneSummary: String,
        formality: String,
        technicalLevel: String,
        lengthPreference: String,
        primaryLanguage: String,
    ) {
        val current = repository.getCommunicationProfile()
        if (!current.autoLearnEnabled) return
        if (toneSummary.isBlank() || containsSensitiveSecret(toneSummary)) return
        repository.saveCommunicationProfile(
            current.copy(
                toneSummary = toneSummary.take(260),
                formality = formality.ifBlank { current.formality }.take(40),
                technicalLevel = technicalLevel.ifBlank { current.technicalLevel }.take(40),
                lengthPreference = lengthPreference.ifBlank { current.lengthPreference }.take(40),
                primaryLanguage = primaryLanguage.ifBlank { current.primaryLanguage }.take(40),
                updatedAt = System.currentTimeMillis(),
            )
        )
    }

    fun buildKeywords(text: String): String = extractKeywords(text).joinToString(" ")

    fun containsSensitiveSecret(text: String): Boolean = SECRET_PATTERN.containsMatchIn(text)

    private fun extractKeywords(text: String): Set<String> {
        val normalized = normalize(text)
        return normalized
            .split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 3 && it !in STOP_WORDS }
            .map { stemPortuguese(it) }
            .toSet()
    }

    private fun countTokenOverlap(a: Set<String>, b: Set<String>): Int {
        var count = 0
        for (token in a) {
            if (token in b || b.any { it.startsWith(token) || token.startsWith(it) }) {
                count++
            }
        }
        return count
    }

    private fun stemPortuguese(word: String): String {
        if (word.length <= 4) return word
        return word
            .removeSuffix("mente")
            .removeSuffix("acoes")
            .removeSuffix("acao")
            .removeSuffix("ando")
            .removeSuffix("endo")
            .removeSuffix("indo")
            .removeSuffix("ados")
            .removeSuffix("adas")
            .removeSuffix("ado")
            .removeSuffix("ada")
            .removeSuffix("es")
            .removeSuffix("s")
            .take(10)
    }

    private fun normalize(text: String): String {
        val decomposed = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD)
        return decomposed.replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
    }

    private val crossLingualSynonyms: Map<String, List<String>> = mapOf(
        "bug" to listOf("erro", "falh", "crash"),
        "erro" to listOf("bug", "fail", "issue"),
        "perf" to listOf("desempenh", "lento", "rapid"),
        "desempenh" to listOf("perf", "speed", "fast"),
        "auth" to listOf("login", "senha", "autentic"),
        "login" to listOf("auth", "signin", "conta"),
        "db" to listOf("banco", "room", "sqlite", "sql"),
        "banco" to listOf("db", "database", "sql"),
        "ui" to listOf("interface", "tela", "layout", "design"),
        "tela" to listOf("ui", "screen", "view"),
        "music" to listOf("music", "som", "trilha", "beat"),
        "som" to listOf("audio", "sound", "sfx", "music"),
        "camera" to listOf("visao", "foto", "imagem", "ocr"),
        "iot" to listOf("casa", "lampad", "luz", "webhook"),
    )

    private fun selectDiverseSemantic(
        sorted: List<Triple<SemanticMemoryEntity, Double, Boolean>>,
        limit: Int,
    ): List<Triple<SemanticMemoryEntity, Double, Boolean>> {
        val picked = mutableListOf<Triple<SemanticMemoryEntity, Double, Boolean>>()
        val pickedVectors = mutableListOf<FloatArray>()
        for (candidate in sorted) {
            if (picked.size >= limit) break
            val vec = buildEmbeddingVector("${candidate.first.content} ${candidate.first.keywords}")
            val tooSimilar = !candidate.first.isPinned && pickedVectors.any { cosineSimilarity(it, vec) >= 0.88 }
            if (!tooSimilar) {
                picked.add(candidate)
                pickedVectors.add(vec)
            }
        }
        return picked
    }

    /**
     * Offline 128-dim L2-normalized embedding combining stemmed tokens, token bigrams,
     * character 3-grams, and a compact PT/EN cross-lingual synonym bridge.
     */
    private fun buildEmbeddingVector(text: String): FloatArray {
        val dims = 128
        val vec = FloatArray(dims)
        val normText = normalize(text)
        val tokens = normText
            .split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 2 && it !in STOP_WORDS }

        val stems = tokens.map { stemPortuguese(it) }
        for (stem in stems) {
            addHashedFeature(vec, "t:$stem", 1.8f)
            crossLingualSynonyms[stem]?.forEach { syn ->
                addHashedFeature(vec, "t:$syn", 1.0f)
            }
            if (stem.length >= 4) {
                for (i in 0..stem.length - 3) {
                    val gram = stem.substring(i, i + 3)
                    addHashedFeature(vec, "g:$gram", 0.55f)
                }
            }
        }
        // Token bigrams preserve multi-word phrases like "modo escuro" or "luz sala"
        for (i in 0 until stems.size - 1) {
            addHashedFeature(vec, "b:${stems[i]}_${stems[i + 1]}", 1.4f)
        }
        var sumSq = 0f
        for (v in vec) sumSq += v * v
        val norm = kotlin.math.sqrt(sumSq)
        if (norm > 1e-6f) {
            for (i in vec.indices) vec[i] /= norm
        }
        return vec
    }

    private fun addHashedFeature(vec: FloatArray, feature: String, weight: Float) {
        val hash = feature.hashCode()
        val idx = (hash and 0x7FFFFFFF) % vec.size
        val sign = if (((hash ushr 16) and 1) == 0) 1f else -1f
        vec[idx] += sign * weight
    }

    private fun cosineSimilarity(a: FloatArray, b: FloatArray): Double {
        if (a.size != b.size) return 0.0
        var dot = 0.0
        var normA = 0.0
        var normB = 0.0
        for (i in a.indices) {
            dot += a[i] * b[i]
            normA += a[i] * a[i]
            normB += b[i] * b[i]
        }
        val denom = kotlin.math.sqrt(normA) * kotlin.math.sqrt(normB)
        return if (denom <= 1e-9) 0.0 else (dot / denom).coerceIn(0.0, 1.0)
    }
}

data class ExtractedFact(
    val category: String,
    val content: String,
    val importance: Int,
)
