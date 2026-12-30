package com.example.ai

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.AlarmClock
import android.provider.CalendarContract
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

enum class AndroidActionType(val labelPt: String) {
    OPEN_MAP("Abrir no Maps"),
    OPEN_URL("Abrir link"),
    CREATE_CALENDAR_EVENT("Criar evento na Agenda"),
    SET_ALARM("Definir alarme"),
    COMPOSE_EMAIL("Preparar e-mail"),
    DIAL_NUMBER("Abrir discador"),
    SHARE_TEXT("Compartilhar"),
}

data class PendingAndroidAction(
    val id: String,
    val type: AndroidActionType,
    val title: String,
    val summary: String,
    val primaryValue: String,
    val secondaryValue: String = "",
    val latitude: Double? = null,
    val longitude: Double? = null,
    val hour: Int? = null,
    val minute: Int? = null,
)

/**
 * Safe Android Intent launcher for executing decisive app tasks after explicit user approval.
 * Never silently fires calls, emails, alarms, calendars, or external links.
 */
object AndroidActionHub {

    fun isSafeWebUrl(url: String): Boolean {
        val trimmed = url.trim()
        return trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.startsWith("http://", ignoreCase = true)
    }

    fun openExternalUrl(context: Context, url: String): Boolean {
        if (!isSafeWebUrl(url)) return false
        return try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url.trim())).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: Exception) {
            false
        }
    }

    fun openMap(
        context: Context,
        label: String,
        lat: Double?,
        lon: Double?,
        routeMode: Boolean = false,
    ): Boolean {
        val encoded = URLEncoder.encode(label.ifBlank { "Local" }, StandardCharsets.UTF_8.name())
        val hasValidCoords = lat != null && lon != null && lat.isFinite() && lon.isFinite()
        val targetUri = when {
            routeMode && hasValidCoords ->
                Uri.parse("https://www.google.com/maps/dir/?api=1&destination=$lat,$lon")
            routeMode ->
                Uri.parse("https://www.google.com/maps/dir/?api=1&destination=$encoded")
            hasValidCoords ->
                Uri.parse("geo:$lat,$lon?q=$lat,$lon($encoded)")
            else ->
                Uri.parse("geo:0,0?q=$encoded")
        }
        return try {
            val intent = Intent(Intent.ACTION_VIEW, targetUri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            openExternalUrl(
                context,
                if (lat != null && lon != null) "https://www.openstreetmap.org/?mlat=$lat&mlon=$lon#map=15/$lat/$lon"
                else "https://www.google.com/maps/search/?api=1&query=$encoded",
            )
        }
    }

    fun executeConfirmedAction(context: Context, action: PendingAndroidAction): Result<String> {
        return try {
            when (action.type) {
                AndroidActionType.OPEN_MAP -> {
                    val ok = openMap(
                        context = context,
                        label = action.primaryValue.ifBlank { action.title },
                        lat = action.latitude,
                        lon = action.longitude,
                        routeMode = action.secondaryValue.equals("route", ignoreCase = true),
                    )
                    if (ok) Result.success("Mapa aberto.") else Result.failure(IllegalStateException("Nenhum aplicativo de mapas encontrado."))
                }
                AndroidActionType.OPEN_URL -> {
                    val ok = openExternalUrl(context, action.primaryValue)
                    if (ok) Result.success("Link aberto no navegador.") else Result.failure(IllegalStateException("URL inválida ou navegador indisponível."))
                }
                AndroidActionType.CREATE_CALENDAR_EVENT -> {
                    val intent = Intent(Intent.ACTION_INSERT).apply {
                        data = CalendarContract.Events.CONTENT_URI
                        putExtra(CalendarContract.Events.TITLE, action.title)
                        putExtra(CalendarContract.Events.DESCRIPTION, action.primaryValue)
                        if (action.secondaryValue.isNotBlank()) {
                            putExtra(CalendarContract.Events.EVENT_LOCATION, action.secondaryValue)
                        }
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                    Result.success("Agenda aberta com o evento preenchido.")
                }
                AndroidActionType.SET_ALARM -> {
                    val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                        putExtra(AlarmClock.EXTRA_MESSAGE, action.title)
                        if (action.hour != null) putExtra(AlarmClock.EXTRA_HOUR, action.hour.coerceIn(0, 23))
                        if (action.minute != null) putExtra(AlarmClock.EXTRA_MINUTES, action.minute.coerceIn(0, 59))
                        putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                    Result.success("Relógio aberto para confirmar o alarme.")
                }
                AndroidActionType.COMPOSE_EMAIL -> {
                    val intent = Intent(Intent.ACTION_SENDTO).apply {
                        data = Uri.parse("mailto:${Uri.encode(action.primaryValue.trim())}")
                        putExtra(Intent.EXTRA_SUBJECT, action.title)
                        putExtra(Intent.EXTRA_TEXT, action.secondaryValue)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                    Result.success("Aplicativo de e-mail aberto.")
                }
                AndroidActionType.DIAL_NUMBER -> {
                    val digits = action.primaryValue.filter { it.isDigit() || it == '+' }
                    if (digits.isBlank()) {
                        return Result.failure(IllegalStateException("Número de telefone inválido."))
                    }
                    val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$digits")).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                    Result.success("Discador aberto.")
                }
                AndroidActionType.SHARE_TEXT -> {
                    val sendIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, action.title)
                        putExtra(Intent.EXTRA_TEXT, action.primaryValue)
                    }
                    val chooser = Intent.createChooser(sendIntent, action.title.ifBlank { "Compartilhar" }).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(chooser)
                    Result.success("Menu de compartilhamento aberto.")
                }
            }
        } catch (_: ActivityNotFoundException) {
            Result.failure(IllegalStateException("Nenhum aplicativo compatível encontrado neste aparelho."))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
