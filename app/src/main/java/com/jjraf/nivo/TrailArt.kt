package com.jjraf.nivo

import android.graphics.*
import org.json.JSONObject
import java.io.File
import java.util.Random
import kotlin.math.*

/**
 * Draws a painted, 3D trail map on the phone, for resorts the GitHub library doesn't have yet.
 * Same recipe as maps/render.py: OpenStreetMap lifts and trails, free AWS terrain, trees, labels.
 */
object TrailArt {
    private class Way(val tags: JSONObject, val pts: List<DoubleArray>)
    private class Peak(val name: String, val lat: Double, val lon: Double)

    private val LIFT_SKIP = setOf("station", "pylon", "goods", "zip_line", "yes")

    /** Writes the front view, and the back view when enough trails face the other way. Returns the views drawn. */
    fun draw(r: Resort, out: (String) -> File, width: Int = 1500): List<String> {
        val at = "(around:7000,${r.lat},${r.lon})"
        val json = JSONObject(
            Resorts.overpass(
                "[out:json][timeout:60];(way[\"piste:type\"=\"downhill\"]$at;way[\"aerialway\"]$at;" +
                    "way[\"natural\"=\"water\"]$at;node[\"natural\"=\"peak\"][\"name\"]$at;);out geom;"
            )
        ).getJSONArray("elements")
        val pistes = ArrayList<Way>(); val lifts = ArrayList<Way>(); val water = ArrayList<Way>(); val peaks = ArrayList<Peak>()
        for (i in 0 until json.length()) {
            val e = json.getJSONObject(i)
            val tags = e.optJSONObject("tags") ?: JSONObject()
            if (e.getString("type") == "node") { peaks += Peak(tags.optString("name"), e.getDouble("lat"), e.getDouble("lon")); continue }
            val g = e.optJSONArray("geometry") ?: continue
            val pts = (0 until g.length()).mapNotNull { g.optJSONObject(it) }.map { doubleArrayOf(it.getDouble("lat"), it.getDouble("lon")) }
            if (pts.size < 2) continue
            val w = Way(tags, pts)
            when {
                tags.optString("piste:type") == "downhill" -> pistes += w
                tags.has("aerialway") && tags.optString("aerialway") !in LIFT_SKIP -> lifts += w
                tags.optString("natural") == "water" -> water += w
            }
        }
        if (pistes.size < 3) error("OpenStreetMap doesn't have enough trails here to draw a map")

        val all = (pistes + lifts).flatMap { it.pts }
        val la = all.map { it[0] }.sorted(); val lo = all.map { it[1] }.sorted()
        fun q(l: List<Double>, f: Double) = l[(f * (l.size - 1)).toInt()]
        var s = q(la, .01); var n = q(la, .99); var w = q(lo, .01); var e = q(lo, .99)
        val dl = (n - s) * 0.14 + 0.002; val dn = (e - w) * 0.14 + 0.003
        s -= dl; n += dl; w -= dn; e += dn
        val z = if (e - w < 0.3) 14 else 13
        val ws = 256.0 * (1 shl z)
        fun merc(lat: Double, lon: Double): DoubleArray {
            val x = (lon + 180) / 360 * ws; val sn = sin(Math.toRadians(lat))
            return doubleArrayOf(x, (0.5 - ln((1 + sn) / (1 - sn)) / (4 * PI)) * ws)
        }
        val p0 = merc(n, w); val p1 = merc(s, e)
        val tx0 = (p0[0] / 256).toInt(); val ty0 = (p0[1] / 256).toInt(); val tx1 = (p1[0] / 256).toInt(); val ty1 = (p1[1] / 256).toInt()
        val cx0 = (p0[0] - tx0 * 256).toInt(); val cy0 = (p0[1] - ty0 * 256).toInt()
        val w0 = (p1[0] - tx0 * 256).toInt() - cx0; val h0 = (p1[1] - ty0 * 256).toInt() - cy0
        val hz0 = FloatArray(w0 * h0)
        val px = IntArray(256 * 256)
        for (ty in ty0..ty1) for (tx in tx0..tx1) {
            val b = Net.bytes("https://s3.amazonaws.com/elevation-tiles-prod/terrarium/$z/$tx/$ty.png")
            val bm = BitmapFactory.decodeByteArray(b, 0, b.size) ?: continue
            bm.getPixels(px, 0, 256, 0, 0, 256, 256); bm.recycle()
            for (y in 0 until 256) {
                val gy = (ty - ty0) * 256 + y - cy0
                if (gy < 0 || gy >= h0) continue
                for (x in 0 until 256) {
                    val gx = (tx - tx0) * 256 + x - cx0
                    if (gx < 0 || gx >= w0) continue
                    val c = px[y * 256 + x]
                    hz0[gy * w0 + gx] = (Color.red(c) * 256 + Color.green(c) + Color.blue(c) / 256f) - 32768f
                }
            }
        }
        fun base(p: DoubleArray): DoubleArray { val m = merc(p[0], p[1]); return doubleArrayOf(m[0] - tx0 * 256 - cx0, m[1] - ty0 * 256 - cy0) }
        fun hat(b: DoubleArray) = hz0[b[1].toInt().coerceIn(0, h0 - 1) * w0 + b[0].toInt().coerceIn(0, w0 - 1)]

        // Which way the trails face: k turns the picture so the viewer stands downhill (0 south, 3 east, 2 north, 1 west).
        val face = DoubleArray(4)
        for (p in pistes) {
            var a = base(p.pts.first()); var b = base(p.pts.last())
            if (hat(a) < hat(b)) { val t = a; a = b; b = t }
            val dx = b[0] - a[0]; val dy = b[1] - a[1]
            if (dx == 0.0 && dy == 0.0) continue
            val ang = Math.toDegrees(atan2(dx, dy))
            val k = when { ang >= -45 && ang < 45 -> 0; ang >= 45 && ang < 135 -> 3; ang >= -135 && ang < -45 -> 1; else -> 2 }
            face[k] += hypot(dx, dy)
        }
        val main = face.indices.maxBy { face[it] }
        val views = mutableListOf("front" to main)
        if (face[(main + 2) % 4] > 0.28 * face.sum()) views += "back" to (main + 2) % 4
        for ((name, k) in views) View(k, hz0, w0, h0, ::base, pistes, lifts, water, peaks, z, (s + n) / 2, width).paint(out(name))
        return views.map { it.first }
    }

