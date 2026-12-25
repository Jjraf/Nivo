package com.jjraf.nivo

import java.util.Locale
import kotlin.math.roundToInt

class Units(private val imperial: Boolean) {
    fun height(m: Double) = if (imperial) "%,d ft".fmt((m * 3.28084).roundToInt()) else "%,d m".fmt(m.roundToInt())
    fun distance(m: Double) = if (imperial) "%.1f mi".fmt(m / 1609.344) else "%.1f km".fmt(m / 1000)
    fun speed(ms: Double) = if (imperial) "%.0f mph".fmt(ms * 2.23694) else "%.0f km/h".fmt(ms * 3.6)
    private fun String.fmt(v: Any) = String.format(Locale.US, this, v)
}

fun duration(ms: Long): String {
    val s = ms / 1000
    return when {
        s >= 3600 -> "${s / 3600}h ${s / 60 % 60}m"
        s >= 60 -> "${s / 60}m ${s % 60}s"
        else -> "${s}s"
    }
}
