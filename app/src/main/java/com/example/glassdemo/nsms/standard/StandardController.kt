package com.example.glassdemo.nsms.standard

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.antgroup.glasses.nearsome.api.INSMSCallback
import com.antgroup.glasses.nearsome.api.NSMSApi
import com.antgroup.glasses.nearsome.constant.ConnectState
import com.antgroup.glasses.nearsome.constant.ErrorCode
import com.antgroup.glasses.nearsome.nsms.DeviceType
import com.example.glassdemo.NSConsole
import com.example.glassdemo.nsms.DemoLinkMode
import com.example.glassdemo.nsms.DiscoveredDevice
import com.example.glassdemo.nsms.NSMSModel

/** Standard：扫描后直接连接，不调用业务绑定接口、不保存绑定记录。 */
class StandardController(
    private val context: Context,
    private val model: NSMSModel,
    private val callback: INSMSCallback,
    private val onChanged: () -> Unit
) {
    private val handler = Handler(Looper.getMainLooper())
    private var timeout: Runnable? = null

    fun toggleService() { if (model.standardStarted) close() else open() }

    fun open() {
        if (model.standardStarted) return
        check(model.activeMode == null) { "请先关闭当前模式的服务" }
        model.activeMode = DemoLinkMode.STANDARD
        try {
            NSMSApi.shared.openStandardAdapter(context, callback)
            model.standardConnectionResult = "服务已开启，请搜索并选择设备连接"
        } catch (e: Exception) {
            model.activeMode = null
            model.standardConnectionResult = "开启 Standard 服务失败：${e.message}"
        }
        NSConsole.appendLog(model.standardConnectionResult)
        onChanged()
    }

    fun close() {
        cancelTimeout()
        if (!model.standardStarted) return
        // 先拒绝关闭过程中到达的回调，防止页面恢复成已连接。
        model.activeMode = null
        try { NSMSApi.shared.closeStandardAdapter() }
        catch (e: Exception) { NSConsole.appendLog("关闭 Standard 服务失败：${e.message}") }
        model.resetStandardDiscovery()
        model.standardConnectionResult = "服务已关闭"
        NSConsole.appendLog("Standard 服务已关闭")
        onChanged()
    }

    fun toggleScan() { if (model.isScanning) stopScan() else startScan() }

    fun startScan() {
        if (!model.standardStarted || model.isConnecting || model.standardDisconnecting || model.transportReady) return
        model.discoveredDevices.clear()
        try {
            val result = NSMSApi.shared.startScan()
            if (result != ErrorCode.SUCCESS) model.standardConnectionResult = "搜索失败：$result"
        } catch (e: Exception) { model.standardConnectionResult = "搜索失败：${e.message}" }
        onChanged()
    }

    private fun stopScan() {
        if (!model.standardStarted) return
        try { NSMSApi.shared.stopScan() }
        catch (e: Exception) { NSConsole.appendLog("停止搜索失败：${e.message}") }
        model.isScanning = false
        onChanged()
    }

    fun connect(device: DiscoveredDevice) {
        if (!model.standardStarted || model.isConnecting || model.standardDisconnecting || model.transportReady) return
        if (device.deviceType != DeviceType.GLASS) return
        if (model.discoveredDevices.none { same(it.deviceId, device.deviceId) } &&
            !same(model.standardDevice?.deviceId, device.deviceId)) return
        model.standardDevice = device
        model.isConnecting = true
        model.standardConnectionResult = "正在连接 ${device.deviceName}"
        awaitResult("连接超时，请重试")
        stopScan()
        try {
            val result = NSMSApi.shared.connectDevice(device.deviceId, device.deviceType)
            if (result != ErrorCode.SUCCESS) failConnection("连接请求失败：$result")
        } catch (e: Exception) { failConnection("连接请求异常：${e.message}") }
        onChanged()
    }

    fun reconnect() { model.standardDevice?.let(::connect) }

    fun disconnect() {
        val deviceId = model.connectedDeviceId ?: return
        if (!model.standardStarted || model.isConnecting || model.standardDisconnecting) return
        model.standardDisconnecting = true
        model.standardConnectionResult = "正在断开连接"
        awaitResult("断开连接结果超时，请重新开启服务后重试")
        onChanged()
        try {
            val result = NSMSApi.shared.disconnectDevice(deviceId, model.connectedDeviceType ?: DeviceType.GLASS)
            if (result != ErrorCode.SUCCESS) failConnection("断开连接请求失败：$result")
        } catch (e: Exception) { failConnection("断开连接请求异常：${e.message}") }
    }

    fun onDeviceFound(deviceId: String, deviceName: String, deviceType: DeviceType) {
        if (!model.standardStarted || !model.isScanning || deviceType != DeviceType.GLASS) return
        if (model.discoveredDevices.none { same(it.deviceId, deviceId) }) {
            model.discoveredDevices.add(DiscoveredDevice(deviceId, deviceName, deviceType))
            onChanged()
        }
    }

    fun onScanBegin() {
        if (!model.standardStarted || model.isConnecting || model.standardDisconnecting || model.transportReady) return
        model.isScanning = true
        model.standardConnectionResult = "正在搜索设备"
        onChanged()
    }

    fun onScanFinished() {
        if (!model.standardStarted) return
        model.isScanning = false
        onChanged()
    }

    fun onConnectionStateChanged(deviceId: String, deviceType: DeviceType, state: ConnectState, errCode: Int = 0) {
        if (!model.standardStarted || !same(model.standardDevice?.deviceId, deviceId)) return
        if (state == ConnectState.DISCONNECTED) {
            cancelTimeout()
            model.resetStandardDiscovery()
            model.standardConnectionResult = "连接已断开，请搜索设备重新连接"
            NSConsole.appendLog("Standard 连接状态 · $deviceId · ${state.name} · $errCode")
            onChanged()
            return
        }
        if (errCode != 0) {
            failConnection("连接异常：$errCode，请重试")
            return
        }
        when (state) {
            ConnectState.CONNECTED -> {
                // 超时后的迟到成功回调不能重新启用发送。
                if (!model.isConnecting && !same(model.connectedDeviceId, deviceId)) return
                if (model.standardDisconnecting) return
                cancelTimeout()
                model.isConnecting = false
                model.connectedDeviceId = deviceId
                model.connectedDeviceType = deviceType
                model.connectedDeviceName = model.standardDevice?.deviceName ?: deviceId
                model.isScanning = false
                model.standardConnectionResult = "连接成功，可以发送数据"
            }
            ConnectState.CONNECTING -> {
                if (!model.isConnecting) return
                model.standardConnectionResult = "正在建立 NSMS 连接"
            }
            else -> {
                failConnection("连接未就绪：${state.name}，请重试")
                return
            }
        }
        NSConsole.appendLog("Standard 连接状态 · $deviceId · ${state.name}")
        onChanged()
    }

    fun onBluetoothOff() {
        cancelTimeout()
        model.resetStandardDiscovery()
        model.standardConnectionResult = "蓝牙已关闭，请开启蓝牙后重试"
    }

    private fun failConnection(message: String) {
        cancelTimeout()
        model.clearConnection()
        model.standardConnectionResult = message
        NSConsole.appendLog(message)
        onChanged()
    }

    private fun awaitResult(message: String) {
        cancelTimeout()
        timeout = Runnable { if (model.standardStarted) failConnection(message) }
            .also { handler.postDelayed(it, 90_000) }
    }

    private fun cancelTimeout() { timeout?.let(handler::removeCallbacks); timeout = null }
    private fun same(a: String?, b: String?): Boolean = a != null && b != null && a.equals(b, ignoreCase = true)
}
