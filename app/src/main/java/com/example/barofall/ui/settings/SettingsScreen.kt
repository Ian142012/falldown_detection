package com.example.barofall.ui.settings

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.provider.ContactsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.barofall.data.preferences.DeviceRole
import com.example.barofall.domain.alert.LanProtocol
import com.example.barofall.domain.model.LanMessage
import com.example.barofall.ui.BaroFallUiState

@Composable
fun SettingsScreen(
    uiState: BaroFallUiState,
    onRoleChange: (DeviceRole) -> Unit,
    onCaregiverSelected: (name: String, phone: String) -> Unit,
    onSaveLanBinding: (deviceName: String, targetIp: String, targetPort: Int) -> Unit,
    onPingCaregiver: (targetIp: String, targetPort: Int, deviceName: String) -> Unit,
    onRefreshLocalIp: () -> Unit,
    onToggleReceiver: (Boolean) -> Unit,
    onSaveDetectorSettings: (autoCall: Boolean, experimentalAutoHangup: Boolean, dropThresholdM: Float, countdownSec: Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val prefs = uiState.preferences

    var deviceName by remember(prefs.deviceName) { mutableStateOf(prefs.deviceName) }
    var targetIp by remember(prefs.targetIp) { mutableStateOf(prefs.targetIp) }
    var targetPortText by remember(prefs.targetPort) { mutableStateOf(prefs.targetPort.toString()) }
    var autoCall by remember(prefs.autoCallEnabled) { mutableStateOf(prefs.autoCallEnabled) }
    var experimentalAutoHangup by remember(prefs.experimentalAutoHangupEnabled) {
        mutableStateOf(prefs.experimentalAutoHangupEnabled)
    }
    var dropThresholdText by remember(prefs.fallHeightDropThresholdM) {
        mutableStateOf(prefs.fallHeightDropThresholdM.toString())
    }
    var countdownText by remember(prefs.alertCountdownSeconds) {
        mutableStateOf(prefs.alertCountdownSeconds.toString())
    }
    var lanValidationError by remember { mutableStateOf<String?>(null) }
    var showManualPhoneDialog by remember { mutableStateOf(false) }
    var manualName by remember(prefs.caregiverName) { mutableStateOf(prefs.caregiverName) }
    var manualPhone by remember(prefs.caregiverPhone) { mutableStateOf(prefs.caregiverPhone) }
    var manualPhoneError by remember { mutableStateOf<String?>(null) }
    var permissionNote by remember { mutableStateOf<String?>(null) }

    val contactPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickContact()
    ) { contactUri ->
        if (contactUri == null) return@rememberLauncherForActivityResult
        val resolver = context.contentResolver
        resolver.query(
            contactUri,
            arrayOf(
                ContactsContract.Contacts._ID,
                ContactsContract.Contacts.DISPLAY_NAME
            ),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val id = cursor.getString(0)
                val name = cursor.getString(1) ?: "未命名聯絡人"
                var phone = ""
                resolver.query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
                    "${ContactsContract.CommonDataKinds.Phone.CONTACT_ID} = ?",
                    arrayOf(id),
                    null
                )?.use { phoneCursor ->
                    if (phoneCursor.moveToFirst()) {
                        phone = phoneCursor.getString(0) ?: ""
                    }
                }
                onCaregiverSelected(name, phone)
            }
        }
    }

    val permissionsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val denied = result.filterValues { !it }.keys
        permissionNote = if (denied.isEmpty()) {
            "所有必要權限已授權"
        } else {
            "部分權限未授權：${denied.joinToString(", ")}"
        }
    }

    val contactsPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            contactPickerLauncher.launch(null)
        } else {
            permissionNote = "需要聯絡人讀取權限才能選擇照顧者，請於系統設定中開啟。"
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "系統與通訊設定",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("裝置角色模式", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(modifier = Modifier.height(8.dp))
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    DeviceRole.entries.forEach { role ->
                        FilterChip(
                            selected = prefs.deviceRole == role,
                            onClick = { onRoleChange(role) },
                            label = { Text(role.displayNameZh) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("指定照顧者聯絡人", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "為避免誤報浪費公共醫療資源，本系統僅通知指定照顧者，不撥打 119 / 112。",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = if (prefs.caregiverPhone.isNotBlank()) {
                        "${prefs.caregiverName} (${prefs.caregiverPhone})"
                    } else {
                        "尚未設定緊急聯絡人"
                    },
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            val hasPerm = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.READ_CONTACTS
                            ) == PackageManager.PERMISSION_GRANTED
                            if (hasPerm) {
                                contactPickerLauncher.launch(null)
                            } else {
                                contactsPermissionLauncher.launch(Manifest.permission.READ_CONTACTS)
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    ) {
                        Text("從聯絡人挑選", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = {
                            manualPhoneError = null
                            showManualPhoneDialog = true
                        },
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    ) {
                        Text("手動輸入", maxLines = 1)
                    }
                }
            }
        }

        if (showManualPhoneDialog) {
            AlertDialog(
                onDismissRequest = { showManualPhoneDialog = false },
                title = { Text("設定指定照顧者電話") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = manualName,
                            onValueChange = { manualName = it },
                            label = { Text("照顧者稱呼") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = manualPhone,
                            onValueChange = {
                                manualPhone = it
                                manualPhoneError = null
                            },
                            label = { Text("聯絡電話") },
                            singleLine = true,
                            isError = manualPhoneError != null,
                            modifier = Modifier.fillMaxWidth()
                        )
                        manualPhoneError?.let { err ->
                            Text(
                                text = err,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                },
                confirmButton = {
                    Button(onClick = {
                        val trimmedPhone = manualPhone.trim()
                        if (trimmedPhone.isEmpty()) {
                            manualPhoneError = "請輸入電話號碼"
                        } else if (LanProtocol.isBlockedEmergencyNumber(trimmedPhone)) {
                            manualPhoneError = "禁止設定 119 / 112 等公共醫療急救號碼"
                        } else {
                            onCaregiverSelected(
                                manualName.trim().ifBlank { "指定照顧者" },
                                trimmedPhone
                            )
                            showManualPhoneDialog = false
                        }
                    }) {
                        Text("儲存")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showManualPhoneDialog = false }) {
                        Text("取消")
                    }
                }
            )
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("區域網路子網 IP 綁定", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "本機子網 IP：${uiState.localIpAddress ?: "未偵測到區域網路"}",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    TextButton(onClick = onRefreshLocalIp) {
                        Text("重新整理")
                    }
                }
                if (prefs.deviceRole == DeviceRole.CAREGIVER) {
                    val rec = uiState.receiverStatus
                    Text(
                        text = if (rec.isListening) {
                            "照顧者接收端：監聽中 (Port ${rec.port})"
                        } else {
                            "照顧者接收端：未監聽${rec.error?.let { "（$it）" } ?: ""}"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (rec.isListening) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                    )
                    OutlinedButton(
                        onClick = { onToggleReceiver(!rec.isListening) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (rec.isListening) "停止接收監聽" else "啟動接收監聽")
                    }
                }
                OutlinedTextField(
                    value = deviceName,
                    onValueChange = { deviceName = it },
                    label = { Text("本機裝置名稱") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = targetIp,
                    onValueChange = {
                        targetIp = it
                        lanValidationError = null
                    },
                    label = { Text("目標照顧者端 IPv4（例如 192.168.1.105）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = targetPortText,
                    onValueChange = {
                        targetPortText = it
                        lanValidationError = null
                    },
                    label = { Text("通訊埠 Port（1024–65535，預設 ${LanMessage.DEFAULT_PORT}）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                lanValidationError?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            val cleanIp = targetIp.trim()
                            val port = targetPortText.toIntOrNull()
                            if (cleanIp.isNotEmpty() && !LanProtocol.isValidIpv4(cleanIp)) {
                                lanValidationError = "IPv4 格式無效（範例：192.168.1.105）"
                            } else if (port == null || !LanProtocol.isValidPort(port)) {
                                lanValidationError = "Port 必須為 1024–65535 的整數"
                            } else {
                                onSaveLanBinding(deviceName.trim().ifBlank { "UserPhone" }, cleanIp, port)
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    ) {
                        Text("儲存設定", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = {
                            val cleanIp = targetIp.trim()
                            val port = targetPortText.toIntOrNull()
                            if (!LanProtocol.isValidIpv4(cleanIp)) {
                                lanValidationError = "請輸入有效的目標 IPv4 位址"
                            } else if (port == null || !LanProtocol.isValidPort(port)) {
                                lanValidationError = "Port 必須為 1024–65535 的整數"
                            } else {
                                onSaveLanBinding(deviceName.trim().ifBlank { "UserPhone" }, cleanIp, port)
                                onPingCaregiver(cleanIp, port, deviceName.trim().ifBlank { "UserPhone" })
                            }
                        },
                        enabled = !uiState.isPinging,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    ) {
                        Text(if (uiState.isPinging) "測試中..." else "測試 Ping", maxLines = 1)
                    }
                }
                uiState.pingStatus?.let { status ->
                    Text(
                        text = "連線測試：$status",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("偵測與警示參數", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("倒數結束後自動撥號給照顧者")
                    Switch(checked = autoCall, onCheckedChange = { autoCall = it })
                }
                val hasCallPerm = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.CALL_PHONE
                ) == PackageManager.PERMISSION_GRANTED
                Text(
                    text = if (hasCallPerm) {
                        "撥號權限：已授權 CALL_PHONE（開啟開關後將直接撥出）"
                    } else {
                        "撥號權限：未授權 CALL_PHONE（將降級開啟系統撥號畫面，請點擊下方請求權限）"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (hasCallPerm) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("實驗性：去電 10 秒後嘗試自動掛斷", modifier = Modifier.weight(1f))
                    Switch(
                        checked = experimentalAutoHangup,
                        onCheckedChange = { experimentalAutoHangup = it }
                    )
                }
                Text(
                    text = "平台限制說明：Android 10+ 無法僅靠公開通話狀態分辨「響鈴中」與「已接聽」，且部分 OEM 會阻擋 TelecomManager.endCall()；建議以子網 TCP ACK 作為主要送達確認。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = dropThresholdText,
                    onValueChange = { dropThresholdText = it },
                    label = { Text("跌倒高度驟降門檻 (m)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = countdownText,
                    onValueChange = { countdownText = it },
                    label = { Text("誤報取消倒數秒數 (s)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        val dropM = dropThresholdText.toFloatOrNull() ?: 0.65f
                        val sec = countdownText.toIntOrNull()?.coerceIn(3, 60) ?: 10
                        onSaveDetectorSettings(autoCall, experimentalAutoHangup, dropM, sec)
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("套用參數設定")
                }
            }
        }

        OutlinedButton(
            onClick = {
                val needed = buildList {
                    add(Manifest.permission.READ_CONTACTS)
                    add(Manifest.permission.CALL_PHONE)
                    if (experimentalAutoHangup) {
                        add(Manifest.permission.ANSWER_PHONE_CALLS)
                        add(Manifest.permission.READ_PHONE_STATE)
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        add(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
                permissionsLauncher.launch(needed.toTypedArray())
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("檢查並請求必要權限")
        }

        permissionNote?.let { note ->
            Text(
                text = note,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
