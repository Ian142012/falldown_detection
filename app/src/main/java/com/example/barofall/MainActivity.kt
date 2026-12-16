package com.example.barofall

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Height
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.barofall.domain.alert.AlertPhase
import com.example.barofall.ui.BaroFallViewModel
import com.example.barofall.ui.alert.CaregiverIncomingAlertDialog
import com.example.barofall.ui.alert.FallAlertOverlay
import com.example.barofall.ui.calibration.CalibrationScreen
import com.example.barofall.ui.monitor.MonitorScreen
import com.example.barofall.ui.replay.ReplayScreen
import com.example.barofall.ui.settings.SettingsScreen
import com.example.barofall.ui.theme.BaroFallTheme

enum class AppTab(
    val route: String,
    val label: String,
    val icon: ImageVector
) {
    MONITOR("monitor", "即時監測", Icons.Filled.Analytics),
    CALIBRATION("calibration", "氣壓校準", Icons.Filled.Height),
    REPLAY("replay", "離線重播", Icons.Filled.PlayArrow),
    SETTINGS("settings", "設定", Icons.Filled.Settings)
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            BaroFallTheme {
                BaroFallApp()
            }
        }
    }
}

@Composable
fun BaroFallApp(viewModel: BaroFallViewModel = viewModel()) {
    val navController = rememberNavController()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val context = androidx.compose.ui.platform.LocalContext.current

    LaunchedEffect(uiState.alertStatus.phase) {
        val activity = context as? ComponentActivity ?: return@LaunchedEffect
        val isCountdown = uiState.alertStatus.phase == AlertPhase.FALL_COUNTDOWN
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            activity.setShowWhenLocked(isCountdown)
            activity.setTurnScreenOn(isCountdown)
        }
    }

    fun navigateToTab(tab: AppTab) {
        navController.navigate(tab.route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            bottomBar = {
                NavigationBar {
                    AppTab.entries.forEach { tab ->
                        NavigationBarItem(
                            selected = currentRoute == tab.route,
                            onClick = { navigateToTab(tab) },
                            icon = { Icon(tab.icon, contentDescription = tab.label) },
                            label = { Text(tab.label) }
                        )
                    }
                }
            }
        ) { innerPadding ->
            NavHost(
                navController = navController,
                startDestination = AppTab.MONITOR.route,
                modifier = Modifier.padding(innerPadding)
            ) {
                composable(AppTab.MONITOR.route) {
                    MonitorScreen(
                        uiState = uiState,
                        onStartMonitoring = viewModel::startMonitoring,
                        onStopMonitoring = viewModel::stopMonitoring,
                        onSimulateFallAlert = viewModel::simulateFallAlert,
                        onGoToReplay = { navigateToTab(AppTab.REPLAY) },
                        onGoToCalibration = { navigateToTab(AppTab.CALIBRATION) }
                    )
                }
                composable(AppTab.CALIBRATION.route) {
                    CalibrationScreen(
                        uiState = uiState,
                        onStartCalibration = viewModel::startGroundCalibration
                    )
                }
                composable(AppTab.REPLAY.route) {
                    ReplayScreen(
                        uiState = uiState,
                        onSelectPattern = viewModel::selectPattern,
                        onSetSpeed = viewModel::setReplaySpeed,
                        onStartReplay = viewModel::startReplay,
                        onStopReplay = viewModel::stopReplay,
                        onSelectRecordingLabel = viewModel::setRecordingLabel,
                        onStartRecording = viewModel::startRecording,
                        onStopAndExportRecording = viewModel::stopAndExportRecording,
                        onSelectExportFolder = viewModel::updateExportFolder
                    )
                }
                composable(AppTab.SETTINGS.route) {
                    SettingsScreen(
                        uiState = uiState,
                        onRoleChange = viewModel::updateRole,
                        onCaregiverSelected = viewModel::updateCaregiver,
                        onSaveLanBinding = viewModel::updateLanBinding,
                        onPingCaregiver = viewModel::pingCaregiver,
                        onRefreshLocalIp = viewModel::refreshLocalIp,
                        onToggleReceiver = viewModel::toggleCaregiverReceiver,
                        onSaveDetectorSettings = viewModel::updateDetectorSettings
                    )
                }
            }
        }

        FallAlertOverlay(
            uiState = uiState,
            onCancelAlert = viewModel::cancelFallAlert,
            onTriggerImmediate = viewModel::triggerImmediateAlert,
            onManualDialCaregiver = viewModel::manualDialCaregiver,
            onAcknowledgeDispatched = viewModel::acknowledgeDispatchedAlert
        )

        uiState.incomingCaregiverAlert?.let { incoming ->
            CaregiverIncomingAlertDialog(
                incoming = incoming,
                onDismiss = viewModel::dismissIncomingCaregiverAlert
            )
        }
    }
}
