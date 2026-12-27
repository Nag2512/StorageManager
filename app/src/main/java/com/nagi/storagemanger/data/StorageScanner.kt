package com.nagi.storagemanger.data

import android.os.Environment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

data class FolderSize(
    val name: String,
    val path: String,
    val totalBytes: Long,
    val fileCount: Int,
    val isDirectory: Boolean = true
)

data class ScanSummary(
    val rootPath: String,
    val totalBytes: Long,
    val totalFiles: Int,
    val durationMs: Long,
    val folders: List<FolderSize>
)

data class ScanProgress(
    val scannedTopLevel: Int,
    val totalTopLevel: Int,
    val currentFolder: String,
    val filesSoFar: Long
)

class StorageScanner {

    suspend fun scanExternalStorage(
        onProgress: (ScanProgress) -> Unit = {}
    ): ScanSummary {
        val rootDir = Environment.getExternalStorageDirectory()
        return scanDirectory(rootDir, onProgress)
    }

    suspend fun scanDirectory(
        targetDir: File,
        onProgress: (ScanProgress) -> Unit = {}
    ): ScanSummary = withContext(Dispatchers.IO) {
        val startTime = System.currentTimeMillis()

        if (!targetDir.exists() || !targetDir.canRead()) {
            return@withContext ScanSummary(
                rootPath = targetDir.absolutePath,
                totalBytes = 0L,
                totalFiles = 0,
                durationMs = System.currentTimeMillis() - startTime,
                folders = emptyList()
            )
        }

        val children = targetDir.listFiles()?.sortedBy { it.name.lowercase() }.orEmpty()
        val totalTopLevel = children.size
        var filesSoFar = 0L
        var totalBytes = 0L
        var totalFiles = 0
        val entries = ArrayList<FolderSize>(children.size)

        children.forEachIndexed { index, child ->
            ensureActive()

            onProgress(
                ScanProgress(
                    scannedTopLevel = index + 1,
                    totalTopLevel = totalTopLevel,
                    currentFolder = child.name,
                    filesSoFar = filesSoFar
                )
            )

            if (child.isDirectory) {
                val stats = measureDirectory(child) { deltaFiles ->
                    filesSoFar += deltaFiles
                }
                totalBytes += stats.bytes
                totalFiles += stats.files
                entries.add(
                    FolderSize(
                        name = child.name,
                        path = child.absolutePath,
                        totalBytes = stats.bytes,
                        fileCount = stats.files,
                        isDirectory = true
                    )
                )
            } else {
                val size = child.length().coerceAtLeast(0L)
                filesSoFar += 1L
                totalBytes += size
                totalFiles += 1
                entries.add(
                    FolderSize(
                        name = child.name,
                        path = child.absolutePath,
                        totalBytes = size,
                        fileCount = 1,
                        isDirectory = false
                    )
                )
            }
        }

        val sortedEntries = entries.sortedByDescending { it.totalBytes }
        ScanSummary(
            rootPath = targetDir.absolutePath,
            totalBytes = totalBytes,
            totalFiles = totalFiles,
            durationMs = System.currentTimeMillis() - startTime,
            folders = sortedEntries
        )
    }

    private data class DirStats(
        val bytes: Long,
        val files: Int
    )

    private fun measureDirectory(
        dir: File,
        onFilesBatch: (Long) -> Unit
    ): DirStats {
        var bytes = 0L
        var files = 0
        val stack = ArrayDeque<File>()
        stack.addLast(dir)

        while (stack.isNotEmpty()) {
            val current = stack.removeLast()
            val items = current.listFiles() ?: continue
            var batchFiles = 0L

            for (item in items) {
                if (item.isDirectory) {
                    stack.addLast(item)
                } else {
                    bytes += item.length().coerceAtLeast(0L)
                    files += 1
                    batchFiles += 1L
                }
            }

            if (batchFiles > 0L) {
                onFilesBatch(batchFiles)
            }
        }

        return DirStats(bytes = bytes, files = files)
    }
}