package com.example.barofall.ui.replay

import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.barofall.data.preferences.AppPreferences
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
    onSelectExportFolder: (uri: String?, label: String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching { context.contentResolver.takePersistableUriPermission(uri, flags) }
            val docId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
            val readableLabel = if (docId != null && docId.startsWith("primary:")) {
                "/storage/emulated/0/" + docId.removePrefix("primary:")
            } else {
                docId ?: uri.toString()
            }
            onSelectExportFolder(uri.toString(), readableLabel)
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
                    val groupedPatterns = remember(uiState.availablePatterns) {
                        uiState.availablePatterns.groupBy { inferPatternCategory(it) }
                    }
                    val categories = remember(groupedPatterns) {
                        PostureState.entries.filter { groupedPatterns.containsKey(it) }
                    }
                    var selectedCategory by remember(uiState.selectedPattern, categories) {
                        mutableStateOf(
                            uiState.selectedPattern?.let(::inferPatternCategory)
                                ?.takeIf { groupedPatterns.containsKey(it) }
                                ?: categories.firstOrNull()
                                ?: PostureState.UNKNOWN
                        )
                    }
                    val filesInCategory = groupedPatterns[selectedCategory].orEmpty()

                    Text("1. 選擇動作分類", style = MaterialTheme.typography.labelLarge)
                    Spacer(modifier = Modifier.height(4.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        categories.forEach { category ->
                            val count = groupedPatterns[category]?.size ?: 0
                            FilterChip(
                                selected = selectedCategory == category,
                                onClick = {
                                    selectedCategory = category
                                    val firstInCat = groupedPatterns[category]?.firstOrNull()
                                    if (firstInCat != null &&
                                        uiState.selectedPattern?.let(::inferPatternCategory) != category
                                    ) {
                                        onSelectPattern(firstInCat)
                                    }
                                },
                                label = { Text("${category.displayNameZh} ($count)") }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "2. 選擇序列檔案 (${filesInCategory.size} 筆)",
                        style = MaterialTheme.typography.labelLarge
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        filesInCategory.forEach { fileName ->
                            FilterChip(
                                selected = uiState.selectedPattern == fileName,
                                onClick = { onSelectPattern(fileName) },
                                label = { Text(formatPatternChipLabel(fileName, selectedCategory)) }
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
                val confPct = (uiState.currentConfidence * 100).toInt()
                Text(
                    text = "模型辨識：${uiState.currentPosture.displayNameZh} ($confPct%)  |  Δh：$deltaText",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    text = "CSV 標籤：${uiState.replayExpectedPosture.displayNameZh}",
                    style = MaterialTheme.typography.bodySmall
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
                Text(
                    text = "儲存資料夾：${uiState.preferences.exportFolderLabel}",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            val initialUri = Uri.parse(
                                "content://com.android.externalstorage.documents/document/primary%3Apatterns"
                            )
                            folderPickerLauncher.launch(initialUri)
                        },
                        enabled = !uiState.isRecording,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("選擇資料夾 (/storage/.../patterns)")
                    }
                    if (uiState.preferences.exportFolderUri != null) {
                        OutlinedButton(
                            onClick = {
                                onSelectExportFolder(null, AppPreferences.DEFAULT_EXPORT_FOLDER_LABEL)
                            },
                            enabled = !uiState.isRecording
                        ) {
                            Text("重設預設")
                        }
                    }
                }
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

private fun inferPatternCategory(fileName: String): PostureState {
    val lower = fileName.lowercase()
    return when {
        lower.startsWith("fall_detected") || lower.startsWith("sample_fall") -> PostureState.FALL_DETECTED
        lower.startsWith("lie_transition") -> PostureState.LIE_TRANSITION
        lower.startsWith("sit_transition") -> PostureState.SIT_TRANSITION
        lower.startsWith("stairs_up") -> PostureState.STAIRS_UP
        lower.startsWith("stairs_down") -> PostureState.STAIRS_DOWN
        lower.startsWith("running") -> PostureState.RUNNING
        lower.startsWith("walking") -> PostureState.WALKING
        lower.startsWith("standing") || lower.startsWith("sample_standing") -> PostureState.STANDING
        else -> PostureState.UNKNOWN
    }
}

private fun formatPatternChipLabel(fileName: String, category: PostureState): String {
    val noExt = fileName.removeSuffix(".csv")
    val prefix = "${category.name.lowercase()}_"
    return if (noExt.startsWith(prefix)) {
        noExt.removePrefix(prefix)
    } else {
        noExt
    }
}
