package com.example.background

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.ui.GenerationStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

private const val COORD_TAG = "OmniCriaTaskCoord"

const val CHANNEL_ACTIVE_TASKS = "omnicria_active_tasks"
const val CHANNEL_DONE_TASKS = "omnicria_completed_tasks"
const val NOTIF_ID_ACTIVE = 4101
private val completedNotifSeq = AtomicInteger(4200)

data class BackgroundTaskEntry(
    val id: String,
    val title: String,
    val detail: String,
    val progress: Int = 0,
    val maxProgress: Int = 0,
    val onCancel: (() -> Unit)? = null,
)

data class BackgroundTaskSnapshot(
    val activeCount: Int = 0,
    val title: String = "",
    val detail: String = "",
    val progress: Int = 0,
    val maxProgress: Int = 0,
) {
    val isIndeterminate: Boolean get() = maxProgress <= 0
}

/**
 * Application-scoped task coordinator so generation, deep research, multi-file project forging,
 * and workbench operations keep running safely even when the user minimizes or closes the app.
 */
object OmniCriaTaskCoordinator {

    val backgroundScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val sessionStatuses: MutableStateFlow<Map<Long, GenerationStatus>> = MutableStateFlow(emptyMap())
    val generationJobsBySession: ConcurrentHashMap<Long, Job> = ConcurrentHashMap()
    val workbenchBusyLabel: MutableStateFlow<String?> = MutableStateFlow(null)
    @Volatile
    var workbenchJob: Job? = null

    private val tasks = ConcurrentHashMap<String, BackgroundTaskEntry>()
    private val _snapshot = MutableStateFlow(BackgroundTaskSnapshot())
    val snapshot: StateFlow<BackgroundTaskSnapshot> = _snapshot.asStateFlow()

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var serviceStarted: Boolean = false

    @Volatile
    private var stopGraceJob: Job? = null

    @Volatile
    var isAppInForeground: Boolean = false
        private set

    fun init(context: Context) {
        val app = context.applicationContext
        if (appContext == null) {
            appContext = app
            ensureNotificationChannels(app)
        }
    }

    fun markServiceStopped() {
        serviceStarted = false
    }

    fun setAppInForeground(inForeground: Boolean) {
        isAppInForeground = inForeground
    }

    fun ensureNotificationChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val activeChannel = NotificationChannel(
            CHANNEL_ACTIVE_TASKS,
            context.getString(R.string.notif_channel_active_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = context.getString(R.string.notif_channel_active_desc)
            setShowBadge(false)
            enableLights(false)
            enableVibration(false)
        }
        val doneChannel = NotificationChannel(
            CHANNEL_DONE_TASKS,
            context.getString(R.string.notif_channel_done_name),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = context.getString(R.string.notif_channel_done_desc)
        }
        manager.createNotificationChannel(activeChannel)
        manager.createNotificationChannel(doneChannel)
    }

    fun registerTask(
        taskId: String,
        title: String,
        detail: String,
        progress: Int = 0,
        maxProgress: Int = 0,
        onCancel: (() -> Unit)? = null,
    ) {
        stopGraceJob?.cancel()
        stopGraceJob = null
        val wasEmpty = tasks.isEmpty()
        tasks[taskId] = BackgroundTaskEntry(
            id = taskId,
            title = title,
            detail = detail,
            progress = progress,
            maxProgress = maxProgress,
            onCancel = onCancel,
        )
        publishSnapshot()
        if (wasEmpty && !serviceStarted) {
            startServiceSafely()
        }
    }

