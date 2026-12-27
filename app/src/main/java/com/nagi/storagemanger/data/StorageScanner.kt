package com.nagi.storagemanger.data

import android.os.Environment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

data class FolderStats(
    val name: String,
    val path: String,
    val totalBytes: Long,
    val fileCount: Long,
    val folderCount: Long,
    val skippedEntries: Long
)

data class ScanSummary(
    val rootPath: String,
    val totalBytes: Long,
    val totalFiles: Long,
    val durationMs: Long,
    val folders: List<FolderStats>
)

data class ScanProgress(
    val currentFolder: String,
    val scannedTopLevel: Int,
    val totalTopLevel: Int,
    val filesSoFar: Long
)

class StorageScanner {

    suspend fun scanExternalStorage(
        rootDir: File = Environment.getExternalStorageDirectory(),
        onProgress: (ScanProgress) -> Unit = {}
    ): ScanSummary = withContext(Dispatchers.IO) {
        val startTime = System.currentTimeMillis()
        val entries = rootDir.listFiles()?.sortedBy { it.name.lowercase() }.orEmpty()

        val folders = mutableListOf<FolderStats>()
        var rootFileBytes = 0L
        var rootFileCount = 0L
        var grandTotalBytes = 0L
        var grandTotalFiles = 0L

        entries.forEachIndexed { index, entry ->
            currentCoroutineContext().ensureActive()

            onProgress(
                ScanProgress(
                    currentFolder = entry.name,
                    scannedTopLevel = index,
                    totalTopLevel = entries.size,
                    filesSoFar = grandTotalFiles
                )
            )

            if (entry.isDirectory && !isSymlink(entry)) {
                val stats = measureDirectoryRecursive(entry)
                folders += stats
                grandTotalBytes += stats.totalBytes
                grandTotalFiles += stats.fileCount
            } else if (entry.isFile && !isSymlink(entry)) {
                val size = entry.length().coerceAtLeast(0L)
                rootFileBytes += size
                rootFileCount += 1L
                grandTotalBytes += size
                grandTotalFiles += 1L
            }
        }

        if (rootFileCount > 0L) {
            folders += FolderStats(
                name = "[Root files]",
                path = rootDir.absolutePath,
                totalBytes = rootFileBytes,
                fileCount = rootFileCount,
                folderCount = 0L,
                skippedEntries = 0L
            )
        }

        val sortedFolders = folders.sortedByDescending { it.totalBytes }
        val durationMs = (System.currentTimeMillis() - startTime).coerceAtLeast(1L)

        ScanSummary(
            rootPath = rootDir.absolutePath,
            totalBytes = grandTotalBytes,
            totalFiles = grandTotalFiles,
            durationMs = durationMs,
            folders = sortedFolders
        )
    }

    private suspend fun measureDirectoryRecursive(dir: File): FolderStats {
        var totalBytes = 0L
        var fileCount = 0L
        var folderCount = 0L
        var skipped = 0L

        val stack = ArrayDeque<File>()
        stack.addLast(dir)

        while (stack.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            val current = stack.removeLast()

            val children = try {
                current.listFiles()
            } catch (_: SecurityException) {
                skipped += 1L
                null
            }

            if (children == null) {
                if (current != dir) skipped += 1L
                continue
            }

            for (child in children) {
                if (isSymlink(child)) {
                    skipped += 1L
                    continue
                }

                try {
                    if (child.isDirectory) {
                        folderCount += 1L
                        stack.addLast(child)
                    } else if (child.isFile) {
                        totalBytes += child.length().coerceAtLeast(0L)
                        fileCount += 1L
                    }
                } catch (_: SecurityException) {
                    skipped += 1L
                }
            }
        }

        return FolderStats(
            name = dir.name,
            path = dir.absolutePath,
            totalBytes = totalBytes,
            fileCount = fileCount,
            folderCount = folderCount,
            skippedEntries = skipped
        )
    }

    private fun isSymlink(file: File): Boolean {
        return try {
            val canonical = file.canonicalFile
            val absolute = file.absoluteFile
            canonical.parentFile?.absolutePath != absolute.parentFile?.absolutePath &&
                    file.path != canonical.path
        } catch (_: Exception) {
            true
        }
    }
}