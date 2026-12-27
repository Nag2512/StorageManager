package com.nagi.storagemanger.service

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
import com.nagi.storagemanger.MainActivity
import com.nagi.storagemanger.data.MoveProgress
import com.nagi.storagemanger.data.MoveResult
import com.nagi.storagemanger.data.SdCardMover
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

object SdMoveState {
    private val _isMoving = MutableStateFlow(false)
    val isMoving: StateFlow<Boolean> = _isMoving.asStateFlow()

    private val _progress = MutableStateFlow<MoveProgress?>(null)
    val progress: StateFlow<MoveProgress?> = _progress.asStateFlow()

    private val _lastResult = MutableStateFlow<MoveResult?>(null)
    val lastResult: StateFlow<MoveResult?> = _lastResult.asStateFlow()

    internal fun setMoving(moving: Boolean) {
        _isMoving.value = moving
        if (!moving) _progress.value = null
    }

    internal fun setProgress(progress: MoveProgress) {
        _progress.value = progress
    }

    internal fun setResult(result: MoveResult) {
        _lastResult.value = result
    }

    fun clearResult() {
        _lastResult.value = null
    }
}

class SdMoveService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val paths = intent?.getStringArrayListExtra(EXTRA_PATHS) ?: run {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val baseRoot = intent.getStringExtra(EXTRA_BASE_ROOT).orEmpty()

        ensureChannel()
        val initialNotif = buildProgressNotification(0, paths.size, "Preparing...")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIF_ID_PROGRESS,
                initialNotif,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIF_ID_PROGRESS, initialNotif)
        }

        SdMoveState.setMoving(true)

        serviceScope.launch {
            val mover = SdCardMover(applicationContext)
            var lastUpdateMs = 0L
            val result = mover.moveBatchToSdCard(paths, baseRoot) { prog ->
                SdMoveState.setProgress(prog)
                val now = System.currentTimeMillis()
                if (now - lastUpdateMs >= 150L || prog.currentIndex == prog.totalCount) {
                    lastUpdateMs = now
                    val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
                    nm.notify(
                        NOTIF_ID_PROGRESS,
                        buildProgressNotification(prog.currentIndex, prog.totalCount, prog.currentName)
                    )
                }
            }

            SdMoveState.setResult(result)
            SdMoveState.setMoving(false)
            showCompletionNotification(result)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
            stopSelf(startId)
        }

        return START_NOT_STICKY
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                "SD Card Transfers",
                NotificationManager.IMPORTANCE_LOW
            )
            nm.createNotificationChannel(channel)
        }
    }

    private fun contentIntent(): PendingIntent {
        val openApp = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            this,
            0,
            openApp,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildProgressNotification(current: Int, total: Int, fileName: String) =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("Moving to SD ($current/$total)")
            .setContentText(fileName)
            .setProgress(total.coerceAtLeast(1), current.coerceAtLeast(0), total == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(contentIntent())
            .build()

    private fun showCompletionNotification(result: MoveResult) {
        val title = if (result.failedCount == 0) {
            "SD move complete"
        } else {
            "SD move finished with errors"
        }
        val body = if (result.sdRootName == null) {
            "No writable SD card detected."
        } else {
            "Moved ${result.movedCount} items" +
                    if (result.failedCount > 0) ", ${result.failedCount} failed" else ""
        }
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle(title)
            .setContentText(body)
            .setAutoCancel(true)
            .setContentIntent(contentIntent())
            .build()

        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ID_DONE, notif)
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "sd_move_channel"
        private const val NOTIF_ID_PROGRESS = 1001
        private const val NOTIF_ID_DONE = 1002
        private const val EXTRA_PATHS = "extra_paths"
        private const val EXTRA_BASE_ROOT = "extra_base_root"

        fun start(context: Context, paths: List<String>, baseRootPath: String) {
            val intent = Intent(context, SdMoveService::class.java).apply {
                putStringArrayListExtra(EXTRA_PATHS, ArrayList(paths))
                putExtra(EXTRA_BASE_ROOT, baseRootPath)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }
}