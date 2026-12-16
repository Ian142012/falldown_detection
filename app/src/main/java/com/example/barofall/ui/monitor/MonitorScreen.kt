package com.example.barofall.ui.monitor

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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.barofall.domain.model.PostureState
import com.example.barofall.ui.BaroFallUiState

@Composable
fun MonitorScreen(
    uiState: BaroFallUiState,
    onStartMonitoring: () -> Unit,
    onStopMonitoring: () -> Unit,
    onSimulateFallAlert: () -> Unit,
    onGoToReplay: () -> Unit,
    onGoToCalibration: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "即時姿態與跌倒監測",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )

        if (!uiState.hardwareCapabilities.hasBarometer) {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "未偵測到氣壓計 (TYPE_PRESSURE)",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "本裝置缺少氣壓計，無法計算即時相對地面高度變化 (Δh)。建議切換至「離線重播」分頁載入預存 Pattern 進行驗證。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(onClick = onGoToReplay) {
                        Text("前往離線重播模式")
                    }
                }
            }
        } else if (uiState.preferences.basePressureHpa == null) {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "尚未設定地面基準氣壓 (P₀)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "請先至「氣壓校準」頁面將手機置於地面靜止 3–5 秒，以建立準確的相對高度 Δh 參照。",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(onClick = onGoToCalibration) {
                        Text("前往氣壓校準")
                    }
                }
            }
        } else if (uiState.isCalibrationStale) {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "建議重新校準地面氣壓 (P₀)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "上次地面校準已超過 4 小時，環境大氣壓可能已發生漂移，建議重新校準以維持最佳準確度。",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(onClick = onGoToCalibration) {
                        Text("前往重新校準")
                    }
                }
            }
        }

        Card(
            colors = CardDefaults.cardColors(
                containerColor = if (uiState.currentPosture == PostureState.FALL_DETECTED) {
                    MaterialTheme.colorScheme.errorContainer
                } else {
                    MaterialTheme.colorScheme.primaryContainer
                }
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text(
                    text = "目前姿態",
                    style = MaterialTheme.typography.labelLarge
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = uiState.currentPosture.displayNameZh,
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold
                )
                val confPct = (uiState.currentConfidence * 100).toInt()
                Text(
                    text = "代碼：${uiState.currentPosture.name}  |  信心度：$confPct%",
                    style = MaterialTheme.typography.bodySmall
                )
                if (uiState.recentPostures.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "最近紀錄：" + uiState.recentPostures.joinToString(" → ") { it.displayNameZh },
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "相對地面高度變化 (Δh)",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(6.dp))
                val deltaText = uiState.currentDeltaHM?.let { "${"%.2f".format(it)} m" } ?: "-- m"
                Text(
                    text = deltaText,
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold
                )
                val pText = uiState.currentPressureHpa?.let { "${"%.2f".format(it)} hPa" } ?: "-- hPa"
                val p0Text = uiState.preferences.basePressureHpa?.let { "${"%.2f".format(it)} hPa" } ?: "未校準"
                Text(
                    text = "即時氣壓：$pText  |  基準 P₀：$p0Text",
                    style = MaterialTheme.typography.bodySmall
                )
                if (kotlin.math.abs(uiState.pressureDriftOffsetHpa) >= 0.005f) {
                    Text(
                        text = "自動氣壓漂移補償：${"%+.3f".format(uiState.pressureDriftOffsetHpa)} hPa",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                if (uiState.isForegroundServiceActive) {
                    Text(
                        text = "背景前景服務：運行中（鎖屏持續監測／待命）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "感測器硬體與即時讀數",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(6.dp))
                val caps = uiState.hardwareCapabilities
                Text(
                    text = "加速度計：${if (caps.hasAccelerometer) "可用" else "缺少"}  |  " +
                        "陀螺儀：${if (caps.hasGyroscope) "可用" else "缺少"}  |  " +
                        "氣壓計：${if (caps.hasBarometer) "可用" else "缺少"}",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(modifier = Modifier.height(8.dp))
                val f = uiState.lastFrame
                if (f != null) {
                    Text(
                        text = "Acc (m/s²): x=${"%.2f".format(f.ax)}, y=${"%.2f".format(f.ay)}, z=${"%.2f".format(f.az)}",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = "Gyro (rad/s): x=${"%.2f".format(f.gx)}, y=${"%.2f".format(f.gy)}, z=${"%.2f".format(f.gz)}",
                        style = MaterialTheme.typography.bodyMedium
                    )
                } else {
                    Text(
                        text = "尚未開始接收感測器資料",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (!uiState.isMonitoring) {
                Button(
                    onClick = onStartMonitoring,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                ) {
                    Text("開始即時監測", maxLines = 1)
                }
            } else {
                Button(
                    onClick = onStopMonitoring,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                ) {
                    Text("停止監測", maxLines = 1)
                }
            }
            OutlinedButton(
                onClick = onSimulateFallAlert,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            ) {
                Text("模擬跌倒警示", maxLines = 1)
            }
        }

        uiState.statusMessage?.let { msg ->
            Text(
                text = "狀態：$msg",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
