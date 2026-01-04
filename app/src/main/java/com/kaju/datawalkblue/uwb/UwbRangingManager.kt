package com.kaju.datawalkblue.uwb

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.app.ActivityCompat
import androidx.core.uwb.RangingParameters
import androidx.core.uwb.RangingResult
import androidx.core.uwb.UwbAddress
import androidx.core.uwb.UwbComplexChannel
import androidx.core.uwb.UwbControllerSessionScope
import androidx.core.uwb.UwbControleeSessionScope
import androidx.core.uwb.UwbDevice
import androidx.core.uwb.UwbManager
import com.kaju.datawalkblue.data.model.UwbDeviceCapability
import com.kaju.datawalkblue.data.model.UwbRangingData
import com.kaju.datawalkblue.data.model.UwbSessionConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.random.Random

class UwbRangingManager(private val context: Context) {

    companion object {
        private const val TAG = "UwbRangingManager"
        private const val MIN_RANGING_INTERVAL_MS = 1000L
        private const val MAX_RANGING_INTERVAL_MS = 4000L
        private const val UWB_CHANNEL = 9
        private const val UWB_PREAMBLE_INDEX = 10
    }

    fun startRangingControllerForDevice(
        hashedDeviceId: String,
        remoteAddress: ByteArray,
        sessionId: Int,
        onSessionConfigured: (UwbSessionConfig) -> Unit
    ) {
        if (!hasUwbPermission()) {
            Log.w(TAG, "Missing UWB_RANGING permission, cannot start ranging")
            return
        }

        if (!_isUwbEnabled.value || uwbManager == null) {
            Log.w(TAG, "UWB not enabled, cannot start ranging")
            return
        }

        if (activeRangingSessions.containsKey(hashedDeviceId)) {
            Log.d(TAG, "Ranging session already active for $hashedDeviceId")
            return
        }

        val job = scope.launch {
            try {
                startRangingControllerSession(
                    hashedDeviceId = hashedDeviceId,
                    remoteAddress = remoteAddress,
                    sessionId = sessionId,
                    onSessionConfigured = onSessionConfigured
                )
            } catch (e: Exception) {
                Log.e(TAG, "Error starting controller ranging for $hashedDeviceId: ${e.message}")
                callback?.onRangingError(hashedDeviceId, e)
            }
        }

        activeRangingSessions[hashedDeviceId] = job
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var uwbManager: UwbManager? = null
    private var controleeSessionScope: UwbControleeSessionScope? = null
    private var controllerSessionScope: UwbControllerSessionScope? = null
    
    private val activeRangingSessions = mutableMapOf<String, Job>()
    private val deviceCapabilities = mutableMapOf<String, UwbDeviceCapability>()
    
    private val _rangingResults = MutableStateFlow<Map<String, UwbRangingData>>(emptyMap())
    val rangingResults: StateFlow<Map<String, UwbRangingData>> = _rangingResults.asStateFlow()
    
    private val _isUwbSupported = MutableStateFlow(false)
    val isUwbSupported: StateFlow<Boolean> = _isUwbSupported.asStateFlow()
    
    private val _isUwbEnabled = MutableStateFlow(false)
    val isUwbEnabled: StateFlow<Boolean> = _isUwbEnabled.asStateFlow()

    interface UwbRangingCallback {
        fun onRangingResult(hashedDeviceId: String, data: UwbRangingData)
        fun onDeviceDisconnected(hashedDeviceId: String)
        fun onRangingError(hashedDeviceId: String, error: Throwable)
    }

    private var callback: UwbRangingCallback? = null

    fun initialize(): Boolean {
        val isSupported = isUwbHardwareSupported()
        _isUwbSupported.value = isSupported
        
        if (!isSupported) {
            Log.d(TAG, "UWB is not supported on this device")
            return false
        }

        if (!hasUwbPermission()) {
            Log.w(TAG, "Missing UWB_RANGING permission")
            _isUwbEnabled.value = false
            return false
        }
        
        try {
            uwbManager = UwbManager.createInstance(context)
            _isUwbEnabled.value = true
            Log.d(TAG, "UWB Manager initialized successfully")
            return true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize UWB Manager: ${e.message}")
            _isUwbEnabled.value = false
            return false
        }
    }

    private suspend fun startRangingControllerSession(
        hashedDeviceId: String,
        remoteAddress: ByteArray,
        sessionId: Int,
        onSessionConfigured: (UwbSessionConfig) -> Unit
    ) {
        val manager = uwbManager ?: return

        try {
            controllerSessionScope = manager.controllerSessionScope()
            val localAddress = controllerSessionScope?.localAddress ?: return
            val complexChannel = controllerSessionScope?.uwbComplexChannel ?: return

            val peerDevice = UwbDevice(UwbAddress(remoteAddress))

            val sessionConfig = UwbSessionConfig(
                sessionId = sessionId,
                localAddress = localAddress.address,
                channel = complexChannel.channel,
                preambleIndex = complexChannel.preambleIndex,
                sessionKeyInfo = null
            )
            onSessionConfigured(sessionConfig)

            val rangingParameters = RangingParameters(
                uwbConfigType = RangingParameters.CONFIG_UNICAST_DS_TWR,
                sessionId = sessionId,
                subSessionId = 0,
                sessionKeyInfo = null,
                subSessionKeyInfo = null,
                complexChannel = complexChannel,
                peerDevices = listOf(peerDevice),
                updateRateType = RangingParameters.RANGING_UPDATE_RATE_AUTOMATIC
            )

            val sessionFlow = controllerSessionScope?.prepareSession(rangingParameters)
            sessionFlow?.collect { result ->
                processRangingResult(hashedDeviceId, result)

                val intervalMs = Random.nextLong(MIN_RANGING_INTERVAL_MS, MAX_RANGING_INTERVAL_MS + 1)
                delay(intervalMs)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Controller ranging session error for $hashedDeviceId: ${e.message}")
            callback?.onRangingError(hashedDeviceId, e)
        }
    }

    fun setCallback(callback: UwbRangingCallback?) {
        this.callback = callback
    }

    private fun isUwbHardwareSupported(): Boolean {
        return context.packageManager.hasSystemFeature(PackageManager.FEATURE_UWB)
    }

    private fun hasUwbPermission(): Boolean {
        return ActivityCompat.checkSelfPermission(
            context,
            Manifest.permission.UWB_RANGING
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun registerDevice(
        deviceAddress: String,
        hashedDeviceId: String,
        isUwbCapable: Boolean
    ) {
        val capability = UwbDeviceCapability(
            deviceAddress = deviceAddress,
            hashedDeviceId = hashedDeviceId,
            isUwbSupported = isUwbCapable
        )
        deviceCapabilities[hashedDeviceId] = capability
        Log.d(TAG, "Registered device $hashedDeviceId, UWB capable: $isUwbCapable")
    }

    fun isDeviceUwbCapable(hashedDeviceId: String): Boolean {
        return deviceCapabilities[hashedDeviceId]?.isUwbSupported == true
    }

    fun startRangingForDevice(
        hashedDeviceId: String,
        remoteAddress: ByteArray,
        sessionId: Int,
        channel: Int = UWB_CHANNEL,
        preambleIndex: Int = UWB_PREAMBLE_INDEX
    ) {
        if (!hasUwbPermission()) {
            Log.w(TAG, "Missing UWB_RANGING permission, cannot start ranging")
            return
        }

        if (!_isUwbEnabled.value || uwbManager == null) {
            Log.w(TAG, "UWB not enabled, cannot start ranging")
            return
        }

        if (activeRangingSessions.containsKey(hashedDeviceId)) {
            Log.d(TAG, "Ranging session already active for $hashedDeviceId")
            return
        }

        val job = scope.launch {
            try {
                startRangingSession(
                    hashedDeviceId = hashedDeviceId,
                    remoteAddress = remoteAddress,
                    sessionId = sessionId,
                    channel = channel,
                    preambleIndex = preambleIndex
                )
            } catch (e: Exception) {
                Log.e(TAG, "Error starting ranging for $hashedDeviceId: ${e.message}")
                callback?.onRangingError(hashedDeviceId, e)
            }
        }
        
        activeRangingSessions[hashedDeviceId] = job
    }

    private suspend fun startRangingSession(
        hashedDeviceId: String,
        remoteAddress: ByteArray,
        sessionId: Int,
        channel: Int,
        preambleIndex: Int
    ) {
        val manager = uwbManager ?: return
        
        try {
            controleeSessionScope = manager.controleeSessionScope()
            val localAddress = controleeSessionScope?.localAddress ?: return
            
            val complexChannel = UwbComplexChannel(channel, preambleIndex)
            val peerDevice = UwbDevice(UwbAddress(remoteAddress))
            
            val rangingParameters = RangingParameters(
                uwbConfigType = RangingParameters.CONFIG_UNICAST_DS_TWR,
                sessionId = sessionId,
                subSessionId = 0,
                sessionKeyInfo = null,
                subSessionKeyInfo = null,
                complexChannel = complexChannel,
                peerDevices = listOf(peerDevice),
                updateRateType = RangingParameters.RANGING_UPDATE_RATE_AUTOMATIC
            )
            
            val sessionFlow = controleeSessionScope?.prepareSession(rangingParameters)
            
            sessionFlow?.collect { result ->
                processRangingResult(hashedDeviceId, result)
                
                val intervalMs = Random.nextLong(MIN_RANGING_INTERVAL_MS, MAX_RANGING_INTERVAL_MS + 1)
                delay(intervalMs)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Ranging session error for $hashedDeviceId: ${e.message}")
            callback?.onRangingError(hashedDeviceId, e)
        }
    }

    private fun processRangingResult(hashedDeviceId: String, result: RangingResult) {
        when (result) {
            is RangingResult.RangingResultPosition -> {
                val distance = result.position.distance?.value
                val azimuth = result.position.azimuth?.value
                val elevation = result.position.elevation?.value
                
                val rangingData = UwbRangingData(
                    deviceAddress = deviceCapabilities[hashedDeviceId]?.deviceAddress ?: "",
                    hashedDeviceId = hashedDeviceId,
                    distance = distance,
                    azimuth = azimuth,
                    elevation = elevation,
                    timestamp = System.currentTimeMillis(),
                    isConnected = true
                )
                
                updateRangingResult(hashedDeviceId, rangingData)
                callback?.onRangingResult(hashedDeviceId, rangingData)
                
                Log.d(TAG, "Ranging result for $hashedDeviceId: distance=$distance, azimuth=$azimuth, elevation=$elevation")
            }
            
            is RangingResult.RangingResultPeerDisconnected -> {
                Log.d(TAG, "Peer disconnected: $hashedDeviceId")
                removeRangingResult(hashedDeviceId)
                callback?.onDeviceDisconnected(hashedDeviceId)
            }
        }
    }

    private fun updateRangingResult(hashedDeviceId: String, data: UwbRangingData) {
        val current = _rangingResults.value.toMutableMap()
        current[hashedDeviceId] = data
        _rangingResults.value = current
    }

    private fun removeRangingResult(hashedDeviceId: String) {
        val current = _rangingResults.value.toMutableMap()
        current.remove(hashedDeviceId)
        _rangingResults.value = current
    }

    fun stopRangingForDevice(hashedDeviceId: String) {
        activeRangingSessions[hashedDeviceId]?.cancel()
        activeRangingSessions.remove(hashedDeviceId)
        removeRangingResult(hashedDeviceId)
        Log.d(TAG, "Stopped ranging for $hashedDeviceId")
    }

    fun stopAllRanging() {
        activeRangingSessions.values.forEach { it.cancel() }
        activeRangingSessions.clear()
        _rangingResults.value = emptyMap()
        Log.d(TAG, "Stopped all ranging sessions")
    }

    fun getRangingDataForDevice(hashedDeviceId: String): UwbRangingData? {
        return _rangingResults.value[hashedDeviceId]
    }

    fun getLatestRangingData(): Map<String, UwbRangingData> {
        return _rangingResults.value
    }

    fun cleanup() {
        stopAllRanging()
        controleeSessionScope = null
        controllerSessionScope = null

        val manager = uwbManager
        if (manager != null) {
            try {
                (manager as? AutoCloseable)?.close()
            } catch (e: Exception) {
                try {
                    val closeMethod = (manager.javaClass.methods.asList() + manager.javaClass.declaredMethods.asList())
                        .firstOrNull { it.name == "close" && it.parameterTypes.isEmpty() }
                    closeMethod?.isAccessible = true
                    closeMethod?.invoke(manager)
                } catch (e2: Exception) {
                    Log.w(TAG, "Failed to close UwbManager: ${e2.message}")
                }
            }
        }

        uwbManager = null
        deviceCapabilities.clear()
        callback = null
        _isUwbEnabled.value = false
    }
}
