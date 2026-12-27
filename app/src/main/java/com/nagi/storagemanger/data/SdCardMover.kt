package com.nagi.storagemanger.data

import android.content.Context
import android.os.Environment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class MoveResult(
    val movedCount: Int,
    val failedCount: Int,
    val sdRootName: String?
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
        baseRootPath: String
    ): MoveResult = withContext(Dispatchers.IO) {
        val sdRoot = findSdCardRoot()
            ?: return@withContext MoveResult(movedCount = 0, failedCount = paths.size, sdRootName = null)

        val normalizedBase = baseRootPath.trimEnd('/')
        var moved = 0
        var failed = 0

        for (path in paths) {
            val src = File(path)
            if (!src.exists()) {
                failed++
                continue
            }

            val dst = resolveDestination(src, sdRoot, normalizedBase)
            val ok = if (src.isDirectory) {
                copyAndDeleteDir(src, dst)
            } else {
                copyAndDeleteFile(src, dst)
            }

            if (ok) moved++ else failed++
        }

        MoveResult(
            movedCount = moved,
            failedCount = failed,
            sdRootName = sdRoot.name
        )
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
}