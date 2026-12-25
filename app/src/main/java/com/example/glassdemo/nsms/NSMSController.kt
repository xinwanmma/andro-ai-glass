package com.example.glassdemo.nsms

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.antgroup.glasses.nearsome.utils.Logger
import android.view.View
import com.antgroup.glasses.nearsome.api.INSMSCallback
import com.antgroup.glasses.nearsome.api.NSMSApi
import com.antgroup.glasses.nearsome.constant.BluetoothAdapterState
import com.antgroup.glasses.nearsome.constant.ErrorCode
import com.antgroup.glasses.nearsome.constant.ConnectState
import com.antgroup.glasses.nearsome.nsms.BondResult
import com.antgroup.glasses.nearsome.nsms.DeviceType
import com.antgroup.glasses.nearsome.utils.LogHandler
import com.antgroup.glasses.nearsome.utils.LogLevel
import com.example.glassdemo.NSConsole
import com.example.glassdemo.nsms.lite.LiteController
import com.example.glassdemo.nsms.plus.PlusMusicController
import com.example.glassdemo.nsms.plus.PlusController
import com.example.glassdemo.nsms.standard.StandardApplicationsController
import com.example.glassdemo.nsms.standard.StandardController

/** 公共协调器：模式切换、SDK 回调分发及跨页面发送，不操作具体控件。 */
class NSMSController(context: Context) {
    companion object { private const val TAG = "NSMSController" }

    private val model = NSMSModel()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val applicationsController = StandardApplicationsController(context, model)
    private val musicController = PlusMusicController(model)
    private val dataHandler = NSMSDataHandler(musicController::onReceived)
    private var view: NSMSView? = null
    private var closed = false

    private val nsmsCallback: INSMSCallback = object : INSMSCallback {
        override fun onBluetoothStateChanged(state: BluetoothAdapterState) = onMain {
            when (state) {
                BluetoothAdapterState.POWERED_ON -> NSConsole.appendLog("🔵 蓝牙适配器已开启")
                BluetoothAdapterState.POWERED_OFF -> {
                    model.isScanning = false
                    when (model.activeMode) {
                        DemoLinkMode.PLUS -> plusController.onBluetoothOff()
                        DemoLinkMode.STANDARD -> standardController.onBluetoothOff()
                        else -> Unit
                    }
                    model.clearConnection()
                    notifyChanged()
                    NSConsole.appendLog("🔴 蓝牙适配器已关闭")
                }
                else -> NSConsole.appendLog("ℹ️ 蓝牙适配器状态: ${state.name}")
            }
        }

        override fun onDeviceFound(deviceId: String, deviceName: String, deviceType: DeviceType) = onMain {
            when (model.activeMode) {
                DemoLinkMode.PLUS -> plusController.onDeviceFound(deviceId, deviceName, deviceType)
                DemoLinkMode.STANDARD -> standardController.onDeviceFound(deviceId, deviceName, deviceType)
                else -> Unit
            }
        }

        override fun onConnectionStateChanged(
            errCode: Int,
            deviceId: String,
            deviceType: DeviceType,
            state: ConnectState
        ) = onMain {
            if (errCode != 0) NSConsole.appendLog("连接回调 · $deviceId · ${state.name} · 错误码 $errCode")
            when (model.activeMode) {
                DemoLinkMode.PLUS -> plusController.onConnectionStateChanged(deviceId, deviceType, state, errCode)
                DemoLinkMode.STANDARD -> standardController.onConnectionStateChanged(deviceId, deviceType, state, errCode)
                DemoLinkMode.LITE -> liteController.onConnectionStateChanged(deviceId, deviceType, state)
                null -> return@onMain
            }
        }

        override fun onBondStateChanged(deviceId: String, state: BondResult) = onMain {
            when (model.activeMode) {
                DemoLinkMode.PLUS -> plusController.onBondStateChanged(deviceId, state)
                else -> Unit
            }
        }

        override fun onScanBegin() = onMain {
            when (model.activeMode) {
                DemoLinkMode.PLUS -> plusController.onScanBegin()
                DemoLinkMode.STANDARD -> standardController.onScanBegin()
                else -> Unit
            }
        }

        override fun onScanFinished() = onMain {
            when (model.activeMode) {
                DemoLinkMode.PLUS -> plusController.onScanFinished()
                DemoLinkMode.STANDARD -> standardController.onScanFinished()
                else -> Unit
            }
        }

        override fun onReceivedData(result: Int, bizcode: Int, data: ByteArray?) = onMain {
            dataHandler.onReceivedData(result, bizcode, data)
        }

        override fun onAudioDataReceived(result: Int, isPcm: Boolean, data: ByteArray?) {
            dataHandler.onAudioDataReceived(data)
        }
    }

