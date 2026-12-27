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
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.nagi.storagemanger.data.ExtensionGroup
import com.nagi.storagemanger.data.FolderSize
import com.nagi.storagemanger.data.ScanProgress
import com.nagi.storagemanger.data.ScanSummary
import com.nagi.storagemanger.data.StorageScanner
import com.nagi.storagemanger.ui.theme.StorageMangerTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class ViewMode(val label: String) {
    EXTENSIONS("Extensions"),
    FOLDERS("Folders")
}

private enum class SortOption(val label: String) {
    SIZE("Size"),
    MODIFIED("Modified"),
    FILES("Files"),
    NAME("Name")
}

private data class ChartSegment(
    val label: String,
    val bytes: Long,
    val fraction: Float,
    val color: Color
)

private val ChartPalette = listOf(
    Color(0xFF1E56A0),
    Color(0xFF2A9D8F),
    Color(0xFFE76F51),
    Color(0xFFF4A261),
    Color(0xFF6D597A)
)

class MainActivity : ComponentActivity() {

    private val scanner = StorageScanner()
    private var scanJob: Job? = null

    private var hasPromptedForManageStorage = false
    private var hasPermission by mutableStateOf(false)
    private var isScanning by mutableStateOf(false)
    private var statusMessage by mutableStateOf("Checking storage access...")
    private var progress by mutableStateOf<ScanProgress?>(null)
    private var summary by mutableStateOf<ScanSummary?>(null)

    private var viewMode by mutableStateOf(ViewMode.EXTENSIONS)
    private var selectedExtension by mutableStateOf<String?>(null)
    private var searchQuery by mutableStateOf("")
    private var sortOption by mutableStateOf(SortOption.SIZE)
    private var sortDescending by mutableStateOf(true)

    private var selectionMode by mutableStateOf(false)
    private val selectedPaths = mutableStateListOf<String>()

    private var showExportFormatDialog by mutableStateOf(false)
    private var pendingDeleteEntry by mutableStateOf<FolderSize?>(null)
    private var confirmBatchDelete by mutableStateOf(false)
    private var confirmBatchMove by mutableStateOf(false)
    private var inspectedFile by mutableStateOf<FolderSize?>(null)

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
                val rootPath = Environment.getExternalStorageDirectory().absolutePath
                val currentDir = dirStack.lastOrNull()
                val currentPath = currentDir?.absolutePath ?: rootPath
                val canNavigateUp = when (viewMode) {
                    ViewMode.EXTENSIONS -> selectedExtension != null
                    ViewMode.FOLDERS -> dirStack.size > 1
                }

                BackHandler(enabled = selectionMode || canNavigateUp) {
                    if (selectionMode) {
                        clearSelection()
                    } else {
                        navigateUp()
                    }
                }

                StorageManagerScreen(
                    hasPermission = hasPermission,
                    isScanning = isScanning,
                    statusMessage = statusMessage,
                    progress = progress,
                    summary = summary,
                    currentPath = currentPath,
                    canNavigateUp = canNavigateUp,
                    viewMode = viewMode,
                    selectedExtension = selectedExtension,
                    searchQuery = searchQuery,
                    sortOption = sortOption,
                    sortDescending = sortDescending,
                    selectionMode = selectionMode,
                    selectedPaths = selectedPaths,
                    onViewModeChange = { mode ->
                        clearSelection()
                        viewMode = mode
                        selectedExtension = null
                        searchQuery = ""
                    },
                    onExtensionClick = { ext ->
                        clearSelection()
                        selectedExtension = ext
                        searchQuery = ""
                    },
                    onSearchQueryChange = { searchQuery = it },
                    onSortOptionChange = { selected ->
                        if (selected == sortOption) {
                            sortDescending = !sortDescending
                        } else {
                            sortOption = selected
                            sortDescending = selected != SortOption.NAME
                        }
                    },
                    onToggleSortDirection = { sortDescending = !sortDescending },
                    onExitSelectionMode = { clearSelection() },
                    onEntryLongPress = { entry ->
                        selectionMode = true
                        if (!selectedPaths.contains(entry.path)) {
                            selectedPaths.add(entry.path)
                        }
                    },
                    onToggleEntrySelection = { entry ->
                        if (selectedPaths.contains(entry.path)) {
                            selectedPaths.remove(entry.path)
                            if (selectedPaths.isEmpty()) selectionMode = false
                        } else {
                            selectedPaths.add(entry.path)
                        }
                    },
                    onToggleSelectAll = { visiblePaths ->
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
                    },
                    onRequestBatchMove = {
                        if (selectedPaths.isNotEmpty()) confirmBatchMove = true
                    },
                    onRequestBatchDelete = {
                        if (selectedPaths.isNotEmpty()) confirmBatchDelete = true
                    },
                    onRequestExport = { showExportFormatDialog = true },
                    onNavigateUp = { navigateUp() },
                    onScanClick = { startScanIfPermitted() },
                    onCancel = { cancelScan() },
                    onOpenSettings = { openManageStorageSettings() },
                    onEntryClick = { entry ->
                        if (entry.isDirectory) {
                            openDirectory(File(entry.path))
                        } else {
                            inspectedFile = entry
                        }
                    },
                    onDeleteClick = { entry ->
                        pendingDeleteEntry = entry
                    }
                )

