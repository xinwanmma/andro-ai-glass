package com.example.glassdemo.nsms.standard

import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.example.glassdemo.R
import com.example.glassdemo.nsms.DiscoveredDevice
import com.example.glassdemo.nsms.NSMSModel

/** Standard 连接面板：搜索后直接连接，不展示绑定或解绑。 */
class StandardView(private val root: View) {
    private val controls = root.findViewById<View>(R.id.standard_controls)
    private val service = root.findViewById<Button>(R.id.btn_standard_nsms_open)
    private val scan = root.findViewById<Button>(R.id.btn_standard_scan)
    private val disconnect = root.findViewById<Button>(R.id.btn_standard_disconnect)
    private val connect = root.findViewById<Button>(R.id.btn_standard_connect)
    private val devices = root.findViewById<LinearLayout>(R.id.standard_discovered_device_list)
    private var connectDevice: ((DiscoveredDevice) -> Unit)? = null
    private var state: NSMSModel? = null
    private var renderedDevices: List<DiscoveredDevice>? = null

    fun bind(controller: StandardController, onSend: () -> Unit) {
        connectDevice = controller::connect
        service.setOnClickListener { controller.toggleService() }
        scan.setOnClickListener { controller.toggleScan() }
        disconnect.setOnClickListener { controller.disconnect() }
        connect.setOnClickListener { if (state?.canSend == true) onSend() else controller.reconnect() }
    }

    fun render(model: NSMSModel, visible: Boolean) {
        state = model
        controls.visibility = if (visible) View.VISIBLE else View.GONE
        service.visibility = if (visible) View.VISIBLE else View.GONE
        if (!visible) return
        service.text = if (model.standardStarted) "关闭服务" else "开启服务"
        val device = model.standardDevice
        val busy = model.isConnecting || model.standardDisconnecting
        root.findViewById<View>(R.id.standard_device_card).visibility = if (device != null) View.VISIBLE else View.GONE
        root.findViewById<TextView>(R.id.standard_device_name).text = device?.deviceName
        root.findViewById<TextView>(R.id.standard_device_id).text = device?.deviceId
        root.findViewById<TextView>(R.id.standard_device_status).text = when {
            model.standardDisconnecting -> "正在断开连接"
            model.isConnecting -> "连接中"
            model.canSend -> "已连接"
            else -> "未连接"
        }
        root.findViewById<TextView>(R.id.standard_connection_result).text = model.standardConnectionResult
        scan.visibility = if (!model.transportReady && !busy) View.VISIBLE else View.GONE
        scan.text = if (model.isScanning) "停止搜索" else "搜索设备"
        enable(scan, model.standardStarted && !busy)
        connect.visibility = if (device != null) View.VISIBLE else View.GONE
        connect.text = when {
            model.standardDisconnecting -> "正在断开…"
            model.isConnecting -> "连接中…"
            model.canSend -> "发送数据"
            else -> "重新连接"
        }
        enable(connect, model.standardStarted && !busy)
        disconnect.visibility = if (model.transportReady) View.VISIBLE else View.GONE
        enable(disconnect, model.standardStarted && !busy)
        root.findViewById<TextView>(R.id.standard_connection_hint).text = when {
            !model.standardStarted -> "请先开启服务，再搜索并连接附近眼镜。"
            model.standardDisconnecting -> "正在断开连接，请稍候。"
            model.isConnecting -> "正在连接，请保持眼镜开机并靠近手机。"
            model.canSend -> "连接就绪，点击「发送数据」进入指令分区。"
            model.isScanning -> "正在搜索 · 已发现 ${model.discoveredDevices.size} 台设备"
            model.discoveredDevices.isEmpty() -> "搜索后选择设备直接连接，无需绑定。"
            else -> "发现 ${model.discoveredDevices.size} 台设备，请选择要连接的眼镜。"
        }
        val snapshot = model.discoveredDevices.toList()
        devices.visibility = if (model.transportReady || busy) View.GONE else View.VISIBLE
        if (renderedDevices != snapshot) {
            renderedDevices = snapshot
            devices.removeAllViews()
            snapshot.forEach { found ->
                devices.addView(Button(root.context, null, 0, R.style.ConsoleSecondaryButton).apply {
                    text = "${found.deviceName}\n${found.deviceId} · 连接此设备"
                    isAllCaps = false
                    gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
                    setOnClickListener { connectDevice?.invoke(found) }
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = (8 * resources.displayMetrics.density).toInt()
                    }
                    minHeight = (72 * resources.displayMetrics.density).toInt()
                })
            }
        }
        for (index in 0 until devices.childCount) enable(devices.getChildAt(index), model.standardStarted && !busy && !model.transportReady)
    }

    private fun enable(view: View, enabled: Boolean) { view.isEnabled = enabled; view.alpha = if (enabled) 1f else 0.4f }
}
