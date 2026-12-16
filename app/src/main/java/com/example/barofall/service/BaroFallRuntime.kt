package com.example.barofall.service

import android.content.Context
import com.example.barofall.data.alert.CaregiverDialer
import com.example.barofall.data.alert.CaregiverNotificationHelper
import com.example.barofall.data.alert.DialOutcome
import com.example.barofall.data.alert.HangupOutcome
import com.example.barofall.data.alert.LocalAlarmPlayer
import com.example.barofall.data.network.AlertSendResult
import com.example.barofall.data.network.LanAlertReceiver
import com.example.barofall.data.network.LanAlertSender
import com.example.barofall.data.network.LocalIpProvider
import com.example.barofall.data.network.PingResult
import com.example.barofall.data.pattern.AssetPatternLoader
import com.example.barofall.data.pattern.PatternRecorder
import com.example.barofall.data.preferences.AppPreferencesRepository
import com.example.barofall.data.preferences.DeviceRole
import com.example.barofall.data.sensor.CsvReplaySensorDataSource
import com.example.barofall.data.sensor.HardwareSensorDataSource
import com.example.barofall.domain.alert.AlertDispatchEvent
import com.example.barofall.domain.alert.AlertPhase
import com.example.barofall.domain.alert.AlertStateMachine
import com.example.barofall.domain.model.DetectorConfig
import com.example.barofall.domain.model.LanMessage
import com.example.barofall.domain.model.PostureState
import com.example.barofall.domain.processor.BarometerMath
import com.example.barofall.domain.processor.PatternMatcher
import com.example.barofall.domain.processor.PostureClassifier
import com.example.barofall.ui.BaroFallUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Process-wide singleton coordinator holding live sensor monitoring, caregiver LAN socket receiver,
 * and fall alert state machine so they continue running seamlessly inside [FallMonitorService]
 * when the screen turns off or the Activity moves to the background.
 */
