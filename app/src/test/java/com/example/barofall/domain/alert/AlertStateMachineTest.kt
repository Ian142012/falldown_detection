package com.example.barofall.domain.alert

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AlertStateMachineTest {

    @Test
    fun `countdown completion dispatches alert once`() = runTest {
        val dispatched = mutableListOf<AlertDispatchEvent>()
        val sm = AlertStateMachine(
            scope = this,
            initialCountdownSeconds = 5,
            tickDelayMs = 1000L,
            timeProvider = { 1000L },
            onDispatch = { dispatched.add(it) }
        )

        sm.startMonitoring()
        assertEquals(AlertPhase.MONITORING, sm.status.value.phase)

        sm.onFallDetected(confidence = 0.92f, deltaHM = 0.11f)
        assertEquals(AlertPhase.FALL_COUNTDOWN, sm.status.value.phase)
        assertEquals(5, sm.status.value.remainingSeconds)

        advanceTimeBy(3000L)
        runCurrent()
        assertEquals(AlertPhase.FALL_COUNTDOWN, sm.status.value.phase)
        assertEquals(2, sm.status.value.remainingSeconds)
        assertEquals(0, dispatched.size)

        advanceTimeBy(2000L)
        runCurrent()
        assertEquals(AlertPhase.ALERT_DISPATCHED, sm.status.value.phase)
        assertEquals(1, dispatched.size)
        assertEquals(0.92f, dispatched.first().confidence, 1e-4f)
    }

    @Test
    fun `canceling during countdown returns to monitoring without dispatch`() = runTest {
        val dispatched = mutableListOf<AlertDispatchEvent>()
        var safeConfirmedCount = 0
        val sm = AlertStateMachine(
            scope = this,
            initialCountdownSeconds = 10,
            tickDelayMs = 1000L,
            postCancelConfirmDelayMs = 3000L,
            onDispatch = { dispatched.add(it) },
            onSafeConfirmed = { safeConfirmedCount++ }
        )

        sm.startMonitoring()
        sm.onFallDetected(confidence = 0.88f, deltaHM = 0.15f)
        advanceTimeBy(4000L)
        runCurrent()

        sm.cancelAlert()
        assertEquals(AlertPhase.MONITORING, sm.status.value.phase)
        assertEquals(true, sm.status.value.isConfirmingSafe)

        // During the 3s post-cancel confirmation window, lingering fall state must not re-trigger
        sm.onFallDetected(confidence = 0.90f, deltaHM = 0.10f)
        assertEquals(AlertPhase.MONITORING, sm.status.value.phase)

        advanceTimeBy(3000L)
        runCurrent()
        assertEquals(false, sm.status.value.isConfirmingSafe)
        assertEquals(1, safeConfirmedCount)

        advanceTimeBy(12_000L)
        runCurrent()
        assertEquals(AlertPhase.MONITORING, sm.status.value.phase)
        assertEquals(0, dispatched.size)
    }

    @Test
    fun `triggerImmediateAlert skips countdown and dispatches immediately`() = runTest {
        val dispatched = mutableListOf<AlertDispatchEvent>()
        val sm = AlertStateMachine(
            scope = this,
            initialCountdownSeconds = 10,
            tickDelayMs = 1000L,
            onDispatch = { dispatched.add(it) }
        )

        sm.startMonitoring()
        sm.onFallDetected(confidence = 0.95f, deltaHM = 0.08f)
        sm.triggerImmediateAlert()

        assertEquals(AlertPhase.ALERT_DISPATCHED, sm.status.value.phase)
        assertEquals(1, dispatched.size)

        sm.acknowledgeDispatched()
        assertEquals(AlertPhase.MONITORING, sm.status.value.phase)
    }

    @Test
    fun `duplicate fall events during countdown do not reset timer`() = runTest {
        val sm = AlertStateMachine(
            scope = this,
            initialCountdownSeconds = 5,
            tickDelayMs = 1000L
        )

        sm.startMonitoring()
        sm.onFallDetected(confidence = 0.90f, deltaHM = 0.12f)
        advanceTimeBy(2000L)
        runCurrent()
        assertEquals(3, sm.status.value.remainingSeconds)

        sm.onFallDetected(confidence = 0.99f, deltaHM = 0.05f)
        assertEquals(3, sm.status.value.remainingSeconds)
        sm.stopMonitoring()
    }
}
