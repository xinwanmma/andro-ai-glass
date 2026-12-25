package com.example.glassdemo.demo

import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/** Optional fallback for navigation instructions that a map app puts in Android notifications. */
object NavigationSync {
    private const val PREFS = "navigation_sync"
    private const val MAX_AGE_MS = 2 * 60 * 60 * 1000L

    fun begin(context: Context, destination: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong("started_at", System.currentTimeMillis())
            .putString("destination", destination.take(120)).apply()
    }

    fun stop(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }

    fun isActive(context: Context): Boolean {
        val started = startedAt(context)
        return started > 0 && System.currentTimeMillis() - started in 0L until MAX_AGE_MS
    }

    fun startedAt(context: Context): Long =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong("started_at", 0L)

    fun hasNotificationAccess(context: Context): Boolean =
        (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .isNotificationListenerAccessGranted(ComponentName(context, NavigationNotificationBridge::class.java))
}

class NavigationNotificationBridge : NotificationListenerService() {
    private val mapApps = mapOf(
        "com.baidu.BaiduMap" to "百度地图",
        "com.autonavi.minimap" to "高德地图",
        "com.tencent.map" to "腾讯地图",
        "com.google.android.apps.maps" to "Google 地图"
    )
    private var lastText = ""
    private var lastSentAt = 0L
    private var lastSession = 0L

    override fun onListenerConnected() {
        super.onListenerConnected()
        runCatching { activeNotifications?.forEach { onNotificationPosted(it) } }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val source = mapApps[sbn.packageName] ?: return
        if (!NavigationSync.isActive(this)) return
        val session = NavigationSync.startedAt(this)
        if (session != lastSession) {
            lastSession = session
            lastText = ""
            lastSentAt = 0L
        }
        val extras = sbn.notification.extras
        val instruction = listOfNotNull(
            extras.getCharSequence(Notification.EXTRA_BIG_TEXT),
            extras.getCharSequence(Notification.EXTRA_TEXT),
            extras.getCharSequence(Notification.EXTRA_TITLE),
            sbn.notification.tickerText
        ).map { it.toString().trim().replace(Regex("\\s+"), " ").take(180) }
            .firstOrNull(::looksLikeNavigation) ?: return
        val now = System.currentTimeMillis()
        if (instruction == lastText || now - lastSentAt < 2_500L) return
        lastText = instruction
        lastSentAt = now
        GlassAssistantService.instance?.onNavigationUpdate(source, instruction)
    }

    private fun looksLikeNavigation(text: String): Boolean =
        text !in setOf("正在导航", "百度地图", "高德地图", "腾讯地图", "Google 地图") &&
            listOf("前方", "公里", "米", "左转", "右转", "掉头", "直行",
                "驶入", "驶出", "出口", "环岛", "剩余", "预计",
                "turn", "road", "km", "mile").any { text.contains(it, ignoreCase = true) }
}
