package com.nagi.storagemanger.ui

import android.app.Application
import android.os.Environment
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.nagi.storagemanger.data.FolderSize
import com.nagi.storagemanger.data.MoveResult
import com.nagi.storagemanger.data.ReportExporter
import com.nagi.storagemanger.data.ScanProgress
import com.nagi.storagemanger.data.ScanSummary
import com.nagi.storagemanger.data.StorageScanner
import com.nagi.storagemanger.service.SdMoveService
import com.nagi.storagemanger.service.SdMoveState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class StorageViewModel(application: Application) : AndroidViewModel(application) {

    private val scanner = StorageScanner()
    private val exporter = ReportExporter()
    private var scanJob: Job? = null

    var hasPermission by mutableStateOf(false)
        private set
    var isScanning by mutableStateOf(false)
        private set
    var statusMessage by mutableStateOf("Checking storage access...")
        private set
    var progress by mutableStateOf<ScanProgress?>(null)
        private set
    var summary by mutableStateOf<ScanSummary?>(null)
        private set

    var viewMode by mutableStateOf(ViewMode.EXTENSIONS)
        private set
    var selectedExtension by mutableStateOf<String?>(null)
        private set
    var searchQuery by mutableStateOf("")
        private set
    var sortOption by mutableStateOf(SortOption.SIZE)
        private set
    var sortDescending by mutableStateOf(true)
        private set

    var selectionMode by mutableStateOf(false)
        private set
    val selectedPaths = mutableStateListOf<String>()

    var showExportFormatDialog by mutableStateOf(false)
    var lastExportedFile by mutableStateOf<File?>(null)
    var lastMoveResult by mutableStateOf<MoveResult?>(null)
    var pendingDeleteEntry by mutableStateOf<FolderSize?>(null)
    var confirmBatchDelete by mutableStateOf(false)
    var confirmBatchMove by mutableStateOf(false)
    var inspectedFile by mutableStateOf<FolderSize?>(null)

    val dirStack = mutableStateListOf<File>()

    val rootPath: String
        get() = Environment.getExternalStorageDirectory().absolutePath

    val currentPath: String
        get() = dirStack.lastOrNull()?.absolutePath ?: rootPath

    val canNavigateUp: Boolean
        get() = when (viewMode) {
            ViewMode.EXTENSIONS -> selectedExtension != null
            ViewMode.FOLDERS -> dirStack.size > 1
            ViewMode.LARGEST -> false
        }

    init {
        viewModelScope.launch {
            SdMoveState.lastResult.collect { result ->
                if (result != null) {
                    lastMoveResult = result
                    statusMessage = if (result.sdRootName == null) {
                        "No writable SD card detected."
                    } else if (result.failedCount == 0) {
                        "Moved ${result.movedCount} items to${result.sdRootName} (*_ext)"
                    } else {
                        "Moved ${result.movedCount} items,${result.failedCount} failed"
                    }
                    SdMoveState.clearResult()
                }
            }
        }
    }

    fun onStorageAccessResult(granted: Boolean) {
        hasPermission = granted
        if (!granted) {
            scanJob?.cancel()
            isScanning = false
            progress = null
            statusMessage = "Storage access DENIED. Tap Settings to grant All files access."
            return
        }

        val root = Environment.getExternalStorageDirectory()
        if (dirStack.isEmpty()) {
            dirStack.add(root)
        }
        if (summary == null && !isScanning) {
            statusMessage = "Ready. Tap Scan to inspect storage."
        }
    }

    fun setStatus(message: String) {
        statusMessage = message
    }

    fun clearSelection() {
        selectionMode = false
        selectedPaths.clear()
    }

    fun onBackPressed() {
        if (selectionMode) {
            clearSelection()
        } else {
            navigateUp()
        }
    }

    fun onViewModeChange(mode: ViewMode) {
        clearSelection()
        viewMode = mode
        selectedExtension = null
        searchQuery = ""
    }

    fun onExtensionClick(ext: String) {
        clearSelection()
        selectedExtension = ext
        searchQuery = ""
    }

    fun onSearchQueryChange(query: String) {
        searchQuery = query
    }

    fun onSortOptionChange(selected: SortOption) {
        if (selected == sortOption) {
            sortDescending = !sortDescending
        } else {
            sortOption = selected
            sortDescending = selected != SortOption.NAME
        }
    }

    fun onToggleSortDirection() {
        sortDescending = !sortDescending
    }

    fun onEntryLongPress(entry: FolderSize) {
        selectionMode = true
        if (!selectedPaths.contains(entry.path)) {
            selectedPaths.add(entry.path)
        }
    }

    fun onToggleEntrySelection(entry: FolderSize) {
        if (selectedPaths.contains(entry.path)) {
            selectedPaths.remove(entry.path)
            if (selectedPaths.isEmpty()) selectionMode = false
        } else {
            selectedPaths.add(entry.path)
        }
    }

    fun onToggleSelectAll(visiblePaths: List<String>) {
        val allVisibleSelected = visiblePaths.isNotEmpty() &&
                visiblePaths.all { selectedPaths.contains(it) }
        if (allVisibleSelected) {
            selectedPaths.removeAll(visiblePaths.toSet())
            if (selectedPaths.isEmpty()) selectionMode = false
        } else {
            for (path in visiblePaths) {
                if (!selectedPaths.contains(path)) {
                    selectedPaths.add(path)
                }
            }
        }
    }

    fun startScan(onMissingPermission: () -> Unit) {
        if (!hasPermission) {
            onMissingPermission()
            return
        }
        val target = dirStack.lastOrNull() ?: Environment.getExternalStorageDirectory().also {
            dirStack.clear()
            dirStack.add(it)
        }
        scanDirectory(target)
    }

    fun openDirectory(dir: File) {
        clearSelection()
        searchQuery = ""
        dirStack.add(dir)
        scanDirectory(dir)
    }

    fun navigateUp() {
        clearSelection()
        if (viewMode == ViewMode.EXTENSIONS && selectedExtension != null) {
            searchQuery = ""
            selectedExtension = null
            return
        }
        if (dirStack.size > 1) {
            searchQuery = ""
            dirStack.removeAt(dirStack.lastIndex)
            scanDirectory(dirStack.last())
        }
    }

    fun cancelScan() {
        scanJob?.cancel()
    }

    fun deleteEntry(entry: FolderSize, onDoneRescan: () -> Unit) {
        viewModelScope.launch {
            val deleted = withContext(Dispatchers.IO) {
                val target = File(entry.path)
                if (!target.exists()) return@withContext false
                if (target.isDirectory) target.deleteRecursively() else target.delete()
            }

            if (deleted) {
                selectedPaths.remove(entry.path)
                if (selectedPaths.isEmpty()) selectionMode = false
                statusMessage = "Deleted ${entry.name}"
                onDoneRescan()
            } else {
                statusMessage = "Failed to delete ${entry.name}"
            }
        }
    }

    fun deleteBatch(paths: List<String>, onDoneRescan: () -> Unit) {
        viewModelScope.launch {
            val (okCount, failCount) = withContext(Dispatchers.IO) {
                var ok = 0
                var fail = 0
                for (path in paths) {
                    val target = File(path)
                    val deleted = if (!target.exists()) {
                        false
                    } else if (target.isDirectory) {
                        target.deleteRecursively()
                    } else {
                        target.delete()
                    }
                    if (deleted) ok++ else fail++
                }
                ok to fail
            }

            clearSelection()
            statusMessage = if (failCount == 0) {
                "Deleted $okCount items"
            } else {
                "Deleted $okCount items ($failCount failed)"
            }
            onDoneRescan()
        }
    }

    fun moveBatchToSdCard(paths: List<String>) {
        if (paths.isEmpty()) return
        clearSelection()
        statusMessage = "Moving ${paths.size} items to SD card (see notification)..."
        SdMoveService.start(getApplication(), paths, rootPath)
    }

    fun exportReport(asJson: Boolean) {
        val currentSummary = summary ?: run {
            statusMessage = "Run a scan before exporting."
            return
        }
        viewModelScope.launch {
            val exportedFile = exporter.export(currentSummary, asJson)
            lastExportedFile = exportedFile
            statusMessage = "Exported ${exportedFile.name} to Download/StorageManagerReports"
        }
    }

    private fun scanDirectory(targetDir: File) {
        scanJob?.cancel()
        clearSelection()
        isScanning = true
        progress = null
        statusMessage = "Scanning ${targetDir.name.ifEmpty { "/" }}..."

        scanJob = viewModelScope.launch {
            try {
                val result = scanner.scanDirectory(targetDir) { scanProgress ->
                    if (scanJob?.isActive == true) {
                        progress = scanProgress
                        val folder = scanProgress.currentFolder.ifBlank { targetDir.name.ifEmpty { "/" } }
                        statusMessage = "Scanning $folder..."
                    }
                }
                summary = result
                if (selectedExtension != null &&
                    result.extensionGroups.none { it.extension == selectedExtension }
                ) {
                    selectedExtension = null
                }
                statusMessage = "Scan complete (${result.totalFiles} files, ${result.durationMs} ms)"
                Log.d(
                    "StorageScanner",
                    "${result.rootPath}: ${formatBytes(result.totalBytes)} (${result.totalFiles} files)"
                )
            } catch (_: CancellationException) {
                statusMessage = "Scan cancelled. Tap Scan to run again."
            } catch (e: Exception) {
                Log.e("StorageScanner", "Scan failed", e)
                statusMessage = "Scan failed: ${e.message ?: "unknown error"}"
            } finally {
                isScanning = false
            }
        }
    }

    override fun onCleared() {
        scanJob?.cancel()
        super.onCleared()
    }
}