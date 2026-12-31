package com.chatflow.app.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import android.util.Log
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Maintains outbound GATT connections to discovered peers.
 *
 * Packets are split into ATT-sized writes and sent sequentially. The receiving
 * GATT server reassembles the writes before passing a complete packet to the
 * mesh engine.
 */
class BleClientPool(
    private val context: Context,
    private val onPacketIn: (ByteArray, BluetoothDevice) -> Unit,
    private val onConnected: (BluetoothDevice) -> Unit,
    private val onDisconnected: (BluetoothDevice) -> Unit
) {
    private data class PeerConnection(
        val device: BluetoothDevice,
        var gatt: BluetoothGatt? = null,
        var characteristic: BluetoothGattCharacteristic? = null,
        var mtu: Int = 23,
        val pendingWrites: ConcurrentLinkedQueue<ByteArray> = ConcurrentLinkedQueue(),
        @Volatile var writeInProgress: Boolean = false
    )

    private val tag = "Aegis/BleClients"
    private val peers = ConcurrentHashMap<String, PeerConnection>()

    @SuppressLint("MissingPermission")
    fun connect(device: BluetoothDevice) {
        val key = device.address
        if (peers.containsKey(key)) return
        val peer = PeerConnection(device)
        if (peers.putIfAbsent(key, peer) != null) return
        try {
            peer.gatt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
            } else {
                @Suppress("DEPRECATION")
                device.connectGatt(context, false, callback)
            }
            if (peer.gatt == null) {
                peers.remove(key)
                Log.w(tag, "connectGatt returned null for $key")
            }
        } catch (e: Exception) {
            peers.remove(key)
            Log.w(tag, "Could not connect to $key", e)
        }
    }

    fun isConnected(device: BluetoothDevice): Boolean =
        peers[device.address]?.characteristic != null

    fun connectedCount(): Int = peers.values.count { it.characteristic != null }

    fun send(data: ByteArray, except: BluetoothDevice? = null) {
        peers.values.filter { it.characteristic != null && it.device.address != except?.address }.forEach { peer ->
            val chunkSize = (peer.mtu - 3).coerceAtLeast(20)
            var offset = 0
            while (offset < data.size) {
                val end = minOf(offset + chunkSize, data.size)
                peer.pendingWrites.add(data.copyOfRange(offset, end))
                offset = end
            }
            writeNext(peer)
        }
    }

    @SuppressLint("MissingPermission")
    private fun writeNext(peer: PeerConnection) {
        synchronized(peer) {
            if (peer.writeInProgress) return
            val gatt = peer.gatt ?: return
            val characteristic = peer.characteristic ?: return
            val next = peer.pendingWrites.poll() ?: return
            peer.writeInProgress = true
            characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            val started = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeCharacteristic(
                    characteristic, next, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                ) == BluetoothGatt.GATT_SUCCESS
            } else {
                @Suppress("DEPRECATION")
                characteristic.value = next
                @Suppress("DEPRECATION")
                gatt.writeCharacteristic(characteristic)
            }
            if (!started) {
                peer.writeInProgress = false
                Log.w(tag, "GATT write could not be started for ${peer.device.address}")
            }
        }
    }

    private val callback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            val peer = peers[gatt.device.address] ?: run { gatt.close(); return }
            if (status != BluetoothGatt.GATT_SUCCESS || newState == BluetoothProfile.STATE_DISCONNECTED) {
                peers.remove(gatt.device.address)
                try { gatt.close() } catch (_: Exception) {}
                onDisconnected(peer.device)
                return
            }
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                gatt.requestMtu(517)
                gatt.discoverServices()
            }
        }

        @SuppressLint("MissingPermission")
        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            peers[gatt.device.address]?.let { it.mtu = if (status == BluetoothGatt.GATT_SUCCESS) mtu else 23 }
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            val peer = peers[gatt.device.address] ?: return
            if (status != BluetoothGatt.GATT_SUCCESS) return
            val service = gatt.getService(BleConstants.SERVICE_UUID) ?: return
            val characteristic = service.getCharacteristic(BleConstants.CHARACTERISTIC_UUID) ?: return
            peer.characteristic = characteristic
            gatt.setCharacteristicNotification(characteristic, true)
            val descriptor = characteristic.getDescriptor(BleConstants.CCCD_UUID)
            if (descriptor != null) {
                val value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    gatt.writeDescriptor(descriptor, value)
                } else {
                    @Suppress("DEPRECATION")
                    descriptor.value = value
                    @Suppress("DEPRECATION")
                    gatt.writeDescriptor(descriptor)
                }
            } else {
                onConnected(peer.device)
            }
        }

        override fun onDescriptorWrite(
            gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int
        ) {
            if (descriptor.uuid == BleConstants.CCCD_UUID) {
                peers[gatt.device.address]?.let { peer ->
                    if (status == BluetoothGatt.GATT_SUCCESS) {
                        onConnected(peer.device)
                        writeNext(peer)
                    }
                }
            }
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray
        ) {
            if (characteristic.uuid == BleConstants.CHARACTERISTIC_UUID) {
                onPacketIn(value, gatt.device)
            }
        }

        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic
        ) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU &&
                characteristic.uuid == BleConstants.CHARACTERISTIC_UUID
            ) {
                characteristic.value?.let { onPacketIn(it, gatt.device) }
            }
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int
        ) {
            val peer = peers[gatt.device.address] ?: return
            synchronized(peer) { peer.writeInProgress = false }
            if (status != BluetoothGatt.GATT_SUCCESS) {
                Log.w(tag, "GATT write failed for ${gatt.device.address}: $status")
            }
            writeNext(peer)
        }
    }

    @SuppressLint("MissingPermission")
    fun disconnectAll() {
        peers.values.toList().forEach { peer ->
            try { peer.gatt?.disconnect() } catch (_: Exception) {}
            try { peer.gatt?.close() } catch (_: Exception) {}
        }
        peers.clear()
    }
}
