package com.nagi.storagemanger

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.util.Log
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.nagi.storagemanger.data.ScanSummary
import com.nagi.storagemanger.data.StorageScanner
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Locale

class MainActivity : ComponentActivity() {

    private lateinit var statusText: TextView
    private var hasPromptedForManageStorage = false

    private val scanner = StorageScanner()
    private var scanJob: Job? = null

    private val legacyPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            val granted = results.isNotEmpty() && results.values.all { it }
            onStorageAccessResult(granted)
        }

    private val manageStorageLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            val granted = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                    Environment.isExternalStorageManager()
            onStorageAccessResult(granted)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        statusText = TextView(this).apply {
            text = "Checking storage access..."
            textSize = 16f
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 120, 48, 48)
            addView(statusText)
        }
        setContentView(root)

        ensureStorageAccess()
    }

    private fun ensureStorageAccess() {
        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> {
                if (Environment.isExternalStorageManager()) {
                    onStorageAccessResult(true)
                } else if (!hasPromptedForManageStorage) {
                    hasPromptedForManageStorage = true
                    openManageStorageSettings()
                } else {
                    onStorageAccessResult(false)
                }
            }
            Build.VERSION.SDK_INT == Build.VERSION_CODES.Q -> {
                legacyPermissionLauncher.launch(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE))
            }
            else -> {
                legacyPermissionLauncher.launch(
                    arrayOf(
                        Manifest.permission.READ_EXTERNAL_STORAGE,
                        Manifest.permission.WRITE_EXTERNAL_STORAGE
                    )
                )
            }
        }
    }

    private fun openManageStorageSettings() {
        val appSpecificIntent = Intent(
            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
            Uri.parse("package:$packageName")
        )
        try {
            manageStorageLauncher.launch(appSpecificIntent)
        } catch (_: ActivityNotFoundException) {
            try {
                manageStorageLauncher.launch(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            } catch (_: ActivityNotFoundException) {
                onStorageAccessResult(false)
            }
        }
    }

    private fun onStorageAccessResult(granted: Boolean) {
        if (!granted) {
            scanJob?.cancel()
            statusText.text = "Storage access: DENIED\nEnable All files access in Settings to scan."
            return
        }

        scanJob?.cancel()
        statusText.text = "Storage access: GRANTED\nScanning storage..."

        scanJob = lifecycleScope.launch {
            val summary = scanner.scanExternalStorage { progress ->
                runOnUiThread {
                    statusText.text =
                        "Scanning (${progress.scannedTopLevel}/${progress.totalTopLevel}): ${progress.currentFolder}\n" +
                                "Files so far: ${progress.filesSoFar}"
                }
            }
            renderScanSummary(summary)
        }
    }

    private fun renderScanSummary(summary: ScanSummary) {
        val lines = buildString {
            appendLine("Total: ${formatBytes(summary.totalBytes)} (${summary.totalFiles} files, ${summary.durationMs} ms)")
            appendLine()
            summary.folders.take(12).forEach { folder ->
                appendLine("${folder.name} — ${formatBytes(folder.totalBytes)} (${folder.fileCount} files)")
            }
        }
        Log.d("StorageScanner", lines)
        statusText.text = lines
    }

    private fun formatBytes(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var idx = -1
        while (value >= 1024.0 && idx < units.lastIndex) {
            value /= 1024.0
            idx++
        }
        return String.format(Locale.US, "%.1f %s", value, units[idx])
    }
}