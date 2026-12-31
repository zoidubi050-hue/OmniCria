package com.example.diagnostics

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.util.Log
import com.google.firebase.crashlytics.FirebaseCrashlytics
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Startup and previous-process diagnostics.
 *
 * Crashlytics collects uncaught crashes and ANRs. Android's ApplicationExitInfo adds a second,
 * device-side signal for process deaths such as low-memory kills and native crashes.
 * Only generic lifecycle metadata is recorded; prompts, API keys, tokens and file contents
 * are deliberately excluded.
 */
object StartupDiagnostics {
    private const val TAG = "OmniCriaDiagnostics"
    private const val PREFS_NAME = "omnicria_startup_diagnostics"
    private const val KEY_LAST_STAGE = "last_startup_stage"
    private const val KEY_LAST_ABNORMAL_EXIT = "last_abnormal_exit"

    fun markStartupStage(context: Context, stage: String) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LAST_STAGE, stage.take(80))
            .apply()

        runCatching {
            FirebaseCrashlytics.getInstance().apply {
                setCustomKey("omnicria_startup_stage", stage.take(80))
                log("startup_stage=$stage")
            }
        }.onFailure {
            Log.d(TAG, "Crashlytics breadcrumb unavailable at stage $stage", it)
        }
    }

    fun recordNonFatal(stage: String, error: Throwable) {
        Log.e(TAG, "Non-fatal startup failure at $stage", error)
        runCatching {
            FirebaseCrashlytics.getInstance().apply {
                setCustomKey("omnicria_failure_stage", stage.take(80))
                recordException(error)
            }
        }.onFailure {
            Log.w(TAG, "Unable to send non-fatal error to Crashlytics", it)
        }
    }

    /**
     * Reads the most recent abnormal process exit reported by Android 11+.
     * This is intentionally read on the next launch, after the previous process is gone.
     */
    fun recordPreviousProcessExit(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return

        val appContext = context.applicationContext
        val activityManager = appContext.getSystemService(ActivityManager::class.java) ?: return
        val exits = runCatching {
            activityManager.getHistoricalProcessExitReasons(appContext.packageName, 0, 12)
        }.onFailure {
            Log.w(TAG, "Unable to read Android process-exit history", it)
        }.getOrNull().orEmpty()

        val exit = exits
            .filter { isAbnormalExit(it.reason) }
            .maxByOrNull { it.timestamp }
            ?: return

        val previousStage = appContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LAST_STAGE, "desconhecido")
            .orEmpty()
            .ifBlank { "desconhecido" }

        val reasonName = reasonName(exit.reason)
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
            .format(Date(exit.timestamp))
        val description = exit.description
            ?.replace(Regex("\\s+"), " ")
            ?.take(220)
            .orEmpty()

        val summary = buildString {
            append("Motivo: ")
            append(reasonName)
            append(" | horário: ")
            append(time)
            append(" | última etapa registrada: ")
            append(previousStage)
            if (exit.pss > 0L) {
                append(" | memória PSS: ")
                append(exit.pss)
                append(" KB")
            }
            if (exit.rss > 0L) {
                append(" | memória RSS: ")
                append(exit.rss)
                append(" KB")
            }
            if (description.isNotBlank()) {
                append(" | detalhe do Android: ")
                append(description)
            }
        }

        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LAST_ABNORMAL_EXIT, summary)
            .apply()

        Log.w(TAG, "Previous process exit detected: $summary")
        runCatching {
            FirebaseCrashlytics.getInstance().apply {
                setCustomKey("omnicria_previous_exit_reason", reasonName)
                setCustomKey("omnicria_previous_exit_stage", previousStage)
                log("previous_process_exit=$summary")
            }
        }.onFailure {
            Log.d(TAG, "Could not attach previous exit info to Crashlytics", it)
        }
    }

    fun lastAbnormalExit(context: Context): String? =
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LAST_ABNORMAL_EXIT, null)
            ?.takeIf { it.isNotBlank() }

    private fun isAbnormalExit(reason: Int): Boolean = when (reason) {
        ApplicationExitInfo.REASON_ANR,
        ApplicationExitInfo.REASON_CRASH,
        ApplicationExitInfo.REASON_CRASH_NATIVE,
        ApplicationExitInfo.REASON_LOW_MEMORY,
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE,
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> true
        else -> false
    }

    private fun reasonName(reason: Int): String = when (reason) {
        ApplicationExitInfo.REASON_ANR -> "ANR (app não respondeu)"
        ApplicationExitInfo.REASON_CRASH -> "falha não tratada do aplicativo"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "falha nativa"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "encerrado por falta de memória"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "uso excessivo de recursos"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "processo de dependência encerrado"
        else -> "encerramento anormal (código $reason)"
    }
}
