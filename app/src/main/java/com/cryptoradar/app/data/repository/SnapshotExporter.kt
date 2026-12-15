package com.cryptoradar.app.data.repository

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * Offline export of the local signal snapshots (read-only maintenance).
 *
 * Files are written to the app-specific external directory (no storage
 * permission needed) and handed to the system share sheet through a
 * FileProvider. The export never touches research parameters.
 */
object SnapshotExporter {

    const val EXPORT_DIR = "exports"

    data class ExportResult(val csvPath: String, val jsonPath: String, val chooser: Intent)
    private data class ExportFiles(val csvFile: File, val jsonFile: File)

    fun writeAndShare(
        context: Context,
        csv: String,
        json: String,
        prefix: String = "snapshots",
        chooserTitle: String = "导出实盘信号快照",
    ): ExportResult {
        val internalDir = File(context.filesDir, EXPORT_DIR)
        val externalDir = context.getExternalFilesDir(null)?.let { File(it, EXPORT_DIR) }
            ?.takeIf { directory -> try { ensureDirectory(directory) } catch (_: Exception) { false } }
        val suffix = "${System.currentTimeMillis()}_${UUID.randomUUID()}"
        val files = if (externalDir == null) {
            writeFiles(internalDir, suffix, csv, json, prefix)
        } else {
            try {
                writeFiles(externalDir, suffix, csv, json, prefix)
            } catch (_: Exception) {
                writeFiles(internalDir, suffix, csv, json, prefix)
            }
        }
        val csvFile = files.csvFile
        val jsonFile = files.jsonFile
        val authority = context.packageName + ".fileprovider"
        val uris = arrayListOf(
            FileProvider.getUriForFile(context, authority, csvFile),
            FileProvider.getUriForFile(context, authority, jsonFile),
        )
        val send = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "application/octet-stream"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(send, chooserTitle).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return ExportResult(csvFile.absolutePath, jsonFile.absolutePath, chooser)
    }

    private fun ensureDirectory(directory: File): Boolean =
        (directory.isDirectory || directory.mkdirs()) && directory.canWrite()

    private fun writeFiles(
        directory: File,
        suffix: String,
        csv: String,
        json: String,
        prefix: String = "snapshots",
    ): ExportFiles {
        if (!ensureDirectory(directory)) throw IOException("无法创建快照导出目录")
        val safePrefix = prefix.filter { it.isLetterOrDigit() || it == '_' }.ifBlank { "snapshots" }
        val csvFile = File(directory, "crypto_radar_${safePrefix}_$suffix.csv")
        val jsonFile = File(directory, "crypto_radar_${safePrefix}_$suffix.json")
        writePairAtomically(directory, csvFile, csv, jsonFile, json)
        return ExportFiles(csvFile, jsonFile)
    }

    private fun writePairAtomically(
        directory: File,
        csvFile: File,
        csv: String,
        jsonFile: File,
        json: String,
    ) {
        val csvTemp = File.createTempFile("crypto_radar_csv_", ".tmp", directory)
        val jsonTemp = File.createTempFile("crypto_radar_json_", ".tmp", directory)
        try {
            csvTemp.writeText(csv)
            jsonTemp.writeText(json)
            if (!csvTemp.renameTo(csvFile)) throw IOException("无法完成 CSV 导出")
            if (!jsonTemp.renameTo(jsonFile)) throw IOException("无法完成 JSON 导出")
        } catch (e: Exception) {
            csvTemp.delete()
            jsonTemp.delete()
            csvFile.delete()
            jsonFile.delete()
            throw e
        }
    }
}
