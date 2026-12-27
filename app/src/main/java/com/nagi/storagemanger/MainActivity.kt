package com.nagi.storagemanger

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.nagi.storagemanger.data.FolderSize
import com.nagi.storagemanger.data.ScanProgress
import com.nagi.storagemanger.data.ScanSummary
import com.nagi.storagemanger.data.StorageScanner
import com.nagi.storagemanger.ui.theme.StorageMangerTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

class MainActivity : ComponentActivity() {

    private val scanner = StorageScanner()
    private var scanJob: Job? = null

    private var hasPromptedForManageStorage = false
    private var hasPermission by mutableStateOf(false)
    private var isScanning by mutableStateOf(false)
    private var statusMessage by mutableStateOf("Checking storage access...")
    private var progress by mutableStateOf<ScanProgress?>(null)
    private var summary by mutableStateOf<ScanSummary?>(null)

    private val dirStack = mutableStateListOf<File>()

    private val legacyPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            val granted = results.isNotEmpty() && results.values.all { it }
            onStorageAccessResult(granted)
        }

    private val manageStorageLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            onStorageAccessResult(hasStoragePermission())
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        hasPermission = hasStoragePermission()

        setContent {
            StorageMangerTheme {
                val currentDir = dirStack.lastOrNull()
                val canNavigateUp = dirStack.size > 1

                BackHandler(enabled = canNavigateUp) {
                    navigateUp()
                }

                StorageManagerScreen(
                    hasPermission = hasPermission,
                    isScanning = isScanning,
                    statusMessage = statusMessage,
                    progress = progress,
                    summary = summary,
                    currentPath = currentDir?.absolutePath ?: Environment.getExternalStorageDirectory().absolutePath,
                    canNavigateUp = canNavigateUp,
                    onNavigateUp = { navigateUp() },
                    onRescan = { startScanIfPermitted() },
                    onCancel = { cancelScan() },
                    onOpenSettings = { openManageStorageSettings() },
                    onEntryClick = { entry ->
                        if (entry.isDirectory) {
                            openDirectory(File(entry.path))
                        }
                    }
                )
            }
        }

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
                        PackageManager.PERMISSION_GRANTED
            else -> {
                val readOk = checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) ==
                        PackageManager.PERMISSION_GRANTED
                val writeOk = checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
                        PackageManager.PERMISSION_GRANTED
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
                // Fall through to generic settings
            }
        }

        try {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            statusMessage = "Unable to open Settings automatically."
        }
    }

    private fun onStorageAccessResult(granted: Boolean) {
        hasPermission = granted
        if (!granted) {
            scanJob?.cancel()
            isScanning = false
            progress = null
            statusMessage = "Storage access DENIED. Tap Open Settings to grant All files access."
            return
        }

        val root = Environment.getExternalStorageDirectory()
        if (dirStack.isEmpty()) {
            dirStack.add(root)
        }
        startScan(dirStack.last())
    }

    private fun startScanIfPermitted() {
        if (hasStoragePermission()) {
            hasPermission = true
            val target = dirStack.lastOrNull() ?: Environment.getExternalStorageDirectory().also {
                dirStack.clear()
                dirStack.add(it)
            }
            startScan(target)
        } else {
            hasPermission = false
            ensureStorageAccess()
        }
    }

    private fun openDirectory(dir: File) {
        dirStack.add(dir)
        startScan(dir)
    }

    private fun navigateUp() {
        if (dirStack.size > 1) {
            dirStack.removeAt(dirStack.lastIndex)
            startScan(dirStack.last())
        }
    }

    private fun startScan(targetDir: File) {
        scanJob?.cancel()
        isScanning = true
        progress = null
        statusMessage = "Scanning ${targetDir.name.ifEmpty { "/" }}..."

        scanJob = lifecycleScope.launch {
            try {
                val result = scanner.scanDirectory(targetDir) { scanProgress ->
                    if (scanJob?.isActive == true) {
                        progress = scanProgress
                    }
                }
                summary = result
                statusMessage = "Scan complete (${result.durationMs} ms)"
                Log.d(
                    "StorageScanner",
                    "${result.rootPath}: ${formatBytes(result.totalBytes)} (${result.totalFiles} files)"
                )
            } catch (_: CancellationException) {
                statusMessage = "Scan cancelled. Tap Rescan to run again."
            } catch (e: Exception) {
                Log.e("StorageScanner", "Scan failed", e)
                statusMessage = "Scan failed: ${e.message ?: "unknown error"}"
            } finally {
                isScanning = false
                progress = null
            }
        }
    }

    private fun cancelScan() {
        scanJob?.cancel()
    }
}

