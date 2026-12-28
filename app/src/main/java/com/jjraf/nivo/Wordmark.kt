package com.jjraf.nivo

import android.graphics.*
import kotlin.math.*

/** "nivo" with a snowflake for the dot on the i. Centred on [cx], sitting on [baseline]. */
fun drawWordmark(c: Canvas, cx: Float, baseline: Float, size: Float, color: Int, shadow: Boolean = false) {
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD); textSize = size; this.color = color; letterSpacing = 0.12f
        if (shadow) setShadowLayer(size * 0.12f, 0f, size * 0.03f, Color.argb(150, 0, 0, 0))
    }
    val text = "n\u0131vo" // a dotless i; the snowflake is its dot
    val w = p.measureText(text)
    val left = cx - w / 2
    c.drawText(text, left, baseline, p)
    // Centre of the i: after "n" plus its spacing, half the dotless i.
    val ix = left + p.measureText("n") + p.measureText("\u0131") / 2
    val bounds = Rect(); p.getTextBounds("\u0131", 0, 1, bounds)
    val r = size * 0.17f
    val iy = baseline + bounds.top - r * 1.35f
    drawSnowflake(c, ix, iy, r, color, if (shadow) size * 0.1f else 0f)
}

/** Six arms, each with a pair of small branches. */
fun drawSnowflake(c: Canvas, x: Float, y: Float, r: Float, color: Int, shadowRadius: Float = 0f) {
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color; style = Paint.Style.STROKE; strokeWidth = r * 0.24f; strokeCap = Paint.Cap.ROUND
        if (shadowRadius > 0) setShadowLayer(shadowRadius, 0f, shadowRadius * 0.25f, Color.argb(140, 0, 0, 0))
    }
    for (k in 0 until 6) {
        val a = Math.toRadians(90.0 + k * 60.0)
        val ex = x + (r * cos(a)).toFloat(); val ey = y - (r * sin(a)).toFloat()
        c.drawLine(x, y, ex, ey, p)
        val bx = x + (r * 0.58f * cos(a)).toFloat(); val by = y - (r * 0.58f * sin(a)).toFloat()
        for (side in listOf(-1, 1)) {
            val b = a + side * Math.toRadians(42.0)
            c.drawLine(bx, by, bx + (r * 0.36f * cos(b)).toFloat(), by - (r * 0.36f * sin(b)).toFloat(), p)
        }
    }
}
