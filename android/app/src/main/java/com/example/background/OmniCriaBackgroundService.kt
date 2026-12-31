package com.example.background

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.diagnostics.StartupDiagnostics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

private const val SERVICE_TAG = "OmniCriaBgService"
private const val WAKE_LOCK_TIMEOUT_MS = 4 * 60 * 60 * 1000L // bounded long-task CPU protection

/**
 * Compliant dataSync Foreground Service keeping OmniCria generation, research, and project
 * building tasks alive when the app is minimized or closed from Recents.
 */
class OmniCriaBackgroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var collectorJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var isInForeground = false

    override fun onCreate() {
        super.onCreate()
        runCatching {
            OmniCriaTaskCoordinator.init(applicationContext)
            OmniCriaTaskCoordinator.ensureNotificationChannels(this)
        }.onFailure { error ->
            Log.e(SERVICE_TAG, "Background service initialization failed.", error)
            StartupDiagnostics.recordNonFatal("background_service_on_create", error)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return try {
            when (intent?.action) {
                ACTION_CANCEL_ALL -> {
                    OmniCriaTaskCoordinator.cancelAllTasks(timedOut = false)
                    shutdownService()
                    return START_NOT_STICKY
                }
                ACTION_STOP -> {
                    shutdownService()
                    return START_NOT_STICKY
                }
            }

            if (!OmniCriaTaskCoordinator.hasActiveTasks()) {
                // Started without active work: stop promptly instead of keeping an empty service.
                shutdownService()
                return START_NOT_STICKY
            }

            promoteToForeground(OmniCriaTaskCoordinator.snapshot.value)
            if (isInForeground) {
                acquireWakeLockIfNeeded()
                startObservingSnapshot()
            }
            START_NOT_STICKY
        } catch (error: Exception) {
            Log.e(SERVICE_TAG, "Background service start failed; stopping service safely.", error)
            StartupDiagnostics.recordNonFatal("background_service_on_start", error)
            shutdownService(skipForegroundStop = true)
            START_NOT_STICKY
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Keep running while tasks are active so closing from Recents does not kill in-flight work.
        if (!OmniCriaTaskCoordinator.hasActiveTasks()) {
            shutdownService()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.w(SERVICE_TAG, "Foreground dataSync timeout reached; cancelling active tasks gracefully")
        runCatching { OmniCriaTaskCoordinator.cancelAllTasks(timedOut = true) }
            .onFailure {
                Log.e(SERVICE_TAG, "Unable to cancel tasks after foreground-service timeout.", it)
                StartupDiagnostics.recordNonFatal("background_service_timeout", it)
            }
        shutdownService()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        runCatching { collectorJob?.cancel() }
            .onFailure { StartupDiagnostics.recordNonFatal("background_service_cancel_collector", it) }
        collectorJob = null
        runCatching { releaseWakeLock() }
            .onFailure { StartupDiagnostics.recordNonFatal("background_service_release_wakelock", it) }
        runCatching { OmniCriaTaskCoordinator.markServiceStopped() }
            .onFailure { StartupDiagnostics.recordNonFatal("background_service_mark_stopped", it) }
        runCatching { serviceScope.cancel() }
        super.onDestroy()
    }

    private fun startObservingSnapshot() {
        if (collectorJob?.isActive == true) return
        collectorJob = serviceScope.launch {
            var lastPostedSnap: BackgroundTaskSnapshot? = null
            OmniCriaTaskCoordinator.snapshot.collectLatest { snap ->
                if (snap.activeCount <= 0) {
                    shutdownService()
                    return@collectLatest
                }
                if (snap != lastPostedSnap) {
                    lastPostedSnap = snap
                    runCatching {
                        val manager = getSystemService(NotificationManager::class.java)
                        manager?.notify(NOTIF_ID_ACTIVE, buildNotification(snap))
                    }.onFailure { err ->
                        Log.w(SERVICE_TAG, "Notification update skipped", err)
                    }
                }
                // Throttle so rapid updates never trigger Android notification rate limits or ANRs
                delay(1_200L)
            }
        }
    }

    private fun promoteToForeground(snap: BackgroundTaskSnapshot) {
        if (isInForeground) return
        runCatching {
            val notification = buildNotification(snap)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIF_ID_ACTIVE,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                )
            } else {
                startForeground(NOTIF_ID_ACTIVE, notification)
            }
            isInForeground = true
        }.onFailure { error ->
            Log.e(SERVICE_TAG, "Failed to promote service to foreground.", error)
            StartupDiagnostics.recordNonFatal("background_service_promote_foreground", error)
            shutdownService(skipForegroundStop = true)
        }
    }

    private fun buildNotification(snap: BackgroundTaskSnapshot): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPendingIntent = PendingIntent.getActivity(
            this,
            100,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val cancelIntent = Intent(this, OmniCriaBackgroundService::class.java).apply {
            action = ACTION_CANCEL_ALL
        }
        val cancelPendingIntent = PendingIntent.getService(
            this,
            101,
            cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val title = snap.title.ifBlank { getString(R.string.notif_active_title) }
        val detail = snap.detail.ifBlank { getString(R.string.history_status_generating) }

        return NotificationCompat.Builder(this, CHANNEL_ACTIVE_TASKS)
            .setSmallIcon(R.drawable.ic_stat_omnicria)
            .setContentTitle(title)
            .setContentText(detail)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openPendingIntent)
            .setProgress(
                snap.maxProgress.coerceAtLeast(0),
                snap.progress.coerceIn(0, snap.maxProgress.coerceAtLeast(0)),
                snap.isIndeterminate,
            )
            .addAction(
                0,
                getString(R.string.notif_action_stop),
                cancelPendingIntent,
            )
            .build()
    }

    private fun acquireWakeLockIfNeeded() {
        if (wakeLock?.isHeld == true) return
        runCatching {
            val pm = getSystemService(PowerManager::class.java) ?: return
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "OmniCria::BackgroundTaskWakeLock").apply {
                setReferenceCounted(false)
                acquire(WAKE_LOCK_TIMEOUT_MS)
            }
        }.onFailure { err ->
            Log.w(SERVICE_TAG, "WakeLock acquisition skipped", err)
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
    }

    private fun shutdownService(skipForegroundStop: Boolean = false) {
        runCatching { collectorJob?.cancel() }
            .onFailure { StartupDiagnostics.recordNonFatal("background_service_cancel_collector", it) }
        collectorJob = null
        runCatching { releaseWakeLock() }
            .onFailure { StartupDiagnostics.recordNonFatal("background_service_release_wakelock", it) }

        if (!skipForegroundStop && !isInForeground) {
            // If the OS started this as a foreground service, attempt to satisfy its contract.
            runCatching {
                val notif = buildNotification(OmniCriaTaskCoordinator.snapshot.value)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        NOTIF_ID_ACTIVE,
                        notif,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                    )
                } else {
                    startForeground(NOTIF_ID_ACTIVE, notif)
                }
                isInForeground = true
            }.onFailure { error ->
                Log.w(SERVICE_TAG, "Could not create foreground notification during shutdown.", error)
                StartupDiagnostics.recordNonFatal("background_service_shutdown_notification", error)
            }
        }

        if (isInForeground) {
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
                .onFailure { StartupDiagnostics.recordNonFatal("background_service_stop_foreground", it) }
            isInForeground = false
        }
        runCatching { OmniCriaTaskCoordinator.markServiceStopped() }
            .onFailure { StartupDiagnostics.recordNonFatal("background_service_mark_stopped", it) }
        runCatching { stopSelf() }
            .onFailure { StartupDiagnostics.recordNonFatal("background_service_stop_self", it) }
    }

    companion object {
        const val ACTION_START_OR_UPDATE = "com.example.omnicria.ACTION_BG_START"
        const val ACTION_STOP = "com.example.omnicria.ACTION_BG_STOP"
        const val ACTION_CANCEL_ALL = "com.example.omnicria.ACTION_BG_CANCEL_ALL"
    }
}
