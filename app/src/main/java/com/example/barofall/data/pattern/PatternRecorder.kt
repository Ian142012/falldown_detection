package com.example.barofall.data.pattern

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.example.barofall.domain.model.PostureState
import com.example.barofall.domain.model.SensorFrame
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class PatternExportResult(
    val fileName: String,
    val displayPath: String,
    val usedFallback: Boolean
)

/**
 * Buffers live [SensorFrame]s during data collection and exports them to CSV,
 * supporting either a user-selected SAF directory URI (e.g., `/storage/emulated/0/patterns`)
 * or the app's external files directory (`patterns/`).
 */
class PatternRecorder(private val context: Context) {
    private val buffer = mutableListOf<CsvPatternRecord>()

    @Synchronized
    fun clear() {
        buffer.clear()
    }

    @Synchronized
    fun append(frame: SensorFrame, basePressureHpa: Float, label: PostureState) {
        buffer.add(
            CsvPatternRecord(
                frame = frame,
                basePressureHpa = basePressureHpa,
                label = label
            )
        )
    }

    @Synchronized
    fun sampleCount(): Int = buffer.size

    suspend fun exportToFile(
        label: PostureState,
        exportFolderUri: String? = null,
        exportFolderLabel: String? = null
    ): PatternExportResult = withContext(Dispatchers.IO) {
        val snapshot = synchronized(this@PatternRecorder) { buffer.toList() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val fileName = "${label.name.lowercase(Locale.US)}_$stamp.csv"
        val csvContent = CsvPatternParser.formatCsv(snapshot)

        if (!exportFolderUri.isNullOrBlank()) {
            val safResult = runCatching {
                val treeUri = Uri.parse(exportFolderUri)
                val docId = DocumentsContract.getTreeDocumentId(treeUri)
                val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                val createdUri = DocumentsContract.createDocument(
                    context.contentResolver,
                    parentDocUri,
                    "text/csv",
                    fileName
                ) ?: error("createDocument returned null")

                context.contentResolver.openOutputStream(createdUri)?.use { out ->
                    out.write(csvContent.toByteArray(Charsets.UTF_8))
                } ?: error("openOutputStream returned null")

                val folderPrefix = exportFolderLabel?.takeIf { it.isNotBlank() } ?: exportFolderUri
                PatternExportResult(
                    fileName = fileName,
                    displayPath = "$folderPrefix/$fileName",
                    usedFallback = false
                )
            }
            if (safResult.isSuccess) {
                return@withContext safResult.getOrThrow()
            }
        }

        val dir = File(context.getExternalFilesDir(null) ?: context.filesDir, "patterns")
        if (!dir.exists()) dir.mkdirs()
        val outFile = File(dir, fileName)
        outFile.writeText(csvContent, Charsets.UTF_8)
        PatternExportResult(
            fileName = fileName,
            displayPath = outFile.absolutePath,
            usedFallback = !exportFolderUri.isNullOrBlank()
        )
    }
}
