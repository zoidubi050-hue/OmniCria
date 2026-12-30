package com.example.ai

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.TimeUnit

private const val LIVE_TAG = "LiveDataHub"

data class LiveMetricItem(
    val label: String,
    val value: String,
    val delta: String = "",
)

data class LiveCardSnapshot(
    val category: String,
    val title: String,
    val subtitle: String,
    val primaryValue: String,
    val metrics: List<LiveMetricItem>,
    val source: String,
    val sourceUrl: String = "",
)

data class MapPlaceSnapshot(
    val title: String,
    val address: String,
    val latitude: Double,
    val longitude: Double,
    val category: String = "Local",
)

data class LiveContextBundle(
    val promptBlock: String = "",
    val liveCards: List<LiveCardSnapshot> = emptyList(),
    val mapPlaces: List<MapPlaceSnapshot> = emptyList(),
) {
    val hasData: Boolean
        get() = promptBlock.isNotBlank() || liveCards.isNotEmpty() || mapPlaces.isNotEmpty()
}

/**
 * Fetches real-time public data from free no-key APIs (Open-Meteo weather/geocoding,
 * AwesomeAPI currency quotes, and OpenStreetMap Nominatim place coordinates).
 * Zero mock data: if an API fails or times out, it is omitted gracefully.
 */
class LiveDataHub {

    private val client = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(10, TimeUnit.SECONDS)
        .build()

    private val ptBrLocale = Locale("pt", "BR")

    private fun formatCurrencyBr(value: Double): String =
        String.format(ptBrLocale, "%,.2f", value)

    private fun formatOneDecimal(value: Double): String =
        String.format(ptBrLocale, "%.1f", value)

    private val weatherTrigger = Regex(
        """\b(tempo|clima|previs[aã]o|temperatura|chuva|chover|calor|frio|graus|weather|forecast)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val currencyTrigger = Regex(
        """\b(d[oó]lar|euro|libra|bitcoin|btc|eth|cota[cç][aã]o|c[aâ]mbio|moeda|usd|eur|brl|reais)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val mapTrigger = Regex(
        """\b(mapa|rota|como chegar|endere[cç]o|onde fica|restaurante|ponto tur[ií]stico|hotel|parque|aeroporto|localiza[cç][aã]o|dist[aâ]ncia)\b""",
        RegexOption.IGNORE_CASE,
    )

    suspend fun gatherRelevantLiveContext(prompt: String): LiveContextBundle = withContext(Dispatchers.IO) {
        val clean = prompt.trim()
        if (clean.length < 4) return@withContext LiveContextBundle()

        val liveCards = mutableListOf<LiveCardSnapshot>()
        val mapPlaces = mutableListOf<MapPlaceSnapshot>()
        val promptLines = mutableListOf<String>()

        if (currencyTrigger.containsMatchIn(clean)) {
            fetchCurrencySnapshot()?.let { card ->
                liveCards.add(card)
                promptLines.add(buildString {
                    appendLine("[COTAÇÕES REAIS AO VIVO — ${card.source}]")
                    card.metrics.forEach { m ->
                        val d = if (m.delta.isNotBlank()) " (${m.delta})" else ""
                        appendLine("- ${m.label}: ${m.value}$d")
                    }
                })
            }
        }

        if (weatherTrigger.containsMatchIn(clean)) {
            val city = extractLocationHint(clean) ?: "São Paulo"
            fetchWeatherForPlace(city)?.let { (card, place) ->
                liveCards.add(card)
                if (place != null) mapPlaces.add(place)
                promptLines.add(buildString {
                    appendLine("[CLIMA REAL AO VIVO — ${card.title} (${card.source})]")
                    appendLine("- Agora: ${card.primaryValue} (${card.subtitle})")
                    card.metrics.forEach { m ->
                        appendLine("- ${m.label}: ${m.value} ${m.delta}".trim())
                    }
                })
            }
        } else if (mapTrigger.containsMatchIn(clean)) {
            val placeQuery = extractLocationHint(clean)
            if (!placeQuery.isNullOrBlank()) {
                val found = searchPlaces(placeQuery)
                if (found.isNotEmpty()) {
                    mapPlaces.addAll(found.take(3))
                    promptLines.add(buildString {
                        appendLine("[LOCAIS E COORDENADAS REAIS — OpenStreetMap Nominatim]")
                        found.take(3).forEach { p ->
                            appendLine("- ${p.title}: ${p.address} (lat ${p.latitude}, lon ${p.longitude})")
                        }
                    })
                }
            }
        }

        val block = if (promptLines.isNotEmpty()) {
            buildString {
                appendLine("=== DADOS EM TEMPO REAL VERIFICADOS (NÃO ALTERE OS NÚMEROS) ===")
                promptLines.forEach { appendLine(it) }
                appendLine("Use estes valores reais na sua resposta e cite a fonte correspondente.")
            }.trim()
        } else ""

        LiveContextBundle(
            promptBlock = block,
            liveCards = liveCards,
            mapPlaces = mapPlaces,
        )
    }

    private fun fetchCurrencySnapshot(): LiveCardSnapshot? = runCatching {
        val req = Request.Builder()
            .url("https://economia.awesomeapi.com.br/last/USD-BRL,EUR-BRL,BTC-BRL,GBP-BRL")
            .header("User-Agent", "OmniCria-Android/1.0")
            .get()
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val raw = resp.body?.string().orEmpty()
            val root = JSONObject(raw)
            val metrics = mutableListOf<LiveMetricItem>()
            val pairs = listOf(
                "USDBRL" to "Dólar (USD)",
                "EURBRL" to "Euro (EUR)",
                "GBPBRL" to "Libra (GBP)",
                "BTCBRL" to "Bitcoin (BTC)",
            )
            var updated = ""
            for ((key, label) in pairs) {
                val obj = root.optJSONObject(key) ?: continue
                val bid = obj.optString("bid").toDoubleOrNull() ?: continue
                val pct = obj.optString("pctChange").toDoubleOrNull()
                if (updated.isBlank()) updated = obj.optString("create_date").take(16)
                val deltaStr = pct?.takeIf { it.isFinite() }?.let {
                    val sign = if (it >= 0) "+" else ""
                    "$sign${formatOneDecimal(it)}%"
                }.orEmpty()
                if (!bid.isFinite()) continue
                metrics.add(
                    LiveMetricItem(
                        label = label,
                        value = "R$ ${formatCurrencyBr(bid)}",
                        delta = deltaStr,
                    )
                )
            }
            if (metrics.isEmpty()) return null
            LiveCardSnapshot(
                category = "Câmbio",
                title = "Cotações ao vivo (BRL)",
                subtitle = if (updated.isNotBlank()) "Atualizado: $updated" else "Mercado em tempo real",
                primaryValue = metrics.first().value,
                metrics = metrics,
                source = "AwesomeAPI",
                sourceUrl = "https://economia.awesomeapi.com.br",
            )
        }
    }.onFailure {
        Log.w(LIVE_TAG, "Currency fetch skipped: ${it.message}")
    }.getOrNull()

