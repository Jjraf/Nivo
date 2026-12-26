package com.jjraf.nivo

import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/** One GPS fix. Time in ms, altitude in m, speed in m/s, accuracy in m. */
data class Pt(val t: Long, val lat: Double, val lon: Double, val alt: Double, val speed: Double, val acc: Double)

/** One run (downhill) or lift (uphill). from/to index into the chunk's points. */
data class Leg(
    val isRun: Boolean, val chunk: Int, val from: Int, val to: Int,
    val start: Long, val end: Long, val vertical: Double, val distance: Double, val maxSpeed: Double
) {
    val seconds get() = (end - start) / 1000.0
    val avgSpeed get() = if (seconds > 0) distance / seconds else 0.0
}

data class Stats(
    val legs: List<Leg> = emptyList(),
    val recordedMs: Long = 0,
    /** Everything, lifts and walking included. */
    val totalDistance: Double = 0.0
) {
    val runs get() = legs.filter { it.isRun }
    val vertical get() = runs.sumOf { it.vertical }
    val distance get() = runs.sumOf { it.distance }
    val maxSpeed get() = runs.maxOfOrNull { it.maxSpeed } ?: 0.0
    val skiMs get() = runs.sumOf { it.end - it.start }
    val liftMs get() = legs.filter { !it.isRun }.sumOf { it.end - it.start }
}

/**
 * Turns raw GPS into runs and lifts. Plain Kotlin with no Android in it, so it can be tested anywhere.
 * A "chunk" is an unbroken stretch of recording; pausing starts a new one.
 */
object Tracks {
    /** Altitude must reverse by this much to end a run or lift. Smaller picks up GPS noise. */
    private const val REVERSAL_M = 15.0
    private const val MIN_DISPLACEMENT_M = 50.0
    private const val MIN_RUN_SPEED = 2.0
    private const val MAX_BELIEVABLE_SPEED = 45.0

    fun analyze(chunks: List<List<Pt>>): Stats {
        val legs = ArrayList<Leg>()
        var ms = 0L
        var dist = 0.0
        chunks.forEachIndexed { c, pts ->
            if (pts.size < 2) return@forEachIndexed
            ms += pts.last().t - pts.first().t
            dist += path(pts, 0, pts.lastIndex)
            legs += legs(c, pts)
        }
        return Stats(legs, ms, dist)
    }

    fun smoothAltitude(p: List<Pt>, halfWindowMs: Long = 7000): DoubleArray {
        val med = DoubleArray(p.size) { i ->
            val a = max(0, i - 2)
            val b = minOf(p.lastIndex, i + 2)
            val w = DoubleArray(b - a + 1) { p[a + it].alt }
            w.sort()
            w[w.size / 2]
        }
        val out = DoubleArray(p.size)
        var lo = 0
        var hi = 0
        var sum = 0.0
        for (i in p.indices) {
            while (hi < p.size && p[hi].t <= p[i].t + halfWindowMs) sum += med[hi++]
            while (p[lo].t < p[i].t - halfWindowMs) sum -= med[lo++]
            out[i] = sum / (hi - lo)
        }
        return out
    }

    private fun legs(chunk: Int, p: List<Pt>): List<Leg> {
        val a = smoothAltitude(p)
        val turns = turningPoints(a)
        val out = ArrayList<Leg>()
        for (k in 0 until turns.size - 1) {
            val i = turns[k]
            val j = turns[k + 1]
            // Cut the standing around at the top and bottom off the leg's time.
            var from = i
            while (from < j && abs(a[from + 1] - a[i]) < 2) from++
            var to = j
            while (to > from + 1 && abs(a[to - 1] - a[j]) < 2) to--
            if (to <= from) continue

            val isRun = a[j] < a[i]
            val length = path(p, from, to)
            // Some phones report no speed. The average is then the best honest answer.
            val top = max(topSpeed(p, from, to), length / ((p[to].t - p[from].t) / 1000.0))
            if (meters(p[i], p[j]) < MIN_DISPLACEMENT_M) continue // GPS altitude drifting while standing still
            if (isRun && top < MIN_RUN_SPEED) continue
            out += Leg(isRun, chunk, from, to, p[from].t, p[to].t, abs(a[i] - a[j]), length, top)
        }
        return out
    }

    private fun turningPoints(a: DoubleArray): List<Int> {
        val out = ArrayList<Int>()
        var dir = 0
        var hi = 0
        var lo = 0
        for (i in a.indices) {
            if (dir >= 0 && a[i] > a[hi]) hi = i
            if (dir <= 0 && a[i] < a[lo]) lo = i
            if (dir <= 0 && a[i] - a[lo] >= REVERSAL_M) {
                out += lo; dir = 1; hi = i
            } else if (dir >= 0 && a[hi] - a[i] >= REVERSAL_M) {
                out += hi; dir = -1; lo = i
            }
        }
        if (dir == 1) out += hi
        if (dir == -1) out += lo
        return out
    }

    /** Highest speed held for a moment: the middle of 3 fixes in a row, so one bad fix can't set a record. */
    private fun topSpeed(p: List<Pt>, from: Int, to: Int): Double {
        var best = 0.0
        for (i in from + 1 until to) {
            val x = p[i - 1].speed
            val y = p[i].speed
            val z = p[i + 1].speed
            val mid = max(minOf(x, y), minOf(max(x, y), z))
            if (mid > best && mid <= MAX_BELIEVABLE_SPEED) best = mid
        }
        return best
    }

    /** Path length, only counting moves of 5 m or more so standing still adds nothing much. */
    private fun path(p: List<Pt>, from: Int, to: Int): Double {
        var anchor = p[from]
        var d = 0.0
        for (i in from + 1..to) {
            val step = meters(anchor, p[i])
            if (step >= max(5.0, p[i].acc * 0.5)) {
                d += step
                anchor = p[i]
            }
        }
        return d
    }

    fun meters(a: Pt, b: Pt): Double {
        val dLat = Math.toRadians(b.lat - a.lat)
        val dLon = Math.toRadians(b.lon - a.lon)
        val h = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(dLon / 2) * sin(dLon / 2)
        return 2 * 6371000.0 * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }
}
