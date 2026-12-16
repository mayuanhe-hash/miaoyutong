package com.miaoyutong.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max

/** Rounded-bar waveform: live recording levels or a static clip summary. */
class WaveformView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFEE8440.toInt()
        style = Paint.Style.FILL
    }
    private val levels = ArrayDeque<Float>()
    private var bars: FloatArray? = null
    private val rect = RectF()
    private val maxBars = 52

    fun clear() {
        levels.clear()
        bars = null
        invalidate()
    }

    fun pushLevel(rms: Double) {
        val db = 20.0 * log10(rms + 1e-6)
        val v = ((db + 52.0) / 42.0).coerceIn(0.04, 1.0).toFloat()
        levels.addLast(v)
        while (levels.size > maxBars) levels.removeFirst()
        bars = null
        invalidate()
    }

    fun setWaveform(samples: FloatArray) {
        levels.clear()
        if (samples.isEmpty()) {
            bars = FloatArray(0)
            invalidate()
            return
        }
        val buckets = maxBars
        val arr = FloatArray(buckets)
        var mx = 1e-6f
        for (b in 0 until buckets) {
            val s = b * samples.size / buckets
            val e = max(s + 1, (b + 1) * samples.size / buckets)
            var peak = 0f
            val step = max(1, (e - s) / 48)
            var i = s
            while (i < e && i < samples.size) {
                val a = abs(samples[i])
                if (a > peak) peak = a
                i += step
            }
            arr[b] = peak
            if (peak > mx) mx = peak
        }
        for (b in 0 until buckets) arr[b] = (arr[b] / mx).coerceIn(0.05f, 1f)
        bars = arr
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val n = maxBars
        val gap = w * 0.014f
        val barW = (w - gap * (n - 1)) / n
        val cy = h / 2f
        val maxH = h * 0.86f
        val static = bars
        for (i in 0 until n) {
            val v: Float = when {
                static != null -> if (i < static.size) static[i] else 0.05f
                else -> {
                    val idx = levels.size - n + i
                    if (idx >= 0 && idx < levels.size) levels.elementAt(idx) else 0.05f
                }
            }
            val bh = max(barW * 0.7f, maxH * v)
            val left = i * (barW + gap)
            rect.set(left, cy - bh / 2f, left + barW, cy + bh / 2f)
            paint.alpha = if (static != null) 225 else 140 + (95 * v).toInt()
            canvas.drawRoundRect(rect, barW / 2f, barW / 2f, paint)
        }
    }
}
