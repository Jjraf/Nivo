package com.jjraf.nivo

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

private fun fmt(pattern: String, t: Long) =
    DateTimeFormatter.ofPattern(pattern, Locale.ENGLISH).format(Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()))

fun dayName(t: Long): String = fmt("EEEE d MMMM", t)
fun clock(t: Long): String = fmt("HH:mm", t)

@Composable
fun TopRow(title: String, onBack: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        TextButton(onClick = onBack) { Text("Back") }
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun Stat(label: String, value: String, modifier: Modifier = Modifier, color: Color = Color.Unspecified) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = color)
    }
}

/** Which legs' colour a point gets, as (chunk -> sorted legs). */
private fun colorAt(legs: List<Leg>, i: Int): Int {
    val l = legs.firstOrNull { i > it.from && i <= it.to } ?: return 0
    return if (l.isRun) 1 else 2
}

private class Line(val kind: Int, val points: List<Offset>)

/** Splits chunks into coloured lines, thinned so a full day draws quickly. */
private fun lines(chunks: List<List<Pt>>, stats: Stats, xy: (Int, Int) -> Offset): List<Line> {
    val step = max(1, chunks.sumOf { it.size } / 3000)
    val out = ArrayList<Line>()
    chunks.forEachIndexed { c, pts ->
        val legs = stats.legs.filter { it.chunk == c }
        var kind = -1
        var current = ArrayList<Offset>()
        for (i in pts.indices) {
            val k = colorAt(legs, i)
            if (k != kind) {
                val last = current.lastOrNull()
                if (current.size > 1) out += Line(kind, current)
                current = ArrayList()
                if (last != null) current.add(last)
                kind = k
            } else if (i % step != 0 && i != pts.lastIndex) continue
            current.add(xy(c, i))
        }
        if (current.size > 1) out += Line(kind, current)
    }
    return out
}

private fun paint(kind: Int) = when (kind) {
    1 -> RunColor
    2 -> LiftColor
    else -> Color(0xFF5B7074)
}

/** The day's route from above, north up. No map behind it yet. */
@Composable
fun RouteView(chunks: List<List<Pt>>, stats: Stats, modifier: Modifier = Modifier) {
    val lines = remember(chunks, stats) {
        val lat0 = chunks.firstOrNull()?.firstOrNull()?.lat ?: 0.0
        val k = cos(Math.toRadians(lat0))
        val lon0 = chunks.firstOrNull()?.firstOrNull()?.lon ?: 0.0
        lines(chunks, stats) { c, i ->
            val p = chunks[c][i]
            // Metres from the first point, with y growing downwards.
            Offset(((p.lon - lon0) * k * 111320).toFloat(), (-(p.lat - lat0) * 111320).toFloat())
        }
    }
    FitLines(lines, modifier, keepShape = true)
}

/** Altitude over the day. */
@Composable
fun AltitudeView(chunks: List<List<Pt>>, stats: Stats, modifier: Modifier = Modifier) {
    val lines = remember(chunks, stats) {
        val smooth = chunks.map { Tracks.smoothAltitude(it) }
        val t0 = chunks.firstOrNull()?.firstOrNull()?.t ?: 0L
        lines(chunks, stats) { c, i -> Offset((chunks[c][i].t - t0) / 1000f, -smooth[c][i].toFloat()) }
    }
    FitLines(lines, modifier, keepShape = false)
}

@Composable
private fun FitLines(lines: List<Line>, modifier: Modifier, keepShape: Boolean) {
    Canvas(modifier) {
        val all = lines.flatMap { it.points }
        if (all.isEmpty()) return@Canvas
        val x0 = all.minOf { it.x }
        val x1 = all.maxOf { it.x }
        val y0 = all.minOf { it.y }
        val y1 = all.maxOf { it.y }
        val pad = 6.dp.toPx()
        // At least 20 m of range, so noise on flat ground isn't blown up to fill the box.
        val w = max(x1 - x0, 20f)
        val h = max(y1 - y0, 20f)
        var sx = (size.width - 2 * pad) / w
        var sy = (size.height - 2 * pad) / h
        if (keepShape) {
            sx = min(sx, sy)
            sy = sx
        }
        val dx = (size.width - (x1 - x0) * sx) / 2
        val dy = (size.height - (y1 - y0) * sy) / 2
        for (l in lines) {
            val path = Path()
            l.points.forEachIndexed { i, p ->
                val x = dx + (p.x - x0) * sx
                val y = dy + (p.y - y0) * sy
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, paint(l.kind), style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}