    private fun fetchWeatherForPlace(cityQuery: String): Pair<LiveCardSnapshot, MapPlaceSnapshot?>? = runCatching {
        val encoded = URLEncoder.encode(cityQuery.trim(), StandardCharsets.UTF_8.name())
        val geoReq = Request.Builder()
            .url("https://geocoding-api.open-meteo.com/v1/search?name=$encoded&count=1&language=pt&format=json")
            .header("User-Agent", "OmniCria-Android/1.0")
            .get()
            .build()
        val geoJson = client.newCall(geoReq).execute().use { resp ->
            if (!resp.isSuccessful) return null
            JSONObject(resp.body?.string().orEmpty())
        }
        val first = geoJson.optJSONArray("results")?.optJSONObject(0) ?: return null
        val lat = first.optDouble("latitude")
        val lon = first.optDouble("longitude")
        if (!lat.isFinite() || !lon.isFinite()) return null
        val name = first.optString("name", cityQuery)
        val region = listOfNotNull(
            first.optString("admin1").takeIf(String::isNotBlank),
            first.optString("country").takeIf(String::isNotBlank),
        ).joinToString(", ")

        val weatherUrl = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
            "&current=temperature_2m,apparent_temperature,relative_humidity_2m,precipitation,weather_code,wind_speed_10m" +
            "&daily=temperature_2m_max,temperature_2m_min,precipitation_probability_max" +
            "&timezone=auto&forecast_days=3"
        val wReq = Request.Builder()
            .url(weatherUrl)
            .header("User-Agent", "OmniCria-Android/1.0")
            .get()
            .build()
        val wJson = client.newCall(wReq).execute().use { resp ->
            if (!resp.isSuccessful) return null
            JSONObject(resp.body?.string().orEmpty())
        }
        val current = wJson.optJSONObject("current") ?: return null
        val temp = current.optDouble("temperature_2m")
        if (!temp.isFinite()) return null
        val feels = current.optDouble("apparent_temperature").takeIf { it.isFinite() } ?: temp
        val humidity = current.optInt("relative_humidity_2m")
        val wind = current.optDouble("wind_speed_10m").takeIf { it.isFinite() } ?: 0.0
        val code = current.optInt("weather_code")
        val daily = wJson.optJSONObject("daily")
        val maxArr = daily?.optJSONArray("temperature_2m_max")
        val minArr = daily?.optJSONArray("temperature_2m_min")
        val rainArr = daily?.optJSONArray("precipitation_probability_max")

        val metrics = buildList {
            add(LiveMetricItem("Sensação", "${formatOneDecimal(feels)}°C"))
            add(LiveMetricItem("Umidade", "$humidity%"))
            add(LiveMetricItem("Vento", "${formatOneDecimal(wind)} km/h"))
            if (maxArr != null && minArr != null && maxArr.length() > 0 && minArr.length() > 0) {
                val minT = minArr.optDouble(0)
                val maxT = maxArr.optDouble(0)
                if (minT.isFinite() && maxT.isFinite()) {
                    val rain = rainArr?.optInt(0, 0) ?: 0
                    add(
                        LiveMetricItem(
                            "Hoje",
                            "${formatOneDecimal(minT)}° / ${formatOneDecimal(maxT)}°",
                            "chuva $rain%",
                        )
                    )
                }
            }
        }
        val card = LiveCardSnapshot(
            category = "Clima",
            title = if (region.isNotBlank()) "$name · $region" else name,
            subtitle = describeWmoWeather(code),
            primaryValue = "${formatOneDecimal(temp)}°C",
            metrics = metrics,
            source = "Open-Meteo",
            sourceUrl = "https://open-meteo.com",
        )
        val place = MapPlaceSnapshot(
            title = name,
            address = region.ifBlank { name },
            latitude = lat,
            longitude = lon,
            category = "Cidade",
        )
        card to place
    }.onFailure {
        Log.w(LIVE_TAG, "Weather fetch skipped: ${it.message}")
    }.getOrNull()

