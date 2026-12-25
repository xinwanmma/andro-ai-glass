package com.example.glassdemo.nsms.lite

import android.content.Context
import com.antgroup.glasses.nearsome.api.INSMSCallback
import com.antgroup.glasses.nearsome.api.NSMSApi
import com.antgroup.glasses.nearsome.constant.ErrorCode
import com.antgroup.glasses.nearsome.constant.ConnectState
import com.antgroup.glasses.nearsome.nsms.DeviceType
import com.antgroup.glasses.nearsome.nsms.TransportType
import com.example.glassdemo.NSConsole
import com.example.glassdemo.nsms.DemoLinkMode
import com.example.glassdemo.nsms.NSMSModel

/** Lite 模式控制器：管理手动服务开关及三方/NSMS 两层连接。 */
class LiteController(
    private val context: Context,
    private val model: NSMSModel,
    private val callback: INSMSCallback,
    private val onChanged: () -> Unit
) {
    private val systemBluetooth = SystemBluetoothController(context)

    init {
        systemBluetooth.setConnectionListener { name, address ->
            // 已离开 Lite 页面时，不接受原生蓝牙的延迟回调。
            if (model.mode != DemoLinkMode.LITE) return@setConnectionListener
            if (address == null && model.liteStarted) {
                model.connectedDeviceId?.let {
                    NSMSApi.shared.disconnectDevice(it, DeviceType.GLASS, transportType())
                }
            }
            model.connectedDeviceName = name
            model.connectedDeviceId = address
            if (name == null) {
                model.isConnecting = false
                model.connectedDeviceType = null
                model.liteNsmsConnected = false
                model.liteNsmsDeviceId = null
            }
            onChanged()
        }
    }

    fun toggleService() {
        if (model.liteStarted) close() else open()
    }

    fun open() {
        if (model.mode != DemoLinkMode.LITE) return
        if (model.liteStarted) return
        check(model.activeMode == null) { "请先关闭当前模式的服务" }
        NSMSApi.shared.openLiteAdapter(context, callback)
        model.activeMode = DemoLinkMode.LITE
        NSConsole.appendLog("🚀 已开启 Lite 服务")
        onChanged()
    }

    fun close() {
        systemBluetooth.close()
        if (model.liteStarted) {
            NSMSApi.shared.closeLiteAdapter(callback)
            model.activeMode = null
        }
        model.clearConnection()
        onChanged()
    }

    fun toggleThirdConnection() {
        if (model.connectedDeviceName == null) systemBluetooth.connect()
        else systemBluetooth.disconnect()
    }

    fun toggleNsmsConnection() {
        if (!model.liteStarted || model.isConnecting) return
        val name = model.connectedDeviceName ?: return
        val id = model.connectedDeviceId ?: return
        if (model.liteNsmsConnected) {
            NSConsole.appendLog("正在断开NSMS：$name ($id)")
            NSMSApi.shared.disconnectDevice(id, DeviceType.GLASS, transportType())
        } else {
            NSConsole.appendLog("正在连接NSMS：$name ($id)")
            model.isConnecting = true
            onChanged()
            try {
                val result = NSMSApi.shared.connectDevice(id, DeviceType.GLASS, transportType())
                if (result != ErrorCode.SUCCESS) {
                    model.isConnecting = false
                    NSConsole.appendLog("连接请求失败：$result，可重新尝试")
                    onChanged()
                }
            } catch (e: Exception) {
                model.isConnecting = false
                NSConsole.appendLog("NSMS 连接失败：${e.message}")
                onChanged()
            }
        }
    }

    fun onConnectionStateChanged(deviceId: String, deviceType: DeviceType, state: ConnectState) {
        if (!model.liteStarted) return
        val isCurrentDevice = model.connectedDeviceId?.equals(deviceId, ignoreCase = true) == true ||
            model.liteNsmsDeviceId?.equals(deviceId, ignoreCase = true) == true
        if (!isCurrentDevice) return
        when (state) {
            ConnectState.CONNECTED -> {
                model.isConnecting = false
                model.liteNsmsConnected = true
                model.liteNsmsDeviceId = deviceId
                model.connectedDeviceType = deviceType
                NSConsole.appendLog("✅ 设备[$deviceId] NSMS连接成功")
            }
            ConnectState.DISCONNECTED -> {
                model.isConnecting = false
                model.liteNsmsConnected = false
                model.liteNsmsDeviceId = null
                NSConsole.appendLog("ℹ️ 设备[$deviceId] NSMS已断开")
            }
            ConnectState.CONNECTING -> {
                model.isConnecting = true
                NSConsole.appendLog("⏳ 正在连接设备[$deviceId]")
            }
            else -> {
                model.isConnecting = false
                NSConsole.appendLog("ℹ️ 设备[$deviceId]连接状态: ${state.name}")
            }
        }
        onChanged()
    }

    private fun transportType(): TransportType? =
        if (model.connectedDeviceName?.contains("iFLYTEK") == true) TransportType.BREDR_GATT else null
}
