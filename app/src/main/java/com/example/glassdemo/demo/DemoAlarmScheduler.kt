package com.example.glassdemo.demo

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.provider.Settings
import com.example.glassdemo.R
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/** App-owned alarm so the assistant can confirm that scheduling actually succeeded. */
object DemoAlarmScheduler {
    fun schedule(context: Context, hour: Int, minute: Int, tomorrow: Boolean): String {
        val manager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        if (Build.VERSION.SDK_INT >= 31 && !manager.canScheduleExactAlarms()) {
            context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            error("请先允许本应用使用精确闹钟，返回后再点一次执行")
        }
        val time = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (tomorrow || timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_YEAR, 1)
        }
        val requestCode = context.getSharedPreferences("demo_alarm", Context.MODE_PRIVATE)
            .let { prefs ->
                val next = prefs.getInt("next_id", 1000) + 1
                prefs.edit().putInt("next_id", next).apply()
                next
            }
        val label = "AI眼镜演示闹钟"
        val fire = PendingIntent.getBroadcast(context, requestCode,
            Intent(context, DemoAlarmReceiver::class.java).putExtra("label", label),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val show = PendingIntent.getActivity(context, requestCode,
            Intent(context, DemoActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        manager.setAlarmClock(AlarmManager.AlarmClockInfo(time.timeInMillis, show), fire)
        val whenText = SimpleDateFormat("M月d日 HH:mm", Locale.CHINA).format(time.time)
        return "闹钟已设置：$whenText。到时手机会发出闹钟提醒。"
    }
}

class DemoAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val sound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
        val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        val channel = NotificationChannel("demo_alarm_v1", "AI眼镜闹钟", NotificationManager.IMPORTANCE_HIGH)
            .apply { setSound(sound, attributes); enableVibration(true) }
        manager.createNotificationChannel(channel)
        val open = PendingIntent.getActivity(context, 0, Intent(context, DemoActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(context, channel.id)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(intent.getStringExtra("label") ?: "AI眼镜演示闹钟")
            .setContentText("时间到了")
            .setContentIntent(open)
            .setCategory(Notification.CATEGORY_ALARM)
            .setAutoCancel(true)
            .build()
        manager.notify(System.currentTimeMillis().toInt(), notification)
    }
}
