package com.example.glassdemo.nsms.plus

import android.content.Context
import com.antgroup.glasses.nearsome.nsms.DeviceType
import com.example.glassdemo.nsms.DiscoveredDevice
import org.json.JSONObject

/** 仅保存设备实际返回成功后的本机记录，不将蓝牙配对等同于账号绑定。 */
class PlusBindingStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("plus_binding", Context.MODE_PRIVATE)

    fun load(): DiscoveredDevice? = runCatching {
        val json = JSONObject(preferences.getString("device", null) ?: return null)
        val id = json.getString("id").trim()
        val type = DeviceType.valueOf(json.getString("type"))
        if (id.isEmpty() || type != DeviceType.GLASS) return null
        DiscoveredDevice(id, json.optString("name", id), type)
    }.getOrNull()

    fun save(device: DiscoveredDevice) {
        preferences.edit().putString("device", JSONObject().apply {
            put("id", device.deviceId)
            put("name", device.deviceName)
            put("type", device.deviceType.name)
        }.toString()).apply()
    }

    fun clear() { preferences.edit().remove("device").apply() }
}
