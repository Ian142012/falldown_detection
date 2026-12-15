package com.example.barofall.domain.alert

import com.example.barofall.domain.model.DetectorConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class AlertPhase {
    IDLE,
    MONITORING,
    FALL_COUNTDOWN,
    ALERT_DISPATCHED
}

data class AlertStatus(
    val phase: AlertPhase = AlertPhase.IDLE,
    val remainingSeconds: Int = 0,
    val totalCountdownSeconds: Int = DetectorConfig().alertCountdownSeconds,
    val fallConfidence: Float = 0f,
    val fallDeltaHM: Float = 0f,
    val triggeredAtMs: Long? = null,
    val dispatchedAtMs: Long? = null,
    val isConfirmingSafe: Boolean = false
)

data class AlertDispatchEvent(
    val confidence: Float,
    val relativeAltitudeM: Float,
    val triggeredAtMs: Long,
    val dispatchedAtMs: Long
)

/**
 * Pure Kotlin state machine managing fall alert lifecycle:
 * IDLE -> MONITORING -> FALL_COUNTDOWN -> ALERT_DISPATCHED.
 *
 * Thread-safe when driven from a single ViewModel/service scope; all state updates use [MutableStateFlow.update].
 */
class AlertStateMachine(
    private val scope: CoroutineScope,
    initialCountdownSeconds: Int = DetectorConfig().alertCountdownSeconds,
    private val tickDelayMs: Long = 1000L,
    private val postCancelConfirmDelayMs: Long = 3000L,
    private val timeProvider: () -> Long = { System.currentTimeMillis() },
    private val onDispatch: (AlertDispatchEvent) -> Unit = {},
    private val onSafeConfirmed: () -> Unit = {}
) {
    private val _status = MutableStateFlow(
        AlertStatus(
            phase = AlertPhase.IDLE,
            totalCountdownSeconds = initialCountdownSeconds.coerceIn(3, 60)
        )
    )
    val status: StateFlow<AlertStatus> = _status.asStateFlow()

    private var countdownJob: Job? = null
    private var postCancelJob: Job? = null

    fun updateCountdownSeconds(seconds: Int) {
        val clamped = seconds.coerceIn(3, 60)
        _status.update { it.copy(totalCountdownSeconds = clamped) }
    }

    fun startMonitoring() {
        countdownJob?.cancel()
        countdownJob = null
        postCancelJob?.cancel()
        postCancelJob = null
        _status.update {
            AlertStatus(
                phase = AlertPhase.MONITORING,
                totalCountdownSeconds = it.totalCountdownSeconds
            )
        }
    }

    fun stopMonitoring() {
        countdownJob?.cancel()
        countdownJob = null
        postCancelJob?.cancel()
        postCancelJob = null
        _status.update {
            AlertStatus(
                phase = AlertPhase.IDLE,
                totalCountdownSeconds = it.totalCountdownSeconds
            )
        }
    }

    /**
     * Enters [AlertPhase.FALL_COUNTDOWN] if currently in [AlertPhase.MONITORING]
     * and not in the post-cancel 3-second double-confirmation window.
     */
    fun onFallDetected(confidence: Float, deltaHM: Float) {
        val current = _status.value
        if (current.phase != AlertPhase.MONITORING || current.isConfirmingSafe) return

        val now = timeProvider()
        val totalSec = current.totalCountdownSeconds.coerceIn(3, 60)
        _status.update {
            it.copy(
                phase = AlertPhase.FALL_COUNTDOWN,
                remainingSeconds = totalSec,
                fallConfidence = confidence,
                fallDeltaHM = deltaHM,
                triggeredAtMs = now,
                dispatchedAtMs = null
            )
        }

        countdownJob?.cancel()
        countdownJob = scope.launch {
            var remaining = totalSec
            while (isActive && remaining > 0) {
                delay(tickDelayMs)
                if (!isActive) return@launch
                remaining -= 1
                if (remaining > 0) {
                    _status.update { state ->
                        if (state.phase == AlertPhase.FALL_COUNTDOWN) {
                            state.copy(remainingSeconds = remaining)
                        } else {
                            state
                        }
                    }
                }
            }
            if (isActive && _status.value.phase == AlertPhase.FALL_COUNTDOWN) {
                dispatchLocked()
            }
        }
    }

    /**
     * Cancels an active countdown (false alarm), returns to [AlertPhase.MONITORING],
     * and starts a 3-second post-cancel double-confirmation window before invoking [onSafeConfirmed].
     */
    fun cancelAlert() {
        if (_status.value.phase != AlertPhase.FALL_COUNTDOWN) return
        countdownJob?.cancel()
        countdownJob = null
        postCancelJob?.cancel()
        _status.update {
            AlertStatus(
                phase = AlertPhase.MONITORING,
                totalCountdownSeconds = it.totalCountdownSeconds,
                isConfirmingSafe = true
            )
        }
        postCancelJob = scope.launch {
            delay(postCancelConfirmDelayMs)
            if (!isActive) return@launch
            _status.update { state ->
                if (state.phase == AlertPhase.MONITORING && state.isConfirmingSafe) {
                    state.copy(isConfirmingSafe = false)
                } else {
                    state
                }
            }
            onSafeConfirmed()
        }
    }

    /**
     * Skips the remaining countdown and dispatches the alert immediately.
     */
    fun triggerImmediateAlert() {
        if (_status.value.phase != AlertPhase.FALL_COUNTDOWN) return
        countdownJob?.cancel()
        countdownJob = null
        dispatchLocked()
    }

    /**
     * Dismisses the dispatched alert screen and returns to [AlertPhase.MONITORING].
     */
    fun acknowledgeDispatched() {
        if (_status.value.phase != AlertPhase.ALERT_DISPATCHED) return
        _status.update {
            AlertStatus(
                phase = AlertPhase.MONITORING,
                totalCountdownSeconds = it.totalCountdownSeconds
            )
        }
    }

    private fun dispatchLocked() {
        val snapshot = _status.value
        if (snapshot.phase != AlertPhase.FALL_COUNTDOWN) return
        val now = timeProvider()
        val triggeredAt = snapshot.triggeredAtMs ?: now
        _status.update {
            it.copy(
                phase = AlertPhase.ALERT_DISPATCHED,
                remainingSeconds = 0,
                dispatchedAtMs = now
            )
        }
        onDispatch(
            AlertDispatchEvent(
                confidence = snapshot.fallConfidence,
                relativeAltitudeM = snapshot.fallDeltaHM,
                triggeredAtMs = triggeredAt,
                dispatchedAtMs = now
            )
        )
    }
}
