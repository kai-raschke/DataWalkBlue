package com.kaju.datawalkblue.util

import android.content.Context
import java.security.MessageDigest
import java.util.UUID

object DeviceIdHasher {
    private var salt: String? = null

    fun initialize(context: Context) {
        val prefs = context.getSharedPreferences("datawalk_prefs", Context.MODE_PRIVATE)
        salt = prefs.getString("device_salt", null)
        if (salt == null) {
            salt = UUID.randomUUID().toString()
            prefs.edit().putString("device_salt", salt).apply()
        }
    }

    fun hashMacAddress(macAddress: String): String {
        val saltedMac = "$macAddress${salt ?: ""}"
        val digest = MessageDigest.getInstance("SHA-256")
        val hashBytes = digest.digest(saltedMac.toByteArray(Charsets.UTF_8))
        return hashBytes.joinToString("") { "%02x".format(it) }
    }

    fun hashDeviceId(deviceId: String): String {
        return hashMacAddress(deviceId)
    }
}
