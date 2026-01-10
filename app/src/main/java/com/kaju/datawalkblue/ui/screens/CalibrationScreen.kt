package com.kaju.datawalkblue.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.kaju.datawalkblue.data.preferences.CalibrationPreferences
import com.kaju.datawalkblue.ui.viewmodel.CalibrationViewModel
import com.kaju.datawalkblue.util.EstimatorMode
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.FlowPreview
import java.util.Locale
import kotlin.math.roundToInt

enum class CalibrationTab(val label: String) {
    DeviceSelection("Device"),
    Map("Map"),
    Parameters("Params"),
    Calibration("Calibrate"),
    Metrics("Metrics")
}

enum class DeviceSort(val label: String) {
    Name("Name"),
    Rssi("RSSI"),
    Mac("Mac")
}

enum class DeviceFilterMode(val label: String) {
    Name("Name"),
    Mac("Mac")
}

@OptIn(ExperimentalMaterial3Api::class, FlowPreview::class)
@Composable
fun CalibrationScreen(
    onNavigateBack: () -> Unit,
    onNavigateToWizard: () -> Unit = {},
    onStartScan: () -> Unit,
    onStopScan: () -> Unit,
    isLiveTracking: Boolean = false,
    onToggleLiveTracking: (Boolean) -> Unit = {},
    isScanning: Boolean = false,
    scannedDevices: List<BluetoothDevice> = emptyList(),
    selectedDevice: BluetoothDevice? = null,
    onDeviceSelected: (BluetoothDevice) -> Unit = {},
    selectedMode: EstimatorMode = EstimatorMode.BASELINE,
    onSelectedModeChanged: (EstimatorMode) -> Unit = {},
    phoneLocation: CalibrationViewModel.PhoneLocation? = null,
    baselineEstimate: com.kaju.datawalkblue.util.estimation.DeviceEstimate? = null,
    ekfEstimate: com.kaju.datawalkblue.util.estimation.DeviceEstimate? = null,
    particleEstimate: com.kaju.datawalkblue.util.estimation.DeviceEstimate? = null,
    metrics: List<CalibrationViewModel.EstimatorMetrics> = emptyList(),
    compassBearing: Float = 0f,
    calibrationDistance: Float = 1.0f,
    onDistanceChanged: (Float) -> Unit = {},
    kalmanProcessNoise: Double = 0.125,
    kalmanMeasurementNoise: Double = 4.0,
    autoRssiMeasurementNoise: Boolean = true,
    onKalmanProcessNoiseChanged: (Double) -> Unit = {},
    onKalmanMeasurementNoiseChanged: (Double) -> Unit = {},
    onAutoRssiMeasurementNoiseChanged: (Boolean) -> Unit = {},
    distanceRssiAt1m: Int = -59,
    distancePathLossExponent: Double = 2.0,
    onDistanceRssiAt1mChanged: (Int) -> Unit = {},
    onDistancePathLossExponentChanged: (Double) -> Unit = {},
    ekfProcessNoisePosition: Double = 1.0,
    ekfProcessNoiseVelocity: Double = 0.5,
    ekfMeasurementNoise: Double = 5.0,
    autoEkfMeasurementNoise: Boolean = true,
    ekfMaxVelocity: Double = 2.0,
    onEkfProcessNoisePositionChanged: (Double) -> Unit = {},
    onEkfProcessNoiseVelocityChanged: (Double) -> Unit = {},
    onEkfMeasurementNoiseChanged: (Double) -> Unit = {},
    onAutoEkfMeasurementNoiseChanged: (Boolean) -> Unit = {},
    onEkfMaxVelocityChanged: (Double) -> Unit = {},
    particleCount: Int = 200,
    particleProcessNoise: Double = 1.5,
    particleResampleThreshold: Double = 0.5,
    particleVelocityBound: Double = 3.0,
    onParticleCountChanged: (Int) -> Unit = {},
    onParticleProcessNoiseChanged: (Double) -> Unit = {},
    onParticleResampleThresholdChanged: (Double) -> Unit = {},
    onParticleVelocityBoundChanged: (Double) -> Unit = {},
    onCalibrate: () -> Unit = {},
    isCalibrating: Boolean = false,
    calibrationProgress: String = "",
    onResetToDefaults: () -> Unit = {}
) {
    val minRssiToInclude = -80

    val tabs = remember {
        listOf(
            CalibrationTab.DeviceSelection,
            CalibrationTab.Map,
            CalibrationTab.Parameters,
            CalibrationTab.Calibration,
            CalibrationTab.Metrics
        )
    }

    var selectedTabIndex by remember { mutableIntStateOf(0) }
    val selectedTab = tabs[selectedTabIndex]
    val isDeviceSelected = selectedDevice != null
    val selectedAddress = selectedDevice?.address
    val isRestrictedTab =
        selectedTab == CalibrationTab.Map || selectedTab == CalibrationTab.Calibration || selectedTab == CalibrationTab.Metrics

    var deviceSort by remember { mutableStateOf(DeviceSort.Name) }
    var deviceFilterMode by remember { mutableStateOf(DeviceFilterMode.Name) }
    var deviceFilterQuery by remember { mutableStateOf("") }

    // Once a device is "good enough" once, keep it in the list (even if RSSI dips later).
    var eligibleAddresses by remember { mutableStateOf(setOf<String>()) }
    LaunchedEffect(scannedDevices) {
        val newlyEligible = scannedDevices
            .asSequence()
            .filter { it.rssi > minRssiToInclude }
            .map { it.address }
            .toSet()
        if (newlyEligible.isNotEmpty()) {
            eligibleAddresses = eligibleAddresses + newlyEligible
        }
    }

    val visibleDevicesUnsorted = remember(scannedDevices, eligibleAddresses, deviceFilterMode, deviceFilterQuery) {
        val q = deviceFilterQuery.trim().lowercase(Locale.getDefault())
        scannedDevices
            .asSequence()
            .filter { it.address in eligibleAddresses || it.rssi > minRssiToInclude }
            .filter { dev ->
                if (q.isBlank()) return@filter true
                when (deviceFilterMode) {
                    DeviceFilterMode.Name -> dev.name.lowercase(Locale.getDefault()).contains(q)
                    DeviceFilterMode.Mac -> dev.address.lowercase(Locale.getDefault()).contains(q)
                }
            }
            .toList()
    }

    // For RSSI sorting, debounce reordering to reduce flicker (but RSSI values still update).
    var rssiSortedAddresses by remember { mutableStateOf<List<String>>(emptyList()) }
    val deviceByAddress = remember(scannedDevices) { scannedDevices.associateBy { it.address } }

    LaunchedEffect(deviceSort, deviceFilterMode, deviceFilterQuery, eligibleAddresses) {
        if (deviceSort != DeviceSort.Rssi) return@LaunchedEffect

        snapshotFlow {
            // Read Compose state inside snapshotFlow so it re-emits when these change.
            val q = deviceFilterQuery.trim().lowercase(Locale.getDefault())
            val base = scannedDevices
                .asSequence()
                .filter { it.address in eligibleAddresses || it.rssi > minRssiToInclude }
                .filter { dev ->
                    if (q.isBlank()) return@filter true
                    when (deviceFilterMode) {
                        DeviceFilterMode.Name -> dev.name.lowercase(Locale.getDefault()).contains(q)
                        DeviceFilterMode.Mac -> dev.address.lowercase(Locale.getDefault()).contains(q)
                    }
                }
                .toList()
            base.map { it.address to it.rssi }
        }
            .debounce(2000)
            .map {
                visibleDevicesUnsorted
                    .sortedWith(compareByDescending<BluetoothDevice> { it.rssi }.thenBy { it.address })
                    .map { it.address }
            }
            .collectLatest { order ->
                rssiSortedAddresses = order
            }
    }

    val displayDevices = remember(
        visibleDevicesUnsorted,
        deviceSort,
        rssiSortedAddresses,
        deviceByAddress
    ) {
        when (deviceSort) {
            DeviceSort.Name -> visibleDevicesUnsorted.sortedWith(compareBy({ it.name.lowercase(Locale.getDefault()) }, { it.address }))
            DeviceSort.Mac -> visibleDevicesUnsorted.sortedBy { it.address }
            DeviceSort.Rssi -> {
                val addresses = if (rssiSortedAddresses.isNotEmpty()) {
                    rssiSortedAddresses
                } else {
                    visibleDevicesUnsorted
                        .sortedWith(compareByDescending<BluetoothDevice> { it.rssi }.thenBy { it.address })
                        .map { it.address }
                }
                addresses.mapNotNull { deviceByAddress[it] }
            }
        }
    }

    // Keep tab state valid if device is cleared.
    LaunchedEffect(isDeviceSelected) {
        if (!isDeviceSelected && isRestrictedTab) {
            selectedTabIndex = 0
        }
    }

    // Live tracking should start immediately after device selection and remain on across tabs
    // (so Metrics and Parameters can be observed live).
    LaunchedEffect(selectedDevice) {
        onToggleLiveTracking(selectedDevice != null)
    }

    // --- Slim metrics (distance only) ---
    val distanceByMode = remember(metrics) {
        metrics.associateBy({ it.mode }, { it.distanceMeters })
    }

    fun formatDistance(mode: EstimatorMode): String {
        val d = distanceByMode[mode]
        return if (d != null) String.format("%.1fm", d) else "—"
    }

    @Composable
    fun SliderWithReset(
        label: String,
        valueText: String,
        value: Float,
        valueRange: ClosedFloatingPointRange<Float>,
        onValueChange: (Float) -> Unit,
        onReset: () -> Unit
    ) {
        Text("$label: $valueText")
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Slider(
                value = value,
                onValueChange = onValueChange,
                valueRange = valueRange,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = onReset) {
                Icon(Icons.Default.Refresh, contentDescription = "Reset to default")
            }
        }
    }

    @Composable
    fun SwitchWithReset(
        label: String,
        description: String? = null,
        checked: Boolean,
        onCheckedChange: (Boolean) -> Unit,
        onReset: () -> Unit
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(label, fontWeight = FontWeight.SemiBold)
                if (!description.isNullOrBlank()) {
                    Text(
                        text = description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(
                    checked = checked,
                    onCheckedChange = onCheckedChange
                )
                IconButton(onClick = onReset) {
                    Icon(Icons.Default.Refresh, contentDescription = "Reset to default")
                }
            }
        }
    }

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
        ) {
            // Fixed header: estimation mode + slim metrics.
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 16.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Estimation Mode",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        SegmentedButton(
                            selected = selectedMode == EstimatorMode.BASELINE,
                            onClick = { onSelectedModeChanged(EstimatorMode.BASELINE) },
                            shape = SegmentedButtonDefaults.itemShape(index = 0, count = 3)
                        ) { Text("Baseline") }
                        SegmentedButton(
                            selected = selectedMode == EstimatorMode.EKF,
                            onClick = { onSelectedModeChanged(EstimatorMode.EKF) },
                            shape = SegmentedButtonDefaults.itemShape(index = 1, count = 3)
                        ) { Text("EKF") }
                        SegmentedButton(
                            selected = selectedMode == EstimatorMode.PARTICLE,
                            onClick = { onSelectedModeChanged(EstimatorMode.PARTICLE) },
                            shape = SegmentedButtonDefaults.itemShape(index = 2, count = 3)
                        ) { Text("Particle") }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("Baseline", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(formatDistance(EstimatorMode.BASELINE), fontWeight = FontWeight.SemiBold)
                        }
                        Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("EKF", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(formatDistance(EstimatorMode.EKF), fontWeight = FontWeight.SemiBold)
                        }
                        Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("Particle", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(formatDistance(EstimatorMode.PARTICLE), fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            ScrollableTabRow(
                selectedTabIndex = selectedTabIndex,
                edgePadding = 8.dp
            ) {
                tabs.forEachIndexed { idx, tab ->
                    val enabled = when (tab) {
                        CalibrationTab.Map,
                        CalibrationTab.Calibration,
                        CalibrationTab.Metrics -> isDeviceSelected
                        CalibrationTab.DeviceSelection,
                        CalibrationTab.Parameters -> true
                    }
                    Tab(
                        selected = selectedTabIndex == idx,
                        onClick = { if (enabled) selectedTabIndex = idx },
                        enabled = enabled,
                        text = { Text(tab.label, style = MaterialTheme.typography.labelSmall, maxLines = 1) }
                    )
                }
            }

            // Tab content (scrolls; header stays pinned)
            Box(modifier = Modifier.weight(1f)) {
                when (selectedTab) {
                    CalibrationTab.DeviceSelection -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(16.dp)
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text(
                                    text = "Device Selection",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold
                                )

                                Button(
                                    onClick = if (isScanning) onStopScan else onStartScan,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(
                                        imageVector = if (isScanning) Icons.Default.Stop else Icons.Default.Search,
                                        contentDescription = null
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(if (isScanning) "Stop Scan" else "Start Scan")
                                }

                                if (selectedDevice != null) {
                                    Text(
                                        text = "Selected: ${selectedDevice.name}  (${selectedDevice.address})",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OutlinedTextField(
                                        value = deviceFilterQuery,
                                        onValueChange = { deviceFilterQuery = it },
                                        modifier = Modifier.weight(1f),
                                        label = { Text("Filter") },
                                        singleLine = true,
                                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                        trailingIcon = {
                                            if (deviceFilterQuery.isNotBlank()) {
                                                IconButton(onClick = { deviceFilterQuery = "" }) {
                                                    Icon(Icons.Default.Clear, contentDescription = "Clear filter")
                                                }
                                            }
                                        }
                                    )
                                    FilterChip(
                                        selected = deviceFilterMode == DeviceFilterMode.Name,
                                        onClick = { deviceFilterMode = DeviceFilterMode.Name },
                                        label = { Text("Name") }
                                    )
                                    FilterChip(
                                        selected = deviceFilterMode == DeviceFilterMode.Mac,
                                        onClick = { deviceFilterMode = DeviceFilterMode.Mac },
                                        label = { Text("Mac") }
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Sort",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))

                                    var sortExpanded by remember { mutableStateOf(false) }
                                    Box {
                                        OutlinedButton(onClick = { sortExpanded = true }) {
                                            Text(deviceSort.label)
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Icon(Icons.Default.ArrowDropDown, contentDescription = "Open sort options")
                                        }
                                        DropdownMenu(
                                            expanded = sortExpanded,
                                            onDismissRequest = { sortExpanded = false }
                                        ) {
                                            DeviceSort.values().forEach { opt ->
                                                DropdownMenuItem(
                                                    text = { Text(opt.label) },
                                                    onClick = {
                                                        deviceSort = opt
                                                        sortExpanded = false
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }

                                Text(
                                    text = "Showing ${displayDevices.size} device(s) (kept once seen ≥ ${minRssiToInclude} dBm)",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            Spacer(modifier = Modifier.height(8.dp))

                            if (displayDevices.isEmpty()) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = "No eligible devices found.",
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = "Start a scan and move closer to the device you want to calibrate to.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            } else {
                                LazyColumn(
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(bottom = 24.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    items(
                                        items = displayDevices,
                                        key = { it.address }
                                    ) { device ->
                                        val isSelected = selectedAddress != null && selectedAddress == device.address
                                        Card(modifier = Modifier.fillMaxWidth()) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(12.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                RadioButton(
                                                    selected = isSelected,
                                                    onClick = { onDeviceSelected(device) }
                                                )
                                                Spacer(modifier = Modifier.width(8.dp))
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        device.name,
                                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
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
                    }

                    CalibrationTab.Map -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = "Live Comparison Map",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            CalibrationMapView(
                                phone = phoneLocation,
                                baseline = baselineEstimate,
                                ekf = ekfEstimate,
                                particle = particleEstimate,
                                selectedMode = selectedMode,
                                compassBearing = compassBearing,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text(
                                text = if (isLiveTracking) "Live tracking is active while this tab is open." else "Starting live tracking…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    CalibrationTab.Parameters -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = "Parameters",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )

                            when (selectedMode) {
                                EstimatorMode.BASELINE -> {
                                    Text("RSSI Kalman", fontWeight = FontWeight.SemiBold)
                                    SwitchWithReset(
                                        label = "Adaptive measurement noise",
                                        description = "Uses short-window RSSI variance to adjust filtering (floor = slider)",
                                        checked = autoRssiMeasurementNoise,
                                        onCheckedChange = onAutoRssiMeasurementNoiseChanged,
                                        onReset = { onAutoRssiMeasurementNoiseChanged(CalibrationPreferences.DEFAULT_AUTO_RSSI_MEASUREMENT_NOISE) }
                                    )
                                    SliderWithReset(
                                        label = "Process Noise",
                                        valueText = String.format("%.3f", kalmanProcessNoise),
                                        value = kalmanProcessNoise.toFloat(),
                                        valueRange = 0.001f..1.0f,
                                        onValueChange = { onKalmanProcessNoiseChanged(it.toDouble()) },
                                        onReset = { onKalmanProcessNoiseChanged(CalibrationPreferences.DEFAULT_KALMAN_PROCESS_NOISE.toDouble()) }
                                    )
                                    SliderWithReset(
                                        label = "Measurement Noise",
                                        valueText = String.format("%.2f", kalmanMeasurementNoise),
                                        value = kalmanMeasurementNoise.toFloat(),
                                        valueRange = 0.1f..10.0f,
                                        onValueChange = { onKalmanMeasurementNoiseChanged(it.toDouble()) },
                                        onReset = { onKalmanMeasurementNoiseChanged(CalibrationPreferences.DEFAULT_KALMAN_MEASUREMENT_NOISE.toDouble()) }
                                    )

                                    HorizontalDivider()

                                    Text("Distance Model", fontWeight = FontWeight.SemiBold)
                                    SliderWithReset(
                                        label = "RSSI at 1m",
                                        valueText = "${distanceRssiAt1m} dBm",
                                        value = distanceRssiAt1m.toFloat(),
                                        valueRange = -100f..-30f,
                                        onValueChange = { onDistanceRssiAt1mChanged(it.toInt()) },
                                        onReset = { onDistanceRssiAt1mChanged(CalibrationPreferences.DEFAULT_DISTANCE_RSSI_AT_1M) }
                                    )
                                    SliderWithReset(
                                        label = "Path Loss Exponent",
                                        valueText = String.format("%.2f", distancePathLossExponent),
                                        value = distancePathLossExponent.toFloat(),
                                        valueRange = 1.0f..4.0f,
                                        onValueChange = { onDistancePathLossExponentChanged(it.toDouble()) },
                                        onReset = { onDistancePathLossExponentChanged(CalibrationPreferences.DEFAULT_DISTANCE_PATH_LOSS_EXPONENT.toDouble()) }
                                    )
                                }

                                EstimatorMode.EKF -> {
                                    SwitchWithReset(
                                        label = "Adaptive measurement noise",
                                        description = "Inflates measurement noise from innovation stats (robust outdoors)",
                                        checked = autoEkfMeasurementNoise,
                                        onCheckedChange = onAutoEkfMeasurementNoiseChanged,
                                        onReset = { onAutoEkfMeasurementNoiseChanged(CalibrationPreferences.DEFAULT_AUTO_EKF_MEASUREMENT_NOISE) }
                                    )
                                    SliderWithReset(
                                        label = "Process Noise (Position)",
                                        valueText = String.format("%.2f", ekfProcessNoisePosition),
                                        value = ekfProcessNoisePosition.toFloat(),
                                        valueRange = 0.1f..10.0f,
                                        onValueChange = { onEkfProcessNoisePositionChanged(it.toDouble()) },
                                        onReset = { onEkfProcessNoisePositionChanged(CalibrationPreferences.DEFAULT_EKF_PROCESS_NOISE_POSITION.toDouble()) }
                                    )
                                    SliderWithReset(
                                        label = "Process Noise (Velocity)",
                                        valueText = String.format("%.2f", ekfProcessNoiseVelocity),
                                        value = ekfProcessNoiseVelocity.toFloat(),
                                        valueRange = 0.1f..10.0f,
                                        onValueChange = { onEkfProcessNoiseVelocityChanged(it.toDouble()) },
                                        onReset = { onEkfProcessNoiseVelocityChanged(CalibrationPreferences.DEFAULT_EKF_PROCESS_NOISE_VELOCITY.toDouble()) }
                                    )
                                    SliderWithReset(
                                        label = "Measurement Noise",
                                        valueText = "${String.format("%.2f", ekfMeasurementNoise)} m",
                                        value = ekfMeasurementNoise.toFloat(),
                                        valueRange = 0.5f..25.0f,
                                        onValueChange = { onEkfMeasurementNoiseChanged(it.toDouble()) },
                                        onReset = { onEkfMeasurementNoiseChanged(CalibrationPreferences.DEFAULT_EKF_MEASUREMENT_NOISE.toDouble()) }
                                    )
                                    SliderWithReset(
                                        label = "Max Velocity",
                                        valueText = "${String.format("%.2f", ekfMaxVelocity)} m/s",
                                        value = ekfMaxVelocity.toFloat(),
                                        valueRange = 0.5f..10.0f,
                                        onValueChange = { onEkfMaxVelocityChanged(it.toDouble()) },
                                        onReset = { onEkfMaxVelocityChanged(CalibrationPreferences.DEFAULT_EKF_MAX_VELOCITY.toDouble()) }
                                    )
                                }

                                EstimatorMode.PARTICLE -> {
                                    SliderWithReset(
                                        label = "Particle Count",
                                        valueText = particleCount.toString(),
                                        value = particleCount.toFloat(),
                                        valueRange = 50f..800f,
                                        onValueChange = { onParticleCountChanged(it.roundToInt().coerceIn(50, 800)) },
                                        onReset = { onParticleCountChanged(CalibrationPreferences.DEFAULT_PARTICLE_COUNT) }
                                    )
                                    SliderWithReset(
                                        label = "Process Noise",
                                        valueText = String.format("%.2f", particleProcessNoise),
                                        value = particleProcessNoise.toFloat(),
                                        valueRange = 0.2f..8.0f,
                                        onValueChange = { onParticleProcessNoiseChanged(it.toDouble()) },
                                        onReset = { onParticleProcessNoiseChanged(CalibrationPreferences.DEFAULT_PARTICLE_PROCESS_NOISE.toDouble()) }
                                    )
                                    SliderWithReset(
                                        label = "Resample Threshold",
                                        valueText = String.format("%.2f", particleResampleThreshold),
                                        value = particleResampleThreshold.toFloat(),
                                        valueRange = 0.1f..0.9f,
                                        onValueChange = { onParticleResampleThresholdChanged(it.toDouble()) },
                                        onReset = { onParticleResampleThresholdChanged(CalibrationPreferences.DEFAULT_PARTICLE_RESAMPLE_THRESHOLD.toDouble()) }
                                    )
                                    SliderWithReset(
                                        label = "Velocity Bound",
                                        valueText = "${String.format("%.2f", particleVelocityBound)} m/s",
                                        value = particleVelocityBound.toFloat(),
                                        valueRange = 0.5f..10.0f,
                                        onValueChange = { onParticleVelocityBoundChanged(it.toDouble()) },
                                        onReset = { onParticleVelocityBoundChanged(CalibrationPreferences.DEFAULT_PARTICLE_VELOCITY_BOUND.toDouble()) }
                                    )
                                }
                            }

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

                    CalibrationTab.Calibration -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = "Calibration",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )

                            Card(modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("Device to calibrate to", fontWeight = FontWeight.SemiBold)
                                    Text(selectedDevice?.name ?: "—")
                                    Text(
                                        text = selectedDevice?.address?.let { "MAC: $it" } ?: "MAC: —",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            Card(modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("Distance Calibration", fontWeight = FontWeight.SemiBold)
                                    Text(
                                        text = "Reference Distance: ${String.format("%.1f", calibrationDistance)}m",
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                    Slider(
                                        value = calibrationDistance,
                                        onValueChange = onDistanceChanged,
                                        valueRange = 0.5f..20.0f,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    Text(
                                        text = "Place the device exactly ${String.format("%.1f", calibrationDistance)}m away from your phone.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            Card(modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("Single method calibration", fontWeight = FontWeight.SemiBold)
                                    Text(
                                        text = "Calibrate only the currently selected estimation mode (${selectedMode.name}).",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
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
                                        Text(if (isCalibrating) "Calibrating…" else "Calibrate this method")
                                    }
                                    if (calibrationProgress.isNotEmpty()) {
                                        Text(
                                            text = calibrationProgress,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (isCalibrating) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }

                            Card(modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("Calibration Wizard (all methods)", fontWeight = FontWeight.SemiBold)
                                    Text(
                                        text = "Runs short trials to pick best parameters for Baseline, EKF and Particle.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    OutlinedButton(
                                        onClick = onNavigateToWizard,
                                        enabled = selectedDevice != null && !isCalibrating,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Icon(Icons.Default.AutoFixHigh, contentDescription = null)
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text("Open Calibration Wizard")
                                    }
                                }
                            }
                        }
                    }

                    CalibrationTab.Metrics -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = "Metrics",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )

                            val selected = selectedDevice
                            val selectedRssi = remember(scannedDevices, selected?.address) {
                                val addr = selected?.address ?: return@remember null
                                scannedDevices.firstOrNull { it.address == addr }?.rssi
                            }

                            Card(modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("Selected device", fontWeight = FontWeight.SemiBold)
                                    Text(selected?.name ?: "—")
                                    Text(
                                        text = selected?.address?.let { "MAC: $it" } ?: "MAC: —",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = selectedRssi?.let { "RSSI: $it dBm" } ?: "RSSI: —",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = "Selected estimator: ${selectedMode.name}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            if (metrics.isEmpty()) {
                                Text(
                                    text = "No live metrics yet. Start live tracking by selecting a device.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                Card(modifier = Modifier.fillMaxWidth()) {
                                    Column(modifier = Modifier.padding(16.dp)) {
                                        Text("Live Metrics", fontWeight = FontWeight.SemiBold)
                                        Spacer(modifier = Modifier.height(8.dp))

                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "Mode",
                                                modifier = Modifier.weight(1f),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Text(
                                                text = "Dist",
                                                modifier = Modifier.width(72.dp),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Text(
                                                text = "Bear",
                                                modifier = Modifier.width(56.dp),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Text(
                                                text = "Conf",
                                                modifier = Modifier.width(56.dp),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Text(
                                                text = "RMS",
                                                modifier = Modifier.width(72.dp),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Spacer(modifier = Modifier.height(6.dp))

                                        metrics.forEach { m ->
                                            val isSelected = m.mode == selectedMode
                                            val label = when (m.mode) {
                                                EstimatorMode.BASELINE -> "Baseline"
                                                EstimatorMode.EKF -> "EKF"
                                                EstimatorMode.PARTICLE -> "Particle"
                                            }
                                            val dist = m.distanceMeters?.let { String.format("%.1fm", it) } ?: "—"
                                            val bearing = m.bearingDegrees?.let { String.format("%.0f°", it) } ?: "—"
                                            val conf = m.confidence?.let { String.format("%.0f%%", it * 100.0) } ?: "—"
                                            val rms = m.rmsErrorMeters?.let { String.format("%.1f", it) } ?: "—"

                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = label,
                                                    modifier = Modifier.weight(1f),
                                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                                                )
                                                Text(dist, modifier = Modifier.width(72.dp))
                                                Text(bearing, modifier = Modifier.width(56.dp))
                                                Text(conf, modifier = Modifier.width(56.dp))
                                                Text(rms, modifier = Modifier.width(72.dp))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

data class BluetoothDevice(
    val address: String,
    val name: String,
    val rssi: Int
)
