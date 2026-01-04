package com.kaju.datawalkblue.data.model

data class UwbRangingData(
    val deviceAddress: String,
    val hashedDeviceId: String,
    val distance: Float?,
    val azimuth: Float?,
    val elevation: Float?,
    val timestamp: Long = System.currentTimeMillis(),
    val isConnected: Boolean = true
) {
    val hasValidDistance: Boolean get() = distance != null && distance > 0f
    val hasValidAzimuth: Boolean get() = azimuth != null
    val hasValidPosition: Boolean get() = hasValidDistance && hasValidAzimuth
}

data class UwbDeviceCapability(
    val deviceAddress: String,
    val hashedDeviceId: String,
    val isUwbSupported: Boolean,
    val supportsDistance: Boolean = false,
    val supportsAzimuth: Boolean = false,
    val supportsElevation: Boolean = false,
    val lastChecked: Long = System.currentTimeMillis()
)

data class UwbSessionConfig(
    val sessionId: Int,
    val localAddress: ByteArray,
    val channel: Int,
    val preambleIndex: Int,
    val sessionKeyInfo: ByteArray? = null
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false
        other as UwbSessionConfig
        return sessionId == other.sessionId &&
                localAddress.contentEquals(other.localAddress) &&
                channel == other.channel &&
                preambleIndex == other.preambleIndex &&
                ((sessionKeyInfo == null && other.sessionKeyInfo == null) ||
                        (sessionKeyInfo != null && other.sessionKeyInfo != null &&
                                sessionKeyInfo.contentEquals(other.sessionKeyInfo)))
    }

    override fun hashCode(): Int {
        var result = sessionId
        result = 31 * result + localAddress.contentHashCode()
        result = 31 * result + channel
        result = 31 * result + preambleIndex
        result = 31 * result + (sessionKeyInfo?.contentHashCode() ?: 0)
        return result
    }
}
