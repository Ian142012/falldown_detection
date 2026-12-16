package com.example.barofall.data.alert

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.telecom.TelecomManager
import androidx.core.content.ContextCompat
import com.example.barofall.domain.alert.LanProtocol

sealed interface DialOutcome {
    data class CallStarted(val phone: String) : DialOutcome
    data class DialerOpened(val phone: String, val reason: String) : DialOutcome
    data class BlockedOrMissing(val reason: String) : DialOutcome
}

sealed interface HangupOutcome {
    data object Ended : HangupOutcome
    data object NotInCall : HangupOutcome
    data class UnsupportedOrDenied(val reason: String) : HangupOutcome
}

/**
 * Handles caregiver emergency dialing while strictly blocking public medical emergency numbers (119/112/etc.).
 *
 * Also provides an experimental outgoing call timeout hangup helper via [TelecomManager.endCall],
 * subject to Android 10+ OEM restrictions and `ANSWER_PHONE_CALLS` / `READ_PHONE_STATE` permissions.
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

    /**
     * Experimental: attempts to end an active outgoing call after timeout.
     * Note: Android's public [TelecomManager.isInCall] does not distinguish ringing vs answered
     * without a default Dialer `InCallService`, and some OEMs restrict `endCall()` on Android 10+.
     */
    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission")
    fun attemptExperimentalEndCall(): HangupOutcome {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            return HangupOutcome.UnsupportedOrDenied("Android 9 以下不支援程式化掛斷")
        }
        val hasAnswerPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ANSWER_PHONE_CALLS
        ) == PackageManager.PERMISSION_GRANTED
        val hasPhoneStatePerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasAnswerPerm || !hasPhoneStatePerm) {
            return HangupOutcome.UnsupportedOrDenied("缺少 ANSWER_PHONE_CALLS 或 READ_PHONE_STATE 權限")
        }

        val telecom = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
            ?: return HangupOutcome.UnsupportedOrDenied("無法取得 TelecomManager")

        return runCatching {
            if (!telecom.isInCall) {
                HangupOutcome.NotInCall
            } else if (telecom.endCall()) {
                HangupOutcome.Ended
            } else {
                HangupOutcome.UnsupportedOrDenied("系統／OEM 限制拒絕了自動掛斷")
            }
        }.getOrElse { ex ->
            HangupOutcome.UnsupportedOrDenied(ex.message ?: "嘗試自動掛斷失敗")
        }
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