    private class View(
        val k: Int, val hz0: FloatArray, val w0: Int, val h0: Int, val base: (DoubleArray) -> DoubleArray,
        val pistes: List<Way>, val lifts: List<Way>, val water: List<Way>, val peaks: List<Peak>, z: Int, latc: Double, val W: Int
    ) {
        val rows = if (k % 2 == 0) h0 else w0
        val cols = if (k % 2 == 0) w0 else h0
        val sc = W.toDouble() / cols
        val N = (rows * sc).toInt()
        val pxm = (156543.03 * cos(Math.toRadians(latc)) / (1 shl z) / sc).toFloat()

        fun rotated(i: Int, j: Int): Float {
            val ii = i.coerceIn(0, rows - 1); val jj = j.coerceIn(0, cols - 1)
            return when (k) {
                0 -> hz0[ii * w0 + jj]
                1 -> hz0[jj * w0 + (w0 - 1 - ii)]
                2 -> hz0[(h0 - 1 - ii) * w0 + (w0 - 1 - jj)]
                else -> hz0[(h0 - 1 - jj) * w0 + ii]
            }
        }
        fun tex(p: DoubleArray): FloatArray {
            val b = base(p); val bx = b[0]; val by = b[1]
            val (x, y) = when (k) {
                0 -> bx to by; 1 -> by to (w0 - 1 - bx); 2 -> (w0 - 1 - bx) to (h0 - 1 - by); else -> (h0 - 1 - by) to bx
            }
            return floatArrayOf((x * sc).toFloat(), (y * sc).toFloat())
        }

        fun paint(file: File) {
            // Heights at picture size, smoothed by bilinear sampling.
            val h = FloatArray(W * N)
            for (y in 0 until N) {
                val fy = y / sc; val iy = fy.toInt(); val ay = (fy - iy).toFloat()
                for (x in 0 until W) {
                    val fx = x / sc; val ix = fx.toInt(); val ax = (fx - ix).toFloat()
                    val a = rotated(iy, ix) * (1 - ax) + rotated(iy, ix + 1) * ax
                    val b = rotated(iy + 1, ix) * (1 - ax) + rotated(iy + 1, ix + 1) * ax
                    h[y * W + x] = a * (1 - ay) + b * ay
                }
            }
            val hmin = h.min(); for (i in h.indices) h[i] -= hmin
            val hmax = h.max()
            // Light from the upper left.
            val sh = FloatArray(W * N)
            val az = Math.toRadians(300.0); val alt = Math.toRadians(38.0)
            for (y in 0 until N) for (x in 0 until W) {
                val gx = (h[y * W + min(x + 1, W - 1)] - h[y * W + max(x - 1, 0)]) / (2 * pxm)
                val gy = (h[min(y + 1, N - 1) * W + x] - h[max(y - 1, 0) * W + x]) / (2 * pxm)
                val slope = atan(hypot(gx, gy).toDouble()); val asp = atan2(-gx.toDouble(), gy.toDouble())
                sh[y * W + x] = (sin(alt) * cos(slope) + cos(alt) * sin(slope) * cos(az - asp)).coerceIn(0.0, 1.0).toFloat()
            }
            // Where trails, lifts and lakes are.
            val mask = Bitmap.createBitmap(W, N, Bitmap.Config.ARGB_8888)
            val mc = Canvas(mask)
            val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
            val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
            fun path(wy: Way, close: Boolean = false) = Path().apply {
                wy.pts.forEachIndexed { i, p -> val t = tex(p); if (i == 0) moveTo(t[0], t[1]) else lineTo(t[0], t[1]) }
                if (close) close()
            }
            fun isArea(wy: Way) = wy.tags.optString("area") == "yes" || wy.pts.first().contentEquals(wy.pts.last())
            fill.color = Color.GREEN; water.forEach { mc.drawPath(path(it, true), fill) }
            fill.color = Color.RED; line.color = Color.RED; line.strokeWidth = 42 / pxm
            pistes.forEach { if (isArea(it)) mc.drawPath(path(it, true), fill); mc.drawPath(path(it), line) }
            line.strokeWidth = 14 / pxm; lifts.forEach { mc.drawPath(path(it), line) }
            val mp = IntArray(W * N); mask.getPixels(mp, 0, W, 0, 0, W, N)
            mask.eraseColor(Color.TRANSPARENT)
            line.strokeWidth = max(2.5f, 4.5f / pxm)
            pistes.forEach { line.color = difficulty(it.tags.optString("piste:difficulty")); line.alpha = 230; mc.drawPath(path(it), line) }
            val dp = IntArray(W * N); mask.getPixels(dp, 0, W, 0, 0, W, N); mask.recycle()
            val cleared = BooleanArray(W * N) { Color.red(mp[it]) > 128 }
            val wet = BooleanArray(W * N) { !cleared[it] && Color.green(mp[it]) > 128 }

            val tex = IntArray(W * N)
            for (y in 0 until N) {
                val fog = (1 - y.toFloat() / N).pow(2) * 0.45f
                for (x in 0 until W) {
                    val i = y * W + x; val t = sh[i].pow(0.9f)
                    var r = 140 + 112 * t; var g = 166 + 86 * t; var b = 210 + 45 * t
                    if (wet[i]) { val f = 0.85f + 0.15f * sh[i]; r = 150 * f; g = 178 * f; b = 206 * f }
                    val a = Color.alpha(dp[i]) / 255f
                    if (a > 0) { r = r * (1 - a) + Color.red(dp[i]) * a; g = g * (1 - a) + Color.green(dp[i]) * a; b = b * (1 - a) + Color.blue(dp[i]) * a }
                    r = r * (1 - fog) + 176 * fog; g = g * (1 - fog) + 200 * fog; b = b * (1 - fog) + 232 * fog
                    tex[i] = Color.rgb(r.toInt().coerceIn(0, 255), g.toInt().coerceIn(0, 255), b.toInt().coerceIn(0, 255))
                }
            }

            // Tilt the ground and lift it by height. Front rows first; rows behind only show above them.
            val K = 0.42f; val s = 2.3f / pxm; val off = hmax * s + 130
            val H = (N * K + off + 10).toInt()
            val out = IntArray(W * H)
            for (y in 0 until H) {
                val f = y.toFloat() / H
                val c = Color.rgb((70 + 136 * f).toInt(), (118 + 106 * f).toInt(), (196 + 48 * f).toInt())
                java.util.Arrays.fill(out, y * W, (y + 1) * W, c)
            }
            val depth = FloatArray(W * H) { -1e9f }
            val ymin = IntArray(W)
            var front = H
            for (x in 0 until W) {
                val yf = ((N - 1) * K - h[(N - 1) * W + x] * s + off).toInt().coerceIn(0, H - 1)
                ymin[x] = min(yf + 1, H - 1); front = min(front, yf)
            }
            for (r in N - 1 downTo 0) {
                val nr = min(r + 1, N - 1)
                for (f in floatArrayOf(0.75f, 0.5f, 0.25f, 0f)) for (x in 0 until W) {
                    val hh = h[r * W + x] * (1 - f) + h[nr * W + x] * f
                    val y = ((r + f) * K - hh * s + off).toInt().coerceIn(0, H - 1)
                    if (y >= ymin[x]) continue
                    val c = tex[r * W + x]
                    for (yy in y until ymin[x]) { out[yy * W + x] = c; depth[yy * W + x] = r.toFloat() }
                    ymin[x] = y
                }
            }
            fun proj(t: FloatArray, lift: Float = 0f): FloatArray {
                val x = t[0].coerceIn(0f, W - 1f); val y = t[1].coerceIn(0f, N - 1f)
                return floatArrayOf(x, y * K - h[y.toInt() * W + x.toInt()] * s + off - lift)
            }
            fun hidden(p: FloatArray, ty: Float) = depth[p[1].toInt().coerceIn(0, H - 1) * W + p[0].toInt().coerceIn(0, W - 1)] - ty > 6

            val bmp = Bitmap.createBitmap(out, W, H, Bitmap.Config.ARGB_8888).copy(Bitmap.Config.ARGB_8888, true)
            val c = Canvas(bmp)
            // Trees, back to front.
            val rnd = Random(3)
            val sp = max(5, (13 / pxm).toInt())
            val th = max(6f, 9 / pxm)
            val greens = arrayOf(intArrayOf(24, 74, 54), intArrayOf(30, 86, 60), intArrayOf(40, 92, 58), intArrayOf(20, 60, 50))
            val tree = Path(); val shine = Path()
            fill.alpha = 255
            var gy = 2
            while (gy < N - 2) {
                var gx = 2
                while (gx < W - 2) {
                    val tx = (gx + (rnd.nextFloat() - .5f) * sp).toInt().coerceIn(0, W - 1)
                    val ty = (gy + (rnd.nextFloat() - .5f) * sp).toInt().coerceIn(0, N - 1)
                    val i = ty * W + tx
                    gx += sp
                    if (cleared[i] || wet[i] || h[i] > hmax * 0.985f) continue
                    val p = proj(floatArrayOf(tx.toFloat(), ty.toFloat()))
                    if (hidden(p, ty.toFloat())) continue
                    val shade = sh[i]; val fog = (1 - ty.toFloat() / N).pow(2) * 0.45f
                    val sz = th * (0.75f + rnd.nextFloat() * 0.5f)
                    val g = greens[rnd.nextInt(4)]; val m = 0.6f + 0.55f * shade
                    fill.color = Color.rgb(
                        (g[0] * m * (1 - fog) + 176 * fog).toInt().coerceIn(0, 255),
                        (g[1] * m * (1 - fog) + 200 * fog).toInt().coerceIn(0, 255),
                        (g[2] * m * (1 - fog) + 232 * fog).toInt().coerceIn(0, 255)
                    )
                    tree.rewind(); tree.moveTo(p[0], p[1] - sz * 1.9f); tree.lineTo(p[0] + sz * .55f, p[1]); tree.lineTo(p[0] - sz * .55f, p[1]); tree.close()
                    c.drawPath(tree, fill)
                    fill.color = Color.argb((46 * shade).toInt(), 255, 255, 255)
                    shine.rewind(); shine.moveTo(p[0], p[1] - sz * 1.9f); shine.lineTo(p[0] - sz * .55f, p[1]); shine.lineTo(p[0] - sz * .1f, p[1]); shine.close()
                    c.drawPath(shine, fill)
                }
                gy += sp
            }
            // Lifts.
            line.color = Color.argb(242, 20, 20, 26); line.strokeWidth = 3.4f
            fill.color = Color.rgb(191, 31, 31)
            for (l in lifts) {
                val pp = l.pts.map { proj(tex(it), 10f) }
                c.drawPath(Path().apply { pp.forEachIndexed { i, p -> if (i == 0) moveTo(p[0], p[1]) else lineTo(p[0], p[1]) } }, line)
                for (p in listOf(pp.first(), pp.last())) c.drawRect(p[0] - 4, p[1] - 4, p[0] + 4, p[1] + 4, fill)
            }
            // Labels with a white halo, skipping any that would overlap.
            val taken = ArrayList<RectF>()
            val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD }
            val halo = Paint(ink).apply { style = Paint.Style.STROKE; color = Color.argb(235, 255, 255, 255); strokeJoin = Paint.Join.ROUND }
            fun text(x0: Float, y: Float, t: String, size: Float, color: Int, center: Boolean = false): Boolean {
                ink.textSize = size; halo.textSize = size; halo.strokeWidth = size * 0.28f
                val tw = ink.measureText(t)
                val x = (if (center) x0 - tw / 2 else x0).coerceIn(6f, W - tw - 6)
                val box = RectF(x - 4, y - size - 4, x + tw + 4, y + 6)
                if (taken.any { RectF.intersects(it, box) }) return false
                taken += box
                c.drawText(t, x, y, halo); ink.color = color; c.drawText(t, x, y, ink)
                return true
            }
            fun len(wy: Way) = wy.pts.zipWithNext { a, b -> hypot(a[0] - b[0], (a[1] - b[1]) * 0.7) }.sum()
            for (l in lifts.sortedByDescending(::len)) {
                val name = l.tags.optString("name")
                if (name.isBlank()) continue
                val top = listOf(tex(l.pts.first()), tex(l.pts.last())).minBy { proj(it)[1] }
                val p = proj(top, 10f)
                if (!hidden(floatArrayOf(p[0], p[1] + 10), top[1])) text(p[0] + 8, p[1] - 6, name, 20f, Color.rgb(158, 20, 20))
            }
            val seen = HashSet<String>()
            for (t in pistes.sortedByDescending(::len)) {
                val name = t.tags.optString("piste:name").ifBlank { t.tags.optString("name") }
                if (name.isBlank() || name in seen) continue
                val at = tex(t.pts[t.pts.size / 3])
                if (at[0] !in 0f..W.toFloat() || at[1] !in 0f..N.toFloat()) continue
                val p = proj(at)
                if (hidden(p, at[1])) continue
                if (text(p[0] + 13, p[1] + 6, name, 19f, Color.rgb(26, 26, 30))) { symbol(c, p[0], p[1], t.tags.optString("piste:difficulty", "intermediate")); seen += name }
                if (seen.size >= 50) break
            }
            for (pk in peaks) {
                val at = tex(doubleArrayOf(pk.lat, pk.lon))
                if (at[0] !in 0f..W.toFloat() || at[1] !in 0f..N.toFloat() || pk.name.isBlank()) continue
                val p = proj(at)
                if (!hidden(p, at[1])) text(p[0], p[1] - 40, pk.name.uppercase(), 30f, Color.rgb(15, 41, 84), center = true)
            }
            val top = max(0, (ymin.minOrNull() ?: 0) - 110).coerceAtMost(max(front - 50, 0))
            val cropped = Bitmap.createBitmap(bmp, 0, top, W, max(front - top, 50))
            file.outputStream().use { cropped.compress(Bitmap.CompressFormat.JPEG, 88, it) }
            cropped.recycle(); bmp.recycle()
        }

        fun symbol(c: Canvas, x: Float, y: Float, d: String) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG); val r = 9f
            when (d) {
                "novice", "easy" -> { p.color = Color.rgb(46, 158, 79); c.drawCircle(x, y, r, p) }
                "intermediate" -> { p.color = Color.rgb(31, 95, 191); c.drawRect(x - r, y - r, x + r, y + r, p) }
                else -> {
                    p.color = Color.rgb(13, 13, 18)
                    for (dx in if (d == "advanced") listOf(0f) else listOf(-9f, 9f))
                        c.drawPath(Path().apply { moveTo(x + dx, y - r - 1); lineTo(x + dx + r, y); lineTo(x + dx, y + r + 1); lineTo(x + dx - r, y); close() }, p)
                }
            }
        }
    }

    private fun difficulty(d: String) = when (d) {
        "novice", "easy" -> Color.rgb(46, 158, 79)
        "advanced", "expert", "extreme" -> Color.rgb(20, 20, 24)
        "freeride" -> Color.rgb(230, 120, 20)
        else -> Color.rgb(31, 95, 191)
    }
}
