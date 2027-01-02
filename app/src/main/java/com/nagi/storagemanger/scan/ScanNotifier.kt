package com.nagi.storagemanger.scan

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.nagi.storagemanger.MainActivity
import com.nagi.storagemanger.R

class ScanNotifier(private val context: Context) {

    private var lastNotifyMs = 0L
    private val manager = NotificationManagerCompat.from(context)

    fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Storage Scan Progress",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows scan and rescan progress in the status bar"
            }
            val sysManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            sysManager.createNotificationChannel(channel)
        }
    }

    fun buildNotification(state: ScanProgress): Notification {
        val contentIntent = PendingIntent.getActivity(
            context,
            20,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val percent = if (state.totalFilesEstimate > 0) {
            ((state.scannedFiles.toFloat() / state.totalFilesEstimate) * 100f)
                .toInt()
                .coerceIn(0, 100)
        } else {
            null
        }

        val title = when {
            state.isCancelled -> "Scan cancelled"
            state.isFinished -> "Scan complete"
            percent != null -> "Scanning storage… $percent%"
            else -> "Scanning storage…"
        }

        val text = when {
            state.isFinished -> "${state.scannedFiles} files scanned"
            state.currentFolder.isNotBlank() && state.scannedFiles > 0 ->
                "${state.currentFolder} · ${state.scannedFiles} files"
            state.currentFolder.isNotBlank() -> state.currentFolder
            else -> "${state.scannedFiles} files scanned"
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(contentIntent)
            .setOnlyAlertOnce(true)
            .setOngoing(!state.isFinished && !state.isCancelled)

        if (!state.isFinished && !state.isCancelled) {
            if (state.totalFilesEstimate > 0) {
                builder.setProgress(
                    state.totalFilesEstimate,
                    state.scannedFiles.coerceIn(0, state.totalFilesEstimate),
                    false
                )
            } else {
                // Indeterminate bar while discovering total file count
                builder.setProgress(0, 0, true)
            }
        } else {
            builder.setProgress(0, 0, false)
        }

        return builder.build()
    }

    fun notifyProgress(state: ScanProgress, force: Boolean = false) {
        ScanProgressBus.update(state)

        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastNotifyMs < 250L) return
        lastNotifyMs = now

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        manager.notify(NOTIFICATION_ID, buildNotification(state))
    }

    fun cancelNotification() {
        manager.cancel(NOTIFICATION_ID)
    }

    companion object {
        const val CHANNEL_ID = "storage_scan_channel"
        const val NOTIFICATION_ID = 2001
    }
}