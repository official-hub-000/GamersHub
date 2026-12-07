package com.aistudio.gamershub.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.aistudio.gamershub.MainActivity
import com.aistudio.gamershub.data.local.ComponentManagerStorage
import com.aistudio.gamershub.data.local.PrefsStore
import com.aistudio.gamershub.data.model.ComponentCategory
import com.aistudio.gamershub.data.model.DownloadStatus
import com.aistudio.gamershub.data.model.DownloadTaskState
import com.aistudio.gamershub.data.network.HttpClients
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileInputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

class BhDownloadService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var notificationManager: NotificationManager

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        createChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) return START_NOT_STICKY
        when (intent.action) {
            ACTION_CANCEL -> {
                val taskId = intent.getStringExtra(EXTRA_TASK_ID) ?: return START_NOT_STICKY
                cancelFlags[taskId]?.set(true)
                updateTask(taskId) {
                    it.copy(status = DownloadStatus.CANCELLED, message = "Cancelled")
                }
                checkIdleStop()
            }
            ACTION_START_COMPONENT -> {
                val taskId = intent.getStringExtra(EXTRA_TASK_ID) ?: return START_NOT_STICKY
                val title = intent.getStringExtra(EXTRA_TITLE) ?: taskId
                val url = intent.getStringExtra(EXTRA_URL) ?: return START_NOT_STICKY
                val repoLabel = intent.getStringExtra(EXTRA_REPO_LABEL) ?: "Remote Repo"
                val categoryName = intent.getStringExtra(EXTRA_CATEGORY) ?: "Component"

                if (cancelFlags.containsKey(taskId)) return START_NOT_STICKY
                val cancelFlag = AtomicBoolean(false)
                cancelFlags[taskId] = cancelFlag

                upsertTask(
                    DownloadTaskState(
                        id = taskId,
                        title = title,
                        badge = categoryName,
                        progressPct = 0,
                        message = "Connecting...",
                        status = DownloadStatus.ACTIVE
                    )
                )
                startForegroundCompat(buildNotification(title, "Starting download...", 0, taskId))

                serviceScope.launch {
                    val tempFile = File(cacheDir, "dl_${taskId.hashCode()}_$title")
                    try {
                        val dlResult = HttpClients.downloadFile(
                            url = url,
                            destFile = tempFile,
                            isCancelled = { cancelFlag.get() }
                        ) { read, total, pct ->
                            val msg = if (total > 0) {
                                "${read / 1024} KB / ${total / 1024} KB"
                            } else {
                                "${read / 1024} KB downloaded"
                            }
                            updateTask(taskId) { it.copy(progressPct = pct, message = msg) }
                            notificationManager.notify(NOTIF_ID, buildNotification(title, msg, pct, taskId))
                        }
                        if (cancelFlag.get()) return@launch
                        val file = dlResult.getOrThrow()

                        updateTask(taskId) { it.copy(progressPct = 95, message = "Extracting component...") }
                        val cat = ComponentCategory.entries.firstOrNull { it.badge == categoryName }
                        val extracted = FileInputStream(file).use { fis ->
                            ComponentManagerStorage.extractArchiveToComponent(
                                ctx = this@BhDownloadService,
                                archiveInput = fis,
                                preferredName = title,
                                repoLabel = repoLabel,
                                sourceUrl = url,
                                categoryHint = cat
                            )
                        }.getOrThrow()

                        val destPath = File(ComponentManagerStorage.componentsDir(this@BhDownloadService), extracted).absolutePath
                        updateTask(taskId) {
                            it.copy(
                                progressPct = 100,
                                message = "Installed -> $extracted",
                                status = DownloadStatus.COMPLETED,
                                destinationPath = destPath
                            )
                        }
                    } catch (e: Exception) {
                        if (!cancelFlag.get()) {
                            updateTask(taskId) {
                                it.copy(
                                    status = DownloadStatus.ERROR,
                                    message = e.message ?: "Download failed"
                                )
                            }
                        }
                    } finally {
                        tempFile.delete()
                        cancelFlags.remove(taskId)
                        checkIdleStop()
                    }
                }
            }
            ACTION_START_GAME_STAGED -> {
                val taskId = intent.getStringExtra(EXTRA_TASK_ID) ?: return START_NOT_STICKY
                val title = intent.getStringExtra(EXTRA_TITLE) ?: taskId
                val storeLabel = intent.getStringExtra(EXTRA_REPO_LABEL) ?: "Store"
                val gameId = intent.getStringExtra(EXTRA_GAME_ID) ?: taskId

                if (cancelFlags.containsKey(taskId)) return START_NOT_STICKY
                val cancelFlag = AtomicBoolean(false)
                cancelFlags[taskId] = cancelFlag

                upsertTask(
                    DownloadTaskState(
                        id = taskId,
                        title = title,
                        badge = storeLabel,
                        progressPct = 0,
                        message = "Resolving store manifest...",
                        status = DownloadStatus.ACTIVE
                    )
                )
                startForegroundCompat(buildNotification(title, "Preparing install directory...", 5, taskId))

                serviceScope.launch {
                    try {
                        val storageRoot = resolvePreferredStorageRoot(this@BhDownloadService)
                        val safeName = title.replace(Regex("[^a-zA-Z0-9 \\-_]"), "").trim()
                            .ifEmpty { "${storeLabel.lowercase()}_${gameId.take(8)}" }
                        val installDir = File(File(storageRoot, storeLabel), safeName).apply { mkdirs() }
                        val manifestFile = File(installDir, "_bh_install_manifest.json")
                        manifestFile.writeText(
                            """{"game_id":"$gameId","store":"$storeLabel","title":"$title","created_at":${System.currentTimeMillis()}}"""
                        )

                        when (storeLabel) {
                            "GOG" -> PrefsStore.gogPrefs(this@BhDownloadService).edit()
                                .putString("gog_dir_$gameId", installDir.absolutePath)
                                .apply()
                            "Epic" -> PrefsStore.epicPrefs(this@BhDownloadService).edit()
                                .putString("epic_dir_$gameId", installDir.absolutePath)
                                .apply()
                            "Amazon" -> PrefsStore.amazonPrefs(this@BhDownloadService).edit()
                                .putString("amazon_dir_$gameId", installDir.absolutePath)
                                .apply()
                        }

                        PrefsStore.libraryPrefs(this@BhDownloadService).edit()
                            .putString(taskId, "$title\n$storeLabel\n${installDir.absolutePath}")
                            .apply()

                        updateTask(taskId) {
                            it.copy(
                                progressPct = 100,
                                message = "Install folder & manifest staged",
                                status = DownloadStatus.COMPLETED,
                                destinationPath = installDir.absolutePath
                            )
                        }
                    } catch (e: Exception) {
                        updateTask(taskId) {
                            it.copy(
                                status = DownloadStatus.ERROR,
                                message = e.message ?: "Staging failed"
                            )
                        }
                    } finally {
                        cancelFlags.remove(taskId)
                        checkIdleStop()
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun checkIdleStop() {
        val hasActive = _tasks.value.any { it.status == DownloadStatus.ACTIVE }
        if (!hasActive) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "GamersHub Downloads",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Component and store package downloads"
            }
            notificationManager.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(title: String, msg: String, pct: Int, taskId: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val openPi = PendingIntent.getActivity(
            this, 0, openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val cancelIntent = Intent(this, BhDownloadService::class.java).apply {
            action = ACTION_CANCEL
            putExtra(EXTRA_TASK_ID, taskId)
        }
        val cancelPi = PendingIntent.getService(
            this, taskId.hashCode(), cancelIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(msg)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setOngoing(true)
            .setProgress(100, pct, pct == 0)
            .setContentIntent(openPi)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancel", cancelPi)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "bh_downloads"
        private const val NOTIF_ID = 8800
        const val ACTION_START_COMPONENT = "bh.download.START_COMPONENT"
        const val ACTION_START_GAME_STAGED = "bh.download.START_GAME_STAGED"
        const val ACTION_CANCEL = "bh.download.CANCEL"

        const val EXTRA_TASK_ID = "task_id"
        const val EXTRA_TITLE = "title"
        const val EXTRA_URL = "url"
        const val EXTRA_REPO_LABEL = "repo_label"
        const val EXTRA_CATEGORY = "category"
        const val EXTRA_GAME_ID = "game_id"

        private val cancelFlags = ConcurrentHashMap<String, AtomicBoolean>()
        private val _tasks = MutableStateFlow<List<DownloadTaskState>>(emptyList())
        val tasks: StateFlow<List<DownloadTaskState>> = _tasks.asStateFlow()

        private fun upsertTask(task: DownloadTaskState) {
            _tasks.update { current ->
                listOf(task) + current.filterNot { it.id == task.id }
            }
        }

        private fun updateTask(id: String, transform: (DownloadTaskState) -> DownloadTaskState) {
            _tasks.update { current ->
                current.map { if (it.id == id) transform(it) else it }
            }
        }

        fun clearCompleted() {
            _tasks.update { current -> current.filter { it.status == DownloadStatus.ACTIVE } }
        }

        fun startComponentDownload(
            ctx: Context,
            name: String,
            url: String,
            repoLabel: String,
            category: String
        ) {
            val intent = Intent(ctx, BhDownloadService::class.java).apply {
                action = ACTION_START_COMPONENT
                putExtra(EXTRA_TASK_ID, "comp_${url.hashCode()}")
                putExtra(EXTRA_TITLE, name)
                putExtra(EXTRA_URL, url)
                putExtra(EXTRA_REPO_LABEL, repoLabel)
                putExtra(EXTRA_CATEGORY, category)
            }
            runCatching { ContextCompat.startForegroundService(ctx, intent) }
                .onFailure { err ->
                    upsertTask(
                        DownloadTaskState(
                            id = "comp_${url.hashCode()}",
                            title = name,
                            badge = category,
                            progressPct = 0,
                            message = err.message ?: "Unable to start download service",
                            status = DownloadStatus.ERROR
                        )
                    )
                }
        }

        fun startStoreGameStage(
            ctx: Context,
            dlKey: String,
            gameId: String,
            title: String,
            storeLabel: String
        ) {
            val intent = Intent(ctx, BhDownloadService::class.java).apply {
                action = ACTION_START_GAME_STAGED
                putExtra(EXTRA_TASK_ID, dlKey)
                putExtra(EXTRA_GAME_ID, gameId)
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_REPO_LABEL, storeLabel)
            }
            runCatching { ContextCompat.startForegroundService(ctx, intent) }
        }

        fun cancelDownload(ctx: Context, taskId: String) {
            val intent = Intent(ctx, BhDownloadService::class.java).apply {
                action = ACTION_CANCEL
                putExtra(EXTRA_TASK_ID, taskId)
            }
            ctx.startService(intent)
        }

        fun resolvePreferredStorageRoot(ctx: Context): File {
            val useSd = PrefsStore.mainPrefs(ctx).getBoolean("use_external_sd", false)
            if (useSd) {
                val externals = ctx.getExternalFilesDirs(null)
                val sd = externals.getOrNull(1)
                if (sd != null) return sd
            }
            return ctx.filesDir
        }
    }
}
