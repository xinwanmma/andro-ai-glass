package com.example.glassdemo.nsms.plus

import android.app.AlertDialog
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.example.glassdemo.R
import com.example.glassdemo.nsms.DiscoveredDevice
import com.example.glassdemo.nsms.NSMSModel

/** Plus 连接面板：常驻绑定结果，搜索绑定与已绑定设备操作分开。 */
class PlusView(private val root: View) {
    private val controls = root.findViewById<View>(R.id.plus_controls)
    private val service = root.findViewById<Button>(R.id.btn_nsms_open)
    private val scan = root.findViewById<Button>(R.id.btn_scan)
    private val disconnect = root.findViewById<Button>(R.id.btn_plus_disconnect)
    private val connect = root.findViewById<Button>(R.id.btn_plus_connect)
    private val unbind = root.findViewById<Button>(R.id.btn_plus_unbind)
    private val devices = root.findViewById<LinearLayout>(R.id.discovered_device_list)
    private var bindDevice: ((DiscoveredDevice) -> Unit)? = null
    private var state: NSMSModel? = null
    private var renderedDevices: List<DiscoveredDevice>? = null
    private var unbindDialog: AlertDialog? = null

    fun bind(controller: PlusController, onSend: () -> Unit) {
        bindDevice = controller::bind
        service.setOnClickListener { controller.toggleService() }
        scan.setOnClickListener { controller.toggleScan() }
        disconnect.setOnClickListener { controller.disconnect() }
        connect.setOnClickListener { if (state?.canSend == true) onSend() else controller.connectBound() }
        unbind.setOnClickListener {
            val device = state?.boundDevice ?: return@setOnClickListener
            if (unbindDialog?.isShowing == true) return@setOnClickListener
            unbindDialog = AlertDialog.Builder(root.context)
                .setTitle("解绑 ${device.deviceName}？")
                .setMessage("无需先连接设备即可解绑。解绑成功后将清除本机绑定记录，需要重新搜索并绑定。设备未连接时不会向设备发送解绑指令。是否继续？")
                .setNegativeButton("取消", null)
                .setPositiveButton("确认解绑") { _, _ -> controller.unbind(device.deviceId) }
                .create().also { it.show() }
        }
    }

    fun dispose() { unbindDialog?.dismiss(); unbindDialog = null }

    fun render(model: NSMSModel, visible: Boolean) {
        state = model
        if (!visible || !model.plusStarted) dispose()
        controls.visibility = if (visible) View.VISIBLE else View.GONE
        service.visibility = if (visible) View.VISIBLE else View.GONE
        if (!visible) return
        service.text = if (model.plusStarted) "关闭服务" else "开启服务"
        val device = model.boundDevice ?: model.bindingDevice
        root.findViewById<View>(R.id.plus_bound_card).visibility = if (device != null) View.VISIBLE else View.GONE
        root.findViewById<TextView>(R.id.plus_bound_name).text = device?.deviceName
        root.findViewById<TextView>(R.id.plus_bound_id).text = device?.deviceId
        root.findViewById<TextView>(R.id.plus_bound_status).text = when {
            model.isUnbinding -> "已绑定 · 正在解绑"
            model.bindingDevice != null -> "绑定中 · 尚未保存成功结果"
            model.canSend && visible -> "已绑定 · 已连接"
            model.isConnecting && visible -> "已绑定 · 连接中"
            else -> "已绑定 · 未连接"
        }
        root.findViewById<TextView>(R.id.plus_binding_result).text = if (model.hasBinding) {
            "绑定结果：已绑定（已保存成功结果）\n${model.bindingResult}"
        } else model.bindingResult
        scan.visibility = if (!model.hasBinding && model.bindingDevice == null) View.VISIBLE else View.GONE
        scan.text = if (model.isScanning) "停止搜索" else "搜索设备"
        enable(scan, model.plusStarted && !model.bindingBusy)
        connect.visibility = if (model.hasBinding) View.VISIBLE else View.GONE
        connect.text = when {
            model.isUnbinding -> "正在解绑…"
            model.isConnecting -> "连接中…"
            model.canSend && visible -> "发送数据"
            else -> "连接设备"
        }
        enable(connect, model.plusStarted && !model.bindingBusy)
        unbind.visibility = if (model.hasBinding) View.VISIBLE else View.GONE
        enable(unbind, model.plusStarted && !model.bindingBusy)
        disconnect.visibility = if (model.hasBinding && model.transportReady && visible) View.VISIBLE else View.GONE
        enable(disconnect, model.plusStarted && !model.bindingBusy)
        root.findViewById<TextView>(R.id.plus_connection_hint).text = when {
            !model.plusStarted && model.hasBinding -> "绑定记录已保留。开启服务后，可直接连接或解绑。"
            !model.plusStarted -> "请先开启服务，再搜索并绑定附近眼镜。"
            model.isUnbinding -> "正在解绑，请等待解绑结果。"
            model.bindingDevice != null -> "正在绑定，请等待设备结果；请求提交不代表绑定成功。"
            model.canSend && visible -> "连接就绪，点击「发送数据」进入指令分区。"
            model.hasBinding -> "已绑定设备无需重新搜索。连接失败不会清除绑定结果。"
            model.isScanning -> "正在搜索 · 已发现 ${model.discoveredDevices.size} 台设备"
            model.discoveredDevices.isEmpty() -> "尚未绑定设备。搜索后选择眼镜完成绑定。"
            else -> "发现 ${model.discoveredDevices.size} 台设备，请选择要绑定的眼镜。"
        }
        val snapshot = model.discoveredDevices.toList()
        devices.visibility = if (model.hasBinding || model.bindingDevice != null) View.GONE else View.VISIBLE
        if (renderedDevices != snapshot) {
            renderedDevices = snapshot
            devices.removeAllViews()
            snapshot.forEach { found ->
                devices.addView(Button(root.context, null, 0, R.style.ConsoleSecondaryButton).apply {
                    text = "${found.deviceName}\n${found.deviceId} · 绑定此设备"
                    isAllCaps = false
                    gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
                    setOnClickListener { bindDevice?.invoke(found) }
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = (8 * resources.displayMetrics.density).toInt()
                    }
                    minHeight = (72 * resources.displayMetrics.density).toInt()
                })
            }
        }
        for (index in 0 until devices.childCount) enable(devices.getChildAt(index), model.plusStarted && !model.bindingBusy && !model.hasBinding)
    }

    private fun enable(view: View, enabled: Boolean) { view.isEnabled = enabled; view.alpha = if (enabled) 1f else 0.4f }
}
