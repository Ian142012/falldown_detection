package com.example.barofall.domain.sensor

import com.example.barofall.domain.model.SensorFrame
import kotlinx.coroutines.flow.Flow

/**
 * Abstraction decoupling the signal pipeline from physical Android SensorManager
 * so live hardware streams and offline CSV replays share the same analysis path.
 */
interface SensorDataSource {
    val frames: Flow<SensorFrame>
}
