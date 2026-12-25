package com.example.glassdemo.demo

import org.json.JSONObject

/** Turns a model reply into one of the app's explicitly supported phone actions. */
object PhoneIntentPlanner {
    val instruction = """你是手机助手。根据用户需求，简短回答，并判断是否需要手机本地操作。
只输出一个 JSON 对象，不要代码块：
{"kind":"call|sms|navigation|alarm|calendar|reminder|weather|app|music|volume|none","value":"操作参数","extra":"短信正文等补充信息","reply":"给用户看的简短中文回复"}
只有用户明确要求操作时才选择对应 kind；普通问答选 none 并在 reply 中直接回答。
call/sms 的 value 是手机号；sms 的 extra 是短信正文；navigation 的 value 是目的地；alarm 的 value 写成 HH:mm，用户说了明天就保留“明天”；calendar/reminder 的 value 是事项；app 的 value 是应用名称；music/volume 的 value 是用户原话。
不要声称操作已经完成，手机端还需要用户点击执行；执行后由手机反馈实际结果。"""

    data class Plan(val reply: String, val action: AssistantAction?)

    fun parse(modelText: String, original: String): Plan {
        val start = modelText.indexOf('{')
        val end = modelText.lastIndexOf('}')
        val json = if (start >= 0 && end > start)
            runCatching { JSONObject(modelText.substring(start, end + 1)) }.getOrNull() else null
        val kind = json?.optString("kind")?.trim()?.lowercase().orEmpty()
        val value = json?.optString("value")?.trim().orEmpty().take(300)
        val extra = json?.optString("extra")?.trim().orEmpty().take(500)
        val title = when (kind) {
            "call" -> "拨打电话"
            "sms" -> "发送短信"
            "navigation" -> "打开导航"
            "alarm" -> "设置闹钟"
            "calendar" -> "创建日程"
            "reminder" -> "创建提醒"
            "weather" -> "查询天气"
            "app" -> "打开应用"
            "music" -> "控制音乐"
            "volume" -> "调节音量"
            else -> null
        }
        val action = title?.let { AssistantAction(it, kind, value.ifBlank { original }, extra) }
        if (json != null) {
            val reply = json.optString("reply").trim().ifBlank {
                if (action == null) "请再说具体一点。" else "已理解：${action.title}。"
            }
            return Plan(if (action == null) reply else "$reply\n点击下方按钮在手机上执行。", action)
        }
        val fallback = PhoneIntentParser.parse(original)
        return if (fallback == null) Plan(modelText.trim().ifBlank { "请再说具体一点。" }, null)
        else Plan("已识别：${fallback.title}。点击下方按钮在手机上执行。", fallback)
    }
}
