package com.example.barofall.ui.alert

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.barofall.data.network.IncomingFallAlert
import com.example.barofall.domain.alert.AlertPhase
import com.example.barofall.ui.BaroFallUiState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun FallAlertOverlay(
    uiState: BaroFallUiState,
    onCancelAlert: () -> Unit,
    onTriggerImmediate: () -> Unit,
    onManualDialCaregiver: () -> Unit,
    onAcknowledgeDispatched: () -> Unit,
    modifier: Modifier = Modifier
) {
    val alert = uiState.alertStatus
    if (alert.phase != AlertPhase.FALL_COUNTDOWN && alert.phase != AlertPhase.ALERT_DISPATCHED) {
        return
    }

    val bgColor = if (alert.phase == AlertPhase.FALL_COUNTDOWN) {
        Color(0xFFB71C1C)
    } else {
        Color(0xFF880E4F)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(bgColor)
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (alert.phase == AlertPhase.FALL_COUNTDOWN) {
                Text(
                    text = "偵測到疑似跌倒！",
                    style = MaterialTheme.typography.headlineMedium,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = "${alert.remainingSeconds}",
                    fontSize = 96.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color.Yellow
                )
                Text(
                    text = "秒後將自動通知照顧者並發送區域網路警示\n（相對高度 Δh = ${"%.2f".format(alert.fallDeltaHM)} m）",
                    style = MaterialTheme.typography.bodyLarge,
                    color = Color.White,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(12.dp))
                Button(
                    onClick = onCancelAlert,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White,
                        contentColor = Color(0xFFB71C1C)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(64.dp)
                ) {
                    Text(
                        text = "我沒事（取消警示）",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                }
                OutlinedButton(
                    onClick = onTriggerImmediate,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                ) {
                    Text(
                        text = "立即求救",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            } else {
                Text(
                    text = "已發送跌倒求救警示",
                    style = MaterialTheme.typography.headlineMedium,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color.White.copy(alpha = 0.14f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "子網通訊狀態：${uiState.lanSendStatus ?: "處理中..."}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White
                        )
                        Text(
                            text = "通話狀態：${uiState.dialStatus ?: "處理中..."}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White
                        )
                    }
                }
                if (uiState.preferences.caregiverPhone.isNotBlank()) {
                    val label = uiState.preferences.caregiverName.ifBlank {
                        uiState.preferences.caregiverPhone
                    }
                    Button(
                        onClick = onManualDialCaregiver,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color.Yellow,
                            contentColor = Color.Black
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(60.dp)
                    ) {
                        Text(
                            text = "撥打給照顧者（$label）",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                OutlinedButton(
                    onClick = onAcknowledgeDispatched,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                ) {
                    Text(
                        text = "解除警示返回監測",
                        style = MaterialTheme.typography.titleMedium
                    )
                }
            }
        }
    }
}

@Composable
fun CaregiverIncomingAlertDialog(
    incoming: IncomingFallAlert,
    onDismiss: () -> Unit
) {
    val timeText = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
        .format(Date(incoming.alert.timestampMs))
    val confPct = (incoming.alert.confidence * 100).toInt()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "收到緊急跌倒警示！",
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.error
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("受照顧者：${incoming.alert.senderName}")
                Text("來源 IP：${incoming.senderIp}")
                Text("發生時間：$timeText")
                Text("相對地面高度 Δh：${"%.2f".format(incoming.alert.relativeAltitudeM)} m")
                Text("辨識信心度：$confPct%")
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) {
                Text("確認收到")
            }
        }
    )
}
