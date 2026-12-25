package com.example.glassdemo.nsms.lite

import android.view.View
import android.widget.Button
import android.widget.TextView
import com.example.glassdemo.R
import com.example.glassdemo.nsms.NSMSModel

/** Lite 连接面板：三方蓝牙与 NSMS 通道独立呈现；服务开关常驻顶部。 */
class LiteView(private val root: View) {
    private val service = root.findViewById<Button>(R.id.btn_simple_nsms_open)
    private val thirdConnection = root.findViewById<Button>(R.id.btn_third_connect)
    private val nsmsConnection = root.findViewById<Button>(R.id.btn_nsms_connect)

    fun bind(controller: LiteController) {
        service.setOnClickListener { controller.toggleService() }
        thirdConnection.setOnClickListener { controller.toggleThirdConnection() }
        nsmsConnection.setOnClickListener { controller.toggleNsmsConnection() }
    }

    fun render(model: NSMSModel, visible: Boolean) {
        root.findViewById<View>(R.id.simple_controls).visibility = if (visible) View.VISIBLE else View.GONE
        service.visibility = if (visible) View.VISIBLE else View.GONE
        service.text = if (model.liteStarted) "关闭服务" else "开启服务"
        thirdConnection.text = if (model.transportReady) "断开三方连接" else "三方 App 连接"
        thirdConnection.isEnabled = !model.isConnecting
        thirdConnection.alpha = if (thirdConnection.isEnabled) 1f else 0.4f
        val canConnect = model.liteStarted && model.transportReady && !model.isConnecting
        nsmsConnection.isEnabled = canConnect
        nsmsConnection.alpha = if (canConnect) 1f else 0.4f
        nsmsConnection.text = when {
            model.isConnecting -> "正在连接…"
            model.liteNsmsConnected -> "断开连接"
            else -> "连接 NSMS"
        }
        root.findViewById<TextView>(R.id.lite_third_status).text = if (model.transportReady) "${model.connectedDeviceName ?: model.connectedDeviceId} · 已连接" else "未连接 · 可独立于服务开启"
        root.findViewById<TextView>(R.id.lite_nsms_status).text = when {
            !model.liteStarted -> "请先开启服务"
            !model.transportReady -> "等待三方蓝牙连接"
            model.isConnecting -> "正在建立 NSMS 通道"
            model.liteNsmsConnected -> "NSMS 通道已就绪"
            else -> "三方已就绪，可以建立 NSMS 连接"
        }
    }
}
