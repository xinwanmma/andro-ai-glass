package com.example.glassdemo.nsms.plus

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.antgroup.glasses.nearsome.api.INSMSCallback
import com.antgroup.glasses.nearsome.api.NSMSApi
import com.antgroup.glasses.nearsome.constant.ConnectState
import com.antgroup.glasses.nearsome.constant.ErrorCode
import com.antgroup.glasses.nearsome.nsms.BondResult
import com.antgroup.glasses.nearsome.nsms.DeviceType
import com.example.glassdemo.NSConsole
import com.example.glassdemo.nsms.DemoLinkMode
import com.example.glassdemo.nsms.DiscoveredDevice
import com.example.glassdemo.nsms.NSMSModel

/** Plus：未绑定先扫描绑定；已绑定只连接或解绑，绑定记录不随服务关闭清除。 */
class PlusController(
    private val context: Context,
    private val model: NSMSModel,
    private val callback: INSMSCallback,
    private val onChanged: () -> Unit
) {
    private val store = PlusBindingStore(context)
    private val handler = Handler(Looper.getMainLooper())
    private var timeout: Runnable? = null

    init {
        model.boundDevice = store.load()
        if (model.hasBinding) model.bindingResult = "已保存绑定成功结果 · 本机记录，连接时验证"
    }

    fun toggleService() { if (model.plusStarted) close() else open() }

    fun open() {
        if (model.mode != DemoLinkMode.PLUS) return
        if (model.plusStarted) return
        check(model.activeMode == null) { "请先关闭当前模式的服务" }
        // 先设置模式，确保 SDK 的同步回调也能正确分发。
        model.activeMode = DemoLinkMode.PLUS
        try {
            NSMSApi.shared.openBluetoothAdapter(context, callback)
            NSConsole.appendLog("Plus 服务已开启；${if (model.hasBinding) "可连接或解绑已绑定设备" else "请搜索并绑定设备"}")
        } catch (e: Exception) {
            model.activeMode = null
            NSConsole.appendLog("开启 Plus 服务失败：${e.message}")
        }
        onChanged()
    }

    fun close() {
        cancelTimeout()
        if (!model.plusStarted) return
        if (model.bindingDevice != null || model.isUnbinding) {
            model.bindingResult = "服务已关闭，操作结果未确认；保留原绑定记录，请重新连接验证"
        }
        // 关闭期间拒绝后续连接/绑定回调，避免 UI 恢复为已连接。
        model.activeMode = null
        try { NSMSApi.shared.closeBluetoothAdapter() }
        catch (e: Exception) { NSConsole.appendLog("关闭 Plus 服务失败：${e.message}") }
        model.isScanning = false
        model.clearBindingOperation()
        model.clearConnection()
        model.discoveredDevices.clear()
        NSConsole.appendLog("Plus 服务已关闭，绑定记录保留")
        onChanged()
    }

    fun toggleScan() { if (model.isScanning) stopScan() else startScan() }

    fun startScan() {
        if (!model.plusStarted || model.hasBinding || model.bindingBusy) return
        model.discoveredDevices.clear()
        try {
            val result = NSMSApi.shared.startScan()
            if (result != ErrorCode.SUCCESS) NSConsole.appendLog("搜索失败：$result")
        } catch (e: Exception) { NSConsole.appendLog("搜索失败：${e.message}") }
        onChanged()
    }

    fun stopScan() {
        if (!model.plusStarted) return
        try { NSMSApi.shared.stopScan() }
        catch (e: Exception) { NSConsole.appendLog("停止搜索失败：${e.message}") }
        model.isScanning = false
        onChanged()
    }

    fun bind(device: DiscoveredDevice) {
        if (!model.plusStarted || model.hasBinding || model.bindingBusy || device.deviceType != DeviceType.GLASS) return
        if (model.discoveredDevices.none { same(it.deviceId, device.deviceId) }) return
        model.bindingDevice = device
        model.bindingResult = "正在绑定 ${device.deviceName}，请保持设备在附近"
        awaitResult(150_000) {
            model.bindingDevice = null
            model.clearConnection()
            model.bindingResult = "绑定结果超时，未保存成功记录；请重试并查看日志"
        }
        stopScan()
        submit("绑定") { NSMSApi.shared.bindDevice(device.deviceId, device.deviceType) }
    }

    /** 已绑定设备可直接按保存的标识连接，不依赖重新扫描。 */
    fun connectBound() {
        val device = model.boundDevice ?: return
        if (!model.plusStarted || model.bindingBusy || model.canSend) return
        model.isConnecting = true
        awaitResult(90_000) {
            model.clearConnection()
            model.bindingResult = "连接超时 · 绑定记录保留，可重新连接"
        }
        onChanged()
        submit("连接") { NSMSApi.shared.connectDevice(device.deviceId, device.deviceType) }
    }

    /** 只由 View 的二次确认调用；不能把请求入队当成解绑成功。 */
    fun unbind(expectedDeviceId: String) {
        val device = model.boundDevice ?: return
        if (!model.plusStarted || model.bindingBusy || !same(device.deviceId, expectedDeviceId)) return
        model.isUnbinding = true
        // 不要求设备已连接，由 SDK 根据当前连接状态处理解绑。
        model.bindingResult = "正在解绑，请等待解绑结果"
        awaitResult(90_000) {
            model.isUnbinding = false
            model.bindingResult = "解绑结果超时 · 原绑定记录保留，可重试"
        }
        onChanged()
        submit("解绑") { NSMSApi.shared.unbindDevice(device.deviceId, device.deviceType) }
    }

    private fun submit(operation: String, request: () -> ErrorCode) {
        try {
            val result = request()
            if (result != ErrorCode.SUCCESS) failOperation("$operation 请求失败：$result")
            else NSConsole.appendLog("$operation 请求已提交，等待设备回调")
        } catch (e: Exception) { failOperation("$operation 请求异常：${e.message}") }
    }

    private fun failOperation(message: String) {
        cancelTimeout()
        model.clearBindingOperation()
        model.isConnecting = false
        model.bindingResult = message
        NSConsole.appendLog(message)
        onChanged()
    }

    fun disconnect() {
        val device = model.boundDevice ?: return
        if (!model.plusStarted || model.bindingBusy || !same(model.connectedDeviceId, device.deviceId)) return
        try {
            val result = NSMSApi.shared.disconnectDevice(device.deviceId, device.deviceType)
            if (result != ErrorCode.SUCCESS) NSConsole.appendLog("断开连接失败：$result")
        } catch (e: Exception) { NSConsole.appendLog("断开连接失败：${e.message}") }
    }

    fun onBondStateChanged(deviceId: String, state: BondResult) {
        if (!model.plusStarted) return
        val pending = model.bindingDevice
        if (!same(pending?.deviceId, deviceId) && !same(model.boundDevice?.deviceId, deviceId)) return
        NSConsole.appendLog("绑定结果 · $deviceId · ${state.message}")
        when (state) {
            BondResult.BOND_SUCCESS, BondResult.BONDED -> {
                if (pending == null) return
                cancelTimeout()
                model.rememberBinding(pending)
                store.save(pending)
                model.isConnecting = false
                model.discoveredDevices.clear()
                onChanged()
                // 绑定过程可能已经上报 NSMS CONNECTED，避免重复连接。
                if (!model.canSend) connectBound()
            }
            BondResult.BOND_FAIL -> {
                if (pending == null) return
                failOperation("绑定失败，未保存绑定记录，可重新搜索并绑定")
                model.clearConnection()
            }
            BondResult.UNBOND_SUCCESS, BondResult.UNBONDED, BondResult.RESET_SUCCESS -> {
                if (!same(model.boundDevice?.deviceId, deviceId)) return
                cancelTimeout()
                store.clear()
                model.forgetBinding()
                model.discoveredDevices.clear()
            }
            BondResult.UNBOND_FAIL, BondResult.RESET_FAIL -> {
                if (!model.isUnbinding) return
                failOperation("解绑失败 · 原绑定记录保留，可重试")
            }
        }
        onChanged()
    }

    fun onDeviceFound(deviceId: String, deviceName: String, deviceType: DeviceType) {
        if (!model.plusStarted || model.hasBinding || model.bindingDevice != null || deviceType != DeviceType.GLASS) return
        if (model.discoveredDevices.none { same(it.deviceId, deviceId) }) {
            model.discoveredDevices.add(DiscoveredDevice(deviceId, deviceName, deviceType))
            onChanged()
        }
    }

    fun onScanBegin() {
        if (!model.plusStarted || model.hasBinding || model.bindingBusy) return
        model.isScanning = true
        onChanged()
    }

    fun onScanFinished() {
        if (!model.plusStarted) return
        model.isScanning = false
        onChanged()
    }

    fun onConnectionStateChanged(deviceId: String, deviceType: DeviceType, state: ConnectState, errCode: Int = 0) {
        if (!model.plusStarted || (!same(model.boundDevice?.deviceId, deviceId) && !same(model.bindingDevice?.deviceId, deviceId))) return
        if (errCode != 0) {
            if (model.isUnbinding) {
                model.clearConnection()
                // 解绑结果以绑定回调为准，连接错误不代表解绑失败。
                NSConsole.appendLog("解绑期间连接异常：$errCode，继续等待解绑结果")
                onChanged()
                return
            }
            if (model.bindingDevice == null && !model.isUnbinding) {
                cancelTimeout()
                model.clearConnection()
                model.bindingResult = "连接失败：$errCode · 绑定记录保留"
            }
            onChanged()
            return
        }
        when (state) {
            ConnectState.CONNECTED -> {
                model.isConnecting = false
                model.connectedDeviceId = deviceId
                model.connectedDeviceType = deviceType
                model.connectedDeviceName = model.boundDevice?.deviceName ?: model.bindingDevice?.deviceName ?: deviceId
                if (model.bindingDevice == null && !model.isUnbinding) cancelTimeout()
                model.isScanning = false
            }
            ConnectState.DISCONNECTED -> {
                model.clearConnection()
                if (model.bindingDevice == null && !model.isUnbinding) cancelTimeout()
            }
            ConnectState.CONNECTING -> model.isConnecting = true
            else -> {
                model.isConnecting = false
                if (model.bindingDevice == null && !model.isUnbinding) cancelTimeout()
            }
        }
        NSConsole.appendLog("连接状态 · $deviceId · ${state.name}（绑定关系独立保留）")
        onChanged()
    }

    fun onBluetoothOff() {
        cancelTimeout()
        if (model.bindingDevice != null || model.isUnbinding) model.bindingResult = "蓝牙已关闭，操作结果未确认；原绑定记录保留"
        model.clearBindingOperation()
    }

    private fun awaitResult(milliseconds: Long, expired: () -> Unit) {
        cancelTimeout()
        timeout = Runnable {
            timeout = null
            if (model.plusStarted) {
                expired()
                NSConsole.appendLog(model.bindingResult)
                onChanged()
            }
        }.also { handler.postDelayed(it, milliseconds) }
    }

    private fun cancelTimeout() { timeout?.let(handler::removeCallbacks); timeout = null }
    private fun same(a: String?, b: String?): Boolean = a != null && b != null && a.equals(b, ignoreCase = true)
}
