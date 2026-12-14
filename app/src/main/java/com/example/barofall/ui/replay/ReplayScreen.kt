package com.example.barofall.ui.replay

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.barofall.domain.model.PostureState
import com.example.barofall.ui.BaroFallUiState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReplayScreen(
    uiState: BaroFallUiState,
    onSelectPattern: (String) -> Unit,
    onSetSpeed: (Float) -> Unit,
    onStartReplay: (String) -> Unit,
    onStopReplay: () -> Unit,
    onSelectRecordingLabel: (PostureState) -> Unit,
    onStartRecording: () -> Unit,
    onStopAndExportRecording: () -> Unit,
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
            text = "離線 Pattern 重播與動作錄製",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "預存 Pattern 清單 (assets/patterns/)",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(8.dp))
                if (uiState.availablePatterns.isEmpty()) {
                    Text("目前無預存 CSV 檔案", style = MaterialTheme.typography.bodyMedium)
                } else {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        uiState.availablePatterns.forEach { fileName ->
                            FilterChip(
                                selected = uiState.selectedPattern == fileName,
                                onClick = { onSelectPattern(fileName) },
                                label = { Text(fileName) }
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                Text("重播倍率", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(1.0f, 2.0f, 4.0f).forEach { speed ->
                        FilterChip(
                            selected = uiState.replaySpeed == speed,
                            onClick = { onSetSpeed(speed) },
                            label = { Text("${speed.toInt()}x") }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { uiState.selectedPattern?.let(onStartReplay) },
                        enabled = !uiState.isReplaying && uiState.selectedPattern != null,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("開始重播")
                    }
                    OutlinedButton(
                        onClick = onStopReplay,
                        enabled = uiState.isReplaying,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("停止重播")
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
                val deltaText = uiState.currentDeltaHM?.let { "${"%.2f".format(it)} m" } ?: "-- m"
                Text(
                    text = "重播姿態：${uiState.currentPosture.displayNameZh}  |  Δh：$deltaText",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "實機動作資料錄製 (CSV 匯出)",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "選擇動作標籤後錄製實機感測器序列，停止時會匯出標準 CSV 供團隊補充 Pattern 資料庫。",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PostureState.entries
                        .filter { it != PostureState.UNKNOWN }
                        .forEach { state ->
                            FilterChip(
                                selected = uiState.recordingLabel == state,
                                onClick = { onSelectRecordingLabel(state) },
                                label = { Text(state.displayNameZh) }
                            )
                        }
                }
                Spacer(modifier = Modifier.height(8.dp))
                if (!uiState.isRecording) {
                    Button(
                        onClick = onStartRecording,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("開始錄製 (${uiState.recordingLabel.name})")
                    }
                } else {
                    Button(
                        onClick = onStopAndExportRecording,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("停止並匯出 CSV (已錄製 ${uiState.recordedCount} 筆)")
                    }
                }
                uiState.lastExportedPath?.let { path ->
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "最近匯出路徑：$path",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
    }
}