    private fun searchPlaces(query: String): List<MapPlaceSnapshot> = runCatching {
        val encoded = URLEncoder.encode(query.trim(), StandardCharsets.UTF_8.name())
        val req = Request.Builder()
            .url("https://nominatim.openstreetmap.org/search?q=$encoded&format=json&limit=3")
            .header("User-Agent", "OmniCria-Android/1.0 (https://omnicria.app)")
            .header("Accept-Language", "pt-BR,pt;q=0.9")
            .get()
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val arr = JSONArray(resp.body?.string().orEmpty())
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val lat = obj.optString("lat").toDoubleOrNull() ?: continue
                    val lon = obj.optString("lon").toDoubleOrNull() ?: continue
                    val display = obj.optString("display_name").trim()
                    val title = display.substringBefore(',').ifBlank { query }
                    add(
                        MapPlaceSnapshot(
                            title = title,
                            address = display,
                            latitude = lat,
                            longitude = lon,
                            category = obj.optString("type", "Local").replaceFirstChar { it.uppercase() },
                        )
                    )
                }
            }
        }
    }.onFailure {
        Log.w(LIVE_TAG, "Place search skipped: ${it.message}")
    }.getOrDefault(emptyList())

    private fun extractLocationHint(prompt: String): String? {
        val patterns = listOf(
            Regex("""\b(?:em|na|no|para|de|até|ate|fica)\s+([A-ZÁÀÂÃÉÊÍÓÔÕÚÇ][a-zA-ZÀ-ÿ0-9' -]{2,36})"""),
            Regex("""\b(?:tempo|clima|previs[aã]o|temperatura|mapa|rota|restaurantes?|hot[eé]is?|parques?)\s+(?:em|na|no|de|para|do|da)\s+([a-zA-ZÀ-ÿ0-9' -]{2,36})""", RegexOption.IGNORE_CASE),
        )
        for (p in patterns) {
            val match = p.find(prompt)?.groupValues?.getOrNull(1)
                ?.replace(Regex("""\b(hoje|amanhã|amanha|agora|semana|por favor|no mapa|ao vivo)\b""", RegexOption.IGNORE_CASE), "")
                ?.trim(' ', ',', '.', '?', '!', ':', ';')
            if (!match.isNullOrBlank() && match.length >= 3) {
                return match
            }
        }
        return null
    }

    private fun describeWmoWeather(code: Int): String = when (code) {
        0 -> "Céu limpo"
        1, 2 -> "Parcialmente nublado"
        3 -> "Nublado"
        45, 48 -> "Neblina"
        51, 53, 55 -> "Garoa leve"
        61, 63, 65 -> "Chuva"
        66, 67 -> "Chuva congelante"
        71, 73, 75, 77 -> "Neve"
        80, 81, 82 -> "Pancadas de chuva"
        95, 96, 99 -> "Tempestade com raios"
        else -> "Condição variável"
    }
}
