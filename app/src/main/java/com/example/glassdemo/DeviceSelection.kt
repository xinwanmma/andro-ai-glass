package com.example.glassdemo

import android.app.AlertDialog
import android.content.Context
import android.widget.ArrayAdapter
import android.widget.Toast
import com.example.glassdemo.nsms.DiscoveredDevice

/**
 * 设备选择工具类
 */
object DeviceSelection {

    /**
     * 显示设备选择对话框
     * @param context 上下文
     * @param devices 设备列表 (DiscoveredDevice类型)
     * @param onDeviceSelected 设备选择回调
     */
    fun showDeviceSelectionDialog(
        context: Context,
        devices: List<DiscoveredDevice>,
        onDeviceSelected: ((DiscoveredDevice) -> Unit)? = null
    ) {
        if (devices.isEmpty()) {
            Toast.makeText(context, "未发现附近设备", Toast.LENGTH_SHORT).show()
            return
        }

        // 创建设备名称数组
        val deviceNames = devices.map { device ->
            "${device.deviceName}\n${device.deviceId}"
        }.toTypedArray()

        val adapter = ArrayAdapter(
            context,
            R.layout.item_device,
            R.id.device_item_text,
            deviceNames
        )

        // 使用紧凑列表项，字号和高度约为系统默认样式的 2/3。
        AlertDialog.Builder(context)
            .setTitle("选择设备 (${devices.size}个)")
            .setAdapter(adapter) { _, which ->
                val selectedDevice = devices[which]
                onDeviceSelected?.invoke(selectedDevice)
            }
            .setNegativeButton("取消") { dialog, _ ->
                dialog.dismiss()
            }
            .show()
    }
}
