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
import android.webkit.MimeTypeMap
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.lifecycle.ViewModelProvider
import com.nagi.storagemanger.scan.ScanNotifier
import com.nagi.storagemanger.scan.ScanProgress
import com.nagi.storagemanger.ui.DeleteConfirmDialog
import com.nagi.storagemanger.ui.FileInfoDialog
import com.nagi.storagemanger.ui.StorageManagerScreen
import com.nagi.storagemanger.ui.StorageViewModel
import com.nagi.storagemanger.ui.theme.StorageMangerTheme
import java.io.File
import java.util.Locale

class MainActivity : ComponentActivity() {

    private val viewModel by lazy {
        ViewModelProvider(this)[StorageViewModel::class.java]
    }
    private val scanNotifier by lazy { ScanNotifier(this) }
    private var hasPromptedForManageStorage = false

    private val legacyPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            val granted = results.isNotEmpty() && results.values.all { it }
            viewModel.onStorageAccessResult(granted)
        }

    private val manageStorageLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            viewModel.onStorageAccessResult(hasStoragePermission())
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        scanNotifier.ensureChannel()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 100)
        }

        viewModel.onStorageAccessResult(hasStoragePermission())

        setContent {
            StorageMangerTheme {
                val rescan = { viewModel.startScan(::ensureStorageAccess) }
                var wasScanning by remember { mutableStateOf(false) }

                LaunchedEffect(
                    viewModel.isScanning,
                    viewModel.progress,
                    viewModel.statusMessage
                ) {
                    val current: Float = extractProgressFraction(viewModel.progress)

                    if (viewModel.isScanning) {
                        wasScanning = true
                    }

                    val statusLower = viewModel.statusMessage.lowercase(Locale.US)
                    val isCancelled = !viewModel.isScanning && "cancel" in statusLower
                    val isFinished = !viewModel.isScanning && !isCancelled && (
                            wasScanning ||
                                    current > 0f ||
                                    "complete" in statusLower ||
                                    "done" in statusLower ||
                                    "finished" in statusLower
                            )

                    if (!viewModel.isScanning && !isFinished && !isCancelled) {
                        return@LaunchedEffect
                    }

                    val totalEstimate = 1000
                    val scannedEstimate = if (isFinished && current == 0f) {
                        totalEstimate
                    } else {
                        (current * totalEstimate).toInt().coerceIn(0, totalEstimate)
                    }

                    scanNotifier.notifyProgress(
                        state = ScanProgress(
                            isScanning = viewModel.isScanning,
                            currentFolder = viewModel.statusMessage.ifBlank {
                                if (isFinished) "Scan complete" else "Scanning"
                            },
                            scannedFiles = scannedEstimate,
                            totalFilesEstimate = if (viewModel.isScanning && current <= 0f) 0 else totalEstimate,
                            bytesScanned = 0L,
                            isFinished = isFinished,
                            isCancelled = isCancelled
                        ),
                        force = true
                    )

                    if (isFinished || isCancelled) {
                        wasScanning = false
                    }
                }

                BackHandler(enabled = viewModel.selectionMode || viewModel.canNavigateUp) {
                    viewModel.onBackPressed()
                }

                Surface(modifier = Modifier.fillMaxSize()) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        DeveloperWatermark(modifier = Modifier.statusBarsPadding())
                        Box(modifier = Modifier.weight(1f)) {
                            StorageManagerScreen(
                                hasPermission = viewModel.hasPermission,
                                isScanning = viewModel.isScanning,
                                statusMessage = viewModel.statusMessage,
                                progress = viewModel.progress,
                                summary = viewModel.summary,
                                currentPath = viewModel.currentPath,
                                canNavigateUp = viewModel.canNavigateUp,
                                viewMode = viewModel.viewMode,
                                selectedExtension = viewModel.selectedExtension,
                                searchQuery = viewModel.searchQuery,
                                sortOption = viewModel.sortOption,
                                sortDescending = viewModel.sortDescending,
                                selectionMode = viewModel.selectionMode,
                                selectedPaths = viewModel.selectedPaths,
                                onViewModeChange = viewModel::onViewModeChange,
                                onExtensionClick = viewModel::onExtensionClick,
                                onSearchQueryChange = viewModel::onSearchQueryChange,
                                onSortOptionChange = viewModel::onSortOptionChange,
                                onToggleSortDirection = viewModel::onToggleSortDirection,
                                onExitSelectionMode = viewModel::clearSelection,
                                onEntryLongPress = viewModel::onEntryLongPress,
                                onToggleEntrySelection = viewModel::onToggleEntrySelection,
                                onToggleSelectAll = viewModel::onToggleSelectAll,
                                onRequestBatchMove = {
                                    if (viewModel.selectedPaths.isNotEmpty()) viewModel.confirmBatchMove = true
                                },
                                onRequestBatchDelete = {
                                    if (viewModel.selectedPaths.isNotEmpty()) viewModel.confirmBatchDelete = true
                                },
                                onRequestExport = { viewModel.showExportFormatDialog = true },
                                onNavigateUp = viewModel::navigateUp,
                                onScanClick = rescan,
                                onCancel = {
                                    viewModel.cancelScan()
                                    scanNotifier.cancelNotification()
                                    wasScanning = false
                                },
                                onOpenSettings = ::openManageStorageSettings,
                                onEntryClick = { entry ->
                                    if (entry.isDirectory) {
                                        viewModel.openDirectory(File(entry.path))
                                    } else {
                                        viewModel.inspectedFile = entry
                                    }
                                },
                                onDeleteClick = { entry ->
                                    viewModel.pendingDeleteEntry = entry
                                }
                            )
                        }
                    }
                }

                if (viewModel.showExportFormatDialog) {
                    AlertDialog(
                        onDismissRequest = { viewModel.showExportFormatDialog = false },
                        title = { Text("Export scan report") },
                        text = { Text("Choose a format to save under Download/StorageManagerReports.") },
                        confirmButton = {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(
                                    onClick = {
                                        viewModel.showExportFormatDialog = false
                                        viewModel.exportReport(asJson = false)
                                    }
                                ) {
                                    Text("CSV")
                                }
                                TextButton(
                                    onClick = {
                                        viewModel.showExportFormatDialog = false
                                        viewModel.exportReport(asJson = true)
                                    }
                                ) {
                                    Text("JSON")
                                }
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { viewModel.showExportFormatDialog = false }) {
                                Text("Cancel")
                            }
                        }
                    )
                }

                viewModel.lastExportedFile?.let { file ->
                    AlertDialog(
                        onDismissRequest = { viewModel.lastExportedFile = null },
                        title = { Text("Report exported") },
                        text = { Text("Saved ${file.name} to Download/StorageManagerReports.") },
                        confirmButton = {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(
                                    onClick = {
                                        viewModel.lastExportedFile = null
                                        openFileExternally(file)
                                    }
                                ) { Text("Open") }
                                TextButton(
                                    onClick = {
                                        viewModel.lastExportedFile = null
                                        shareFileExternally(file)
                                    }
                                ) { Text("Share") }
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { viewModel.lastExportedFile = null }) { Text("Close") }
                        }
                    )
                }

                if (viewModel.confirmBatchMove) {
                    val count = viewModel.selectedPaths.size
                    AlertDialog(
                        onDismissRequest = { viewModel.confirmBatchMove = false },
                        title = { Text("Move $count selected to SD?") },
                        text = {
                            Text(
                                "Copies $count selected items to the SD card preserving folder structure, " +
                                        "with _ext added to the target folder name before deleting from internal storage."
                            )
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    viewModel.confirmBatchMove = false
                                    viewModel.moveBatchToSdCard(viewModel.selectedPaths.toList())
                                }
                            ) {
                                Text("Move")
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { viewModel.confirmBatchMove = false }) {
                                Text("Cancel")
                            }
                        }
                    )
                }

                viewModel.lastMoveResult?.let { result ->
                    AlertDialog(
                        onDismissRequest = {
                            viewModel.lastMoveResult = null
                            rescan()
                        },
                        title = {
                            Text(if (result.failedCount == 0) "SD move complete" else "SD move finished with errors")
                        },
                        text = {
                            val summaryText = "Moved ${result.movedCount} items" +
                                    if (result.failedCount > 0) ", ${result.failedCount} failed." else "."
                            val details = result.failedItems.take(8)
                                .joinToString("\n") { "• ${File(it.path).name}: ${it.reason}" }
                            Text(if (details.isNotEmpty()) "$summaryText\n\n$details" else summaryText)
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    viewModel.lastMoveResult = null
                                    rescan()
                                }
                            ) { Text("OK") }
                        }
                    )
                }

                viewModel.pendingDeleteEntry?.let { entry ->
                    DeleteConfirmDialog(
                        entry = entry,
                        onDismiss = { viewModel.pendingDeleteEntry = null },
                        onConfirm = {
                            viewModel.pendingDeleteEntry = null
                            viewModel.deleteEntry(entry, rescan)
                        }
                    )
                }

                if (viewModel.confirmBatchDelete) {
                    val count = viewModel.selectedPaths.size
                    AlertDialog(
                        onDismissRequest = { viewModel.confirmBatchDelete = false },
                        title = { Text("Delete $count selected?") },
                        text = {
                            Text("This will permanently delete $count selected items and any subfolders inside them.")
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    viewModel.confirmBatchDelete = false
                                    viewModel.deleteBatch(viewModel.selectedPaths.toList(), rescan)
                                }
                            ) {
                                Text("Delete", color = MaterialTheme.colorScheme.error)
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { viewModel.confirmBatchDelete = false }) {
                                Text("Cancel")
                            }
                        }
                    )
                }

                viewModel.inspectedFile?.let { fileEntry ->
                    FileInfoDialog(
                        entry = fileEntry,
                        onDismiss = { viewModel.inspectedFile = null },
                        onOpen = {
                            viewModel.inspectedFile = null
                            openFileExternally(File(fileEntry.path))
                        },
                        onShare = {
                            viewModel.inspectedFile = null
                            shareFileExternally(File(fileEntry.path))
                        },
                        onDelete = {
                            viewModel.inspectedFile = null
                            viewModel.pendingDeleteEntry = fileEntry
                        }
                    )
                }
            }
        }

        ensureStorageAccess()
    }

    private fun extractProgressFraction(value: Any?): Float {
        val raw = when (value) {
            null -> 0f
            is Float -> value
            is Double -> value.toFloat()
            is Int -> value.toFloat()
            is Long -> value.toFloat()
            is Number -> value.toFloat()
            is ScanProgress -> {
                if (value.totalFilesEstimate > 0) {
                    value.scannedFiles.toFloat() / value.totalFilesEstimate
                } else {
                    0f
                }
            }
            else -> 0f
        }
        if (raw.isNaN() || raw.isInfinite()) return 0f
        return if (raw < 0f) 0f else if (raw > 1f) 1f else raw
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
                    viewModel.onStorageAccessResult(true)
                } else if (!hasPromptedForManageStorage) {
                    hasPromptedForManageStorage = true
                    openManageStorageSettings()
                } else {
                    viewModel.onStorageAccessResult(false)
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
                "package:$packageName".toUri()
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
            viewModel.setStatus("Unable to open Settings automatically.")
        }
    }

    private fun guessMimeType(file: File): String {
        val ext = file.extension.lowercase(Locale.US)
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
    }

    private fun contentUriFor(file: File): Uri? {
        return try {
            FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        } catch (e: Exception) {
            Log.e("StorageManager", "FileProvider URI failed", e)
            viewModel.setStatus("Share/Open requires FileProvider config in AndroidManifest.")
            null
        }
    }

    private fun openFileExternally(file: File) {
        if (!file.exists()) {
            viewModel.setStatus("File no longer exists.")
            return
        }
        val uri = contentUriFor(file) ?: return
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, guessMimeType(file))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            viewModel.setStatus("No app found to open ${file.name}.")
        }
    }

    private fun shareFileExternally(file: File) {
        if (!file.exists()) {
            viewModel.setStatus("File no longer exists.")
            return
        }
        val uri = contentUriFor(file) ?: return
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = guessMimeType(file)
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(Intent.createChooser(shareIntent, "Share ${file.name}"))
        } catch (_: ActivityNotFoundException) {
            viewModel.setStatus("Unable to share ${file.name}.")
        }
    }
}

@Composable
private fun DeveloperWatermark(modifier: Modifier = Modifier) {
    Text(
        text = "Built by Nagi",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        textAlign = TextAlign.Center
    )
}