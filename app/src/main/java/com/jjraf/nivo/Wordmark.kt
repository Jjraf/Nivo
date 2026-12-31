package com.jjraf.nivo

import android.graphics.*
import kotlin.math.*

/**
 * The nivo wordmark: drawn as one continuous trail line, with the route dot as the dot on the i.
 * Centred on [cx], sitting on [baseline]; [size] is about the height of the letters plus the dot.
 */
fun drawWordmark(c: Canvas, cx: Float, baseline: Float, size: Float, color: Int, shadow: Boolean = false) {
    val k = size / 112f
    fun x(v: Float) = cx + (v - 183f) * k
    fun y(v: Float) = baseline + (v - 122f) * k
    val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 16f * k; this.color = color
        strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        if (shadow) setShadowLayer(10f * k, 0f, 3f * k, Color.argb(140, 0, 0, 0))
    }
    val letters = Path().apply {
        // n
        moveTo(x(40f), y(122f)); lineTo(x(40f), y(78f))
        quadTo(x(40f), y(52f), x(66f), y(52f)); quadTo(x(92f), y(52f), x(92f), y(78f)); lineTo(x(92f), y(122f))
        // i
        moveTo(x(132f), y(64f)); lineTo(x(132f), y(122f))
        // v
        moveTo(x(168f), y(58f)); lineTo(x(202f), y(122f)); lineTo(x(236f), y(58f))
        // o
        addCircle(x(294f), y(90f), 32f * k, Path.Direction.CW)
    }
    c.drawPath(letters, line)
    // The dot: white with a Nivo-blue ring on dark backgrounds, solid on light ones.
    val light = (Color.red(color) * 0.299 + Color.green(color) * 0.587 + Color.blue(color) * 0.114) > 140
    val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { if (shadow) setShadowLayer(8f * k, 0f, 2f * k, Color.argb(140, 0, 0, 0)) }
    if (light) {
        dot.color = Color.WHITE; c.drawCircle(x(132f), y(30f), 12f * k, dot)
        dot.clearShadowLayer(); dot.style = Paint.Style.STROKE; dot.strokeWidth = 6f * k; dot.color = Color.rgb(38, 113, 203)
        c.drawCircle(x(132f), y(30f), 12f * k, dot)
    } else {
        dot.color = color; c.drawCircle(x(132f), y(30f), 13f * k, dot)
    }
}
