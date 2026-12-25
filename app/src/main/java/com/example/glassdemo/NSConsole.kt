package com.example.glassdemo

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.ScrollView
import android.widget.TextView
import java.lang.ref.WeakReference
import java.util.Calendar

object NSConsole {
    private data class ConsoleView(
        val textViewRef: WeakReference<TextView>,
        val scrollViewRef: WeakReference<ScrollView>
    )

    private val consoleViews = mutableListOf<ConsoleView>()
    private val logCache = StringBuilder()
    private val mainHandler = Handler(Looper.getMainLooper())

    fun init(textView: TextView, scrollView: ScrollView) {
        mainHandler.post {
            consoleViews.removeAll {
                val registeredTextView = it.textViewRef.get()
                registeredTextView == null || registeredTextView === textView
            }
            consoleViews.add(ConsoleView(WeakReference(textView), WeakReference(scrollView)))
            textView.text = buildDisplayText()
            scrollView.post { scrollView.fullScroll(View.FOCUS_DOWN) }
        }
    }

    private fun buildTimestamp(): String {
        val calendar = Calendar.getInstance()
        return buildString(12) {
            append(calendar.get(Calendar.HOUR_OF_DAY).toString().padStart(2, '0'))
            append(':')
            append(calendar.get(Calendar.MINUTE).toString().padStart(2, '0'))
            append(':')
            append(calendar.get(Calendar.SECOND).toString().padStart(2, '0'))
            append('.')
            append(calendar.get(Calendar.MILLISECOND).toString().padStart(3, '0'))
        }
    }

    @SuppressLint("SetTextI18n")
    @Synchronized
    fun appendLog(message: String) {
        val timestamp = buildTimestamp()
        logCache.append("[$timestamp] $message\n")

        if (logCache.length > 10000) {
            logCache.delete(0, logCache.length - 8000)
        }

        val displayText = buildDisplayText()
        mainHandler.post { updateAllViews(displayText, true) }
    }

    @SuppressLint("SetTextI18n")
    @Synchronized
    fun clearLog() {
        logCache.clear()
        val displayText = buildDisplayText()
        mainHandler.post { updateAllViews(displayText, false) }
    }

    private fun buildDisplayText(): String = if (logCache.isEmpty()) "还没有运行记录。\n开启服务后，操作记录会显示在这里。" else logCache.toString()

    private fun updateAllViews(displayText: String, scrollToBottom: Boolean) {
        consoleViews.removeAll { it.textViewRef.get() == null || it.scrollViewRef.get() == null }
        consoleViews.forEach { consoleView ->
            consoleView.textViewRef.get()?.text = displayText
            if (scrollToBottom) {
                consoleView.scrollViewRef.get()?.post {
                    consoleView.scrollViewRef.get()?.fullScroll(View.FOCUS_DOWN)
                }
            }
        }
    }
}
