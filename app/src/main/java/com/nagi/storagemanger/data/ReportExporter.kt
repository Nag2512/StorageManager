package com.nagi.storagemanger.data

import android.os.Environment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ReportExporter {

    suspend fun export(report: ScanSummary, asJson: Boolean): File = withContext(Dispatchers.IO) {
        val baseDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val outDir = File(baseDir, "StorageManagerReports").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val ext = if (asJson) "json" else "csv"
        val file = File(outDir, "scan_report_$stamp.$ext")

        val content = if (asJson) buildJson(report) else buildCsv(report)
        file.writeText(content, Charsets.UTF_8)
        file
    }

    fun buildCsv(report: ScanSummary): String {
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
            val ext = if (entry.isDirectory) "" else extensionOrEmpty(entry.name)
            sb.appendLine(
                "$kind,${escapeCsv(entry.name)},${escapeCsv(ext)},${escapeCsv(entry.path)}," +
                        "${entry.totalBytes},${entry.fileCount},${entry.lastModified}"
            )
        }
        return sb.toString()
    }

    fun buildJson(report: ScanSummary): String {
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

    private fun extensionOrEmpty(name: String): String {
        val idx = name.lastIndexOf('.')
        return if (idx <= 0 || idx == name.lastIndex) "" else name.substring(idx + 1).lowercase(Locale.US)
    }

    private fun escapeCsv(value: String): String = "\"${value.replace("\"", "\"\"")}\""

    private fun escapeJson(value: String): String =
        value.replace("\\", "\\\\").replace("\"", "\\\"")
}