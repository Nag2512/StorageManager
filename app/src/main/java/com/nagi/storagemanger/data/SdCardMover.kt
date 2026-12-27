package com.nagi.storagemanger.data

import android.content.Context
import android.os.Environment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class MoveProgress(
    val currentIndex: Int,
    val totalCount: Int,
    val currentName: String,
    val movedSoFar: Int,
    val failedSoFar: Int
)

data class MoveFailure(
    val path: String,
    val reason: String
)

data class MoveResult(
    val movedCount: Int,
    val failedCount: Int,
    val sdRootName: String?,
    val failedItems: List<MoveFailure> = emptyList()
)

class SdCardMover(private val context: Context) {

    fun findSdCardRoot(): File? {
        val externalDirs = context.getExternalFilesDirs(null).orEmpty()
        for (dir in externalDirs) {
            if (dir == null) continue
            val removable = runCatching { Environment.isExternalStorageRemovable(dir) }.getOrDefault(false)
            if (!removable) continue

            var current: File? = dir
            while (current != null) {
                if (current.name == "Android") {
                    val root = current.parentFile
                    if (root != null && root.exists() && root.canWrite()) {
                        return root
                    }
                }
                current = current.parentFile
            }
        }
        return null
    }

    fun suffixExt(segment: String): String =
        if (segment.endsWith("_ext")) segment else "${segment}_ext"

    fun resolveDestination(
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
        } else if (parts.size == 1) {
            File(sdRoot, parts.first())
        } else {
            val mapped = parts.mapIndexed { idx, segment ->
                if (idx == parts.lastIndex - 1) suffixExt(segment) else segment
            }
            File(sdRoot, mapped.joinToString("/"))
        }
    }

    suspend fun moveBatchToSdCard(
        paths: List<String>,
        baseRootPath: String,
        onProgress: ((MoveProgress) -> Unit)? = null
    ): MoveResult = withContext(Dispatchers.IO) {
        val sdRoot = findSdCardRoot()
            ?: return@withContext MoveResult(
                movedCount = 0,
                failedCount = paths.size,
                sdRootName = null,
                failedItems = paths.map { MoveFailure(it, "No writable SD card detected") }
            )

        val normalizedBase = baseRootPath.trimEnd('/')
        var moved = 0
        val failures = mutableListOf<MoveFailure>()

        paths.forEachIndexed { index, path ->
            val src = File(path)
            val name = src.name.ifEmpty { path }
            onProgress?.invoke(
                MoveProgress(
                    currentIndex = index + 1,
                    totalCount = paths.size,
                    currentName = name,
                    movedSoFar = moved,
                    failedSoFar = failures.size
                )
            )

            if (!src.exists()) {
                failures.add(MoveFailure(path, "Source file no longer exists"))
                return@forEachIndexed
            }

            val dst = resolveDestination(src, sdRoot, normalizedBase)
            val error = if (src.isDirectory) {
                copyAndDeleteDir(src, dst)
            } else {
                copyAndDeleteFile(src, dst)
            }

            if (error == null) {
                moved++
            } else {
                failures.add(MoveFailure(path, error))
            }
        }

        MoveResult(
            movedCount = moved,
            failedCount = failures.size,
            sdRootName = sdRoot.name,
            failedItems = failures
        )
    }

    private fun copyAndDeleteFile(src: File, dst: File): String? {
        return try {
            dst.parentFile?.mkdirs()
            src.inputStream().use { input ->
                dst.outputStream().use { output ->
                    input.copyTo(output, bufferSize = 64 * 1024)
                }
            }
            dst.setLastModified(src.lastModified())
            if (!dst.exists() || dst.length() != src.length()) {
                return "Size mismatch after copy"
            }
            if (!src.delete()) {
                return "Copied, but failed to delete source"
            }
            null
        } catch (e: Exception) {
            e.message ?: "Write error (EACCES or full SD card)"
        }
    }

    private fun copyAndDeleteDir(srcDir: File, dstDir: File): String? {
        val items = srcDir.walkTopDown().toList()
        for (item in items) {
            val rel = item.relativeTo(srcDir).path
            val target = File(dstDir, rel)
            if (item.isDirectory) {
                target.mkdirs()
            } else {
                val err = copyAndDeleteFile(item, target)
                if (err != null) return "${item.name}: $err"
            }
        }
        return if (srcDir.deleteRecursively()) null else "Failed to remove empty source folder"
    }
}