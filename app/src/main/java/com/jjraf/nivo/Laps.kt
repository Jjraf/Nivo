package com.jjraf.nivo

import kotlin.math.*

/**
 * Repeated laps of the same trail (same start and finish within about 120 m) are drawn a little
 * apart, like lanes, so a picture shows each lap without needing a number.
 */
object Laps {
    /** One offset per run, in lane widths: 0 for a trail done once; -1, 0, +1 for three laps, and so on. */
    fun lanes(runs: List<List<DoubleArray>>): FloatArray {
        fun near(a: DoubleArray, b: DoubleArray) =
            hypot((a[0] - b[0]) * 111_000, (a[1] - b[1]) * 111_000 * cos(Math.toRadians(a[0]))) < 120
        val groups = ArrayList<MutableList<Int>>()
        runs.forEachIndexed { i, r ->
            if (r.size < 2) { groups += mutableListOf(i); return@forEachIndexed }
            val g = groups.firstOrNull { g -> runs[g[0]].size > 1 && near(r.first(), runs[g[0]].first()) && near(r.last(), runs[g[0]].last()) }
            if (g != null) g += i else groups += mutableListOf(i)
        }
        val lane = FloatArray(runs.size)
        for (g in groups) {
            if (g.size == 1) continue
            g.forEachIndexed { n, i -> lane[i] = ((n + 1) / 2) * (if (n % 2 == 1) 1f else -1f) + if (g.size % 2 == 0) 0.5f else 0f }
        }
        return lane
    }

    /** Moves a screen path sideways by [by] pixels, following its direction. */
    fun shift(p: List<FloatArray>, by: Float): List<FloatArray> {
        if (by == 0f || p.size < 2) return p
        return p.indices.map { j ->
            val a = p[max(j - 6, 0)]; val b = p[min(j + 6, p.lastIndex)]
            val dx = b[0] - a[0]; val dy = b[1] - a[1]; val l = hypot(dx, dy).takeIf { it > 0 } ?: 1f
            floatArrayOf(p[j][0] - dy / l * by, p[j][1] + dx / l * by)
        }
    }
}
