package com.example.barofall.data.pattern

import com.example.barofall.domain.model.PostureState
import com.example.barofall.domain.model.SensorFrame

data class CsvPatternRecord(
    val frame: SensorFrame,
    val basePressureHpa: Float,
    val label: PostureState
)

data class CsvPatternSequence(
    val name: String,
    val records: List<CsvPatternRecord>
) {
    val basePressureHpa: Float?
        get() = records.firstOrNull()?.basePressureHpa

    val dominantLabel: PostureState
        get() = records.lastOrNull()?.label ?: PostureState.UNKNOWN
}

/**
 * Parses and formats UTF-8 pattern CSV files following the project schema:
 * timestamp_ms,ax,ay,az,gx,gy,gz,pressure_hpa,base_pressure_hpa,label
 */
object CsvPatternParser {
    private const val HEADER =
        "timestamp_ms,ax,ay,az,gx,gy,gz,pressure_hpa,base_pressure_hpa,label"

    fun parse(name: String, lines: Sequence<String>): CsvPatternSequence {
        val records = mutableListOf<CsvPatternRecord>()
        lines.forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("timestamp_ms")) {
                return@forEach
            }
            val parts = line.split(",")
            if (parts.size < 10) return@forEach

            val timestampMs = parts[0].trim().toLongOrNull() ?: return@forEach
            val ax = parts[1].trim().toFloatOrNull() ?: return@forEach
            val ay = parts[2].trim().toFloatOrNull() ?: return@forEach
            val az = parts[3].trim().toFloatOrNull() ?: return@forEach
            val gx = parts[4].trim().toFloatOrNull() ?: return@forEach
            val gy = parts[5].trim().toFloatOrNull() ?: return@forEach
            val gz = parts[6].trim().toFloatOrNull() ?: return@forEach
            val pressureHpa = parts[7].trim().toFloatOrNull() ?: return@forEach
            val basePressureHpa = parts[8].trim().toFloatOrNull() ?: return@forEach
            val label = runCatching { PostureState.valueOf(parts[9].trim()) }
                .getOrDefault(PostureState.UNKNOWN)

            records.add(
                CsvPatternRecord(
                    frame = SensorFrame(
                        timestampMs = timestampMs,
                        ax = ax,
                        ay = ay,
                        az = az,
                        gx = gx,
                        gy = gy,
                        gz = gz,
                        pressureHpa = pressureHpa
                    ),
                    basePressureHpa = basePressureHpa,
                    label = label
                )
            )
        }
        return CsvPatternSequence(name = name, records = records)
    }

    fun formatCsv(records: List<CsvPatternRecord>): String = buildString {
        appendLine(HEADER)
        records.forEach { r ->
            val f = r.frame
            appendLine(
                "${f.timestampMs},${f.ax},${f.ay},${f.az}," +
                    "${f.gx},${f.gy},${f.gz},${f.pressureHpa},${r.basePressureHpa},${r.label.name}"
            )
        }
    }
}