class BaroFallRuntime private constructor(private val appContext: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val prefsRepo = AppPreferencesRepository(appContext)
    private val hardwareSource = HardwareSensorDataSource(appContext)
    private val patternLoader = AssetPatternLoader(appContext)
    private val patternRecorder = PatternRecorder(appContext)
    private val lanSender = LanAlertSender()
    private val lanReceiver = LanAlertReceiver(scope)
    private val alarmPlayer = LocalAlarmPlayer(appContext)
    private val caregiverDialer = CaregiverDialer(appContext)
    private val caregiverNotifier = CaregiverNotificationHelper(appContext)

    private val alertStateMachine = AlertStateMachine(
        scope = scope,
        onDispatch = ::handleAlertDispatched,
        onSafeConfirmed = ::handlePostCancelSafeConfirmed
    )

    private var classifier = PostureClassifier(DetectorConfig())
    private var patternMatcher = PatternMatcher.EMPTY

    private val _uiState = MutableStateFlow(
        BaroFallUiState(
            hardwareCapabilities = HardwareSensorDataSource.detectCapabilities(appContext)
        )
    )
    val uiState: StateFlow<BaroFallUiState> = _uiState.asStateFlow()

    private var monitorJob: Job? = null
    private var calibrationJob: Job? = null
    private var replayJob: Job? = null
    private var recordingJob: Job? = null
    private var hangupJob: Job? = null

    init {
        refreshLocalIp()
        scope.launch {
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
                    state.copy(
                        preferences = prefs,
                        currentDeltaHM = updatedDelta,
                        isCalibrationStale = isCalibrationStale(prefs.calibratedAtMs)
                    )
                }
            }
        }
        scope.launch {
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
        scope.launch {
            lanReceiver.status.collect { receiver ->
                _uiState.update { it.copy(receiverStatus = receiver) }
                syncForegroundService()
            }
        }
        scope.launch {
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
                pressureDriftOffsetHpa = 0f,
                lanSendStatus = null,
                dialStatus = null,
                statusMessage = "即時感測器監測中（背景前景服務運行）"
            )
        }
        syncForegroundService()
        monitorJob = scope.launch {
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
                        recentPostures = updatedHistory,
                        pressureDriftOffsetHpa = classification?.pressureDriftOffsetHpa ?: state.pressureDriftOffsetHpa
                    )
                }
            }
        }
    }

    fun stopMonitoring() {
        monitorJob?.cancel()
        monitorJob = null
        hangupJob?.cancel()
        hangupJob = null
        alertStateMachine.stopMonitoring()
        alarmPlayer.stopAlarm()
        _uiState.update {
            it.copy(
                isMonitoring = false,
                currentPosture = PostureState.UNKNOWN,
                pressureDriftOffsetHpa = 0f,
                statusMessage = "已停止即時監測"
            )
        }
        syncForegroundService()
    }

    fun stopCaregiverReceiver() {
        lanReceiver.stop()
        syncForegroundService()
    }

    fun setForegroundServiceActive(active: Boolean) {
        _uiState.update { it.copy(isForegroundServiceActive = active) }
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

        val totalSamples = 200
        calibrationJob = scope.launch {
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
                        pressureDriftOffsetHpa = 0f,
                        isCalibrationStale = false,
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
        scope.launch {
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
        replayJob = scope.launch {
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
        recordingJob = scope.launch {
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
        scope.launch {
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
        scope.launch {
            prefsRepo.updateExportFolder(uri, label)
            _uiState.update { it.copy(statusMessage = "已更新錄製儲存資料夾：$label") }
        }
    }

    fun updateRole(role: DeviceRole) {
        scope.launch { prefsRepo.updateRole(role) }
    }

    fun updateCaregiver(name: String, phone: String) {
        scope.launch { prefsRepo.updateCaregiver(name, phone) }
    }

    fun updateLanBinding(deviceName: String, targetIp: String, targetPort: Int) {
        scope.launch { prefsRepo.updateLanBinding(deviceName, targetIp, targetPort) }
    }

    fun updateDetectorSettings(
        autoCallEnabled: Boolean,
        experimentalAutoHangupEnabled: Boolean,
        fallHeightDropThresholdM: Float,
        alertCountdownSeconds: Int
    ) {
        scope.launch {
            prefsRepo.updateDetectorSettings(
                autoCallEnabled = autoCallEnabled,
                experimentalAutoHangupEnabled = experimentalAutoHangupEnabled,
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
        hangupJob?.cancel()
        hangupJob = null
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
        scope.launch {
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
            scope.launch {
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
            is DialOutcome.CallStarted -> {
                if (prefs.experimentalAutoHangupEnabled) {
                    scheduleExperimentalAutoHangup(dialOutcome.phone)
                    "已撥打照顧者電話：${dialOutcome.phone}（實驗性 10 秒逾時掛斷已排程）"
                } else {
                    "已撥打照顧者電話：${dialOutcome.phone}"
                }
            }
            is DialOutcome.DialerOpened -> "${dialOutcome.reason}（${dialOutcome.phone}）"
            is DialOutcome.BlockedOrMissing -> dialOutcome.reason
        }
        _uiState.update { it.copy(dialStatus = dialText) }
    }

    private fun scheduleExperimentalAutoHangup(phone: String) {
        hangupJob?.cancel()
        hangupJob = scope.launch {
            delay(EXPERIMENTAL_HANGUP_TIMEOUT_MS)
            val outcome = caregiverDialer.attemptExperimentalEndCall()
            val hangupNote = when (outcome) {
                HangupOutcome.Ended -> "已於 10 秒後執行實驗性自動掛斷（$phone）"
                HangupOutcome.NotInCall -> "通話已結束（$phone）"
                is HangupOutcome.UnsupportedOrDenied -> "實驗性自動掛斷未執行：${outcome.reason}"
            }
            _uiState.update { it.copy(dialStatus = hangupNote) }
        }
    }

    private fun syncForegroundService() {
        val state = _uiState.value
        FallMonitorService.syncServiceState(
            context = appContext,
            isMonitoring = state.isMonitoring,
            isReceiving = state.receiverStatus.isListening
        )
    }

    private fun isCalibrationStale(calibratedAtMs: Long?): Boolean {
        if (calibratedAtMs == null) return false
        val thresholdMs = DetectorConfig().calibrationStaleWarningHours * 3600_000L
        return (System.currentTimeMillis() - calibratedAtMs) >= thresholdMs
    }

    private fun recalculateDeltaH(pressureHpa: Float?, basePressureHpa: Float?): Float? {
        if (pressureHpa == null || basePressureHpa == null) return null
        return BarometerMath.relativeAltitudeMeters(pressureHpa, basePressureHpa)
    }

    companion object {
        private const val EXPERIMENTAL_HANGUP_TIMEOUT_MS = 10_000L

        @Volatile
        private var instance: BaroFallRuntime? = null

        fun getInstance(context: Context): BaroFallRuntime {
            return instance ?: synchronized(this) {
                instance ?: BaroFallRuntime(context.applicationContext).also { instance = it }
            }
        }
    }
}
