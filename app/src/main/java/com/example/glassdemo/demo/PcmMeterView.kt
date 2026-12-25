package com.example.glassdemo.demo

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.view.View
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin

/** Small animated level meter driven by the selected microphone's PCM frames. */
class PcmMeterView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val density = resources.displayMetrics.density
    private var level = 0f
    private var active = false
    private var waiting = false

    fun render(pcmLevel: Float, receiving: Boolean, waitingForPcm: Boolean = false) {
        level = pcmLevel.coerceIn(0f, 1f)
        active = receiving
        waiting = waitingForPcm && !receiving
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec),
            MeasureSpec.getSize(heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bars = 14
        val gap = 3.2f * density
        val barWidth = 3.6f * density
        val width = bars * barWidth + (bars - 1) * gap
        val left = (this.width - width) / 2f
        val center = height / 2f
        val phase = SystemClock.elapsedRealtime() / 155.0
        paint.color = when {
            active -> Color.rgb(20, 125, 121)
            waiting -> Color.rgb(77, 166, 157)
            else -> Color.rgb(178, 195, 193)
        }
        for (i in 0 until bars) {
            val ripple = abs(sin(phase + i * 0.63)).toFloat()
            val envelope = 1f - abs((i - (bars - 1) / 2f) / (bars / 2f)) * 0.47f
            val half = when {
                active -> max(2.5f, (3f + 1.3f * ripple * envelope +
                    level * (3f + 7f * ripple) * envelope)) * density
                waiting -> (2.5f + 3.5f * ripple * envelope) * density
                else -> 2.5f * density
            }
            val x = left + i * (barWidth + gap)
            canvas.drawRoundRect(x, center - half, x + barWidth, center + half,
                barWidth / 2f, barWidth / 2f, paint)
        }
        if (active || waiting) postInvalidateDelayed(70L)
    }
}