    fun updateTask(
        taskId: String,
        title: String? = null,
        detail: String? = null,
        progress: Int? = null,
        maxProgress: Int? = null,
        onCancel: (() -> Unit)? = null,
    ) {
        val current = tasks[taskId]
        if (current == null) {
            registerTask(
                taskId = taskId,
                title = title ?: appContext?.getString(R.string.notif_active_title) ?: "OmniCria",
                detail = detail.orEmpty(),
                progress = progress ?: 0,
                maxProgress = maxProgress ?: 0,
                onCancel = onCancel,
            )
            return
        }
        val next = current.copy(
            title = title ?: current.title,
            detail = detail ?: current.detail,
            progress = progress ?: current.progress,
            maxProgress = maxProgress ?: current.maxProgress,
            onCancel = onCancel ?: current.onCancel,
        )
        if (next.title == current.title &&
            next.detail == current.detail &&
            next.progress == current.progress &&
            next.maxProgress == current.maxProgress
        ) {
            if (next.onCancel !== current.onCancel) {
                tasks[taskId] = next
            }
            return
        }
        tasks[taskId] = next
        publishSnapshot()
    }

    fun finishTask(taskId: String) {
        if (tasks.remove(taskId) == null) return
        publishSnapshot()
        if (tasks.isEmpty()) {
            scheduleStopServiceSafely()
        }
    }

    fun cancelAllTasks(timedOut: Boolean = false) {
        val entries = tasks.values.toList()
        tasks.clear()
        publishSnapshot()
        entries.forEach { entry ->
            runCatching { entry.onCancel?.invoke() }
        }
        generationJobsBySession.values.forEach { it.cancel() }
        generationJobsBySession.clear()
        workbenchJob?.cancel()
        workbenchJob = null
        workbenchBusyLabel.value = null
        sessionStatuses.update { emptyMap() }
        if (timedOut) {
            val ctx = appContext
            if (ctx != null) {
                postCompletionNotification(
                    context = ctx,
                    title = ctx.getString(R.string.notif_timeout_title),
                    body = ctx.getString(R.string.notif_timeout_body),
                )
            }
        }
        stopGraceJob?.cancel()
        stopGraceJob = null
        stopServiceSafely()
    }

    fun hasActiveTasks(): Boolean = tasks.isNotEmpty()

    fun updateFromGenerationStatus(
        sessionId: Long,
        status: GenerationStatus,
        sessionTitle: String? = null,
        onCancel: (() -> Unit)? = null,
    ) {
        val taskId = "session_$sessionId"
        if (status is GenerationStatus.Idle || status is GenerationStatus.Error) {
            finishTask(taskId)
            return
        }
        val (title, detail, prog) = describeGenerationStatus(status, sessionTitle)
        updateTask(
            taskId = taskId,
            title = title,
            detail = detail,
            progress = prog?.first ?: 0,
            maxProgress = prog?.second ?: 0,
            onCancel = onCancel,
        )
    }

    fun notifyTaskCompletedIfBackground(title: String, body: String) {
        if (isAppInForeground) return
        val ctx = appContext ?: return
        postCompletionNotification(ctx, title, body)
    }

    private fun postCompletionNotification(context: Context, title: String, body: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        ensureNotificationChannels(context)
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingOpen = PendingIntent.getActivity(
            context,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_DONE_TASKS)
            .setSmallIcon(R.drawable.ic_stat_omnicria)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(pendingOpen)
            .build()
        runCatching {
            NotificationManagerCompat.from(context).notify(completedNotifSeq.incrementAndGet(), notification)
        }.onFailure { err ->
            Log.w(COORD_TAG, "Unable to post completion notification", err)
        }
    }

