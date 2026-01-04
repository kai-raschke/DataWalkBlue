package com.kaju.datawalkblue.uwb.ble

import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder

object UwbOobProtocol {

    private const val TAG = "UwbOobProtocol"

    object MessageId {
        const val UWB_DEVICE_CONFIGURATION_DATA: Byte = 0x01
        const val UWB_DID_START: Byte = 0x02
        const val UWB_DID_STOP: Byte = 0x03

        const val INITIALIZE: Byte = 0xA5.toByte()
        const val UWB_PHONE_CONFIGURATION_DATA: Byte = 0x0B
        const val STOP: Byte = 0x0C

        const val LEGACY_INITIALIZE: Byte = 0x0A
    }

    object LegacyDevType {
        const val ANDROID: Byte = 0x01
    }

    fun buildTlv(type: Byte, value: ByteArray? = null): ByteArray {
        return if (value == null) {
            byteArrayOf(type)
        } else {
            byteArrayOf(type) + value
        }
    }

    fun getTagValue(data: ByteArray, type: Byte): ByteArray? {
        if (data.isEmpty()) return null
        return if (data[0] == type) data.copyOfRange(1, data.size) else null
    }

    data class ParsedAccessoryConfig(
        val deviceUwbAddress: ByteArray,
        val supportedProfileIds: Int? = null,
        val supportedRangingRoles: Int? = null,
        val selectedProfileId: Byte? = null,
        val phoneIsController: Boolean = true
    )

    fun parseAccessoryConfig(payload: ByteArray): ParsedAccessoryConfig {
        Log.d(TAG, "parseAccessoryConfig payload(${payload.size})=${payload.toHex()}")

        if (payload.size < 18) {
            val addr = if (payload.size >= 2) payload.copyOfRange(payload.size - 2, payload.size) else payload
            return ParsedAccessoryConfig(deviceUwbAddress = addr)
        }

        val supportedProfileIds = readIntBE(payload, 11)
        val supportedRoles = payload[15].toInt() and 0xFF
        val deviceUwbAddress = payload.copyOfRange(16, 18)

        val selectedProfileId = pickFirstSetBitIndex(supportedProfileIds)?.toByte() ?: 1

        val accessorySupportsController = (supportedRoles and 0x01) != 0
        val accessorySupportsControlee = (supportedRoles and 0x02) != 0
        val phoneIsController = when {
            accessorySupportsControlee -> true
            accessorySupportsController -> false
            else -> true
        }

        return ParsedAccessoryConfig(
            deviceUwbAddress = deviceUwbAddress,
            supportedProfileIds = supportedProfileIds,
            supportedRangingRoles = supportedRoles,
            selectedProfileId = selectedProfileId,
            phoneIsController = phoneIsController
        )
    }

    fun buildPhoneConfigData(
        sessionId: Int,
        channel: Int,
        preambleIndex: Int,
        profileId: Byte,
        phoneRole: Int,
        phoneUwbMac: ByteArray
    ): ByteArray {
        val specVerMajor: Short = 0x0100
        val specVerMinor: Short = 0x0000

        val deviceRangingRole: Byte = (1 shl phoneRole).toByte()

        val buf = ByteBuffer.allocate(2 + 2 + 4 + 1 + 1 + 1 + 1 + phoneUwbMac.size)
        buf.order(ByteOrder.BIG_ENDIAN)
        buf.putShort(specVerMajor)
        buf.putShort(specVerMinor)
        buf.putInt(sessionId)
        buf.put(preambleIndex.toByte())
        buf.put(channel.toByte())
        buf.put(profileId)
        buf.put(deviceRangingRole)
        buf.put(phoneUwbMac.reversedArray())
        return buf.array()
    }

    private fun readIntBE(bytes: ByteArray, offset: Int): Int {
        val b = ByteBuffer.wrap(bytes, offset, 4)
        b.order(ByteOrder.BIG_ENDIAN)
        return b.int
    }

    private fun pickFirstSetBitIndex(value: Int): Int? {
        for (i in 0 until 32) {
            if (((value shr i) and 1) == 1) return i
        }
        return null
    }

    private fun ByteArray.toHex(): String {
        val sb = StringBuilder(size * 2)
        for (b in this) {
            sb.append(String.format("%02X", b))
        }
        return sb.toString()
    }
}
