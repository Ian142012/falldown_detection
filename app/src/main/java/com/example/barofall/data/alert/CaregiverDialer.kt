package com.example.barofall.data.alert

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.ContextCompat
import com.example.barofall.domain.alert.LanProtocol

sealed interface DialOutcome {
    data class CallStarted(val phone: String) : DialOutcome
    data class DialerOpened(val phone: String, val reason: String) : DialOutcome
    data class BlockedOrMissing(val reason: String) : DialOutcome
}

/**
 * Handles caregiver emergency dialing while strictly blocking public medical emergency numbers (119/112/etc.).
 */
class CaregiverDialer(private val context: Context) {

    fun dispatchCaregiverCall(rawPhone: String, autoCallEnabled: Boolean): DialOutcome {
        val phone = rawPhone.trim()
        if (phone.isEmpty()) {
            return DialOutcome.BlockedOrMissing("尚未設定指定照顧者電話")
        }
        if (LanProtocol.isBlockedEmergencyNumber(phone)) {
            return DialOutcome.BlockedOrMissing("依專案規範，禁止撥打 119 / 112 等公共醫療急救號碼")
        }

        val hasCallPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CALL_PHONE
        ) == PackageManager.PERMISSION_GRANTED

        if (autoCallEnabled && hasCallPermission) {
            val started = launchIntent(Intent.ACTION_CALL, phone)
            if (started) {
                return DialOutcome.CallStarted(phone)
            }
        }

        val reason = when {
            !autoCallEnabled -> "已開啟撥號畫面（自動撥號未啟用）"
            !hasCallPermission -> "未授權 CALL_PHONE，已改為開啟撥號畫面"
            else -> "無法直接撥號，已改為開啟撥號畫面"
        }
        launchIntent(Intent.ACTION_DIAL, phone)
        return DialOutcome.DialerOpened(phone, reason)
    }

    fun openDialer(rawPhone: String): Boolean {
        val phone = rawPhone.trim()
        if (phone.isEmpty() || LanProtocol.isBlockedEmergencyNumber(phone)) return false
        return launchIntent(Intent.ACTION_DIAL, phone)
    }

    private fun launchIntent(action: String, phone: String): Boolean {
        return runCatching {
            val intent = Intent(action, Uri.parse("tel:$phone")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}
