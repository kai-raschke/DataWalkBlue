package com.kaju.datawalkblue.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kaju.datawalkblue.ui.viewmodel.CalibrationViewModel
import com.kaju.datawalkblue.util.EstimatorMode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalibrationWizardScreen(
    onNavigateBack: () -> Unit,
    compassBearing: Float,
    selectedDevice: BluetoothDevice?,
    phoneLocation: CalibrationViewModel.PhoneLocation?,
    baselineEstimate: com.kaju.datawalkblue.util.estimation.DeviceEstimate?,
    ekfEstimate: com.kaju.datawalkblue.util.estimation.DeviceEstimate?,
    particleEstimate: com.kaju.datawalkblue.util.estimation.DeviceEstimate?,
    selectedMode: EstimatorMode,
    calibrationDistance: Float,
    isWizardRunning: Boolean,
    isWizardPaused: Boolean,
    wizardMode: EstimatorMode?,
    wizardTrialIndex: Int,
    wizardTrialCount: Int,
    wizardStatus: String,
    wizardCurrentCandidateLabel: String?,
    wizardBest: CalibrationViewModel.WizardTrialResult?,
    wizardLast: CalibrationViewModel.WizardTrialResult?,
    kalmanProcessNoise: Double,
    kalmanMeasurementNoise: Double,
    autoRssiMeasurementNoise: Boolean,
    distanceRssiAt1m: Int,
    distancePathLossExponent: Double,
    ekfProcessNoisePosition: Double,
    ekfProcessNoiseVelocity: Double,
    ekfMeasurementNoise: Double,
    autoEkfMeasurementNoise: Boolean,
    ekfMaxVelocity: Double,
    particleCount: Int,
    particleProcessNoise: Double,
    particleResampleThreshold: Double,
    particleVelocityBound: Double,
    onStartWizard: () -> Unit,
    onPauseWizard: (Boolean) -> Unit,
    onStopWizard: () -> Unit
) {
    val view = LocalView.current
    DisposableEffect(view, isWizardRunning) {
        val oldKeepOn = view.keepScreenOn
        view.keepScreenOn = isWizardRunning
        onDispose { view.keepScreenOn = oldKeepOn }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Calibration Wizard") },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val deviceText = selectedDevice?.name ?: "No device selected"
                    Text("Device: $deviceText", fontWeight = FontWeight.SemiBold)
                    Text(
                        "Place the device at ${String.format("%.1f", calibrationDistance)}m, keep it stationary. Move the phone during each 10s trial.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val locText = if (phoneLocation == null) "—" else "${String.format("%.5f", phoneLocation.lat)}, ${String.format("%.5f", phoneLocation.lon)}"
                    Text(
                        "Phone: $locText   Heading: ${String.format("%.0f°", compassBearing)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Live Preview", fontWeight = FontWeight.SemiBold)
                    CalibrationMapView(
                        phone = phoneLocation,
                        baseline = baselineEstimate,
                        ekf = ekfEstimate,
                        particle = particleEstimate,
                        selectedMode = selectedMode,
                        compassBearing = compassBearing,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (!isWizardRunning) {
                    Button(
                        onClick = onStartWizard,
                        enabled = selectedDevice != null,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Start")
                    }
                } else {
                    OutlinedButton(
                        onClick = { onPauseWizard(!isWizardPaused) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = if (isWizardPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                            contentDescription = null
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(if (isWizardPaused) "Resume" else "Pause")
                    }
                    Button(
                        onClick = onStopWizard,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Stop, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Stop")
                    }
                }
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val modeText = wizardMode?.name ?: "—"
                    val trialText = if (wizardTrialCount > 0) "$wizardTrialIndex/$wizardTrialCount" else wizardTrialIndex.toString()
                    Text("Method: $modeText   Trial: $trialText", fontWeight = FontWeight.SemiBold)
                    if (!wizardCurrentCandidateLabel.isNullOrBlank()) {
                        Text("Testing: $wizardCurrentCandidateLabel", style = MaterialTheme.typography.bodySmall)
                    }
                    if (wizardStatus.isNotBlank()) {
                        Text(wizardStatus, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Parameters under test", fontWeight = FontWeight.SemiBold)
                    when (wizardMode) {
                        EstimatorMode.BASELINE -> {
                            Text("Kalman PN: ${String.format("%.3f", kalmanProcessNoise)}   MN: ${String.format("%.2f", kalmanMeasurementNoise)}   Adaptive: $autoRssiMeasurementNoise", style = MaterialTheme.typography.bodySmall)
                            Text("RSSI@1m: $distanceRssiAt1m dBm   PLE: ${String.format("%.2f", distancePathLossExponent)}", style = MaterialTheme.typography.bodySmall)
                        }
                        EstimatorMode.EKF -> {
                            Text("Qpos: ${String.format("%.2f", ekfProcessNoisePosition)}   Qvel: ${String.format("%.2f", ekfProcessNoiseVelocity)}", style = MaterialTheme.typography.bodySmall)
                            Text("R: ${String.format("%.2f", ekfMeasurementNoise)}   Adaptive: $autoEkfMeasurementNoise   Vmax: ${String.format("%.2f", ekfMaxVelocity)}", style = MaterialTheme.typography.bodySmall)
                        }
                        EstimatorMode.PARTICLE -> {
                            Text("N: $particleCount   Q: ${String.format("%.2f", particleProcessNoise)}   Resample: ${String.format("%.2f", particleResampleThreshold)}", style = MaterialTheme.typography.bodySmall)
                            Text("Vbound: ${String.format("%.2f", particleVelocityBound)}", style = MaterialTheme.typography.bodySmall)
                        }
                        null -> {
                            Text("—", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.Top
            ) {
                Card(modifier = Modifier.weight(1f)) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Last", fontWeight = FontWeight.SemiBold)
                        if (wizardLast == null) {
                            Text("—", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else {
                            Text(wizardLast.candidateLabel, style = MaterialTheme.typography.bodySmall)
                            Text("Score: ${String.format("%.1f%%", wizardLast.score.normalized * 100.0)}", style = MaterialTheme.typography.bodySmall)
                            Text("Pos err: ${String.format("%.2fm", wizardLast.score.meanPositionErrorM)}", style = MaterialTheme.typography.bodySmall)
                            Text("Range err: ${String.format("%.2fm", wizardLast.score.meanRangeErrorM)}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                Card(modifier = Modifier.weight(1f)) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Best", fontWeight = FontWeight.SemiBold)
                        if (wizardBest == null) {
                            Text("—", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else {
                            Text(wizardBest.candidateLabel, style = MaterialTheme.typography.bodySmall)
                            Text("Score: ${String.format("%.1f%%", wizardBest.score.normalized * 100.0)}", style = MaterialTheme.typography.bodySmall)
                            Text("Pos err: ${String.format("%.2fm", wizardBest.score.meanPositionErrorM)}", style = MaterialTheme.typography.bodySmall)
                            Text("Range err: ${String.format("%.2fm", wizardBest.score.meanRangeErrorM)}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(2.dp))
        }
    }
}

