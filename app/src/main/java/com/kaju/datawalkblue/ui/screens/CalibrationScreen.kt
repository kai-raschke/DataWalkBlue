package com.kaju.datawalkblue.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kaju.datawalkblue.util.DistanceEstimator

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalibrationScreen(
    onNavigateBack: () -> Unit,
    onStartScan: () -> Unit,
    onStopScan: () -> Unit,
    isScanning: Boolean = false,
    scannedDevices: List<BluetoothDevice> = emptyList(),
    selectedDevice: BluetoothDevice? = null,
    onDeviceSelected: (BluetoothDevice) -> Unit = {},
    calibrationDistance: Float = 1.0f,
    onDistanceChanged: (Float) -> Unit = {},
    kalmanProcessNoise: Double = 0.125,
    kalmanMeasurementNoise: Double = 4.0,
    onKalmanProcessNoiseChanged: (Double) -> Unit = {},
    onKalmanMeasurementNoiseChanged: (Double) -> Unit = {},
    distanceRssiAt1m: Int = -59,
    distancePathLossExponent: Double = 2.0,
    onDistanceRssiAt1mChanged: (Int) -> Unit = {},
    onDistancePathLossExponentChanged: (Double) -> Unit = {},
    onCalibrate: () -> Unit = {},
    isCalibrating: Boolean = false,
    calibrationProgress: String = "",
    onResetToDefaults: () -> Unit = {}
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Calibration") },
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
                .verticalScroll(rememberScrollState())
        ) {
            // Kalman Filter Settings
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp)
                ) {
                    Text(
                        text = "Kalman Filter Settings",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    
                    Spacer(modifier = Modifier.height(16.dp))
                    
                    // Process Noise
                    Text(
                        text = "Process Noise: ${kalmanProcessNoise}",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Slider(
                        value = kalmanProcessNoise.toFloat(),
                        onValueChange = { onKalmanProcessNoiseChanged(it.toDouble()) },
                        valueRange = 0.001f..1.0f,
                        modifier = Modifier.fillMaxWidth()
                    )
                    
                    Spacer(modifier = Modifier.height(16.dp))
                    
                    // Measurement Noise
                    Text(
                        text = "Measurement Noise: ${kalmanMeasurementNoise}",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Slider(
                        value = kalmanMeasurementNoise.toFloat(),
                        onValueChange = { onKalmanMeasurementNoiseChanged(it.toDouble()) },
                        valueRange = 0.1f..10.0f,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            // Distance Estimator Settings
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp)
                ) {
                    Text(
                        text = "Distance Estimator Settings",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    
                    Spacer(modifier = Modifier.height(16.dp))
                    
                    // RSSI at 1m
                    Text(
                        text = "RSSI at 1m: ${distanceRssiAt1m} dBm",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Slider(
                        value = distanceRssiAt1m.toFloat(),
                        onValueChange = { onDistanceRssiAt1mChanged(it.toInt()) },
                        valueRange = -100f..-30f,
                        modifier = Modifier.fillMaxWidth()
                    )
                    
                    Spacer(modifier = Modifier.height(16.dp))
                    
                    // Path Loss Exponent
                    Text(
                        text = "Path Loss Exponent: ${distancePathLossExponent}",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Slider(
                        value = distancePathLossExponent.toFloat(),
                        onValueChange = { onDistancePathLossExponentChanged(it.toDouble()) },
                        valueRange = 1.0f..4.0f,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            // Device Scanning
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp)
                ) {
                    Text(
                        text = "Device Selection",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    
                    Spacer(modifier = Modifier.height(16.dp))
                    
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = if (isScanning) onStopScan else onStartScan,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = if (isScanning) Icons.Default.Stop else Icons.Default.Search,
                                contentDescription = null
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(if (isScanning) "Stop Scan" else "Start Scan")
                        }
                    }
                    
                    if (selectedDevice != null) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "Selected: ${selectedDevice.name}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    
                    if (scannedDevices.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(12.dp))
                        LazyColumn(
                            modifier = Modifier.height(200.dp)
                        ) {
                            items(scannedDevices) { device ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    RadioButton(
                                        selected = selectedDevice == device,
                                        onClick = { onDeviceSelected(device) }
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = device.name,
                                            style = MaterialTheme.typography.bodyMedium
                                        )
                                        Text(
                                            text = "RSSI: ${device.rssi} dBm",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Text(
                                            text = "MAC: ${device.address}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Distance Calibration
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp)
                ) {
                    Text(
                        text = "Distance Calibration",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    
                    Spacer(modifier = Modifier.height(16.dp))
                    
                    Text(
                        text = "Reference Distance: ${calibrationDistance}m",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Slider(
                        value = calibrationDistance,
                        onValueChange = onDistanceChanged,
                        valueRange = 0.5f..20.0f,
                        modifier = Modifier.fillMaxWidth()
                    )
                    
                    Spacer(modifier = Modifier.height(8.dp))
                    
                    Text(
                        text = "Place the selected device exactly ${calibrationDistance}m away from your phone",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Calibrate Button
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp)
                ) {
                    Button(
                        onClick = onCalibrate,
                        enabled = selectedDevice != null && !isCalibrating,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (isCalibrating) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        Text(if (isCalibrating) "Calibrating..." else "Calibrate")
                    }
                    
                    if (selectedDevice == null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "Please select a device to calibrate",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    
                    if (calibrationProgress.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = calibrationProgress,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isCalibrating) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    
                    Spacer(modifier = Modifier.height(8.dp))
                    
                    OutlinedButton(
                        onClick = onResetToDefaults,
                        enabled = !isCalibrating,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Reset to Defaults")
                    }
                }
            }
            
            Spacer(modifier = Modifier.height(32.dp))
        }
    }
}

data class BluetoothDevice(
    val address: String,
    val name: String,
    val rssi: Int
)
