package com.chatflow.app.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.le.*
import android.util.Log

/**
 * Scans without a hardware UUID filter, then checks the advertised service UUID
 * in software. This is more compatible with older Android BLE implementations
 * and also makes it possible to diagnose whether advertisements are visible.
 */
class BleScanner(
    private val adapter: BluetoothAdapter,
    private val onFound: (ScanResult) -> Unit
) {
    private val tag = "Aegis/Scan"
    private val scanner: BluetoothLeScanner?
        get() = adapter.bluetoothLeScanner
    private val seen = mutableSetOf<String>()
    private val matched = mutableSetOf<String>()

    private val callback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val addr = result.device.address ?: return
            if (seen.add(addr)) {
                val services = result.scanRecord?.serviceUuids.orEmpty()
                Log.i(tag, "BLE device seen: $addr RSSI=${result.rssi}, services=$services")
                if (services.any { it.uuid == BleConstants.SERVICE_UUID }) {
                    matched.add(addr)
                    Log.i(tag, "Aegis peer advertisement matched: $addr")
                    onFound(result)
                }
            }
        }

        override fun onBatchScanResults(results: MutableList<ScanResult>) {
            results.forEach { onScanResult(0, it) }
        }

        override fun onScanFailed(errorCode: Int) {
            Log.e(tag, "BLE scan failed with code=$errorCode")
        }
    }

    @SuppressLint("MissingPermission")
    fun start() {
        val s = scanner ?: run {
            Log.e(tag, "BluetoothLeScanner unavailable; Bluetooth enabled=${adapter.isEnabled}")
            return
        }
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
            .build()
        try {
            // Deliberately unfiltered: some Android 9 BLE stacks fail to return
            // otherwise-valid advertisements when a 128-bit UUID filter is used.
            s.startScan(null, settings, callback)
            Log.i(tag, "Unfiltered BLE scan started; target UUID=${BleConstants.SERVICE_UUID}")
        } catch (e: SecurityException) {
            Log.e(tag, "Missing Bluetooth scan/location permission", e)
        } catch (e: IllegalArgumentException) {
            Log.e(tag, "Could not start BLE scan", e)
        }
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        try { scanner?.stopScan(callback) } catch (e: Exception) {
            Log.w(tag, "Error stopping scan", e)
        }
    }

    fun resetCache() {
        seen.clear()
        matched.clear()
    }
}
