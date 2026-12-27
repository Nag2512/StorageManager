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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
    private var pendingDeleteEntry by mutableStateOf<FolderSize?>(null)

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
                val canNavigateUp = when (viewMode) {
                    ViewMode.EXTENSIONS -> selectedExtension != null
                    ViewMode.FOLDERS -> dirStack.size > 1
                }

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
                    viewMode = viewMode,
                    selectedExtension = selectedExtension,
                    searchQuery = searchQuery,
                    sortOption = sortOption,
                    sortDescending = sortDescending,
                    onViewModeChange = { mode ->
                        viewMode = mode
                        selectedExtension = null
                        searchQuery = ""
                    },
                    onExtensionClick = { ext ->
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
                    onNavigateUp = { navigateUp() },
                    onScanClick = { startScanIfPermitted() },
                    onCancel = { cancelScan() },
                    onOpenSettings = { openManageStorageSettings() },
                    onEntryClick = { entry ->
                        if (entry.isDirectory) {
                            openDirectory(File(entry.path))
                        }
                    },
                    onDeleteClick = { entry ->
                        pendingDeleteEntry = entry
                    }
                )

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
        searchQuery = ""
        dirStack.add(dir)
        startScan(dir)
    }

    private fun navigateUp() {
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
                statusMessage = "Deleted ${entry.name}"
                startScanIfPermitted()
            } else {
                statusMessage = "Failed to delete ${entry.name}"
            }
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
    onViewModeChange: (ViewMode) -> Unit,
    onExtensionClick: (String) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onSortOptionChange: (SortOption) -> Unit,
    onToggleSortDirection: () -> Unit,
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

    val listState = rememberLazyListState()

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
                            text = headerSubtitle,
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
    showPathSubtitle: Boolean = false,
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
            .clickable(enabled = entry.isDirectory, onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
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
    }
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