    init {
        NSMSApi.shared.registerLogHandler(object : LogHandler {
            override fun log(level: LogLevel, tag: String, message: String) {
                NSConsole.appendLog("$tag $message")
            }
        })
    }

    private val plusController = PlusController(context, model, nsmsCallback, ::notifyChanged)
    private val standardController = StandardController(context, model, nsmsCallback, ::notifyChanged)
    private val liteController = LiteController(context, model, nsmsCallback, ::notifyChanged)

    val selectedTab: String? get() = view?.selectedTab

    fun setupBluetoothModule(root: View, restoredTab: String? = null) {
        // 仅恢复分区；模式固定 Standard，不读取旧版本保存的模式。服务仍需手动开启。
        view = NSMSView(root).also {
            it.bind(
                standardController = standardController,
                onSendDirection = ::sendCommand,
                onOpenApplication = applicationsController::open,
                onSendApplicationText = applicationsController::sendText,
                restoredTab = restoredTab,
            )
            it.render(model)
        }
    }

    fun showConnectionTab(): Boolean = view?.showConnectionTab() ?: false

    private fun closeCurrentMode() {
        when (model.mode) {
            DemoLinkMode.PLUS -> plusController.close()
            DemoLinkMode.STANDARD -> standardController.close()
            DemoLinkMode.LITE -> liteController.close()
        }
    }

    /** 页面显示不触发服务开启。 */
    fun onBluetoothPageShown() = notifyChanged()

    fun closeBluetoothModule() {
        if (closed) return
        closed = true
        closeCurrentMode()
        mainHandler.removeCallbacksAndMessages(null)
        view?.dispose()
        view = null
        musicController.dispose()
    }

    private fun onMain(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            if (!closed) action()
        } else {
            mainHandler.post { if (!closed) action() }
        }
    }

    private fun notifyChanged() = onMain {
        view?.render(model)
        musicController.render()
    }

    fun sendCommand(action: CommandAction, hexContent: String) {
        if (action !in CommandActions.forMode(model.mode)) return
        val actionDesc = action.description
        val deviceId = model.connectedDeviceId
        if (deviceId == null || !model.canSend) {
            NSConsole.appendLog("⚠️ 发送${actionDesc}失败：请先连接设备")
            return
        }

        val payload = when (val parsed = HexPayload.parse(hexContent)) {
            is HexPayload.Valid -> parsed
            is HexPayload.Invalid -> {
                NSConsole.appendLog("⚠️ 发送${actionDesc}失败：${parsed.reason}")
                view?.showSendFeedback(parsed.reason, isError = true)
                return
            }
        }

        try {
            val result = NSMSApi.shared.sendData(deviceId, action.bizCode, payload.bytes)
            val message = if (result == ErrorCode.SUCCESS) "指令提交成功" else "指令提交失败：$result"
            NSConsole.appendLog("TX bizCode=0x${action.bizCode.toString(16)} · $actionDesc · ${payload.normalized} · $result")
            view?.showSendFeedback(message, isError = result != ErrorCode.SUCCESS)
        } catch (e: Exception) {
            Logger.e(TAG, "发送${actionDesc}失败", e)
            NSConsole.appendLog("❌ 发送${actionDesc}失败：${e.message}")
            view?.showSendFeedback("发送失败：${e.message}", isError = true)
        }
    }
}
