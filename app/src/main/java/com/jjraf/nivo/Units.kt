package com.jjraf.nivo

import java.util.Locale
import kotlin.math.roundToInt

fun units(c: android.content.Context) = Units(Prefs.imperial(c), Prefs.fahrenheit(c))

class Units(val imperial: Boolean, val fahrenheit: Boolean = imperial) {
    fun height(m: Double) = if (imperial) "%,d ft".fmt((m * 3.28084).roundToInt()) else "%,d m".fmt(m.roundToInt())
    fun distance(m: Double) = if (imperial) "%.1f mi".fmt(m / 1609.344) else "%.1f km".fmt(m / 1000)
    fun speed(ms: Double) = if (imperial) "%.0f mph".fmt(ms * 2.23694) else "%.0f km/h".fmt(ms * 3.6)
    fun snowNumber(cm: Double) = if (imperial) "%.0f".fmt(cm / 2.54) else "%.0f".fmt(cm)
    fun snow(cm: Double) = snowNumber(cm) + if (imperial) " in" else " cm"
    fun temperature(c: Double) = "${(if (fahrenheit) c * 9 / 5 + 32 else c).roundToInt()}°"
    fun heightParts(m: Double) =
        if (imperial) "%,d".fmt((m * 3.28084).roundToInt()) to "FT" else "%,d".fmt(m.roundToInt()) to "M"
    fun distanceParts(m: Double) = if (imperial) "%.1f".fmt(m / 1609.344) to "MI" else "%.1f".fmt(m / 1000) to "KM"
    fun speedParts(ms: Double) = if (imperial) "%.1f".fmt(ms * 2.23694) to "MPH" else "%.1f".fmt(ms * 3.6) to "KM/H"
    fun snowShort(cm: Double) = if (imperial) {
        val i = cm / 2.54
        if (i > 0.05 && i < 1) "< 1\"" else "%.0f\"".fmt(i)
    } else {
        if (cm > 0.05 && cm < 1) "< 1 cm" else "%.0f cm".fmt(cm)
    }
    private fun String.fmt(v: Any) = String.format(Locale.US, this, v)
}

fun runs(n: Int) = if (n == 1) "1 run" else "$n runs"

fun durationParts(ms: Long): Pair<String, String> {
    val m = ms / 60_000
    return if (m >= 60) "${m / 60}H ${m % 60}" to "M" else "$m" to "M"
}

fun duration(ms: Long): String {
    val s = ms / 1000
    return when {
        s >= 3600 -> "${s / 3600}h ${s / 60 % 60}m"
        s >= 60 -> "${s / 60}m ${s % 60}s"
        else -> "${s}s"
    }
}
