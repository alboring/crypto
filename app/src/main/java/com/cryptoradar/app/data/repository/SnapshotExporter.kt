package com.cryptoradar.app.data.repository

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File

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

    fun writeAndShare(context: Context, csv: String, json: String): ExportResult {
        val dir = File(context.getExternalFilesDir(null), EXPORT_DIR).apply { mkdirs() }
        val stamp = System.currentTimeMillis()
        val csvFile = File(dir, "crypto_radar_snapshots_" + stamp + ".csv")
        csvFile.writeText(csv)
        val jsonFile = File(dir, "crypto_radar_snapshots_" + stamp + ".json")
        jsonFile.writeText(json)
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
        val chooser = Intent.createChooser(send, "导出实盘信号快照").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return ExportResult(csvFile.absolutePath, jsonFile.absolutePath, chooser)
    }
}
