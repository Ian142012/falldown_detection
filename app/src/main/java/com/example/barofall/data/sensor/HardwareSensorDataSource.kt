package com.example.barofall.data.sensor

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
import com.example.barofall.domain.model.HardwareCapabilities
import com.example.barofall.domain.model.SensorFrame
import com.example.barofall.domain.sensor.SensorDataSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Collects accelerometer, gyroscope, and barometer events on a dedicated HandlerThread
 * and emits Zero-Order Hold time-aligned [SensorFrame]s at a fixed cadence.
 */
class HardwareSensorDataSource(
    context: Context,
    private val sampleIntervalMs: Long = 20L
) : SensorDataSource {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager

    override val frames: Flow<SensorFrame> = callbackFlow {
        val accSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val gyroSensor = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
        val pressureSensor = sensorManager.getDefaultSensor(Sensor.TYPE_PRESSURE)

        val handlerThread = HandlerThread("BaroFallSensorThread").apply { start() }
        val handler = Handler(handlerThread.looper)

        val lock = Any()
        var ax = 0f
        var ay = 0f
        var az = 9.81f
        var gx = 0f
        var gy = 0f
        var gz = 0f
        var pressureHpa = 1013.25f
        var hasPressureSample = pressureSensor == null

        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                synchronized(lock) {
                    when (event.sensor.type) {
                        Sensor.TYPE_ACCELEROMETER -> {
                            ax = event.values[0]
                            ay = event.values[1]
                            az = event.values[2]
                        }
                        Sensor.TYPE_GYROSCOPE -> {
                            gx = event.values[0]
                            gy = event.values[1]
                            gz = event.values[2]
                        }
                        Sensor.TYPE_PRESSURE -> {
                            pressureHpa = event.values[0]
                            hasPressureSample = true
                        }
                    }
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }

        accSensor?.let {
            sensorManager.registerListener(listener, it, SensorManager.SENSOR_DELAY_GAME, handler)
        }
        gyroSensor?.let {
            sensorManager.registerListener(listener, it, SensorManager.SENSOR_DELAY_GAME, handler)
        }
        pressureSensor?.let {
            sensorManager.registerListener(listener, it, SensorManager.SENSOR_DELAY_FASTEST, handler)
        }

        val startMs = System.currentTimeMillis()
        val tickerJob = launch {
            var warmupTicks = 0
            while (isActive) {
                val (ready, frame) = synchronized(lock) {
                    val isReady = hasPressureSample || warmupTicks >= 15
                    isReady to SensorFrame(
                        timestampMs = System.currentTimeMillis() - startMs,
                        ax = ax,
                        ay = ay,
                        az = az,
                        gx = gx,
                        gy = gy,
                        gz = gz,
                        pressureHpa = pressureHpa
                    )
                }
                if (ready) {
                    trySend(frame)
                } else {
                    warmupTicks++
                }
                delay(sampleIntervalMs)
            }
        }

        awaitClose {
            tickerJob.cancel()
            sensorManager.unregisterListener(listener)
            handlerThread.quitSafely()
        }
    }.flowOn(Dispatchers.Default)

    companion object {
        fun detectCapabilities(context: Context): HardwareCapabilities {
            val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
            return HardwareCapabilities(
                hasAccelerometer = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null,
                hasGyroscope = sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE) != null,
                hasBarometer = sm.getDefaultSensor(Sensor.TYPE_PRESSURE) != null
            )
        }
    }
}
