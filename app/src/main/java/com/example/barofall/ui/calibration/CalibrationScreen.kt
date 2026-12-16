package com.example.barofall.ui.calibration

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.barofall.ui.BaroFallUiState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun CalibrationScreen(
    uiState: BaroFallUiState,
    onStartCalibration: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "地面氣壓校準 (P₀)",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "請將手機平放於地面或基準平面並保持靜止約 4 秒，系統將採樣並計算去極端值平均作為地面基準氣壓 P₀。",
            style = MaterialTheme.typography.bodyMedium
        )

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                val p0Text = uiState.preferences.basePressureHpa?.let { "${"%.2f".format(it)} hPa" } ?: "尚未校準"
                val pText = uiState.currentPressureHpa?.let { "${"%.2f".format(it)} hPa" } ?: "-- hPa"
                val deltaText = uiState.currentDeltaHM?.let { "${"%.2f".format(it)} m" } ?: "-- m"
                val timeText = uiState.preferences.calibratedAtMs?.let { ts ->
                    SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(ts))
                } ?: "無紀錄"

                Text("基準氣壓 P₀：$p0Text", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(modifier = Modifier.height(4.dp))
                Text("當前氣壓 P：$pText", style = MaterialTheme.typography.bodyMedium)
                Text("估算相對高度 Δh：$deltaText", style = MaterialTheme.typography.bodyMedium)
                Text("上次校準時間：$timeText", style = MaterialTheme.typography.bodySmall)
                if (uiState.isCalibrationStale) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "提醒：上次校準已超過 4 小時，建議重新校準以消除天氣／空調大氣壓漂移。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }

        if (uiState.isCalibrating) {
            LinearProgressIndicator(
                progress = { uiState.calibrationProgress },
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                text = "校準進度：${(uiState.calibrationProgress * 100).toInt()}%",
                style = MaterialTheme.typography.bodySmall
            )
        }

        Button(
            onClick = onStartCalibration,
            enabled = !uiState.isCalibrating && uiState.hardwareCapabilities.hasBarometer,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (uiState.isCalibrating) "校準中，請保持靜止..." else "開始地面校準")
        }

        uiState.statusMessage?.let { msg ->
            Text(
                text = msg,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
