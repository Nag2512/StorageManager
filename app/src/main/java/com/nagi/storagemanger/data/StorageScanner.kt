package com.nagi.storagemanger.data

import android.os.Environment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

data class FolderSize(
    val name: String,
    val path: String,
    val totalBytes: Long,
    val fileCount: Int,
    val isDirectory: Boolean = true,
    val lastModified: Long = 0L
)

data class ExtensionGroup(
    val extension: String,
    val totalBytes: Long,
    val fileCount: Int,
    val lastModified: Long = 0L,
    val files: List<FolderSize> = emptyList()
)

data class ScanSummary(
    val rootPath: String,
    val totalBytes: Long,
    val totalFiles: Int,
    val durationMs: Long,
    val folders: List<FolderSize>,
    val extensionGroups: List<ExtensionGroup> = emptyList()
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
                folders = emptyList(),
                extensionGroups = emptyList()
            )
        }

        val children = targetDir.listFiles()?.sortedBy { it.name.lowercase(Locale.US) }.orEmpty()
        val totalTopLevel = children.size
        var filesSoFar = 0L
        var totalBytes = 0L
        var totalFiles = 0
        val entries = ArrayList<FolderSize>(children.size)
        val extMap = HashMap<String, MutableExtStats>()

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

            val modifiedAt = child.lastModified().coerceAtLeast(0L)

            if (child.isDirectory) {
                val stats = measureDirectory(child, extMap) { deltaFiles ->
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
                        isDirectory = true,
                        lastModified = modifiedAt
                    )
                )
            } else {
                val size = child.length().coerceAtLeast(0L)
                filesSoFar += 1L
                totalBytes += size
                totalFiles += 1
                val fileEntry = FolderSize(
                    name = child.name,
                    path = child.absolutePath,
                    totalBytes = size,
                    fileCount = 1,
                    isDirectory = false,
                    lastModified = modifiedAt
                )
                recordExtension(extMap, fileEntry)
                entries.add(fileEntry)
            }
        }

        val sortedEntries = entries.sortedByDescending { it.totalBytes }
        val sortedExtensions = extMap.map { (ext, stat) ->
            ExtensionGroup(
                extension = ext,
                totalBytes = stat.bytes,
                fileCount = stat.files,
                lastModified = stat.lastModified,
                files = stat.filesList.sortedByDescending { it.totalBytes }
            )
        }.sortedByDescending { it.totalBytes }

        ScanSummary(
            rootPath = targetDir.absolutePath,
            totalBytes = totalBytes,
            totalFiles = totalFiles,
            durationMs = System.currentTimeMillis() - startTime,
            folders = sortedEntries,
            extensionGroups = sortedExtensions
        )
    }

    private data class DirStats(
        val bytes: Long,
        val files: Int
    )

    private data class MutableExtStats(
        var bytes: Long = 0L,
        var files: Int = 0,
        var lastModified: Long = 0L,
        val filesList: ArrayList<FolderSize> = ArrayList()
    )

    private fun normalizeExtension(fileName: String): String {
        val dotIndex = fileName.lastIndexOf('.')
        if (dotIndex <= 0 || dotIndex == fileName.lastIndex) return "no ext"
        return fileName.substring(dotIndex + 1).lowercase(Locale.US)
    }

    private fun recordExtension(
        extMap: HashMap<String, MutableExtStats>,
        entry: FolderSize
    ) {
        val ext = normalizeExtension(entry.name)
        val bucket = extMap.getOrPut(ext) { MutableExtStats() }
        bucket.bytes += entry.totalBytes
        bucket.files += 1
        if (entry.lastModified > bucket.lastModified) {
            bucket.lastModified = entry.lastModified
        }
        bucket.filesList.add(entry)
    }

    private fun measureDirectory(
        dir: File,
        extMap: HashMap<String, MutableExtStats>,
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
                    val size = item.length().coerceAtLeast(0L)
                    val modifiedAt = item.lastModified().coerceAtLeast(0L)
                    bytes += size
                    files += 1
                    batchFiles += 1L
                    recordExtension(
                        extMap,
                        FolderSize(
                            name = item.name,
                            path = item.absolutePath,
                            totalBytes = size,
                            fileCount = 1,
                            isDirectory = false,
                            lastModified = modifiedAt
                        )
                    )
                }
            }

            if (batchFiles > 0L) {
                onFilesBatch(batchFiles)
            }
        }

        return DirStats(bytes = bytes, files = files)
    }
}