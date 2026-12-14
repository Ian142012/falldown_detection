package com.example.barofall.ui.settings

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.provider.ContactsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import com.example.barofall.domain.model.LanMessage
import com.example.barofall.ui.BaroFallUiState

@Composable
fun SettingsScreen(
    uiState: BaroFallUiState,
    onRoleChange: (DeviceRole) -> Unit,
    onCaregiverSelected: (name: String, phone: String) -> Unit,
    onSaveLanBinding: (deviceName: String, targetIp: String, targetPort: Int) -> Unit,
    onSaveDetectorSettings: (autoCall: Boolean, dropThresholdM: Float, countdownSec: Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val prefs = uiState.preferences

    var deviceName by remember(prefs.deviceName) { mutableStateOf(prefs.deviceName) }
    var targetIp by remember(prefs.targetIp) { mutableStateOf(prefs.targetIp) }
    var targetPortText by remember(prefs.targetPort) { mutableStateOf(prefs.targetPort.toString()) }
    var autoCall by remember(prefs.autoCallEnabled) { mutableStateOf(prefs.autoCallEnabled) }
    var dropThresholdText by remember(prefs.fallHeightDropThresholdM) {
        mutableStateOf(prefs.fallHeightDropThresholdM.toString())
    }
    var countdownText by remember(prefs.alertCountdownSeconds) {
        mutableStateOf(prefs.alertCountdownSeconds.toString())
    }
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
                    }
                ) {
                    Text("從聯絡人挑選照顧者")
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("區域網路子網 IP 綁定", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                OutlinedTextField(
                    value = deviceName,
                    onValueChange = { deviceName = it },
                    label = { Text("本機裝置名稱") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = targetIp,
                    onValueChange = { targetIp = it },
                    label = { Text("目標照顧者端 IPv4（例如 192.168.1.105）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = targetPortText,
                    onValueChange = { targetPortText = it },
                    label = { Text("通訊埠 Port（預設 ${LanMessage.DEFAULT_PORT}）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        val port = targetPortText.toIntOrNull()?.coerceIn(1024, 65535)
                            ?: LanMessage.DEFAULT_PORT
                        onSaveLanBinding(deviceName.trim(), targetIp.trim(), port)
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("儲存子網綁定設定")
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
                        val dropM = dropThresholdText.toFloatOrNull() ?: 0.45f
                        val sec = countdownText.toIntOrNull()?.coerceIn(3, 60) ?: 10
                        onSaveDetectorSettings(autoCall, dropM, sec)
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
