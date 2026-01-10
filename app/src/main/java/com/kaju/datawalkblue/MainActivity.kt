package com.kaju.datawalkblue

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.kaju.datawalkblue.service.TrackingService
import com.kaju.datawalkblue.ui.navigation.Screen
import com.kaju.datawalkblue.ui.screens.*
import com.kaju.datawalkblue.ui.theme.DataWalkBlueTheme
import com.kaju.datawalkblue.ui.viewmodel.CalibrationViewModel
import com.kaju.datawalkblue.ui.viewmodel.CalibrationViewModelFactory
import com.kaju.datawalkblue.ui.viewmodel.MainViewModel
import com.kaju.datawalkblue.data.model.DownloadMode
import com.kaju.datawalkblue.util.HeadingProvider
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private var _trackingService = mutableStateOf<TrackingService?>(null)
    private var _permissionRefreshTick = mutableStateOf(0)
    private var serviceBound = false
    private var headingProvider: HeadingProvider? = null
    private var _compassBearing = mutableStateOf(0f)

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as TrackingService.LocalBinder
            _trackingService.value = binder.getService()
            serviceBound = true
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            _trackingService.value = null
            serviceBound = false
        }
    }

    private val requiredPermissions = mutableListOf(
        Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.ACCESS_COARSE_LOCATION,
        Manifest.permission.BLUETOOTH_SCAN,
        Manifest.permission.BLUETOOTH_CONNECT
    ).apply {
        add(Manifest.permission.UWB_RANGING)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val allGranted = permissions.values.all { it }
        if (allGranted) {
            requestBackgroundLocationIfNeeded()
            _permissionRefreshTick.value = _permissionRefreshTick.value + 1
        }
    }

    private val backgroundLocationLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        _permissionRefreshTick.value = _permissionRefreshTick.value + 1
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            DataWalkBlueTheme {
                val viewModel: MainViewModel = viewModel()
                val trackingService by _trackingService
                val permissionRefreshTick by _permissionRefreshTick
                val compassBearing by _compassBearing
                DataWalkApp(
                    viewModel = viewModel,
                    onRequestPermissions = { requestPermissions() },
                    onStartTracking = { startTracking() },
                    onStopTracking = { stopTracking() },
                    trackingService = trackingService,
                    permissionRefreshTick = permissionRefreshTick,
                    compassBearing = compassBearing
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        Intent(this, TrackingService::class.java).also { intent ->
            bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
        }

        if (headingProvider == null) {
            headingProvider = HeadingProvider(this)
        }
        headingProvider?.start { headingDeg ->
            _compassBearing.value = headingDeg
        }
    }

    override fun onStop() {
        super.onStop()
        headingProvider?.stop()
        if (serviceBound) {
            unbindService(serviceConnection)
            serviceBound = false
        }
    }

    private fun requestPermissions() {
        val permissionsToRequest = requiredPermissions.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (permissionsToRequest.isNotEmpty()) {
            permissionLauncher.launch(permissionsToRequest.toTypedArray())
        } else {
            requestBackgroundLocationIfNeeded()
        }
    }

    private fun requestBackgroundLocationIfNeeded() {
        if (ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.ACCESS_BACKGROUND_LOCATION
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            backgroundLocationLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        }
    }

    private fun hasRequiredPermissions(): Boolean {
        return requiredPermissions.all {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun startTracking() {
        if (!hasRequiredPermissions()) {
            requestPermissions()
            return
        }
        
        Intent(this, TrackingService::class.java).apply {
            action = TrackingService.ACTION_START_TRACKING
        }.also {
            startForegroundService(it)
        }
    }

    private fun stopTracking() {
        Intent(this, TrackingService::class.java).apply {
            action = TrackingService.ACTION_STOP_TRACKING
        }.also {
            startService(it)
        }
    }
}

@Composable
fun DataWalkApp(
    viewModel: MainViewModel,
    onRequestPermissions: () -> Unit,
    onStartTracking: () -> Unit,
    onStopTracking: () -> Unit,
    trackingService: TrackingService?,
    permissionRefreshTick: Int,
    compassBearing: Float
) {
    val navController = rememberNavController()
    
    val prefs = androidx.compose.ui.platform.LocalContext.current
        .getSharedPreferences("datawalk_prefs", Context.MODE_PRIVATE)
    var hasConsented by remember { mutableStateOf(prefs.getBoolean("has_consented", false)) }

    val locationCount by viewModel.locationCount.collectAsState()
    val uniqueDeviceCount by viewModel.uniqueDeviceCount.collectAsState()
    val recentDetections by viewModel.recentDetections.collectAsState()
    val allLocations by viewModel.allLocations.collectAsState()
    val allSessions by viewModel.allSessions.collectAsState()
    val currentLocation by viewModel.currentLocation.collectAsState()
    val mapData by viewModel.mapData.collectAsState()
    val mapCacheInfo by viewModel.mapCacheInfo.collectAsState()
    val deviceLocations by viewModel.deviceLocations.collectAsState()
    val estimatorMode by viewModel.estimatorMode.collectAsState()

    val trackingState by trackingService?.trackingState?.collectAsState() 
        ?: remember { mutableStateOf(TrackingService.TrackingState()) }
    val serviceCurrentLocation by trackingService?.currentLocation?.collectAsState()
        ?: remember { mutableStateOf(null) }
    val recentDevices by trackingService?.recentDevices?.collectAsState()
        ?: remember { mutableStateOf(emptyList()) }
    val uwbRangingData by trackingService?.uwbRangingData?.collectAsState()
        ?: remember { mutableStateOf(emptyMap()) }
    val uwbCapableDeviceIds by trackingService?.uwbCapableDeviceIds?.collectAsState()
        ?: remember { mutableStateOf(emptySet()) }

    LaunchedEffect(serviceCurrentLocation) {
        serviceCurrentLocation?.let { viewModel.updateCurrentLocation(it) }
    }

    LaunchedEffect(trackingState.isTracking) {
        viewModel.setTrackingState(trackingState.isTracking)
        viewModel.setActiveSessionId(trackingState.sessionId)
    }

    LaunchedEffect(uwbRangingData) {
        viewModel.updateUwbRangingData(uwbRangingData)
    }

    LaunchedEffect(uwbCapableDeviceIds) {
        viewModel.updateUwbCapableDevices(uwbCapableDeviceIds)
    }

    LaunchedEffect(compassBearing, trackingService) {
        viewModel.updateCompassBearing(compassBearing)
        trackingService?.updateCompassBearing(compassBearing)
    }

    LaunchedEffect(permissionRefreshTick) {
        viewModel.requestSingleLocation()
    }

    LaunchedEffect(trackingState.sessionId, mapData, trackingState.isTracking) {
        if (trackingState.isTracking) {
            viewModel.saveMapExportForSessionIfNeeded(trackingState.sessionId, mapData)
        }
    }

    val startDestination = if (hasConsented) Screen.Home.route else Screen.Consent.route

    NavHost(
        navController = navController,
        startDestination = startDestination
    ) {
        composable(Screen.Consent.route) {
            ConsentScreen(
                onConsentGiven = {
                    prefs.edit().putBoolean("has_consented", true).apply()
                    hasConsented = true
                    onRequestPermissions()
                    navController.navigate(Screen.Home.route) {
                        popUpTo(Screen.Consent.route) { inclusive = true }
                    }
                }
            )
        }

        composable(Screen.Home.route) {
            HomeScreen(
                isTracking = trackingState.isTracking,
                trackingState = trackingState,
                currentLocation = serviceCurrentLocation ?: currentLocation,
                recentDevices = recentDevices.ifEmpty { recentDetections },
                onStartTracking = {
                    navController.navigate(Screen.WalkSetup.route)
                },
                onStopTracking = onStopTracking,
                onNavigateToMap = { 
                    if (mapData != null) {
                        navController.navigate(Screen.VectorMap.route)
                    } else {
                        navController.navigate(Screen.Map.route)
                    }
                },
                onNavigateToDevices = { navController.navigate(Screen.Devices.route) },
                onNavigateToHistory = { navController.navigate(Screen.History.route) },
                onNavigateToSettings = { navController.navigate(Screen.Settings.route) }
            )
        }

        composable(Screen.WalkSetup.route) {
            WalkSetupWizardScreen(
                currentLat = (serviceCurrentLocation ?: currentLocation)?.latitude,
                currentLon = (serviceCurrentLocation ?: currentLocation)?.longitude,
                existingMapData = mapData,
                onRequestLocation = {
                    onRequestPermissions()
                    viewModel.requestSingleLocation()
                },
                onPlanTiles = { bbox -> viewModel.planTiles(bbox) },
                onDownloadMap = { bbox, mode -> viewModel.downloadMap(bbox, mode) },
                onComplete = { downloadedMapData ->
                    if (downloadedMapData != null) {
                        viewModel.setMapData(downloadedMapData)
                    } else {
                        viewModel.clearMapData()
                    }
                    navController.navigate(Screen.Home.route) {
                        popUpTo(Screen.WalkSetup.route) { inclusive = true }
                    }
                    onStartTracking()
                },
                onCancel = { navController.popBackStack() }
            )
        }

        composable(Screen.Map.route) {
            MapScreen(
                locations = allLocations,
                currentLocation = serviceCurrentLocation ?: currentLocation,
                onNavigateBack = { navController.popBackStack() }
            )
        }

        composable(Screen.VectorMap.route) {
            val sessionLocations = remember(allLocations, trackingState.sessionId) {
                val sessionId = trackingState.sessionId
                if (sessionId == null) emptyList() else allLocations.filter { it.sessionId == sessionId }
            }
            VectorMapScreen(
                mapData = mapData,
                currentLocation = serviceCurrentLocation ?: currentLocation,
                deviceLocations = deviceLocations,
                locationHistory = sessionLocations,
                estimatorMode = estimatorMode,
                onEstimatorModeChanged = { mode -> viewModel.setEstimatorMode(mode) },
                compassBearing = compassBearing,
                onNavigateBack = { navController.popBackStack() }
            )
        }

        composable(Screen.Devices.route) {
            DevicesScreen(
                detections = recentDevices.ifEmpty { recentDetections },
                uniqueDeviceCount = uniqueDeviceCount,
                onNavigateBack = { navController.popBackStack() }
            )
        }

        composable(Screen.History.route) {
            val context = androidx.compose.ui.platform.LocalContext.current
            val scope = rememberCoroutineScope()
            HistoryScreen(
                sessions = allSessions,
                activeSessionId = trackingState.sessionId,
                onReplay = { sessionId -> navController.navigate(Screen.Replay.createRoute(sessionId)) },
                onExport = { sessionId ->
                    scope.launch {
                        viewModel.exportSessionGeoJson(sessionId).fold(
                            onSuccess = { uri ->
                                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "application/geo+json"
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                context.startActivity(Intent.createChooser(shareIntent, "Export session"))
                            },
                            onFailure = { e ->
                                Toast.makeText(context, e.message ?: "Export failed", Toast.LENGTH_LONG).show()
                            }
                        )
                    }
                },
                onDelete = { sessionId -> viewModel.deleteSession(sessionId) },
                onNavigateBack = { navController.popBackStack() }
            )
        }

        composable(
            route = Screen.Replay.route
        ) { backStackEntry ->
            val sessionId = backStackEntry.arguments?.getString("sessionId")?.toLongOrNull() ?: return@composable
            ReplayScreen(
                sessionId = sessionId,
                viewModel = viewModel,
                onNavigateBack = { navController.popBackStack() }
            )
        }

        composable(Screen.Settings.route) {
            SettingsScreen(
                locationCount = locationCount,
                deviceCount = recentDetections.size,
                hasMapData = mapData != null,
                mapCacheInfo = mapCacheInfo,
                estimatorMode = estimatorMode,
                onEstimatorModeChanged = { mode -> viewModel.setEstimatorMode(mode) },
                onDeleteAllData = { viewModel.deleteAllData() },
                onDeleteOldData = { days -> viewModel.deleteOldData(days) },
                onClearMapData = { viewModel.clearMapData() },
                onNavigateBack = { navController.popBackStack() },
                onNavigateToCalibration = { navController.navigate(Screen.Calibration.route) }
            )
        }

        composable(Screen.Calibration.route) {
            val context = LocalContext.current
            val calibrationViewModel: CalibrationViewModel = viewModel(
                factory = CalibrationViewModelFactory(context)
            )

            val isScanning by calibrationViewModel.isScanning.collectAsState()
            val isLiveTracking by calibrationViewModel.isLiveTracking.collectAsState()
            val scannedDevices by calibrationViewModel.scannedDevices.collectAsState()
            val selectedDevice by calibrationViewModel.selectedDevice.collectAsState()
            val selectedMode by calibrationViewModel.selectedMode.collectAsState()
            val phoneLocation by calibrationViewModel.phoneLocation.collectAsState()
            val baselineEstimate by calibrationViewModel.baselineEstimate.collectAsState()
            val ekfEstimate by calibrationViewModel.ekfEstimate.collectAsState()
            val particleEstimate by calibrationViewModel.particleEstimate.collectAsState()
            val metrics by calibrationViewModel.metrics.collectAsState()
            val calibrationDistance by calibrationViewModel.calibrationDistance.collectAsState()
            val kalmanProcessNoise by calibrationViewModel.kalmanProcessNoise.collectAsState()
            val kalmanMeasurementNoise by calibrationViewModel.kalmanMeasurementNoise.collectAsState()
            val autoRssiMeasurementNoise by calibrationViewModel.autoRssiMeasurementNoise.collectAsState()
            val distanceRssiAt1m by calibrationViewModel.distanceRssiAt1m.collectAsState()
            val distancePathLossExponent by calibrationViewModel.distancePathLossExponent.collectAsState()
            val ekfProcessNoisePosition by calibrationViewModel.ekfProcessNoisePosition.collectAsState()
            val ekfProcessNoiseVelocity by calibrationViewModel.ekfProcessNoiseVelocity.collectAsState()
            val ekfMeasurementNoise by calibrationViewModel.ekfMeasurementNoise.collectAsState()
            val autoEkfMeasurementNoise by calibrationViewModel.autoEkfMeasurementNoise.collectAsState()
            val ekfMaxVelocity by calibrationViewModel.ekfMaxVelocity.collectAsState()
            val particleCount by calibrationViewModel.particleCount.collectAsState()
            val particleProcessNoise by calibrationViewModel.particleProcessNoise.collectAsState()
            val particleResampleThreshold by calibrationViewModel.particleResampleThreshold.collectAsState()
            val particleVelocityBound by calibrationViewModel.particleVelocityBound.collectAsState()
            val isCalibrating by calibrationViewModel.isCalibrating.collectAsState()
            val calibrationProgress by calibrationViewModel.calibrationProgress.collectAsState()

            CalibrationScreen(
                onNavigateBack = { navController.popBackStack() },
                onNavigateToWizard = { navController.navigate(Screen.CalibrationWizard.route) },
                onStartScan = { calibrationViewModel.startScan() },
                onStopScan = { calibrationViewModel.stopScan() },
                isLiveTracking = isLiveTracking,
                onToggleLiveTracking = { enabled ->
                    if (enabled) calibrationViewModel.startLiveTracking() else calibrationViewModel.stopLiveTracking()
                },
                isScanning = isScanning,
                scannedDevices = scannedDevices,
                selectedDevice = selectedDevice,
                onDeviceSelected = { calibrationViewModel.selectDevice(it) },
                selectedMode = selectedMode,
                onSelectedModeChanged = { mode -> calibrationViewModel.updateSelectedMode(mode) },
                phoneLocation = phoneLocation,
                baselineEstimate = baselineEstimate,
                ekfEstimate = ekfEstimate,
                particleEstimate = particleEstimate,
                metrics = metrics,
                compassBearing = compassBearing,
                calibrationDistance = calibrationDistance,
                onDistanceChanged = { calibrationViewModel.updateCalibrationDistance(it) },
                kalmanProcessNoise = kalmanProcessNoise,
                kalmanMeasurementNoise = kalmanMeasurementNoise,
                autoRssiMeasurementNoise = autoRssiMeasurementNoise,
                onKalmanProcessNoiseChanged = { calibrationViewModel.updateKalmanProcessNoise(it) },
                onKalmanMeasurementNoiseChanged = { calibrationViewModel.updateKalmanMeasurementNoise(it) },
                onAutoRssiMeasurementNoiseChanged = { enabled -> calibrationViewModel.updateAutoRssiMeasurementNoise(enabled) },
                distanceRssiAt1m = distanceRssiAt1m,
                distancePathLossExponent = distancePathLossExponent,
                onDistanceRssiAt1mChanged = { calibrationViewModel.updateDistanceRssiAt1m(it) },
                onDistancePathLossExponentChanged = { calibrationViewModel.updateDistancePathLossExponent(it) },
                ekfProcessNoisePosition = ekfProcessNoisePosition,
                ekfProcessNoiseVelocity = ekfProcessNoiseVelocity,
                ekfMeasurementNoise = ekfMeasurementNoise,
                autoEkfMeasurementNoise = autoEkfMeasurementNoise,
                ekfMaxVelocity = ekfMaxVelocity,
                onEkfProcessNoisePositionChanged = { calibrationViewModel.updateEkfProcessNoisePosition(it) },
                onEkfProcessNoiseVelocityChanged = { calibrationViewModel.updateEkfProcessNoiseVelocity(it) },
                onEkfMeasurementNoiseChanged = { calibrationViewModel.updateEkfMeasurementNoise(it) },
                onAutoEkfMeasurementNoiseChanged = { enabled -> calibrationViewModel.updateAutoEkfMeasurementNoise(enabled) },
                onEkfMaxVelocityChanged = { calibrationViewModel.updateEkfMaxVelocity(it) },
                particleCount = particleCount,
                particleProcessNoise = particleProcessNoise,
                particleResampleThreshold = particleResampleThreshold,
                particleVelocityBound = particleVelocityBound,
                onParticleCountChanged = { calibrationViewModel.updateParticleCount(it) },
                onParticleProcessNoiseChanged = { calibrationViewModel.updateParticleProcessNoise(it) },
                onParticleResampleThresholdChanged = { calibrationViewModel.updateParticleResampleThreshold(it) },
                onParticleVelocityBoundChanged = { calibrationViewModel.updateParticleVelocityBound(it) },
                onCalibrate = { calibrationViewModel.calibrate() },
                isCalibrating = isCalibrating,
                calibrationProgress = calibrationProgress,
                onResetToDefaults = { calibrationViewModel.resetToDefaults() }
            )
        }

        composable(Screen.CalibrationWizard.route) { backStackEntry ->
            val context = LocalContext.current
            // Share the same ViewModel instance as the Calibration screen so device selection + live tracking carry over.
            val parentEntry = remember(backStackEntry) { navController.getBackStackEntry(Screen.Calibration.route) }
            val calibrationViewModel: CalibrationViewModel = viewModel(
                viewModelStoreOwner = parentEntry,
                factory = CalibrationViewModelFactory(context)
            )

            val selectedDevice by calibrationViewModel.selectedDevice.collectAsState()
            val phoneLocation by calibrationViewModel.phoneLocation.collectAsState()
            val baselineEstimate by calibrationViewModel.baselineEstimate.collectAsState()
            val ekfEstimate by calibrationViewModel.ekfEstimate.collectAsState()
            val particleEstimate by calibrationViewModel.particleEstimate.collectAsState()
            val selectedMode by calibrationViewModel.selectedMode.collectAsState()

            val isWizardRunning by calibrationViewModel.isWizardRunning.collectAsState()
            val isWizardPaused by calibrationViewModel.isWizardPaused.collectAsState()
            val wizardMode by calibrationViewModel.wizardMode.collectAsState()
            val wizardTrialIndex by calibrationViewModel.wizardTrialIndex.collectAsState()
            val wizardTrialCount by calibrationViewModel.wizardTrialCount.collectAsState()
            val wizardStatus by calibrationViewModel.wizardStatus.collectAsState()
            val wizardCurrentCandidateLabel by calibrationViewModel.wizardCurrentCandidateLabel.collectAsState()
            val wizardBest by calibrationViewModel.wizardBest.collectAsState()
            val wizardLast by calibrationViewModel.wizardLast.collectAsState()

            val calibrationDistance by calibrationViewModel.calibrationDistance.collectAsState()
            val kalmanProcessNoise by calibrationViewModel.kalmanProcessNoise.collectAsState()
            val kalmanMeasurementNoise by calibrationViewModel.kalmanMeasurementNoise.collectAsState()
            val autoRssiMeasurementNoise by calibrationViewModel.autoRssiMeasurementNoise.collectAsState()
            val distanceRssiAt1m by calibrationViewModel.distanceRssiAt1m.collectAsState()
            val distancePathLossExponent by calibrationViewModel.distancePathLossExponent.collectAsState()
            val ekfProcessNoisePosition by calibrationViewModel.ekfProcessNoisePosition.collectAsState()
            val ekfProcessNoiseVelocity by calibrationViewModel.ekfProcessNoiseVelocity.collectAsState()
            val ekfMeasurementNoise by calibrationViewModel.ekfMeasurementNoise.collectAsState()
            val autoEkfMeasurementNoise by calibrationViewModel.autoEkfMeasurementNoise.collectAsState()
            val ekfMaxVelocity by calibrationViewModel.ekfMaxVelocity.collectAsState()
            val particleCount by calibrationViewModel.particleCount.collectAsState()
            val particleProcessNoise by calibrationViewModel.particleProcessNoise.collectAsState()
            val particleResampleThreshold by calibrationViewModel.particleResampleThreshold.collectAsState()
            val particleVelocityBound by calibrationViewModel.particleVelocityBound.collectAsState()

            CalibrationWizardScreen(
                onNavigateBack = { navController.popBackStack() },
                compassBearing = compassBearing,
                selectedDevice = selectedDevice,
                phoneLocation = phoneLocation,
                baselineEstimate = baselineEstimate,
                ekfEstimate = ekfEstimate,
                particleEstimate = particleEstimate,
                selectedMode = selectedMode,
                calibrationDistance = calibrationDistance,
                isWizardRunning = isWizardRunning,
                isWizardPaused = isWizardPaused,
                wizardMode = wizardMode,
                wizardTrialIndex = wizardTrialIndex,
                wizardTrialCount = wizardTrialCount,
                wizardStatus = wizardStatus,
                wizardCurrentCandidateLabel = wizardCurrentCandidateLabel,
                wizardBest = wizardBest,
                wizardLast = wizardLast,
                kalmanProcessNoise = kalmanProcessNoise,
                kalmanMeasurementNoise = kalmanMeasurementNoise,
                autoRssiMeasurementNoise = autoRssiMeasurementNoise,
                distanceRssiAt1m = distanceRssiAt1m,
                distancePathLossExponent = distancePathLossExponent,
                ekfProcessNoisePosition = ekfProcessNoisePosition,
                ekfProcessNoiseVelocity = ekfProcessNoiseVelocity,
                ekfMeasurementNoise = ekfMeasurementNoise,
                autoEkfMeasurementNoise = autoEkfMeasurementNoise,
                ekfMaxVelocity = ekfMaxVelocity,
                particleCount = particleCount,
                particleProcessNoise = particleProcessNoise,
                particleResampleThreshold = particleResampleThreshold,
                particleVelocityBound = particleVelocityBound,
                onStartWizard = { calibrationViewModel.startWizard(compassBearing) },
                onPauseWizard = { paused -> calibrationViewModel.pauseWizard(paused) },
                onStopWizard = { calibrationViewModel.stopWizard() }
            )
        }
    }
}