package com.example.glassdemo.nsms

import com.antgroup.glasses.nearsome.nsms.DeviceType

/** Demo 页面模式，不影响 SDK 自身的 LinkMode 定义。 */
enum class DemoLinkMode { PLUS, STANDARD, LITE }

data class DiscoveredDevice(
    val deviceId: String,
    val deviceName: String,
    val deviceType: DeviceType
)

/** 三种模式共享的业务状态，不持有 Android View。仅在主线程读写。 */
class NSMSModel {
    // 此交付版本仅支持 Standard；不提供 setter，避免恢复旧状态或切换为其他模式。
    val mode = DemoLinkMode.STANDARD
    var activeMode: DemoLinkMode? = null
    var isScanning = false
    var isConnecting = false
    var isPlaying = false
    var connectedDeviceId: String? = null
    var connectedDeviceType: DeviceType? = null
    var connectedDeviceName: String? = null
    var liteNsmsConnected = false
    var liteNsmsDeviceId: String? = null
    val discoveredDevices = mutableListOf<DiscoveredDevice>()

    // 仅 Plus 使用业务绑定；Standard 只保留当前会话选择的设备。
    var boundDevice: DiscoveredDevice? = null
    var bindingDevice: DiscoveredDevice? = null
    var isUnbinding = false
    var bindingResult = "尚未绑定设备"
    var standardDevice: DiscoveredDevice? = null
    var standardConnectionResult = "请开启服务后搜索设备"
    var standardDisconnecting = false
    val bindingBusy: Boolean get() = bindingDevice != null || isUnbinding || isConnecting
    val hasBinding: Boolean get() = boundDevice != null

    fun rememberBinding(device: DiscoveredDevice) {
        boundDevice = device
        bindingDevice = null
        bindingResult = "绑定成功"
    }

    fun forgetBinding() {
        boundDevice = null
        bindingDevice = null
        isUnbinding = false
        bindingResult = "解绑成功"
        clearConnection()
    }

    fun clearBindingOperation() {
        bindingDevice = null
        isUnbinding = false
    }

    val plusStarted: Boolean get() = activeMode == DemoLinkMode.PLUS
    val standardStarted: Boolean get() = activeMode == DemoLinkMode.STANDARD
    val liteStarted: Boolean get() = activeMode == DemoLinkMode.LITE
    val serviceReady: Boolean get() = activeMode == mode
    val transportReady: Boolean get() = connectedDeviceId != null
    val nsmsReady: Boolean get() = serviceReady && transportReady && when (mode) {
        DemoLinkMode.PLUS -> boundDevice?.deviceId?.equals(connectedDeviceId, ignoreCase = true) == true
        DemoLinkMode.STANDARD -> standardDevice?.deviceId?.equals(connectedDeviceId, ignoreCase = true) == true
        DemoLinkMode.LITE -> liteNsmsConnected
    }
    val canSend: Boolean get() = nsmsReady && !isConnecting &&
        when (mode) {
            DemoLinkMode.PLUS -> bindingDevice == null && !isUnbinding
            DemoLinkMode.STANDARD -> !standardDisconnecting
            DemoLinkMode.LITE -> true
        }

    /** Standard 断开后回到搜索入口，不保留设备卡片或旧搜索结果。 */
    fun resetStandardDiscovery() {
        clearConnection()
        standardDevice = null
        isScanning = false
        discoveredDevices.clear()
    }

    fun clearConnection() {
        isConnecting = false
        standardDisconnecting = false
        isPlaying = false
        connectedDeviceId = null
        connectedDeviceType = null
        connectedDeviceName = null
        liteNsmsConnected = false
        liteNsmsDeviceId = null
    }
}