@Composable
private fun StorageManagerScreen(
    hasPermission: Boolean,
    isScanning: Boolean,
    statusMessage: String,
    progress: ScanProgress?,
    summary: ScanSummary?,
    currentPath: String,
    canNavigateUp: Boolean,
    onNavigateUp: () -> Unit,
    onRescan: () -> Unit,
    onCancel: () -> Unit,
    onOpenSettings: () -> Unit,
    onEntryClick: (FolderSize) -> Unit
) {
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            Surface(tonalElevation = 2.dp) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 36.dp, bottom = 8.dp, start = 8.dp, end = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (canNavigateUp) {
                        IconButton(onClick = onNavigateUp) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back"
                            )
                        }
                    } else {
                        Spacer(modifier = Modifier.size(12.dp))
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "StorageManager",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = currentPath,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SummaryCard(
                summary = summary,
                statusMessage = statusMessage,
                isScanning = isScanning,
                progress = progress
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onRescan,
                    enabled = !isScanning,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Rescan")
                }
                OutlinedButton(
                    onClick = onCancel,
                    enabled = isScanning,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Cancel")
                }
                if (!hasPermission) {
                    OutlinedButton(onClick = onOpenSettings) {
                        Text("Settings")
                    }
                }
            }

            val entries = summary?.folders.orEmpty()
            if (entries.isEmpty()) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                ) {
                    Text(
                        text = if (isScanning) "Scanning entries..." else "No files or folders found here.",
                        modifier = Modifier.padding(16.dp),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 16.dp)
                ) {
                    items(entries, key = { it.path }) { entry ->
                        EntryRow(
                            entry = entry,
                            totalBytes = summary?.totalBytes ?: 0L,
                            onClick = { onEntryClick(entry) }
                        )
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}

@Composable
private fun SummaryCard(
    summary: ScanSummary?,
    statusMessage: String,
    isScanning: Boolean,
    progress: ScanProgress?
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = summary?.let { formatBytes(it.totalBytes) } ?: "--",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = summary?.let { "${it.totalFiles} files • ${it.durationMs} ms" } ?: statusMessage,
                style = MaterialTheme.typography.bodyMedium
            )
            if (isScanning) {
                val fraction = progress?.let {
                    if (it.totalTopLevel > 0) it.scannedTopLevel.toFloat() / it.totalTopLevel else null
                }
                if (fraction != null) {
                    LinearProgressIndicator(
                        progress = { fraction.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                progress?.let {
                    Text(
                        text = "${it.currentFolder} (${it.filesSoFar} files)",
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun EntryRow(
    entry: FolderSize,
    totalBytes: Long,
    onClick: () -> Unit
) {
    val sharePercent = if (totalBytes > 0L) {
        (entry.totalBytes.toDouble() / totalBytes.toDouble()) * 100.0
    } else {
        0.0
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = entry.isDirectory, onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            imageVector = if (entry.isDirectory) Icons.Default.Folder else Icons.Default.Description,
            contentDescription = null,
            tint = if (entry.isDirectory) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = if (entry.isDirectory) {
                    "${entry.fileCount} files • ${String.format(Locale.US, "%.1f%%", sharePercent)}"
                } else {
                    "File • ${String.format(Locale.US, "%.1f%%", sharePercent)}"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text(
            text = formatBytes(entry.totalBytes),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold
        )
        if (entry.isDirectory) {
            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = "Open folder",
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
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