package com.nagi.storagemanger.ui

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
import com.nagi.storagemanger.data.ExtensionGroup
import com.nagi.storagemanger.data.FolderSize
import com.nagi.storagemanger.data.ScanProgress
import com.nagi.storagemanger.data.ScanSummary
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class ViewMode(val label: String) {
    EXTENSIONS("Extensions"),
    FOLDERS("Folders"),
    LARGEST("Largest")
}

enum class SortOption(val label: String) {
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

@Composable
fun StorageManagerScreen(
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

    val filteredExtensions = remember(summary, query, sortOption, sortDescending) {
        summary?.extensionGroups.orEmpty()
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
    }

    val filteredExtensionFiles = remember(activeExtensionGroup, query, sortOption, sortDescending) {
        activeExtensionGroup?.files.orEmpty()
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
    }

    val filteredFolders = remember(summary, query, sortOption, sortDescending) {
        summary?.folders.orEmpty()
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
    }

    val largestFiles = remember(summary, query) {
        summary?.extensionGroups.orEmpty()
            .asSequence()
            .flatMap { it.files.asSequence() }
            .filter { entry ->
                !entry.isDirectory && (
                        query.isBlank() ||
                                entry.name.contains(query, ignoreCase = true) ||
                                entry.path.contains(query, ignoreCase = true)
                        )
            }
            .sortedByDescending { it.totalBytes }
            .take(50)
            .toList()
    }

    val selectablePaths = when (viewMode) {
        ViewMode.EXTENSIONS -> if (selectedExtension != null) filteredExtensionFiles.map { it.path } else emptyList()
        ViewMode.FOLDERS -> filteredFolders.map { it.path }
        ViewMode.LARGEST -> largestFiles.map { it.path }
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
            ViewMode.LARGEST -> largestFiles.isNotEmpty()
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
        viewMode == ViewMode.LARGEST -> "Top 50 largest files • $currentPath"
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
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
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
                            viewMode == ViewMode.LARGEST ->
                                "Filter largest files..."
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

                ViewMode.LARGEST -> {
                    if (largestFiles.isEmpty()) {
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
                            items(largestFiles, key = { it.path }) { entry ->
                                EntryRow(
                                    entry = entry,
                                    totalBytes = summary?.totalBytes ?: 0L,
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
fun FileInfoDialog(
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
fun DeleteConfirmDialog(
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

fun formatBytes(bytes: Long): String {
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