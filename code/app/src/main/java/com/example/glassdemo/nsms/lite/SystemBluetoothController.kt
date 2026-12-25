package com.example.glassdemo.nsms.lite

import com.example.glassdemo.NSConsole

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.core.content.ContextCompat

class SystemBluetoothController(private val context: Context) {
    companion object {
        // GPassMacOs-789d、GPass-2479、iFLYTEK AI Glasses-0072B
        private const val TARGET_DEVICE_NAME = "bluebell-5668"
        private const val SCAN_TIMEOUT_MS = 15_000L
    }

    private val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
    private val mainHandler = Handler(Looper.getMainLooper())
    private var bluetoothGatt: BluetoothGatt? = null
    private var scanCallback: ScanCallback? = null
    private var connectionListener: ((deviceName: String?, address: String?) -> Unit)? = null

    private val scanTimeoutRunnable = Runnable {
        stopTargetScan()
        NSConsole.appendLog("⚠️ 未发现设备 $TARGET_DEVICE_NAME，请确认设备已开机并在附近")
    }

    fun setConnectionListener(listener: (deviceName: String?, address: String?) -> Unit) {
        connectionListener = listener
    }

    @SuppressLint("MissingPermission")
    fun connect() {
        if (!hasBluetoothPermissions()) {
            NSConsole.appendLog("⚠️ Lite模式缺少蓝牙扫描或连接权限")
            return
        }
        if (adapter == null || !adapter.isEnabled) {
            NSConsole.appendLog("⚠️ 蓝牙未开启")
            openBluetoothSettings()
            return
        }

        stopTargetScan()

        // 已配对时可直接取得目标设备，无需再次等待扫描结果。
        val bondedTarget = adapter.bondedDevices.firstOrNull { it.name == TARGET_DEVICE_NAME }
        if (bondedTarget != null) {
            NSConsole.appendLog("📱 已找到配对设备 $TARGET_DEVICE_NAME，准备直接连接")
            connectGatt(bondedTarget)
            return
        }

        startTargetScan()
    }

    @SuppressLint("MissingPermission")
    private fun startTargetScan() {
        val scanner = adapter.bluetoothLeScanner
        if (scanner == null) {
            NSConsole.appendLog("❌ 当前设备不支持 BLE 扫描")
            return
        }

        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val discoveredName = result.scanRecord?.deviceName ?: result.device.name
                if (discoveredName == TARGET_DEVICE_NAME) {
                    NSConsole.appendLog("📱 扫描到指定设备 $TARGET_DEVICE_NAME (${result.device.address})")
                    stopTargetScan()
                    connectGatt(result.device)
                }
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                results.firstOrNull {
                    (it.scanRecord?.deviceName ?: it.device.name) == TARGET_DEVICE_NAME
                }?.let {
                    NSConsole.appendLog("📱 扫描到指定设备 $TARGET_DEVICE_NAME (${it.device.address})")
                    stopTargetScan()
                    connectGatt(it.device)
                }
            }

            override fun onScanFailed(errorCode: Int) {
                stopTargetScan()
                NSConsole.appendLog("❌ 扫描 $TARGET_DEVICE_NAME 失败，错误码：$errorCode")
            }
        }

        scanCallback = callback
        mainHandler.postDelayed(scanTimeoutRunnable, SCAN_TIMEOUT_MS)
        NSConsole.appendLog("🔎 Lite模式正在扫描指定设备 $TARGET_DEVICE_NAME")
        scanner.startScan(callback)
    }

    @SuppressLint("MissingPermission")
    private fun stopTargetScan() {
        mainHandler.removeCallbacks(scanTimeoutRunnable)
        val callback = scanCallback ?: return
        scanCallback = null
        adapter.bluetoothLeScanner?.stopScan(callback)
    }

    @SuppressLint("MissingPermission")
    private fun connectGatt(device: BluetoothDevice) {
        if (bluetoothGatt != null) {
            NSConsole.appendLog("⏳ 设备 $TARGET_DEVICE_NAME 已连接")
            return
        }
        NSConsole.appendLog("⏳ 正在连接 $TARGET_DEVICE_NAME")
        if (TARGET_DEVICE_NAME.contains("iFLYTEK")) {
            bluetoothGatt = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_BREDR)
        } else {
            bluetoothGatt = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
        }

    }

    @SuppressLint("MissingPermission")
    fun disconnect() {
        stopTargetScan()
        val gatt = bluetoothGatt
        if (gatt == null) {
            NSConsole.appendLog("ℹ️ 当前没有Lite模式连接")
            return
        }
        NSConsole.appendLog("⏳ 正在断开 $TARGET_DEVICE_NAME")
        gatt.disconnect()
        connectionListener?.invoke(null, null)
    }

    @SuppressLint("MissingPermission")
    fun close() {
        stopTargetScan()

        bluetoothGatt?.close()
        bluetoothGatt = null
    }

    private val gattCallback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> mainHandler.post {
                    if (bluetoothGatt !== gatt) {
                        gatt.close()
                        return@post
                    }
                    bluetoothGatt = gatt
                    val deviceName = gatt.device.name ?: TARGET_DEVICE_NAME
                    val address = gatt.device.address
                    connectionListener?.invoke(deviceName, address)
                    NSConsole.appendLog("✅ $deviceName 连接成功 ($address)")
                }
                BluetoothProfile.STATE_DISCONNECTED -> mainHandler.post {
                    if (bluetoothGatt !== gatt) {
                        gatt.close()
                        return@post
                    }
                    bluetoothGatt = null
                    gatt.close()
                    connectionListener?.invoke(null, null)
                    val message = if (status == BluetoothGatt.GATT_SUCCESS) {
                        "$TARGET_DEVICE_NAME 已断开"
                    } else {
                        "$TARGET_DEVICE_NAME 连接失败，状态码：$status"
                    }
                    NSConsole.appendLog(if (status == BluetoothGatt.GATT_SUCCESS) "ℹ️ $message" else "❌ $message")
                }
            }
        }
    }

    private fun hasBluetoothPermissions(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun openBluetoothSettings() {
        context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
    }
}
