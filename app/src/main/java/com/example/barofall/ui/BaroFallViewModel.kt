package com.example.barofall.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import com.example.barofall.data.network.IncomingFallAlert
import com.example.barofall.data.network.ReceiverStatus
import com.example.barofall.data.preferences.AppPreferences
import com.example.barofall.data.preferences.DeviceRole
import com.example.barofall.domain.alert.AlertStatus
import com.example.barofall.domain.model.HardwareCapabilities
import com.example.barofall.domain.model.PostureState
import com.example.barofall.domain.model.SensorFrame
import com.example.barofall.service.BaroFallRuntime
import kotlinx.coroutines.flow.StateFlow

data class BaroFallUiState(
    val hardwareCapabilities: HardwareCapabilities = HardwareCapabilities(
        hasAccelerometer = false,
        hasGyroscope = false,
        hasBarometer = false
    ),
    val preferences: AppPreferences = AppPreferences(),
    val isMonitoring: Boolean = false,
    val isForegroundServiceActive: Boolean = false,
    val isCalibrating: Boolean = false,
    val calibrationProgress: Float = 0f,
    val isCalibrationStale: Boolean = false,
    val currentPressureHpa: Float? = null,
    val currentDeltaHM: Float? = null,
    val pressureDriftOffsetHpa: Float = 0f,
    val currentPosture: PostureState = PostureState.UNKNOWN,
    val currentConfidence: Float = 0f,
    val recentPostures: List<PostureState> = emptyList(),
    val replayExpectedPosture: PostureState = PostureState.UNKNOWN,
    val lastFrame: SensorFrame? = null,
    val availablePatterns: List<String> = emptyList(),
    val selectedPattern: String? = null,
    val isReplaying: Boolean = false,
    val replaySpeed: Float = 1.0f,
    val isRecording: Boolean = false,
    val recordingLabel: PostureState = PostureState.STANDING,
    val recordedCount: Int = 0,
    val lastExportedPath: String? = null,
    val statusMessage: String? = null,
    val alertStatus: AlertStatus = AlertStatus(),
    val lanSendStatus: String? = null,
    val dialStatus: String? = null,
    val pingStatus: String? = null,
    val isPinging: Boolean = false,
    val localIpAddress: String? = null,
    val receiverStatus: ReceiverStatus = ReceiverStatus(),
    val incomingCaregiverAlert: IncomingFallAlert? = null
)

class BaroFallViewModel(application: Application) : AndroidViewModel(application) {

    private val runtime = BaroFallRuntime.getInstance(application)
    val uiState: StateFlow<BaroFallUiState> = runtime.uiState

    fun startMonitoring() = runtime.startMonitoring()

    fun stopMonitoring() = runtime.stopMonitoring()

    fun startGroundCalibration() = runtime.startGroundCalibration()

    fun selectPattern(fileName: String) = runtime.selectPattern(fileName)

    fun setReplaySpeed(speed: Float) = runtime.setReplaySpeed(speed)

    fun startReplay(fileName: String) = runtime.startReplay(fileName)

    fun stopReplay() = runtime.stopReplay()

    fun setRecordingLabel(label: PostureState) = runtime.setRecordingLabel(label)

    fun startRecording() = runtime.startRecording()

    fun stopAndExportRecording() = runtime.stopAndExportRecording()

    fun updateExportFolder(uri: String?, label: String) = runtime.updateExportFolder(uri, label)

    fun updateRole(role: DeviceRole) = runtime.updateRole(role)

    fun updateCaregiver(name: String, phone: String) = runtime.updateCaregiver(name, phone)

    fun updateLanBinding(deviceName: String, targetIp: String, targetPort: Int) =
        runtime.updateLanBinding(deviceName, targetIp, targetPort)

    fun updateDetectorSettings(
        autoCallEnabled: Boolean,
        experimentalAutoHangupEnabled: Boolean,
        fallHeightDropThresholdM: Float,
        alertCountdownSeconds: Int
    ) = runtime.updateDetectorSettings(
        autoCallEnabled = autoCallEnabled,
        experimentalAutoHangupEnabled = experimentalAutoHangupEnabled,
        fallHeightDropThresholdM = fallHeightDropThresholdM,
        alertCountdownSeconds = alertCountdownSeconds
    )

    fun cancelFallAlert() = runtime.cancelFallAlert()

    fun triggerImmediateAlert() = runtime.triggerImmediateAlert()

    fun acknowledgeDispatchedAlert() = runtime.acknowledgeDispatchedAlert()

    fun simulateFallAlert() = runtime.simulateFallAlert()

    fun manualDialCaregiver() = runtime.manualDialCaregiver()

    fun dismissIncomingCaregiverAlert() = runtime.dismissIncomingCaregiverAlert()

    fun refreshLocalIp() = runtime.refreshLocalIp()

    fun pingCaregiver(targetIp: String, targetPort: Int, deviceName: String) =
        runtime.pingCaregiver(targetIp, targetPort, deviceName)

    fun toggleCaregiverReceiver(enable: Boolean) = runtime.toggleCaregiverReceiver(enable)
}
