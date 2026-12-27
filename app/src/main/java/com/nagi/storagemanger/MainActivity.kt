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
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.nagi.storagemanger.data.ScanSummary
import com.nagi.storagemanger.data.StorageScanner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Locale

class MainActivity : ComponentActivity() {

    private lateinit var statusText: TextView
    private lateinit var rescanButton: Button
    private lateinit var cancelButton: Button
    private lateinit var settingsButton: Button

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
            val granted = hasStoragePermission()
            onStorageAccessResult(granted)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        statusText = TextView(this).apply {
            text = "Checking storage access..."
            textSize = 15f
        }

        rescanButton = Button(this).apply {
            text = "Rescan"
            setOnClickListener { startScanIfPermitted() }
        }

        cancelButton = Button(this).apply {
            text = "Cancel"
            isEnabled = false
            setOnClickListener { cancelScan() }
        }

        settingsButton = Button(this).apply {
            text = "Open Settings"
            setOnClickListener { openManageStorageSettings() }
        }

        val buttonRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(rescanButton)
            addView(cancelButton)
        }

        val scrollView = ScrollView(this).apply {
            addView(statusText)
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 120, 48, 48)
            addView(buttonRow)
            addView(settingsButton)
            addView(scrollView)
        }
        setContentView(root)

        ensureStorageAccess()
    }

    override fun onDestroy() {
        scanJob?.cancel()
        super.onDestroy()
    }

    private fun hasStoragePermission(): Boolean {
        return when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> Environment.isExternalStorageManager()
            Build.VERSION.SDK_INT == Build.VERSION_CODES.Q ->
                checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) ==
                        android.content.pm.PackageManager.PERMISSION_GRANTED
            else -> {
                val readOk = checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) ==
                        android.content.pm.PackageManager.PERMISSION_GRANTED
                val writeOk = checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
                        android.content.pm.PackageManager.PERMISSION_GRANTED
                readOk && writeOk
            }
        }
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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val appSpecificIntent = Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:$packageName")
            )
            try {
                manageStorageLauncher.launch(appSpecificIntent)
                return
            } catch (_: ActivityNotFoundException) {
                // Fall through to generic all-files settings
            }
        }

        val fallbackIntent = Intent(Settings.ACTION_SETTINGS)
        try {
            startActivity(fallbackIntent)
        } catch (_: ActivityNotFoundException) {
            statusText.text = "Unable to open Settings automatically."
        }
    }

    private fun onStorageAccessResult(granted: Boolean) {
        if (!granted) {
            scanJob?.cancel()
            setRunningState(isScanning = false)
            settingsButton.visibility = android.view.View.VISIBLE
            statusText.text = "Storage access: DENIED\nTap Open Settings to grant All files access."
            return
        }

        settingsButton.visibility = android.view.View.GONE
        startScan()
    }

    private fun startScanIfPermitted() {
        if (hasStoragePermission()) {
            settingsButton.visibility = android.view.View.GONE
            startScan()
        } else {
            ensureStorageAccess()
        }
    }

    private fun startScan() {
        scanJob?.cancel()
        setRunningState(isScanning = true)
        statusText.text = "Storage access: GRANTED\nScanning storage..."

        scanJob = lifecycleScope.launch {
            try {
                val summary = scanner.scanExternalStorage { progress ->
                    runOnUiThread {
                        if (scanJob?.isActive == true) {
                            statusText.text =
                                "Scanning (${progress.scannedTopLevel}/${progress.totalTopLevel}): ${progress.currentFolder}\n" +
                                        "Files so far: ${progress.filesSoFar}"
                        }
                    }
                }
                renderScanSummary(summary)
            } catch (_: CancellationException) {
                statusText.text = "Scan cancelled. Tap Rescan to run again."
            } catch (e: Exception) {
                Log.e("StorageScanner", "Scan failed", e)
                statusText.text = "Scan failed: ${e.message ?: "unknown error"}\nTap Rescan to retry."
            } finally {
                setRunningState(isScanning = false)
            }
        }
    }

    private fun cancelScan() {
        scanJob?.cancel()
    }

    private fun setRunningState(isScanning: Boolean) {
        rescanButton.isEnabled = !isScanning
        cancelButton.isEnabled = isScanning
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