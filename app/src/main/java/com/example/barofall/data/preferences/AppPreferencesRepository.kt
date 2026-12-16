package com.example.barofall.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.barofall.domain.model.DetectorConfig
import com.example.barofall.domain.model.LanMessage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "barofall_prefs")

enum class DeviceRole(val displayNameZh: String) {
    CARE_RECIPIENT("受照顧者端（發送端）"),
    CAREGIVER("照顧者端（接收端）")
}

data class AppPreferences(
    val basePressureHpa: Float? = null,
    val calibratedAtMs: Long? = null,
    val deviceRole: DeviceRole = DeviceRole.CARE_RECIPIENT,
    val deviceName: String = "UserPhone",
    val caregiverName: String = "",
    val caregiverPhone: String = "",
    val targetIp: String = "",
    val targetPort: Int = LanMessage.DEFAULT_PORT,
    val autoCallEnabled: Boolean = true,
    val experimentalAutoHangupEnabled: Boolean = false,
    val fallHeightDropThresholdM: Float = DetectorConfig().fallHeightDropThresholdM,
    val alertCountdownSeconds: Int = DetectorConfig().alertCountdownSeconds,
    val exportFolderUri: String? = null,
    val exportFolderLabel: String = DEFAULT_EXPORT_FOLDER_LABEL
) {
    companion object {
        const val DEFAULT_EXPORT_FOLDER_LABEL = "App 專屬目錄 (Android/data/.../files/patterns)"
    }
}

class AppPreferencesRepository(private val context: Context) {

    private object Keys {
        val BASE_PRESSURE_HPA = floatPreferencesKey("base_pressure_hpa")
        val CALIBRATED_AT_MS = longPreferencesKey("calibrated_at_ms")
        val DEVICE_ROLE = stringPreferencesKey("device_role")
        val DEVICE_NAME = stringPreferencesKey("device_name")
        val CAREGIVER_NAME = stringPreferencesKey("caregiver_name")
        val CAREGIVER_PHONE = stringPreferencesKey("caregiver_phone")
        val TARGET_IP = stringPreferencesKey("target_ip")
        val TARGET_PORT = intPreferencesKey("target_port")
        val AUTO_CALL_ENABLED = booleanPreferencesKey("auto_call_enabled")
        val EXPERIMENTAL_AUTO_HANGUP_ENABLED = booleanPreferencesKey("experimental_auto_hangup_enabled")
        val FALL_HEIGHT_DROP_THRESHOLD_M = floatPreferencesKey("fall_height_drop_threshold_m")
        val ALERT_COUNTDOWN_SECONDS = intPreferencesKey("alert_countdown_seconds")
        val EXPORT_FOLDER_URI = stringPreferencesKey("export_folder_uri")
        val EXPORT_FOLDER_LABEL = stringPreferencesKey("export_folder_label")
    }

    val preferences: Flow<AppPreferences> = context.dataStore.data.map { prefs ->
        val roleName = prefs[Keys.DEVICE_ROLE] ?: DeviceRole.CARE_RECIPIENT.name
        val role = runCatching { DeviceRole.valueOf(roleName) }
            .getOrDefault(DeviceRole.CARE_RECIPIENT)
        AppPreferences(
            basePressureHpa = prefs[Keys.BASE_PRESSURE_HPA],
            calibratedAtMs = prefs[Keys.CALIBRATED_AT_MS],
            deviceRole = role,
            deviceName = prefs[Keys.DEVICE_NAME] ?: "UserPhone",
            caregiverName = prefs[Keys.CAREGIVER_NAME] ?: "",
            caregiverPhone = prefs[Keys.CAREGIVER_PHONE] ?: "",
            targetIp = prefs[Keys.TARGET_IP] ?: "",
            targetPort = prefs[Keys.TARGET_PORT] ?: LanMessage.DEFAULT_PORT,
            autoCallEnabled = prefs[Keys.AUTO_CALL_ENABLED] ?: true,
            experimentalAutoHangupEnabled = prefs[Keys.EXPERIMENTAL_AUTO_HANGUP_ENABLED] ?: false,
            fallHeightDropThresholdM = prefs[Keys.FALL_HEIGHT_DROP_THRESHOLD_M]
                ?: DetectorConfig().fallHeightDropThresholdM,
            alertCountdownSeconds = prefs[Keys.ALERT_COUNTDOWN_SECONDS]
                ?: DetectorConfig().alertCountdownSeconds,
            exportFolderUri = prefs[Keys.EXPORT_FOLDER_URI],
            exportFolderLabel = prefs[Keys.EXPORT_FOLDER_LABEL]
                ?: AppPreferences.DEFAULT_EXPORT_FOLDER_LABEL
        )
    }

    suspend fun saveGroundCalibration(basePressureHpa: Float, calibratedAtMs: Long) {
        context.dataStore.edit { prefs ->
            prefs[Keys.BASE_PRESSURE_HPA] = basePressureHpa
            prefs[Keys.CALIBRATED_AT_MS] = calibratedAtMs
        }
    }

    suspend fun updateRole(role: DeviceRole) {
        context.dataStore.edit { it[Keys.DEVICE_ROLE] = role.name }
    }

    suspend fun updateCaregiver(name: String, phone: String) {
        context.dataStore.edit { prefs ->
            prefs[Keys.CAREGIVER_NAME] = name
            prefs[Keys.CAREGIVER_PHONE] = phone
        }
    }

    suspend fun updateLanBinding(deviceName: String, targetIp: String, targetPort: Int) {
        context.dataStore.edit { prefs ->
            prefs[Keys.DEVICE_NAME] = deviceName
            prefs[Keys.TARGET_IP] = targetIp
            prefs[Keys.TARGET_PORT] = targetPort
        }
    }

    suspend fun updateDetectorSettings(
        autoCallEnabled: Boolean,
        experimentalAutoHangupEnabled: Boolean,
        fallHeightDropThresholdM: Float,
        alertCountdownSeconds: Int
    ) {
        context.dataStore.edit { prefs ->
            prefs[Keys.AUTO_CALL_ENABLED] = autoCallEnabled
            prefs[Keys.EXPERIMENTAL_AUTO_HANGUP_ENABLED] = experimentalAutoHangupEnabled
            prefs[Keys.FALL_HEIGHT_DROP_THRESHOLD_M] = fallHeightDropThresholdM
            prefs[Keys.ALERT_COUNTDOWN_SECONDS] = alertCountdownSeconds
        }
    }

    suspend fun updateExportFolder(uri: String?, label: String) {
        context.dataStore.edit { prefs ->
            if (uri == null) {
                prefs.remove(Keys.EXPORT_FOLDER_URI)
            } else {
                prefs[Keys.EXPORT_FOLDER_URI] = uri
            }
            prefs[Keys.EXPORT_FOLDER_LABEL] = label
        }
    }
}
