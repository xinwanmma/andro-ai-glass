package com.example.glassdemo.demo

import android.app.Activity
import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.view.KeyEvent
import java.net.URLEncoder

/** Ten lightweight, deterministic intent categories for a repeatable classroom demo. */
object PhoneIntentParser {
    fun callNumber(value: String): String? {
        val compact = value.trim().replace(" ", "").replace("-", "")
            .replace("(", "").replace(")", "")
        val digits = compact.removePrefix("+")
        return compact.takeIf { digits.length in 3..15 && digits.all(Char::isDigit) &&
            (it == digits || it == "+$digits") }
    }

    fun parse(input: String): AssistantAction? {
        val text = input.trim()
        // 解释性问句含有“闹钟”等关键词时，不能当成设备执行指令。
        if (listOf("为什么", "什么是", "介绍", "讲讲", "如何", "怎么理解").any(text::startsWith))
            return null
        val phone = Regex("1[3-9]\\d{9}").find(text)?.value.orEmpty()
        return when {
            text.contains("打电话") || text.contains("拨打") || text.contains("呼叫") ->
                AssistantAction("打电话", "call", phone)
            text.contains("短信") || text.contains("发消息") ->
                AssistantAction("发短信", "sms", phone)
            text.contains("导航") || text.contains("路线") || text.contains("怎么去") ->
                AssistantAction("导航", "navigation", text.substringAfter("到", text.substringAfter("去", "附近")))
            text.contains("闹钟") || text.contains("叫醒") ->
                AssistantAction("设置闹钟", "alarm", text)
            text.contains("日程") || text.contains("日历") || text.contains("会议安排") ->
                AssistantAction("创建日程", "calendar", text)
            text.contains("提醒") || text.contains("待办") ->
                AssistantAction("创建提醒", "reminder", text)
            text.contains("天气") -> AssistantAction("查询天气", "weather", text)
            text.contains("打开") && (text.contains("应用") || text.contains("微信") || text.contains("地图") || text.contains("浏览器")) ->
                AssistantAction("打开应用", "app", text)
            text.contains("音乐") || text.contains("播放") || text.contains("暂停") ->
                AssistantAction("控制音乐", "music", text)
            text.contains("音量") || text.contains("声音调") ->
                AssistantAction("调节音量", "volume", text)
            else -> null
        }
    }

    fun execute(activity: Activity, action: AssistantAction): String {
        val callNumber = if (action.kind == "call") {
            callNumber(action.value) ?: throw IllegalArgumentException("没有识别到有效电话号码，请说出号码后重试")
        } else null
        if (callNumber != null &&
            activity.checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED)
            throw SecurityException("请先授予电话权限")
        val alarmTime = if (action.kind == "alarm") parseAlarmTime(action.value) else null
        if (action.kind == "alarm" && alarmTime != null)
            return DemoAlarmScheduler.schedule(activity, alarmTime.first, alarmTime.second,
                action.value.contains("明天"))
        val intent = when (action.kind) {
            "call" -> Intent(Intent.ACTION_CALL, Uri.fromParts("tel", callNumber, null))
            "sms" -> Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${action.value}"))
                .putExtra("sms_body", action.extra)
            "navigation" -> Intent(Intent.ACTION_VIEW,
                Uri.parse("baidumap://map/navi?query=${Uri.encode(action.value)}&src=andr.example.aiglassesdemo"))
                .setPackage("com.baidu.BaiduMap")
            "alarm" -> Intent(AlarmClock.ACTION_SET_ALARM)
            "calendar", "reminder" -> Intent(Intent.ACTION_INSERT).setData(CalendarContract.Events.CONTENT_URI)
                .putExtra(CalendarContract.Events.TITLE, action.value)
            "weather" -> Intent(Intent.ACTION_VIEW, Uri.parse("https://www.baidu.com/s?wd=" +
                URLEncoder.encode(action.value, "UTF-8")))
            "app" -> {
                val packageId = when {
                    action.value.contains("微信") -> "com.tencent.mm"
                    action.value.contains("地图") -> "com.autonavi.minimap"
                    else -> "com.android.browser"
                }
                activity.packageManager.getLaunchIntentForPackage(packageId)
                    ?: Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_BROWSER)
            }
            "music" -> {
                val audio = activity.getSystemService(Activity.AUDIO_SERVICE) as AudioManager
                val key = if (action.value.contains("暂停")) KeyEvent.KEYCODE_MEDIA_PAUSE else KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
                audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
                null
            }
            "volume" -> {
                val audio = activity.getSystemService(Activity.AUDIO_SERVICE) as AudioManager
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                    if (action.value.contains("小") || action.value.contains("低")) AudioManager.ADJUST_LOWER else AudioManager.ADJUST_RAISE,
                    AudioManager.FLAG_SHOW_UI)
                null
            }
            else -> null
        }
        if (action.kind == "navigation") NavigationSync.begin(activity, action.value)
        try {
            if (intent != null) {
                try { activity.startActivity(intent) }
                catch (e: ActivityNotFoundException) {
                    if (action.kind != "navigation") throw e
                    activity.startActivity(Intent(Intent.ACTION_VIEW,
                        Uri.parse("geo:0,0?q=${Uri.encode(action.value)}")))
                }
            }
        } catch (e: Exception) {
            if (action.kind == "navigation") NavigationSync.stop(activity)
            throw e
        }
        return when (action.kind) {
            "call" -> "已发起呼叫：$callNumber。"
            "sms" -> "已打开短信编辑界面，请在手机确认发送。"
            "navigation" -> "已调起地图导航到${action.value}。地图开始导航后，提示会同步到手机和眼镜。"
            "alarm" -> "没有识别出具体时间，已打开闹钟设置页，请选择时间。"
            "calendar", "reminder" -> "已打开日程编辑界面，请在手机确认保存。"
            "weather" -> "已打开天气搜索结果。"
            "app" -> "已请求打开手机应用。"
            "music" -> "音乐控制指令已发送。"
            "volume" -> "手机媒体音量已调整。"
            else -> "手机操作已提交。"
        }
    }

    private fun parseAlarmTime(value: String): Pair<Int, Int>? {
        val match = Regex("(?<!\\d)(\\d{1,2})\\s*[:：点时]\\s*(\\d{1,2})?\\s*(分|半)?")
            .find(value) ?: return null
        var hour = match.groupValues[1].toIntOrNull() ?: return null
        val minute = if (match.groupValues[3] == "半") 30
            else match.groupValues[2].toIntOrNull() ?: 0
        if (hour !in 0..23 || minute !in 0..59) return null
        if (hour in 1..11 && listOf("下午", "晚上", "今晚").any(value::contains)) hour += 12
        if (hour == 12 && value.contains("凌晨")) hour = 0
        return hour to minute
    }
}
