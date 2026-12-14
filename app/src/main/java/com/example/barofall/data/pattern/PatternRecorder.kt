package com.example.barofall.data.pattern

import android.content.Context
import com.example.barofall.domain.model.PostureState
import com.example.barofall.domain.model.SensorFrame
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Buffers live [SensorFrame]s during data collection and exports them to CSV
 * in the app's external files directory (`patterns/`).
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

    suspend fun exportToFile(label: PostureState): File = withContext(Dispatchers.IO) {
        val snapshot = synchronized(this@PatternRecorder) { buffer.toList() }
        val dir = File(context.getExternalFilesDir(null) ?: context.filesDir, "patterns")
        if (!dir.exists()) dir.mkdirs()

        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val fileName = "${label.name.lowercase(Locale.US)}_$stamp.csv"
        val outFile = File(dir, fileName)
        outFile.writeText(CsvPatternParser.formatCsv(snapshot), Charsets.UTF_8)
        outFile
    }
}