                if (showExportFormatDialog) {
                    AlertDialog(
                        onDismissRequest = { showExportFormatDialog = false },
                        title = { Text("Export scan report") },
                        text = { Text("Choose a format to save under Download/StorageManagerReports.") },
                        confirmButton = {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(
                                    onClick = {
                                        showExportFormatDialog = false
                                        exportReport(asJson = false)
                                    }
                                ) {
                                    Text("CSV")
                                }
                                TextButton(
                                    onClick = {
                                        showExportFormatDialog = false
                                        exportReport(asJson = true)
                                    }
                                ) {
                                    Text("JSON")
                                }
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showExportFormatDialog = false }) {
                                Text("Cancel")
                            }
                        }
                    )
                }

                if (confirmBatchMove) {
                    val count = selectedPaths.size
                    AlertDialog(
                        onDismissRequest = { confirmBatchMove = false },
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
                                    confirmBatchMove = false
                                    moveBatchToSdCard(selectedPaths.toList(), rootPath)
                                }
                            ) {
                                Text("Move")
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { confirmBatchMove = false }) {
                                Text("Cancel")
                            }
                        }
                    )
                }

                pendingDeleteEntry?.let { entry ->
                    DeleteConfirmDialog(
                        entry = entry,
                        onDismiss = { pendingDeleteEntry = null },
                        onConfirm = {
                            pendingDeleteEntry = null
                            deleteEntry(entry)
                        }
                    )
                }

                if (confirmBatchDelete) {
                    val count = selectedPaths.size
                    AlertDialog(
                        onDismissRequest = { confirmBatchDelete = false },
                        title = { Text("Delete $count selected?") },
                        text = {
                            Text("This will permanently delete $count selected items and any subfolders inside them.")
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    confirmBatchDelete = false
                                    deleteBatch(selectedPaths.toList())
                                }
                            ) {
                                Text("Delete", color = MaterialTheme.colorScheme.error)
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { confirmBatchDelete = false }) {
                                Text("Cancel")
                            }
                        }
                    )
                }

                inspectedFile?.let { fileEntry ->
                    FileInfoDialog(
                        entry = fileEntry,
                        onDismiss = { inspectedFile = null },
                        onOpen = {
                            inspectedFile = null
                            openFileExternally(File(fileEntry.path))
                        },
                        onShare = {
                            inspectedFile = null
                            shareFileExternally(File(fileEntry.path))
                        },
                        onDelete = {
                            inspectedFile = null
                            pendingDeleteEntry = fileEntry
                        }
                    )
                }
            }
        }

        ensureStorageAccess()
    }

    override fun onDestroy() {
        scanJob?.cancel()
        super.onDestroy()
    }

    private fun clearSelection() {
        selectionMode = false
        selectedPaths.clear()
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
        clearSelection()
        searchQuery = ""
        dirStack.add(dir)
        startScan(dir)
    }

    private fun navigateUp() {
        clearSelection()
        if (viewMode == ViewMode.EXTENSIONS && selectedExtension != null) {
            searchQuery = ""
            selectedExtension = null
            return
        }
        if (dirStack.size > 1) {
            searchQuery = ""
            dirStack.removeAt(dirStack.lastIndex)
            startScan(dirStack.last())
        }
    }

    private fun deleteEntry(entry: FolderSize) {
        lifecycleScope.launch {
            val deleted = withContext(Dispatchers.IO) {
                val target = File(entry.path)
                if (!target.exists()) return@withContext false
                if (target.isDirectory) target.deleteRecursively() else target.delete()
            }

            if (deleted) {
                selectedPaths.remove(entry.path)
                if (selectedPaths.isEmpty()) selectionMode = false
                statusMessage = "Deleted ${entry.name}"
                startScanIfPermitted()
            } else {
                statusMessage = "Failed to delete ${entry.name}"
            }
        }
    }

    private fun deleteBatch(paths: List<String>) {
        lifecycleScope.launch {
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
            startScanIfPermitted()
        }
    }

    private fun findSdCardRoot(): File? {
        val externalDirs = getExternalFilesDirs(null).orEmpty()
        for (dir in externalDirs) {
            if (dir == null) continue
            val removable = runCatching { Environment.isExternalStorageRemovable(dir) }.getOrDefault(false)
            if (!removable) continue
            var current: File? = dir
            while (current != null) {
                if (current.name == "Android") {
                    val root = current.parentFile
                    if (root != null && root.exists() && root.canWrite()) return root
                }
                current = current.parentFile
            }
        }
        return null
    }

    private fun suffixExt(segment: String): String =
        if (segment.endsWith("_ext")) segment else "${segment}_ext"

    private fun resolveSdDestination(
        src: File,
        sdRoot: File,
        normalizedBase: String
    ): File {
        val rel = if (src.absolutePath.startsWith("$normalizedBase/")) {
            src.absolutePath.removePrefix("$normalizedBase/")
        } else {
            src.name
        }

        val parts = rel.split('/').filter { it.isNotEmpty() }
        if (parts.isEmpty()) return File(sdRoot, src.name)

        return if (src.isDirectory) {
            val mapped = parts.mapIndexed { idx, segment ->
                if (idx == parts.lastIndex) suffixExt(segment) else segment
            }
            File(sdRoot, mapped.joinToString("/"))
        } else {
            if (parts.size == 1) {
                File(sdRoot, parts.first())
            } else {
                val mapped = parts.mapIndexed { idx, segment ->
                    if (idx == parts.lastIndex - 1) suffixExt(segment) else segment
                }
                File(sdRoot, mapped.joinToString("/"))
            }
        }
    }

    private fun copyAndDeleteFile(src: File, dst: File): Boolean {
        return try {
            dst.parentFile?.mkdirs()
            src.inputStream().use { input ->
                dst.outputStream().use { output ->
                    input.copyTo(output, bufferSize = 64 * 1024)
                }
            }
            dst.setLastModified(src.lastModified())
            if (dst.exists() && dst.length() == src.length()) {
                src.delete()
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun copyAndDeleteDir(srcDir: File, dstDir: File): Boolean {
        val items = srcDir.walkTopDown().toList()
        for (item in items) {
            val rel = item.relativeTo(srcDir).path
            val target = File(dstDir, rel)
            if (item.isDirectory) {
                target.mkdirs()
            } else if (!copyAndDeleteFile(item, target)) {
                return false
            }
        }
        return srcDir.deleteRecursively()
    }

    private fun moveBatchToSdCard(paths: List<String>, baseRootPath: String) {
        lifecycleScope.launch {
            val sdRoot = withContext(Dispatchers.IO) { findSdCardRoot() }
            if (sdRoot == null) {
                statusMessage = "No writable SD card detected."
                return@launch
            }

            val normalizedBase = baseRootPath.trimEnd('/')
            val (moved, failed) = withContext(Dispatchers.IO) {
                var ok = 0
                var fail = 0

                for (path in paths) {
                    val src = File(path)
                    if (!src.exists()) {
                        fail++
                        continue
                    }
                    val dst = resolveSdDestination(src, sdRoot, normalizedBase)
                    val success = if (src.isDirectory) {
                        copyAndDeleteDir(src, dst)
                    } else {
                        copyAndDeleteFile(src, dst)
                    }
                    if (success) ok++ else fail++
                }
                ok to fail
            }

            clearSelection()
            statusMessage = if (failed == 0) {
                "Moved $moved items to ${sdRoot.name} (*_ext)"
            } else {
                "Moved $moved items, $failed failed (SD write restriction?)"
            }
            startScanIfPermitted()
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
            statusMessage = "Share/Open requires FileProvider config in AndroidManifest."
            null
        }
    }

    private fun openFileExternally(file: File) {
        if (!file.exists()) {
            statusMessage = "File no longer exists."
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
            statusMessage = "No app found to open ${file.name}."
        }
    }

    private fun shareFileExternally(file: File) {
        if (!file.exists()) {
            statusMessage = "File no longer exists."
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
            statusMessage = "Unable to share ${file.name}."
        }
    }

    private fun exportReport(asJson: Boolean) {
        val currentSummary = summary ?: run {
            statusMessage = "Run a scan before exporting."
            return
        }
        lifecycleScope.launch {
            val exportedFile = withContext(Dispatchers.IO) {
                val baseDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                val outDir = File(baseDir, "StorageManagerReports").apply { mkdirs() }
                val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                val ext = if (asJson) "json" else "csv"
                val file = File(outDir, "scan_report_$stamp.$ext")

                val content = if (asJson) {
                    buildJsonReport(currentSummary)
                } else {
                    buildCsvReport(currentSummary)
                }
                file.writeText(content, Charsets.UTF_8)
                file
            }
            statusMessage = "Exported ${exportedFile.name} to Download/StorageManagerReports"
        }
    }

    private fun buildCsvReport(report: ScanSummary): String {
        val sb = StringBuilder()
        sb.appendLine("type,name,extension,path,bytes,files,last_modified_epoch")
        for (group in report.extensionGroups) {
            sb.appendLine(
                "extension,${escapeCsv(group.extension)},${escapeCsv(group.extension)},," +
                        "${group.totalBytes},${group.fileCount},${group.lastModified}"
            )
        }
        for (entry in report.folders) {
            val kind = if (entry.isDirectory) "folder" else "file"
            val ext = if (entry.isDirectory) "" else entry.extensionOrEmpty()
            sb.appendLine(
                "$kind,${escapeCsv(entry.name)},${escapeCsv(ext)},${escapeCsv(entry.path)}," +
                        "${entry.totalBytes},${entry.fileCount},${entry.lastModified}"
            )
        }
        return sb.toString()
    }

    private fun buildJsonReport(report: ScanSummary): String {
        val extItems = report.extensionGroups.joinToString(",\n") { g ->
            "    {\"extension\": \"${escapeJson(g.extension)}\", \"bytes\": ${g.totalBytes}, \"files\": ${g.fileCount}, \"lastModified\": ${g.lastModified}}"
        }
        val entryItems = report.folders.joinToString(",\n") { e ->
            "    {\"name\": \"${escapeJson(e.name)}\", \"path\": \"${escapeJson(e.path)}\", \"isDirectory\": ${e.isDirectory}, \"bytes\": ${e.totalBytes}, \"files\": ${e.fileCount}, \"lastModified\": ${e.lastModified}}"
        }
        return buildString {
            appendLine("{")
            appendLine("  \"rootPath\": \"${escapeJson(report.rootPath)}\",")
            appendLine("  \"totalBytes\": ${report.totalBytes},")
            appendLine("  \"totalFiles\": ${report.totalFiles},")
            appendLine("  \"durationMs\": ${report.durationMs},")
            appendLine("  \"extensions\": [\n$extItems\n  ],")
            appendLine("  \"entries\": [\n$entryItems\n  ]")
            appendLine("}")
        }
    }

    private fun startScan(targetDir: File) {
        scanJob?.cancel()
        clearSelection()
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
                if (selectedExtension != null &&
                    result.extensionGroups.none { it.extension == selectedExtension }
                ) {
                    selectedExtension = null
                }
                statusMessage = "Scan complete (${result.durationMs} ms)"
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
    viewMode: ViewMode,
    selectedExtension: String?,
    searchQuery: String,
    sortOption: SortOption,
    sortDescending: Boolean,
    selectionMode: Boolean,
    selectedPaths: List<String>,
    onViewModeChange: (ViewMode) -> Unit,
    onExtensionClick: (String) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onSortOptionChange: (SortOption) -> Unit,
    onToggleSortDirection: () -> Unit,
    onExitSelectionMode: () -> Unit,
    onEntryLongPress: (FolderSize) -> Unit,
    onToggleEntrySelection: (FolderSize) -> Unit,
    onToggleSelectAll: (List<String>) -> Unit,
    onRequestBatchMove: () -> Unit,
    onRequestBatchDelete: () -> Unit,
    onRequestExport: () -> Unit,
    onNavigateUp: () -> Unit,
    onScanClick: () -> Unit,
    onCancel: () -> Unit,
    onOpenSettings: () -> Unit,
    onEntryClick: (FolderSize) -> Unit,
    onDeleteClick: (FolderSize) -> Unit
) {
    val query = searchQuery.trim()
    val activeExtensionGroup = summary?.extensionGroups?.firstOrNull { it.extension == selectedExtension }

    val filteredExtensions = summary?.extensionGroups.orEmpty()
        .filter { group ->
            query.isBlank() || group.extension.contains(query, ignoreCase = true)
        }
        .let { list ->
            val comparator: Comparator<ExtensionGroup> = when (sortOption) {
                SortOption.SIZE -> compareBy { it.totalBytes }
                SortOption.MODIFIED -> compareBy { it.lastModified }
                SortOption.FILES -> compareBy { it.fileCount }
                SortOption.NAME -> compareBy { it.extension.lowercase(Locale.US) }
            }
            if (sortDescending) list.sortedWith(comparator.reversed()) else list.sortedWith(comparator)
        }

    val filteredExtensionFiles = activeExtensionGroup?.files.orEmpty()
        .filter { entry ->
            query.isBlank() ||
                    entry.name.contains(query, ignoreCase = true) ||
                    entry.path.contains(query, ignoreCase = true)
        }
        .let { list ->
            val comparator: Comparator<FolderSize> = when (sortOption) {
                SortOption.SIZE -> compareBy { it.totalBytes }
                SortOption.MODIFIED -> compareBy { it.lastModified }
                SortOption.FILES -> compareBy { it.fileCount }
                SortOption.NAME -> compareBy { it.name.lowercase(Locale.US) }
            }
            if (sortDescending) list.sortedWith(comparator.reversed()) else list.sortedWith(comparator)
        }

    val filteredFolders = summary?.folders.orEmpty()
        .filter { entry ->
            query.isBlank() || entry.name.contains(query, ignoreCase = true)
        }
        .let { list ->
            val comparator: Comparator<FolderSize> = when (sortOption) {
                SortOption.SIZE -> compareBy { it.totalBytes }
                SortOption.MODIFIED -> compareBy { it.lastModified }
                SortOption.FILES -> compareBy { it.fileCount }
                SortOption.NAME -> compareBy { it.name.lowercase(Locale.US) }
            }
            if (sortDescending) list.sortedWith(comparator.reversed()) else list.sortedWith(comparator)
        }

    val selectablePaths = when (viewMode) {
        ViewMode.EXTENSIONS -> if (selectedExtension != null) filteredExtensionFiles.map { it.path } else emptyList()
        ViewMode.FOLDERS -> filteredFolders.map { it.path }
    }
    val allVisibleSelected = selectablePaths.isNotEmpty() &&
            selectablePaths.all { selectedPaths.contains(it) }

    val listState = rememberLazyListState()
    var menuExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(viewMode, selectedExtension, sortOption, sortDescending, searchQuery, currentPath) {
        val hasItems = when (viewMode) {
            ViewMode.EXTENSIONS -> {
                if (selectedExtension != null) filteredExtensionFiles.isNotEmpty()
                else filteredExtensions.isNotEmpty()
            }
            ViewMode.FOLDERS -> filteredFolders.isNotEmpty()
        }
        if (hasItems) {
            listState.scrollToItem(0)
        }
    }

    val headerSubtitle = when {
        viewMode == ViewMode.EXTENSIONS && selectedExtension != null -> {
            val label = if (selectedExtension == "no ext") "No extension" else ".$selectedExtension"
            "$label • $currentPath"
        }
        else -> currentPath
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            Surface(tonalElevation = 2.dp) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 36.dp, bottom = 8.dp, start = 8.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (canNavigateUp || selectionMode) {
                        IconButton(onClick = if (selectionMode) onExitSelectionMode else onNavigateUp) {
                            Icon(
                                imageVector = if (selectionMode) Icons.Default.Close else Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = if (selectionMode) "Exit selection" else "Back"
                            )
                        }
                    } else {
                        Spacer(modifier = Modifier.size(12.dp))
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (selectionMode) "${selectedPaths.size} selected" else "StorageManager",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = headerSubtitle,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Box {
                        IconButton(onClick = { menuExpanded = true }) {
                            Icon(
                                imageVector = Icons.Default.MoreVert,
                                contentDescription = "More options"
                            )
                        }
                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Export") },
                                enabled = summary != null && !isScanning,
                                onClick = {
                                    menuExpanded = false
                                    onRequestExport()
                                }
                            )
                        }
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
            verticalArrangement = Arrangement.spacedBy(10.dp)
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
                    onClick = onScanClick,
                    enabled = !isScanning,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(if (summary == null) "Scan" else "Rescan")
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

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ViewMode.entries.forEach { mode ->
                    FilterChip(
                        selected = viewMode == mode,
                        onClick = { onViewModeChange(mode) },
                        label = { Text(mode.label) }
                    )
                }
            }

            if (selectionMode) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { onToggleSelectAll(selectablePaths) },
                        enabled = selectablePaths.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = if (allVisibleSelected) {
                                Icons.Default.CheckBox
                            } else {
                                Icons.Default.CheckBoxOutlineBlank
                            },
                            contentDescription = null
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(if (allVisibleSelected) "Deselect all" else "Select all")
                    }
                    if (selectedPaths.isNotEmpty()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = onRequestBatchMove,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(imageVector = Icons.Default.DriveFileMove, contentDescription = null)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Move to SD")
                            }
                            Button(
                                onClick = onRequestBatchDelete,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(imageVector = Icons.Default.Delete, contentDescription = null)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Delete (${selectedPaths.size})")
                            }
                        }
                    }
                }
            }

            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = {
                    Text(
                        when {
                            viewMode == ViewMode.EXTENSIONS && selectedExtension != null ->
                                "Filter files or paths..."
                            viewMode == ViewMode.EXTENSIONS ->
                                "Filter extensions (e.g. mp4, apk, jpg)..."
                            else ->
                                "Filter files or folders..."
                        }
                    )
                },
                leadingIcon = {
                    Icon(imageVector = Icons.Default.Search, contentDescription = null)
                },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { onSearchQueryChange("") }) {
                            Icon(imageVector = Icons.Default.Close, contentDescription = "Clear")
                        }
                    }
                }
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SortOption.entries.forEach { option ->
                    FilterChip(
                        selected = sortOption == option,
                        onClick = { onSortOptionChange(option) },
                        label = { Text(option.label) }
                    )
                }
                IconButton(onClick = onToggleSortDirection) {
                    Icon(
                        imageVector = if (sortDescending) Icons.Default.ArrowDownward else Icons.Default.ArrowUpward,
                        contentDescription = if (sortDescending) "Descending" else "Ascending"
                    )
                }
            }

            when (viewMode) {
                ViewMode.EXTENSIONS -> {
                    if (selectedExtension != null) {
                        if (filteredExtensionFiles.isEmpty()) {
                            EmptyStateCard(
                                isScanning = isScanning,
                                searchQuery = searchQuery,
                                hasSummary = summary != null
                            )
                        } else {
                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(bottom = 16.dp)
                            ) {
                                items(filteredExtensionFiles, key = { it.path }) { entry ->
                                    EntryRow(
                                        entry = entry,
                                        totalBytes = activeExtensionGroup?.totalBytes ?: summary?.totalBytes ?: 0L,
                                        showPathSubtitle = true,
                                        selectionMode = selectionMode,
                                        isSelected = selectedPaths.contains(entry.path),
                                        onLongPress = { onEntryLongPress(entry) },
                                        onToggleSelect = { onToggleEntrySelection(entry) },
                                        onClick = { onEntryClick(entry) },
                                        onDeleteClick = { onDeleteClick(entry) }
                                    )
                                    HorizontalDivider()
                                }
                            }
                        }
                    } else if (filteredExtensions.isEmpty()) {
                        EmptyStateCard(
                            isScanning = isScanning,
                            searchQuery = searchQuery,
                            hasSummary = summary != null
                        )
                    } else {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = 16.dp)
                        ) {
                            items(filteredExtensions, key = { it.extension }) { group ->
                                ExtensionRow(
                                    group = group,
                                    totalBytes = summary?.totalBytes ?: 0L,
                                    onClick = { onExtensionClick(group.extension) }
                                )
                                HorizontalDivider()
                            }
                        }
                    }
                }

                ViewMode.FOLDERS -> {
                    if (filteredFolders.isEmpty()) {
                        EmptyStateCard(
                            isScanning = isScanning,
                            searchQuery = searchQuery,
                            hasSummary = summary != null
                        )
                    } else {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = 16.dp)
                        ) {
                            items(filteredFolders, key = { it.path }) { entry ->
                                EntryRow(
                                    entry = entry,
                                    totalBytes = summary?.totalBytes ?: 0L,
                                    selectionMode = selectionMode,
                                    isSelected = selectedPaths.contains(entry.path),
                                    onLongPress = { onEntryLongPress(entry) },
                                    onToggleSelect = { onToggleEntrySelection(entry) },
                                    onClick = { onEntryClick(entry) },
                                    onDeleteClick = { onDeleteClick(entry) }
                                )
                                HorizontalDivider()
                            }
                        }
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
            verticalArrangement = Arrangement.spacedBy(8.dp)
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
            if (summary != null && summary.totalBytes > 0L && summary.extensionGroups.isNotEmpty()) {
                BreakdownChart(summary = summary)
            }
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
private fun BreakdownChart(summary: ScanSummary) {
    val total = summary.totalBytes.coerceAtLeast(1L).toFloat()
    val top = summary.extensionGroups.take(4)
    val otherBytes = summary.extensionGroups.drop(4).sumOf { it.totalBytes }

    val segments = buildList {
        top.forEachIndexed { idx, g ->
            val label = if (g.extension == "no ext") "Other" else ".${g.extension}"
            add(ChartSegment(label, g.totalBytes, g.totalBytes / total, ChartPalette[idx % ChartPalette.size]))
        }
        if (otherBytes > 0L) {
            add(ChartSegment("Other", otherBytes, otherBytes / total, ChartPalette[4]))
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(10.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
        ) {
            segments.forEach { seg ->
                Box(
                    modifier = Modifier
                        .weight(seg.fraction.coerceAtLeast(0.01f))
                        .fillMaxHeight()
                        .background(seg.color)
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            segments.forEach { seg ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(seg.color)
                    )
                    Text(
                        text = "${seg.label} ${String.format(Locale.US, "%.0f%%", seg.fraction * 100f)}",
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyStateCard(
    isScanning: Boolean,
    searchQuery: String,
    hasSummary: Boolean
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Text(
            text = when {
                isScanning -> "Scanning entries..."
                searchQuery.isNotBlank() -> "No matches for \"$searchQuery\"."
                !hasSummary -> "Tap Scan to inspect files and folders."
                else -> "No files or folders found here."
            },
            modifier = Modifier.padding(16.dp),
            style = MaterialTheme.typography.bodyMedium
        )
    }
}

@Composable
private fun ExtensionRow(
    group: ExtensionGroup,
    totalBytes: Long,
    onClick: () -> Unit
) {
    val sharePercent = if (totalBytes > 0L) {
        (group.totalBytes.toDouble() / totalBytes.toDouble()) * 100.0
    } else {
        0.0
    }
    val modifiedLabel = if (group.lastModified > 0L) formatDate(group.lastModified) else null
    val title = if (group.extension == "no ext") "No extension" else ".${group.extension}"

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            imageVector = Icons.Default.InsertDriveFile,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val detail = "${group.fileCount} files • ${String.format(Locale.US, "%.1f%%", sharePercent)}"
            Text(
                text = modifiedLabel?.let { "$detail • $it" } ?: detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text(
            text = formatBytes(group.totalBytes),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold
        )
        Icon(
            imageVector = Icons.Default.ChevronRight,
            contentDescription = "Open $title",
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EntryRow(
    entry: FolderSize,
    totalBytes: Long,
    showPathSubtitle: Boolean = false,
    selectionMode: Boolean = false,
    isSelected: Boolean = false,
    onLongPress: () -> Unit = {},
    onToggleSelect: () -> Unit = {},
    onClick: () -> Unit,
    onDeleteClick: () -> Unit
) {
    val sharePercent = if (totalBytes > 0L) {
        (entry.totalBytes.toDouble() / totalBytes.toDouble()) * 100.0
    } else {
        0.0
    }
    val modifiedLabel = if (entry.lastModified > 0L) formatDate(entry.lastModified) else null

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = { if (selectionMode) onToggleSelect() else onClick() },
                onLongClick = onLongPress
            )
            .padding(vertical = 10.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (selectionMode) {
            Checkbox(
                checked = isSelected,
                onCheckedChange = { onToggleSelect() }
            )
        }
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
            val detail = if (entry.isDirectory) {
                "${entry.fileCount} files • ${String.format(Locale.US, "%.1f%%", sharePercent)}"
            } else {
                "File • ${String.format(Locale.US, "%.1f%%", sharePercent)}"
            }
            Text(
                text = modifiedLabel?.let { "$detail • $it" } ?: detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (showPathSubtitle) {
                Text(
                    text = entry.path,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Text(
            text = formatBytes(entry.totalBytes),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold
        )
        if (!selectionMode) {
            IconButton(onClick = onDeleteClick) {
                Icon(
                    imageVector = Icons.Default.Delete,
                    contentDescription = "Delete ${entry.name}",
                    tint = MaterialTheme.colorScheme.error
                )
            }
            if (entry.isDirectory) {
                Icon(
                    imageVector = Icons.Default.ChevronRight,
                    contentDescription = "Open folder",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            Icon(
                imageVector = if (isSelected) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun FileInfoDialog(
    entry: FolderSize,
    onDismiss: () -> Unit,
    onOpen: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(entry.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Size: ${formatBytes(entry.totalBytes)}")
                Text("Modified: ${if (entry.lastModified > 0L) formatDate(entry.lastModified) else "Unknown"}")
                Text("Path: ${entry.path}", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onOpen) { Text("Open") }
                TextButton(onClick = onShare) { Text("Share") }
                TextButton(onClick = onDelete) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

@Composable
private fun DeleteConfirmDialog(
    entry: FolderSize,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    val typeLabel = if (entry.isDirectory) "folder" else "file"
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Delete $typeLabel?") },
        text = {
            Text(
                "This will permanently delete \"${entry.name}\" (${formatBytes(entry.totalBytes)})" +
                        if (entry.isDirectory) " and all files inside it." else "."
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text("Delete", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

private fun FolderSize.extensionOrEmpty(): String {
    val idx = name.lastIndexOf('.')
    return if (idx <= 0 || idx == name.lastIndex) "" else name.substring(idx + 1).lowercase(Locale.US)
}

private fun escapeCsv(value: String): String {
    val safe = value.replace("\"", "\"\"")
    return "\"$safe\""
}

private fun escapeJson(value: String): String =
    value.replace("\\", "\\\\").replace("\"", "\\\"")

private fun formatDate(epochMs: Long): String {
    val fmt = SimpleDateFormat("dd MMM yyyy", Locale.US)
    return fmt.format(Date(epochMs))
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