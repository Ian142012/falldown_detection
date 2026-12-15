package com.example.barofall.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.barofall.data.alert.CaregiverDialer
import com.example.barofall.data.alert.CaregiverNotificationHelper
import com.example.barofall.data.alert.DialOutcome
import com.example.barofall.data.alert.LocalAlarmPlayer
import com.example.barofall.data.network.AlertSendResult
import com.example.barofall.data.network.IncomingFallAlert
import com.example.barofall.data.network.LanAlertReceiver
import com.example.barofall.data.network.LanAlertSender
import com.example.barofall.data.network.LocalIpProvider
import com.example.barofall.data.network.PingResult
import com.example.barofall.data.network.ReceiverStatus
import com.example.barofall.data.pattern.AssetPatternLoader
import com.example.barofall.data.pattern.PatternRecorder
import com.example.barofall.data.preferences.AppPreferences
import com.example.barofall.data.preferences.AppPreferencesRepository
import com.example.barofall.data.preferences.DeviceRole
import com.example.barofall.data.sensor.CsvReplaySensorDataSource
import com.example.barofall.data.sensor.HardwareSensorDataSource
import com.example.barofall.domain.alert.AlertDispatchEvent
import com.example.barofall.domain.alert.AlertPhase
import com.example.barofall.domain.alert.AlertStateMachine
import com.example.barofall.domain.alert.AlertStatus
import com.example.barofall.domain.model.DetectorConfig
import com.example.barofall.domain.model.HardwareCapabilities
import com.example.barofall.domain.model.LanMessage
import com.example.barofall.domain.model.PostureState
import com.example.barofall.domain.model.SensorFrame
import com.example.barofall.domain.processor.BarometerMath
import com.example.barofall.domain.processor.PatternMatcher
import com.example.barofall.domain.processor.PostureClassifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class BaroFallUiState(
    val hardwareCapabilities: HardwareCapabilities = HardwareCapabilities(
        hasAccelerometer = false,
        hasGyroscope = false,
        hasBarometer = false
    ),
    val preferences: AppPreferences = AppPreferences(),
    val isMonitoring: Boolean = false,
    val isCalibrating: Boolean = false,
    val calibrationProgress: Float = 0f,
    val currentPressureHpa: Float? = null,
    val currentDeltaHM: Float? = null,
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

    private val prefsRepo = AppPreferencesRepository(application)
    private val hardwareSource = HardwareSensorDataSource(application)
    private val patternLoader = AssetPatternLoader(application)
    private val patternRecorder = PatternRecorder(application)
    private val lanSender = LanAlertSender()
    private val lanReceiver = LanAlertReceiver(viewModelScope)
    private val alarmPlayer = LocalAlarmPlayer(application)
    private val caregiverDialer = CaregiverDialer(application)
    private val caregiverNotifier = CaregiverNotificationHelper(application)
    private val alertStateMachine = AlertStateMachine(
        scope = viewModelScope,
        onDispatch = ::handleAlertDispatched,
        onSafeConfirmed = ::handlePostCancelSafeConfirmed
    )
    private var classifier = PostureClassifier(DetectorConfig())
    private var patternMatcher = PatternMatcher.EMPTY

    private val _uiState = MutableStateFlow(
        BaroFallUiState(
            hardwareCapabilities = HardwareSensorDataSource.detectCapabilities(application)
        )
    )
    val uiState: StateFlow<BaroFallUiState> = _uiState.asStateFlow()

    private var monitorJob: Job? = null
    private var calibrationJob: Job? = null
    private var replayJob: Job? = null
    private var recordingJob: Job? = null

    init {
        refreshLocalIp()
        viewModelScope.launch {
            prefsRepo.preferences.collectLatest { prefs ->
                alertStateMachine.updateCountdownSeconds(prefs.alertCountdownSeconds)
                if (prefs.deviceRole == DeviceRole.CAREGIVER) {
                    lanReceiver.start(prefs.targetPort) {
                        _uiState.value.preferences.deviceName.ifBlank { "CaregiverPhone" }
                    }
                } else {
                    lanReceiver.stop()
                }
                _uiState.update { state ->
                    val updatedDelta = recalculateDeltaH(state.currentPressureHpa, prefs.basePressureHpa)
                    state.copy(preferences = prefs, currentDeltaHM = updatedDelta)
                }
            }
        }
        viewModelScope.launch {
            var previousPhase = AlertPhase.IDLE
            alertStateMachine.status.collect { alert ->
                if (alert.phase == AlertPhase.FALL_COUNTDOWN && previousPhase != AlertPhase.FALL_COUNTDOWN) {
                    alarmPlayer.startAlarm()
                } else if (alert.phase != AlertPhase.FALL_COUNTDOWN && previousPhase == AlertPhase.FALL_COUNTDOWN) {
                    alarmPlayer.stopAlarm()
                }
                previousPhase = alert.phase
                _uiState.update { it.copy(alertStatus = alert) }
            }
        }
        viewModelScope.launch {
            lanReceiver.status.collect { receiver ->
                _uiState.update { it.copy(receiverStatus = receiver) }
            }
        }
        viewModelScope.launch {
            lanReceiver.incomingAlerts.collect { incoming ->
                caregiverNotifier.showIncomingFallAlert(incoming)
                _uiState.update { it.copy(incomingCaregiverAlert = incoming) }
            }
        }
        loadAvailablePatterns()
    }

    fun startMonitoring() {
        if (_uiState.value.isMonitoring) return
        stopReplay()
        val prefs = _uiState.value.preferences
        classifier = PostureClassifier(
            config = DetectorConfig(
                fallHeightDropThresholdM = prefs.fallHeightDropThresholdM,
                alertCountdownSeconds = prefs.alertCountdownSeconds
            ),
            patternMatcher = patternMatcher
        )
        alertStateMachine.startMonitoring()
        _uiState.update {
            it.copy(
                isMonitoring = true,
                currentPosture = PostureState.UNKNOWN,
                currentConfidence = 0f,
                recentPostures = emptyList(),
                lanSendStatus = null,
                dialStatus = null,
                statusMessage = "即時感測器監測中"
            )
        }
        monitorJob = viewModelScope.launch {
            hardwareSource.frames.collect { frame ->
                val baseP0 = _uiState.value.preferences.basePressureHpa
                val deltaH = recalculateDeltaH(frame.pressureHpa, baseP0)
                val classification = if (baseP0 != null) {
                    classifier.processFrame(frame, baseP0)
                } else {
                    null
                }
                if (classification?.posture == PostureState.FALL_DETECTED &&
                    _uiState.value.preferences.deviceRole == DeviceRole.CARE_RECIPIENT
                ) {
                    alertStateMachine.onFallDetected(
                        confidence = classification.confidence,
                        deltaHM = classification.smoothedDeltaHM
                    )
                }
                _uiState.update { state ->
                    val newPosture = classification?.posture ?: state.currentPosture
                    val updatedHistory = if (classification != null &&
                        classification.posture != state.recentPostures.firstOrNull()
                    ) {
                        (listOf(classification.posture) + state.recentPostures).take(5)
                    } else {
                        state.recentPostures
                    }
                    state.copy(
                        lastFrame = frame,
                        currentPressureHpa = frame.pressureHpa,
                        currentDeltaHM = classification?.smoothedDeltaHM ?: deltaH,
                        currentPosture = newPosture,
                        currentConfidence = classification?.confidence ?: state.currentConfidence,
                        recentPostures = updatedHistory
                    )
                }
            }
        }
    }

    fun stopMonitoring() {
        monitorJob?.cancel()
        monitorJob = null
        alertStateMachine.stopMonitoring()
        alarmPlayer.stopAlarm()
        _uiState.update {
            it.copy(
                isMonitoring = false,
                currentPosture = PostureState.UNKNOWN,
                statusMessage = "已停止即時監測"
            )
        }
    }

    fun startGroundCalibration() {
        if (_uiState.value.isCalibrating) return
        if (!_uiState.value.hardwareCapabilities.hasBarometer) {
            _uiState.update { it.copy(statusMessage = "此裝置無氣壓計，無法執行地面校準") }
            return
        }

        calibrationJob?.cancel()
        _uiState.update {
            it.copy(isCalibrating = true, calibrationProgress = 0f, statusMessage = "正在收集地面氣壓樣本...")
        }

        val totalSamples = 200 // ~4 seconds at 50 Hz
        calibrationJob = viewModelScope.launch {
            val samples = mutableListOf<Float>()
            hardwareSource.frames.take(totalSamples).collect { frame ->
                samples.add(frame.pressureHpa)
                _uiState.update {
                    it.copy(
                        currentPressureHpa = frame.pressureHpa,
                        calibrationProgress = samples.size.toFloat() / totalSamples
                    )
                }
            }
            val baseP0 = BarometerMath.computeGroundReference(samples)
            if (baseP0 != null) {
                prefsRepo.saveGroundCalibration(baseP0, System.currentTimeMillis())
                _uiState.update {
                    it.copy(
                        isCalibrating = false,
                        calibrationProgress = 1f,
                        statusMessage = "地面基準氣壓校準完成：${"%.2f".format(baseP0)} hPa"
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        isCalibrating = false,
                        calibrationProgress = 0f,
                        statusMessage = "校準失敗：未取得有效氣壓樣本"
                    )
                }
            }
        }
    }

    fun loadAvailablePatterns() {
        viewModelScope.launch {
            val files = patternLoader.listPatternFiles()
            _uiState.update { state ->
                state.copy(
                    availablePatterns = files,
                    selectedPattern = state.selectedPattern ?: files.firstOrNull()
                )
            }
            val matcher = withContext(Dispatchers.Default) {
                val sequences = files.mapNotNull { name ->
                    runCatching { patternLoader.loadPattern(name) }.getOrNull()
                }
                PatternMatcher.fromSequences(sequences, DetectorConfig())
            }
            patternMatcher = matcher
            classifier.updatePatternMatcher(matcher)
        }
    }

    fun selectPattern(fileName: String) {
        _uiState.update { it.copy(selectedPattern = fileName) }
    }

    fun setReplaySpeed(speed: Float) {
        _uiState.update { it.copy(replaySpeed = speed) }
    }

    fun startReplay(fileName: String) {
        stopMonitoring()
        replayJob?.cancel()
        _uiState.update {
            it.copy(
                selectedPattern = fileName,
                isReplaying = true,
                statusMessage = "正在重播：$fileName"
            )
        }
        replayJob = viewModelScope.launch {
            val sequence = patternLoader.loadPattern(fileName)
            val baseP0 = sequence.basePressureHpa ?: _uiState.value.preferences.basePressureHpa ?: 1013.25f
            val prefs = _uiState.value.preferences
            val replayClassifier = PostureClassifier(
                config = DetectorConfig(
                    fallHeightDropThresholdM = prefs.fallHeightDropThresholdM,
                    alertCountdownSeconds = prefs.alertCountdownSeconds
                ),
                patternMatcher = patternMatcher
            )
            val source = CsvReplaySensorDataSource(sequence.records, _uiState.value.replaySpeed)
            var index = 0
            source.frames.collect { frame ->
                val expectedLabel = sequence.records.getOrNull(index)?.label ?: PostureState.UNKNOWN
                index++
                val classification = replayClassifier.processFrame(frame, baseP0)
                _uiState.update { state ->
                    val newPosture = classification?.posture ?: state.currentPosture
                    val updatedHistory = if (classification != null &&
                        classification.posture != state.recentPostures.firstOrNull()
                    ) {
                        (listOf(classification.posture) + state.recentPostures).take(5)
                    } else {
                        state.recentPostures
                    }
                    state.copy(
                        lastFrame = frame,
                        currentPressureHpa = frame.pressureHpa,
                        currentDeltaHM = classification?.smoothedDeltaHM ?: recalculateDeltaH(frame.pressureHpa, baseP0),
                        currentPosture = newPosture,
                        currentConfidence = classification?.confidence ?: state.currentConfidence,
                        replayExpectedPosture = expectedLabel,
                        recentPostures = updatedHistory
                    )
                }
            }
            _uiState.update {
                it.copy(isReplaying = false, statusMessage = "重播完成：$fileName")
            }
        }
    }

    fun stopReplay() {
        replayJob?.cancel()
        replayJob = null
        if (_uiState.value.isReplaying) {
            _uiState.update { it.copy(isReplaying = false, statusMessage = "已停止重播") }
        }
    }

    fun setRecordingLabel(label: PostureState) {
        _uiState.update { it.copy(recordingLabel = label) }
    }

    fun startRecording() {
        if (_uiState.value.isRecording) return
        patternRecorder.clear()
        val label = _uiState.value.recordingLabel
        val baseP0 = _uiState.value.preferences.basePressureHpa ?: 1013.25f
        _uiState.update {
            it.copy(isRecording = true, recordedCount = 0, statusMessage = "開始錄製 ${label.name}...")
        }
        recordingJob = viewModelScope.launch {
            hardwareSource.frames.collect { frame ->
                patternRecorder.append(frame, baseP0, label)
                _uiState.update { it.copy(recordedCount = patternRecorder.sampleCount()) }
            }
        }
    }

    fun stopAndExportRecording() {
        recordingJob?.cancel()
        recordingJob = null
        val label = _uiState.value.recordingLabel
        val prefs = _uiState.value.preferences
        viewModelScope.launch {
            val result = patternRecorder.exportToFile(
                label = label,
                exportFolderUri = prefs.exportFolderUri,
                exportFolderLabel = prefs.exportFolderLabel
            )
            val msg = if (result.usedFallback) {
                "自訂資料夾權限不足，已改存至 App 預設目錄：${result.fileName}"
            } else {
                "已匯出 CSV：${result.fileName}"
            }
            _uiState.update {
                it.copy(
                    isRecording = false,
                    lastExportedPath = result.displayPath,
                    statusMessage = msg
                )
            }
        }
    }

    fun updateExportFolder(uri: String?, label: String) {
        viewModelScope.launch {
            prefsRepo.updateExportFolder(uri, label)
            _uiState.update { it.copy(statusMessage = "已更新錄製儲存資料夾：$label") }
        }
    }

    fun updateRole(role: DeviceRole) {
        viewModelScope.launch { prefsRepo.updateRole(role) }
    }

    fun updateCaregiver(name: String, phone: String) {
        viewModelScope.launch { prefsRepo.updateCaregiver(name, phone) }
    }

    fun updateLanBinding(deviceName: String, targetIp: String, targetPort: Int) {
        viewModelScope.launch { prefsRepo.updateLanBinding(deviceName, targetIp, targetPort) }
    }

    fun updateDetectorSettings(
        autoCallEnabled: Boolean,
        fallHeightDropThresholdM: Float,
        alertCountdownSeconds: Int
    ) {
        viewModelScope.launch {
            prefsRepo.updateDetectorSettings(
                autoCallEnabled = autoCallEnabled,
                fallHeightDropThresholdM = fallHeightDropThresholdM,
                alertCountdownSeconds = alertCountdownSeconds
            )
        }
    }

    fun cancelFallAlert() {
        alertStateMachine.cancelAlert()
        _uiState.update { it.copy(statusMessage = "已取消跌倒警示，若 3 秒內無高度變化將轉為坐下／躺下狀態") }
    }

    fun triggerImmediateAlert() {
        alertStateMachine.triggerImmediateAlert()
    }

    fun acknowledgeDispatchedAlert() {
        val resolved = classifier.resolveFallToRestPosture(_uiState.value.currentDeltaHM)
        alertStateMachine.acknowledgeDispatched()
        _uiState.update { state ->
            val updatedHistory = if (resolved != state.recentPostures.firstOrNull()) {
                (listOf(resolved) + state.recentPostures).take(5)
            } else {
                state.recentPostures
            }
            state.copy(
                currentPosture = resolved,
                recentPostures = updatedHistory,
                lanSendStatus = null,
                dialStatus = null
            )
        }
    }

    private fun handlePostCancelSafeConfirmed() {
        val resolved = classifier.resolveFallToRestPosture(_uiState.value.currentDeltaHM)
        _uiState.update { state ->
            val updatedHistory = if (resolved != state.recentPostures.firstOrNull()) {
                (listOf(resolved) + state.recentPostures).take(5)
            } else {
                state.recentPostures
            }
            state.copy(
                currentPosture = resolved,
                recentPostures = updatedHistory,
                statusMessage = "雙重確認安全，姿態已轉為：${resolved.displayNameZh}"
            )
        }
    }

    fun simulateFallAlert() {
        if (_uiState.value.alertStatus.phase == AlertPhase.IDLE) {
            alertStateMachine.startMonitoring()
        }
        alertStateMachine.onFallDetected(
            confidence = 0.95f,
            deltaHM = _uiState.value.currentDeltaHM ?: 0.12f
        )
    }

    fun manualDialCaregiver() {
        val phone = _uiState.value.preferences.caregiverPhone
        if (!caregiverDialer.openDialer(phone)) {
            _uiState.update { it.copy(dialStatus = "無法開啟撥號畫面，請確認照顧者電話設定") }
        }
    }

    fun dismissIncomingCaregiverAlert() {
        _uiState.update { it.copy(incomingCaregiverAlert = null) }
    }

    fun refreshLocalIp() {
        _uiState.update { it.copy(localIpAddress = LocalIpProvider.getLocalIpv4Address()) }
    }

    fun pingCaregiver(targetIp: String, targetPort: Int, deviceName: String) {
        if (_uiState.value.isPinging) return
        _uiState.update { it.copy(isPinging = true, pingStatus = "正在測試連線至 $targetIp:$targetPort ...") }
        viewModelScope.launch {
            val result = lanSender.sendPing(targetIp, targetPort, deviceName)
            val statusText = when (result) {
                is PingResult.Success ->
                    "連線成功：${result.receiverName} (RTT ${result.rttMs} ms)"
                is PingResult.Failure ->
                    "連線失敗：${result.reason}"
            }
            _uiState.update { it.copy(isPinging = false, pingStatus = statusText) }
        }
    }

    fun toggleCaregiverReceiver(enable: Boolean) {
        val prefs = _uiState.value.preferences
        if (enable) {
            lanReceiver.start(prefs.targetPort) {
                _uiState.value.preferences.deviceName.ifBlank { "CaregiverPhone" }
            }
        } else {
            lanReceiver.stop()
        }
    }

    private fun handleAlertDispatched(event: AlertDispatchEvent) {
        val prefs = _uiState.value.preferences
        _uiState.update {
            it.copy(
                lanSendStatus = if (prefs.targetIp.isNotBlank()) "正在發送子網警示..." else "未設定目標照顧者 IP，略過子網推播",
                dialStatus = null
            )
        }

        if (prefs.targetIp.isNotBlank()) {
            viewModelScope.launch {
                val alertMsg = LanMessage.FallAlert(
                    senderName = prefs.deviceName.ifBlank { "UserPhone" },
                    posture = PostureState.FALL_DETECTED.name,
                    relativeAltitudeM = event.relativeAltitudeM,
                    confidence = event.confidence,
                    timestampMs = event.dispatchedAtMs
                )
                val result = lanSender.sendFallAlert(prefs.targetIp, prefs.targetPort, alertMsg)
                val statusText = when (result) {
                    is AlertSendResult.AckReceived ->
                        "已送達照顧者 ${result.receiverName}（ACK, ${result.rttMs} ms, 第 ${result.attempts} 次）"
                    is AlertSendResult.Failed ->
                        "子網傳送失敗：${result.reason}（已重試 ${result.attempts} 次）"
                }
                _uiState.update { it.copy(lanSendStatus = statusText) }
            }
        }

        val dialOutcome = caregiverDialer.dispatchCaregiverCall(
            rawPhone = prefs.caregiverPhone,
            autoCallEnabled = prefs.autoCallEnabled
        )
        val dialText = when (dialOutcome) {
            is DialOutcome.CallStarted -> "已撥打照顧者電話：${dialOutcome.phone}"
            is DialOutcome.DialerOpened -> "${dialOutcome.reason}（${dialOutcome.phone}）"
            is DialOutcome.BlockedOrMissing -> dialOutcome.reason
        }
        _uiState.update { it.copy(dialStatus = dialText) }
    }

    private fun recalculateDeltaH(pressureHpa: Float?, basePressureHpa: Float?): Float? {
        if (pressureHpa == null || basePressureHpa == null) return null
        return BarometerMath.relativeAltitudeMeters(pressureHpa, basePressureHpa)
    }

    override fun onCleared() {
        super.onCleared()
        monitorJob?.cancel()
        calibrationJob?.cancel()
        replayJob?.cancel()
        recordingJob?.cancel()
        alarmPlayer.stopAlarm()
        lanReceiver.stop()
    }
}
