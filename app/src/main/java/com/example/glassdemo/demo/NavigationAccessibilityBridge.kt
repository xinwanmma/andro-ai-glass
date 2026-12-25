package com.example.glassdemo.demo

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo

/** Reads navigation guidance visible on the Baidu Maps screen. */
class NavigationAccessibilityBridge : AccessibilityService() {
    companion object {
        fun isEnabled(context: Context): Boolean {
            val manager = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
            val component = ComponentName(context, NavigationAccessibilityBridge::class.java)
            return manager.getEnabledAccessibilityServiceList(-1).any {
                it.resolveInfo.serviceInfo.packageName == component.packageName &&
                    it.resolveInfo.serviceInfo.name == component.className
            }
        }

        fun openSettings(context: Context) {
            context.startActivity(android.content.Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    private var lastInstruction = ""
    private var lastCheckedAt = 0L

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.packageName?.toString() != "com.baidu.BaiduMap" ||
            !NavigationSync.isActive(this)) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastCheckedAt < 700L) return
        lastCheckedAt = now
        val root = rootInActiveWindow ?: return
        try {
            val distance = root.textOf("nsdk_rg_v2_guide_panel_dist")
            val unit = root.textOf("nsdk_rg_v2_guide_panel_dist_unit")
            val road = root.textOf("nsdk_rg_v2_guide_panel_road_name")
            if (distance.isBlank() || road.isBlank()) return
            val instruction = "前方$distance$unit：$road"
            if (instruction == lastInstruction) return
            lastInstruction = instruction
            GlassAssistantService.instance?.onNavigationUpdate("百度地图画面", instruction)
        } finally { root.recycle() }
    }

    private fun AccessibilityNodeInfo.textOf(id: String): String =
        findAccessibilityNodeInfosByViewId("com.baidu.BaiduMap:id/$id")
            .firstOrNull()?.text?.toString()?.trim().orEmpty()

    override fun onInterrupt() = Unit
}
