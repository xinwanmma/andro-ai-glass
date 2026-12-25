package com.example.glassdemo.nsms.standard

import android.content.Context
import android.widget.Toast
import com.antgroup.glasses.nearsome.api.NSMSApi
import com.antgroup.glasses.nearsome.constant.ErrorCode
import com.antgroup.glasses.nearsome.nsms.BizEvent
import com.antgroup.glasses.nearsome.utils.Logger
import com.example.glassdemo.NSConsole
import com.example.glassdemo.nsms.DemoLinkMode
import com.example.glassdemo.nsms.NSMSModel
import com.example.glassdemo.pb.lightapp.LightAppRequests
import org.json.JSONObject

/** Standard 应用操作：校验输入并提交 RPK 路由，不负责连接和页面渲染。 */
internal class StandardApplicationsController(
    private val context: Context,
    private val model: NSMSModel,
) {
    private companion object { const val TAG = "StandardApplicationsController" }

    fun open(packageId: String) {
        sendApplicationData(packageId, "打开应用") { LightAppRequests.route(it) }
    }

    fun sendText(packageId: String, text: String) {
        if (text.isBlank()) {
            Toast.makeText(context, "请输入文案", Toast.LENGTH_SHORT).show()
            return
        }
        sendTextDisplayRoute(packageId, text, "发送文案")
    }

    /** 文本展示 RPK 通过路由参数接收内容，字段名 Title、Text 区分大小写。 */
    private fun sendTextDisplayRoute(packageId: String, text: String, description: String) {
        val paramsJson = JSONObject()
            .put("Title", "导览说明")
            .put("Text", text)
            .toString()
        if (paramsJson.toByteArray(Charsets.UTF_8).size > 2048) {
            Toast.makeText(context, "文案过长，路由参数 JSON 不能超过 2048 字节", Toast.LENGTH_SHORT).show()
            return
        }
        sendApplicationData(packageId, description) {
            LightAppRequests.route(it, page = "pages/index", paramsJson = paramsJson)
        }
    }

    private fun sendApplicationData(packageId: String, description: String, encode: (String) -> ByteArray) {
        if (model.mode != DemoLinkMode.STANDARD) return
        val target = packageId.trim()
        if (target.isEmpty() || target.toByteArray(Charsets.UTF_8).size > 96) {
            Toast.makeText(context, "请输入有效的 package_id（最多 96 字节）", Toast.LENGTH_SHORT).show()
            return
        }
        val deviceId = model.connectedDeviceId
        if (deviceId == null || !model.canSend) {
            Toast.makeText(context, "请先开启服务并连接设备", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val result = NSMSApi.shared.sendData(deviceId, BizEvent.BIZ_CODE_LIGHTAPP, encode(target))
            val feedback = if (result == ErrorCode.SUCCESS) "$description 请求已提交" else "$description 提交失败：$result"
            NSConsole.appendLog("TX LightApp · $description · $target · $result")
            Toast.makeText(context, feedback, Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Logger.e(TAG, "$description 失败", e)
            Toast.makeText(context, "$description 失败：${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

}