    private fun describeGenerationStatus(
        status: GenerationStatus,
        sessionTitle: String?,
    ): Triple<String, String, Pair<Int, Int>?> {
        val baseTitle = sessionTitle?.takeIf(String::isNotBlank)?.take(40)
            ?: appContext?.getString(R.string.notif_active_title)
            ?: "OmniCria"
        return when (status) {
            GenerationStatus.ReadingFiles ->
                Triple(baseTitle, "Lendo arquivos anexados…", null)
            GenerationStatus.RecallingMemory ->
                Triple(baseTitle, "Resgatando memórias relevantes…", null)
            GenerationStatus.Interpreting ->
                Triple(baseTitle, "Interpretando pedido…", null)
            is GenerationStatus.Researching ->
                Triple(
                    baseTitle,
                    "${status.phaseLabel} (${status.sitesVisited}/${status.targetSites} fontes)",
                    status.sitesVisited to status.targetSites.coerceAtLeast(1),
                )
            is GenerationStatus.Planning ->
                Triple(baseTitle, status.label, null)
            is GenerationStatus.StreamingText ->
                Triple(baseTitle, "Gerando resposta em tempo real…", null)
            is GenerationStatus.BuildingCanvas ->
                Triple(
                    status.title.ifBlank { baseTitle },
                    status.phaseLabel.ifBlank { "Construindo Canvas interativo…" },
                    null,
                )
            is GenerationStatus.ForgingProject -> {
                val pTitle = status.projectName.ifBlank { baseTitle }
                val prog = if (status.totalFiles > 0) status.completedFiles to status.totalFiles else null
                val detail = if (status.currentFilePath.isNotBlank()) {
                    "${status.phaseLabel} · ${status.currentFilePath.substringAfterLast('/')}"
                } else {
                    status.phaseLabel
                }
                Triple(pTitle, detail, prog)
            }
            is GenerationStatus.SynthesizingImage ->
                Triple(status.title.ifBlank { baseTitle }, "Sintetizando imagem…", null)
            is GenerationStatus.SynthesizingAudio ->
                Triple(status.title.ifBlank { baseTitle }, "Sintetizando áudio…", null)
            is GenerationStatus.Reviewing ->
                Triple(
                    baseTitle,
                    "Autorrevisão (${status.pass}/${status.maxPasses})…",
                    status.pass to status.maxPasses.coerceAtLeast(1),
                )
            GenerationStatus.Refining ->
                Triple(baseTitle, "Aplicando melhorias da autorrevisão…", null)
            GenerationStatus.Idle, is GenerationStatus.Error ->
                Triple(baseTitle, "", null)
        }
    }

    private fun publishSnapshot() {
        val list = tasks.values.toList()
        if (list.isEmpty()) {
            _snapshot.value = BackgroundTaskSnapshot()
            return
        }
        // Prefer deterministic project/progress task if multiple are running
        val primary = list.maxByOrNull { if (it.maxProgress > 0) 2 else 1 } ?: list.first()
        val displayTitle = if (list.size > 1) {
            appContext?.getString(R.string.notif_active_multi, list.size, primary.title)
                ?: "${list.size} tarefas · ${primary.title}"
        } else {
            primary.title
        }
        val next = BackgroundTaskSnapshot(
            activeCount = list.size,
            title = displayTitle,
            detail = primary.detail,
            progress = primary.progress,
            maxProgress = primary.maxProgress,
        )
        if (_snapshot.value != next) {
            _snapshot.value = next
        }
    }

    private fun scheduleStopServiceSafely() {
        stopGraceJob?.cancel()
        stopGraceJob = backgroundScope.launch {
            delay(1_200L)
            if (tasks.isEmpty()) {
                stopServiceSafely()
            }
        }
    }

    private fun startServiceSafely() {
        val ctx = appContext ?: return
        val intent = Intent(ctx, OmniCriaBackgroundService::class.java).apply {
            action = OmniCriaBackgroundService.ACTION_START_OR_UPDATE
        }
        runCatching {
            ContextCompat.startForegroundService(ctx, intent)
            serviceStarted = true
        }.onFailure { err ->
            serviceStarted = false
            Log.w(COORD_TAG, "Foreground service start blocked by OS; task continues in app scope", err)
        }
    }

    private fun stopServiceSafely() {
        stopGraceJob?.cancel()
        stopGraceJob = null
        if (!serviceStarted) return
        val ctx = appContext ?: return
        val intent = Intent(ctx, OmniCriaBackgroundService::class.java).apply {
            action = OmniCriaBackgroundService.ACTION_STOP
        }
        runCatching {
            ctx.startService(intent)
        }.onFailure {
            serviceStarted = false
            runCatching { ctx.stopService(Intent(ctx, OmniCriaBackgroundService::class.java)) }
        }
    }
}
