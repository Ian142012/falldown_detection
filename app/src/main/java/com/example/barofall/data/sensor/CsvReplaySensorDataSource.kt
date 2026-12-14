package com.example.barofall.data.sensor

import com.example.barofall.data.pattern.CsvPatternRecord
import com.example.barofall.domain.model.SensorFrame
import com.example.barofall.domain.sensor.SensorDataSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

/**
 * Replays pre-recorded [CsvPatternRecord]s as a [SensorDataSource] stream
 * at a configurable speed multiplier (e.g. 1.0f = real-time, 4.0f = 4x fast replay).
 */
class CsvReplaySensorDataSource(
    private val records: List<CsvPatternRecord>,
    private val speedMultiplier: Float = 1.0f
) : SensorDataSource {

    override val frames: Flow<SensorFrame> = flow {
        if (records.isEmpty()) return@flow
        val safeSpeed = speedMultiplier.coerceAtLeast(0.1f)
        var prevTimestampMs = records.first().frame.timestampMs
        for (record in records) {
            val deltaMs = (record.frame.timestampMs - prevTimestampMs).coerceAtLeast(0L)
            if (deltaMs > 0L) {
                delay((deltaMs / safeSpeed).toLong())
            }
            prevTimestampMs = record.frame.timestampMs
            emit(record.frame)
        }
    }.flowOn(Dispatchers.Default)
}
