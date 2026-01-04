package com.kaju.datawalkblue.uwb.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.app.ActivityCompat
import java.util.UUID

class UwbBleOobManager(
    private val context: Context,
    private val listener: Listener
) {

    interface Listener {
        fun onAccessoryConnected(deviceAddress: String)
        fun onAccessoryDisconnected(deviceAddress: String)
        fun onAccessoryOobMessage(deviceAddress: String, data: ByteArray)
        fun onAccessoryError(deviceAddress: String, error: Throwable)
    }

    companion object {
        private const val TAG = "UwbBleOobManager"

        private val SERVICE_UUID: UUID = UUID.fromString("6E400001-B5A3-F393-E0A9-E50E24DCCA9E")
        private val RX_CHAR_UUID: UUID = UUID.fromString("6E400002-B5A3-F393-E0A9-E50E24DCCA9E")
        private val TX_CHAR_UUID: UUID = UUID.fromString("6E400003-B5A3-F393-E0A9-E50E24DCCA9E")
        private val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    private data class Connection(
        val device: BluetoothDevice,
        var gatt: BluetoothGatt? = null,
        var rx: BluetoothGattCharacteristic? = null,
        var tx: BluetoothGattCharacteristic? = null,
        var initialized: Boolean = false
    )

    private val connections = mutableMapOf<String, Connection>()

    fun isUwbAccessory(device: BluetoothDevice, advertisedServiceUuids: List<UUID>?): Boolean {
        return advertisedServiceUuids?.any { it == SERVICE_UUID } == true
    }

    @SuppressLint("MissingPermission")
    fun connect(device: BluetoothDevice) {
        val address = device.address ?: return
        if (connections.containsKey(address)) return
        if (!hasBluetoothConnectPermission()) return

        val connection = Connection(device)
        connections[address] = connection

        try {
            Log.d(TAG, "Connecting to UWB accessory over BLE: $address")
            connection.gatt = device.connectGatt(context, false, gattCallback)
        } catch (t: Throwable) {
            connections.remove(address)
            listener.onAccessoryError(address, t)
        }
    }

    fun disconnect(address: String) {
        val c = connections[address] ?: return
        try {
            c.gatt?.disconnect()
            c.gatt?.close()
        } catch (_: Throwable) {
        }
        connections.remove(address)
    }

    fun disconnectAll() {
        val addresses = connections.keys.toList()
        addresses.forEach { disconnect(it) }
    }

    @SuppressLint("MissingPermission")
    fun sendInitialize(address: String) {
        send(address, UwbOobProtocol.buildTlv(UwbOobProtocol.MessageId.INITIALIZE))
    }

    @SuppressLint("MissingPermission")
    fun sendLegacyInitialize(address: String) {
        send(
            address,
            UwbOobProtocol.buildTlv(
                UwbOobProtocol.MessageId.LEGACY_INITIALIZE,
                byteArrayOf(UwbOobProtocol.LegacyDevType.ANDROID)
            )
        )
    }

    @SuppressLint("MissingPermission")
    fun sendPhoneConfig(address: String, phoneConfigData: ByteArray) {
        send(
            address,
            UwbOobProtocol.buildTlv(
                UwbOobProtocol.MessageId.UWB_PHONE_CONFIGURATION_DATA,
                phoneConfigData
            )
        )
    }

    @SuppressLint("MissingPermission")
    private fun send(address: String, data: ByteArray) {
        val c = connections[address] ?: return
        val gatt = c.gatt ?: return
        val rx = c.rx ?: return
        if (!hasBluetoothConnectPermission()) return

        try {
            rx.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            rx.value = data
            val ok = gatt.writeCharacteristic(rx)
            Log.d(TAG, "Sent ${data.size} bytes to $address over BLE, ok=$ok")
        } catch (t: Throwable) {
            listener.onAccessoryError(address, t)
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            val address = gatt.device?.address ?: return

            if (status != BluetoothGatt.GATT_SUCCESS) {
                Log.w(TAG, "GATT error onConnectionStateChange status=$status address=$address")
                disconnect(address)
                listener.onAccessoryDisconnected(address)
                return
            }

            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    Log.d(TAG, "GATT connected: $address")
                    connections[address]?.gatt = gatt
                    listener.onAccessoryConnected(address)
                    if (hasBluetoothConnectPermission()) {
                        gatt.discoverServices()
                    }
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    Log.d(TAG, "GATT disconnected: $address")
                    disconnect(address)
                    listener.onAccessoryDisconnected(address)
                }
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            val address = gatt.device?.address ?: return
            if (status != BluetoothGatt.GATT_SUCCESS) {
                listener.onAccessoryError(address, IllegalStateException("Service discovery failed: $status"))
                return
            }

            val service: BluetoothGattService? = gatt.getService(SERVICE_UUID)
            if (service == null) {
                listener.onAccessoryError(address, IllegalStateException("UWB UART service not found"))
                return
            }

            val rx = service.getCharacteristic(RX_CHAR_UUID)
            val tx = service.getCharacteristic(TX_CHAR_UUID)

            if (rx == null || tx == null) {
                listener.onAccessoryError(address, IllegalStateException("UWB UART characteristics missing"))
                return
            }

            val c = connections[address] ?: return
            c.rx = rx
            c.tx = tx

            if (!hasBluetoothConnectPermission()) return

            val enabled = gatt.setCharacteristicNotification(tx, true)
            if (!enabled) {
                listener.onAccessoryError(address, IllegalStateException("Failed to enable notifications"))
                return
            }

            val cccd: BluetoothGattDescriptor? = tx.getDescriptor(CCCD_UUID)
            if (cccd == null) {
                listener.onAccessoryError(address, IllegalStateException("CCCD descriptor missing"))
                return
            }

            cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            gatt.writeDescriptor(cccd)
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            val address = gatt.device?.address ?: return
            if (status != BluetoothGatt.GATT_SUCCESS) {
                listener.onAccessoryError(address, IllegalStateException("Descriptor write failed: $status"))
                return
            }

            val c = connections[address] ?: return
            if (!c.initialized) {
                c.initialized = true
                mainHandler.post {
                    try {
                        sendInitialize(address)
                    } catch (t: Throwable) {
                        listener.onAccessoryError(address, t)
                    }
                }
            }
        }

        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            val address = gatt.device?.address ?: return
            val value = characteristic.value ?: return
            listener.onAccessoryOobMessage(address, value)
        }
    }

    private fun hasBluetoothConnectPermission(): Boolean {
        return ActivityCompat.checkSelfPermission(
            context,
            Manifest.permission.BLUETOOTH_CONNECT
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun advertisedUuidsToList(scanRecordUuids: List<android.os.ParcelUuid>?): List<UUID>? {
        return scanRecordUuids?.map { it.uuid }
    }
}
