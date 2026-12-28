package com.jjraf.nivo

import android.content.Context
import android.graphics.*
import org.json.JSONObject
import java.io.File
import java.util.Random
import kotlin.math.*

/**
 * The day as a floating 3D cut-out of the real mountain: snow, trees, the resort's trails as white
 * clearings, a rock base, and your route on top (runs in Nivo blue, lifts dashed). Transparent around it.
 * Terrain is from the free AWS elevation tiles, trails from OpenStreetMap; needs signal the first time
 * for each day, then the picture is kept.
 */
object MountainArt {
    private const val Z = 14

    fun cached(c: Context, id: Long) = File(c.filesDir, "stickers/$id-mountain-v4.png")

    fun island(c: Context, id: Long, chunks: List<List<Pt>>, stats: Stats): Bitmap {
        val f = cached(c, id)
        if (f.exists()) BitmapFactory.decodeFile(f.path)?.let { return it }
        val bmp = draw(chunks, stats)
        f.parentFile?.mkdirs(); f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return bmp
    }

    private fun mx(lon: Double) = (lon + 180) / 360 * 256 * (1 shl Z)
    private fun my(lat: Double): Double { val s = sin(Math.toRadians(lat)); return (0.5 - ln((1 + s) / (1 - s)) / (4 * PI)) * 256 * (1 shl Z) }

    private class Seg(val run: Boolean, val pts: List<DoubleArray>)

    private fun draw(chunks: List<List<Pt>>, stats: Stats, W: Int = 1100): Bitmap {
        // The day split into runs and lifts.
        val segs = ArrayList<Seg>()
        for (l in stats.legs) {
            val ch = chunks.getOrNull(l.chunk) ?: continue
            val pts = (l.from..min(l.to, ch.lastIndex)).map { doubleArrayOf(ch[it].lat, ch[it].lon) }
            if (pts.size > 1) segs += Seg(l.isRun, pts)
        }
        if (segs.isEmpty()) chunks.forEach { ch -> if (ch.size > 1) segs += Seg(true, ch.map { doubleArrayOf(it.lat, it.lon) }) }
        val all = segs.flatMap { it.pts }
        if (all.size < 2) error("this day has no route to draw")
        val clat = (all.minOf { it[0] } + all.maxOf { it[0] }) / 2; val clon = (all.minOf { it[1] } + all.maxOf { it[1] }) / 2
        val cx = mx(clon); val cy = my(clat)
        val rpx = max(120.0, all.maxOf { hypot(mx(it[1]) - cx, my(it[0]) - cy) } * 1.09 + 14)
        val x0 = cx - rpx; val y0 = cy - rpx
        val n0 = (2 * rpx).toInt()

        // Heights for the square around the route.
        val hz = FloatArray(n0 * n0)
        val px = IntArray(256 * 256)
        for (ty in floor(y0 / 256).toInt()..floor((y0 + n0) / 256).toInt()) for (tx in floor(x0 / 256).toInt()..floor((x0 + n0) / 256).toInt()) {
            val b = Net.bytes("https://s3.amazonaws.com/elevation-tiles-prod/terrarium/$Z/$tx/$ty.png")
            val bm = BitmapFactory.decodeByteArray(b, 0, b.size) ?: continue
            bm.getPixels(px, 0, 256, 0, 0, 256, 256); bm.recycle()
            for (yy in 0 until 256) {
                val gy = (ty * 256 + yy - y0).toInt(); if (gy !in 0 until n0) continue
                for (xx in 0 until 256) {
                    val gx = (tx * 256 + xx - x0).toInt(); if (gx !in 0 until n0) continue
                    val v = px[yy * 256 + xx]
                    hz[gy * n0 + gx] = Color.red(v) * 256f + Color.green(v) + Color.blue(v) / 256f - 32768f
                }
            }
        }
        // Forest from the satellite photo (the same free imagery as the Satellite map): dark, green pixels.
        val woods = FloatArray(n0 * n0)
        runCatching {
            for (ty in floor(y0 / 256).toInt()..floor((y0 + n0) / 256).toInt()) for (tx in floor(x0 / 256).toInt()..floor((x0 + n0) / 256).toInt()) {
                val b = Net.bytes("https://tiles.maps.eox.at/wmts/1.0.0/s2cloudless-2024_3857/default/g/$Z/$ty/$tx.jpg")
                val bm = BitmapFactory.decodeByteArray(b, 0, b.size) ?: continue
                bm.getPixels(px, 0, 256, 0, 0, 256, 256); bm.recycle()
                for (yy in 0 until 256) {
                    val gy = (ty * 256 + yy - y0).toInt(); if (gy !in 0 until n0) continue
                    for (xx in 0 until 256) {
                        val gx = (tx * 256 + xx - x0).toInt(); if (gx !in 0 until n0) continue
                        val v = px[yy * 256 + xx]; val r = Color.red(v); val g = Color.green(v); val bl = Color.blue(v)
                        woods[gy * n0 + gx] = if (g - (r + bl) / 2f > 4 && (r + g + bl) / 3f < 105) 1f else 0f
                    }
                }
            }
        }
        fun hat(p: DoubleArray) = hz[((my(p[0]) - y0).toInt().coerceIn(0, n0 - 1)) * n0 + (mx(p[1]) - x0).toInt().coerceIn(0, n0 - 1)]

        // Face the viewer toward the side the runs go down.
        val face = DoubleArray(4)
        for (s in segs.filter { it.run }) {
            var a = s.pts.first(); var b = s.pts.last()
            if (hat(a) < hat(b)) { val t = a; a = b; b = t }
            val dx = mx(b[1]) - mx(a[1]); val dy = my(b[0]) - my(a[0])
            if (dx == 0.0 && dy == 0.0) continue
            val ang = Math.toDegrees(atan2(dx, dy))
            face[when { ang >= -45 && ang < 45 -> 0; ang >= 45 && ang < 135 -> 3; ang >= -135 && ang < -45 -> 1; else -> 2 }] += hypot(dx, dy)
        }
        val k = face.indices.maxBy { face[it] }
        val L = n0 - 1
        fun rot(bx: Double, by: Double): DoubleArray = when (k) {
            0 -> doubleArrayOf(bx, by); 1 -> doubleArrayOf(by, L - bx); 2 -> doubleArrayOf(L - bx, L - by); else -> doubleArrayOf(L - by, bx)
        }
        fun src(i: Int, j: Int): Float { // rotated grid, row i, column j
            val ii = i.coerceIn(0, L); val jj = j.coerceIn(0, L)
            return when (k) { 0 -> hz[ii * n0 + jj]; 1 -> hz[jj * n0 + (L - ii)]; 2 -> hz[(L - ii) * n0 + (L - jj)]; else -> hz[(L - jj) * n0 + ii] }
        }
        fun woodsAt(i: Int, j: Int): Float {
            val ii = i.coerceIn(0, L); val jj = j.coerceIn(0, L)
            return when (k) { 0 -> woods[ii * n0 + jj]; 1 -> woods[jj * n0 + (L - ii)]; 2 -> woods[(L - ii) * n0 + (L - jj)]; else -> woods[(L - jj) * n0 + ii] }
        }
        val N = W
        val sc = W.toDouble() / n0
        fun tex(lat: Double, lon: Double): FloatArray { val r = rot(mx(lon) - x0, my(lat) - y0); return floatArrayOf((r[0] * sc).toFloat(), (r[1] * sc).toFloat()) }

        // Heights at picture size, smoothed.
        var h = FloatArray(W * N)
        for (y in 0 until N) { val fy = y / sc; val iy = fy.toInt(); val ay = (fy - iy).toFloat()
            for (x in 0 until W) { val fx = x / sc; val ix = fx.toInt(); val ax = (fx - ix).toFloat()
                h[y * W + x] = (src(iy, ix) * (1 - ax) + src(iy, ix + 1) * ax) * (1 - ay) + (src(iy + 1, ix) * (1 - ax) + src(iy + 1, ix + 1) * ax) * ay } }
        h = blur(h, W, N, 2)
        var forest = FloatArray(W * N)
        for (y in 0 until N) { val fy = y / sc; val iy = fy.toInt(); val ay = (fy - iy).toFloat()
            for (x in 0 until W) { val fx = x / sc; val ix = fx.toInt(); val ax = (fx - ix).toFloat()
                forest[y * W + x] = (woodsAt(iy, ix) * (1 - ax) + woodsAt(iy, ix + 1) * ax) * (1 - ay) + (woodsAt(iy + 1, ix) * (1 - ax) + woodsAt(iy + 1, ix + 1) * ax) * ay } }
        forest = blur(forest, W, N, 2)
        val pxm = (156543.03 * cos(Math.toRadians(clat)) / (1 shl Z) / sc).toFloat()

        // Light from the upper left; cool blue in the shadows.
        val sh = FloatArray(W * N); val slope = FloatArray(W * N)
        val az = Math.toRadians(305.0); val alt = Math.toRadians(36.0)
        for (y in 0 until N) for (x in 0 until W) {
            val gx = (h[y * W + min(x + 1, W - 1)] - h[y * W + max(x - 1, 0)]) / (2 * pxm)
            val gy = (h[min(y + 1, N - 1) * W + x] - h[max(y - 1, 0) * W + x]) / (2 * pxm)
            val sl = atan(hypot(gx, gy).toDouble()); val asp = atan2(-gx.toDouble(), gy.toDouble())
            slope[y * W + x] = sl.toFloat()
            sh[y * W + x] = (sin(alt) * cos(sl) + cos(alt) * sin(sl) * cos(az - asp)).coerceIn(0.0, 1.0).toFloat()
        }
        val R = W / 2f - 4
        fun inside(x: Int, y: Int) = hypot(x - W / 2f, y - N / 2f) < R

        // Every trail and lift on the mountain is a clearing in the trees.
        val ctr = (all.size / 2).let { all[it] }
        val around = "(around:${(rpx * 1.1 * 156543.03 * cos(Math.toRadians(clat)) / (1 shl Z)).toInt()},${clat},${clon})"
        val cleared = BooleanArray(W * N)
        runCatching {
            val els = JSONObject(Resorts.overpass("[out:json][timeout:60];(way[\"piste:type\"=\"downhill\"]$around;way[\"aerialway\"]$around;);out geom;")).getJSONArray("elements")
            val m = Bitmap.createBitmap(W, N, Bitmap.Config.ARGB_8888); val mc = Canvas(m)
            val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.RED; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
            val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.RED }
            for (i in 0 until els.length()) {
                val e = els.getJSONObject(i); val g = e.optJSONArray("geometry") ?: continue
                val tags = e.optJSONObject("tags") ?: JSONObject()
                val path = Path()
                for (j in 0 until g.length()) { val q = g.getJSONObject(j); val t = tex(q.getDouble("lat"), q.getDouble("lon")); if (j == 0) path.moveTo(t[0], t[1]) else path.lineTo(t[0], t[1]) }
                val piste = tags.has("piste:type")
                if (piste && (tags.optString("area") == "yes")) { path.close(); mc.drawPath(path, fill) }
                line.strokeWidth = (if (piste) 36 else 16) / pxm
                mc.drawPath(path, line)
            }
            val mp = IntArray(W * N); m.getPixels(mp, 0, W, 0, 0, W, N); m.recycle()
            for (i in mp.indices) cleared[i] = Color.red(mp[i]) > 100
        }
        // Your own route is always cleared, even where the map has no trail.
        run {
            val m = Bitmap.createBitmap(W, N, Bitmap.Config.ALPHA_8); val mc = Canvas(m)
            val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
            for (s in segs) {
                line.strokeWidth = (if (s.run) 40 else 14) / pxm
                mc.drawPath(Path().apply { s.pts.forEachIndexed { i, p -> val t = tex(p[0], p[1]); if (i == 0) moveTo(t[0], t[1]) else lineTo(t[0], t[1]) } }, line)
            }
            val buf = java.nio.ByteBuffer.allocate(W * N); m.copyPixelsToBuffer(buf); m.recycle()
            for (i in 0 until W * N) if ((buf.get(i).toInt() and 0xff) > 100) cleared[i] = true
        }
        val groomed = blur(FloatArray(W * N) { if (cleared[it]) 1f else 0f }, W, N, 3)

        // Snow colour per point.
        val tex = IntArray(W * N)
        for (i in 0 until W * N) {
            val t = sh[i].pow(0.85f); val ao = 1 - 0.10f * (slope[i] / 0.9f).coerceIn(0f, 1f)
            var r = (128 + 127 * t) * ao; var g = (154 + 99 * t) * ao; var b = (198 + 52 * t) * ao
            val gr = groomed[i] * 0.5f
            r = r * (1 - gr) + min(r * 1.08f, 255f) * gr; g = g * (1 - gr) + min(g * 1.08f, 255f) * gr; b = b * (1 - gr) + min(b * 1.08f, 255f) * gr
            tex[i] = Color.rgb(r.toInt().coerceIn(0, 255), g.toInt().coerceIn(0, 255), b.toInt().coerceIn(0, 255))
        }
        var hmin = Float.MAX_VALUE; var hmax = -Float.MAX_VALUE
        for (y in 0 until N) for (x in 0 until W) if (inside(x, y)) { hmin = min(hmin, h[y * W + x]); hmax = max(hmax, h[y * W + x]) }
        for (i in h.indices) h[i] -= hmin
        hmax -= hmin

        // Tilt and lift by height; rock sides first, then the snow from front to back.
        val K = 0.5f; val s = 1.8f / pxm; val depthPx = (70 * W / 1400f).toInt(); val off = hmax * s + 40
        val H = (N * K + off + depthPx + 40).toInt()
        val out = IntArray(W * H)
        val depth = FloatArray(W * H) { -1e9f }
        val ymin = IntArray(W) { H }
        for (x in 0 until W) {
            val dx = x - W / 2f
            if (abs(dx) >= R) continue
            val r = (N / 2f + sqrt(R * R - dx * dx)).toInt().coerceAtMost(N - 1) - 1
            val ytop = (r * K - h[r * W + x] * s + off).toInt().coerceIn(0, H - 1)
            val ybot = max((r * K + off + depthPx).toInt(), ytop + 30).coerceAtMost(H - 1)
            val n = ybot - ytop
            val side = 0.78f + 0.32f * (1 - x.toFloat() / W)
            for (j in 0 until n) {
                val f = j.toFloat() / n; val e = (1 - f).pow(1.4f)
                var rr = (92 * e + 34 * (1 - e)) * side; var gg = (108 * e + 42 * (1 - e)) * side; var bb = (130 * e + 56 * (1 - e)) * side
                val lip = (1 - j / 9f).coerceIn(0f, 1f)
                rr = rr * (1 - lip) + 232 * lip; gg = gg * (1 - lip) + 238 * lip; bb = bb * (1 - lip) + 246 * lip
                out[(ytop + j) * W + x] = Color.rgb(rr.toInt().coerceIn(0, 255), gg.toInt().coerceIn(0, 255), bb.toInt().coerceIn(0, 255))
            }
            ymin[x] = ytop
        }
        for (r in N - 1 downTo 0) {
            val nr = min(r + 1, N - 1)
            for (f in floatArrayOf(0.75f, 0.5f, 0.25f, 0f)) for (x in 0 until W) {
                if (!inside(x, r)) continue
                val hh = h[r * W + x] * (1 - f) + h[nr * W + x] * f
                val y = ((r + f) * K - hh * s + off).toInt().coerceIn(0, H - 1)
                if (y >= ymin[x]) continue
                val c = tex[r * W + x]
                for (yy in y until min(ymin[x], y + 60)) { out[yy * W + x] = c; depth[yy * W + x] = r.toFloat() }
                ymin[x] = y
            }
        }
        fun proj(t: FloatArray, lift: Float = 0f): FloatArray {
            val x = t[0].coerceIn(0f, W - 1f); val y = t[1].coerceIn(0f, N - 1f)
            return floatArrayOf(x, y * K - h[y.toInt() * W + x.toInt()] * s + off - lift)
        }
        fun hidden(p: FloatArray, ty: Float) = depth[p[1].toInt().coerceIn(0, H - 1) * W + p[0].toInt().coerceIn(0, W - 1)] - ty > 6

        val bmp = Bitmap.createBitmap(out, W, H, Bitmap.Config.ARGB_8888).copy(Bitmap.Config.ARGB_8888, true)
        val cv = Canvas(bmp)

        // Trees in clumps with glades between, snow on their tips, none standing over a trail.
        val rnd = Random(7)
        val sp = max(6, (20 / pxm).toInt()); val th = max(9f, 13 / pxm)
        val gw = max(2, W / 60); val gh = max(2, N / 60)
        val grid = FloatArray(gw * gh) { rnd.nextFloat() }
        fun noise(x: Int, y: Int): Float {
            val fx = x.toFloat() / W * (gw - 1); val fy = y.toFloat() / N * (gh - 1)
            val ix = fx.toInt().coerceAtMost(gw - 2); val iy = fy.toInt().coerceAtMost(gh - 2); val ax = fx - ix; val ay = fy - iy
            return (grid[iy * gw + ix] * (1 - ax) + grid[iy * gw + ix + 1] * ax) * (1 - ay) + (grid[(iy + 1) * gw + ix] * (1 - ax) + grid[(iy + 1) * gw + ix + 1] * ax) * ay
        }
        val reach = (th * 0.8f / K).toInt()
        val blocked = BooleanArray(W * N)
        for (x in 0 until W) { var last = -100000; for (y in 0 until N) { if (cleared[y * W + x]) last = y; if (y - last < reach) blocked[y * W + x] = true } }
        val greens = arrayOf(intArrayOf(30, 74, 64), intArrayOf(38, 88, 72), intArrayOf(24, 62, 58), intArrayOf(46, 96, 76))
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        val tree = Path()
        var gy = 2
        while (gy < N - 2) {
            var gx = 2
            while (gx < W - 2) {
                val tx = (gx + (rnd.nextFloat() - .5f) * sp).toInt().coerceIn(0, W - 1)
                val ty = (gy + (rnd.nextFloat() - .5f) * sp).toInt().coerceIn(0, N - 1)
                gx += sp
                val i = ty * W + tx
                if (rnd.nextFloat() >= (forest[ty * W + tx] * 1.05f).coerceIn(0f, 0.92f)) continue
                if (blocked[i] || h[i] > hmax * 0.92f || hypot(tx - W / 2f, ty - N / 2f) > R - 8) continue
                val p = proj(floatArrayOf(tx.toFloat(), ty.toFloat()))
                if (hidden(p, ty.toFloat())) continue
                val shade = sh[i]; val sz = th * (0.7f + rnd.nextFloat() * 0.55f)
                val g = greens[rnd.nextInt(4)]; val m = 0.62f + 0.5f * shade
                fill.color = Color.rgb((g[0] * m).toInt().coerceIn(0, 255), (g[1] * m).toInt().coerceIn(0, 255), (g[2] * m).toInt().coerceIn(0, 255))
                tree.rewind(); tree.moveTo(p[0], p[1] - sz * 2f); tree.lineTo(p[0] + sz * .55f, p[1]); tree.lineTo(p[0] - sz * .55f, p[1]); tree.close(); cv.drawPath(tree, fill)
                fill.color = Color.argb((51 * shade).toInt(), 255, 255, 255)
                tree.rewind(); tree.moveTo(p[0], p[1] - sz * 2f); tree.lineTo(p[0] - sz * .55f, p[1]); tree.lineTo(p[0] - sz * .12f, p[1]); tree.close(); cv.drawPath(tree, fill)
                fill.color = Color.argb(191, 255, 255, 255)
                tree.rewind(); tree.moveTo(p[0], p[1] - sz * 2f); tree.lineTo(p[0] + sz * .2f, p[1] - sz * 1.35f); tree.lineTo(p[0] - sz * .2f, p[1] - sz * 1.35f); tree.close(); cv.drawPath(tree, fill)
            }
            gy += sp
        }

        // The route: lifts as amber dashes, runs in Nivo blue with a white edge.
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        fun routePath(seg: Seg, lift: Float) = Path().apply { seg.pts.forEachIndexed { i, q -> val p = proj(tex(q[0], q[1]), lift); if (i == 0) moveTo(p[0], p[1]) else lineTo(p[0], p[1]) } }
        stroke.color = Color.argb(242, 217, 140, 31); stroke.strokeWidth = 4.5f * W / 1400 * 1.2f
        stroke.pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f)
        segs.filter { !it.run }.forEach { cv.drawPath(routePath(it, 12f), stroke) }
        stroke.pathEffect = null
        // Each run is its own see-through strand; laps of the same trail sit side by side.
        val runSegs = segs.filter { it.run }
        val lanes = Laps.lanes(runSegs.map { it.pts })
        val unit = W / 1400f * 1.2f
        val runs = runSegs.mapIndexed { i, sg ->
            val screen = Laps.shift(sg.pts.map { q -> proj(tex(q[0], q[1]), 2f) }, lanes[i] * 6.5f * unit)
            Path().apply { screen.forEachIndexed { j, p -> if (j == 0) moveTo(p[0], p[1]) else lineTo(p[0], p[1]) } }
        }
        stroke.color = Color.argb(166, 255, 255, 255); stroke.strokeWidth = 8.5f * unit; runs.forEach { cv.drawPath(it, stroke) }
        stroke.color = Color.argb(217, 26, 97, 204); stroke.strokeWidth = 4.5f * unit; runs.forEach { cv.drawPath(it, stroke) }

        // North arrow on the rock, bottom left, so the picture can be matched to the map.
        run {
            val ax = W * 0.2f
            var bottom = H - 1; while (bottom > 0 && Color.alpha(bmp.getPixel(ax.toInt(), bottom)) == 0) bottom--
            val ay = bottom - depthPx * 0.55f
            val ang = when (k) { 0 -> -PI / 2; 1 -> PI; 2 -> PI / 2; else -> 0.0 }
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(235, 255, 255, 255) }
            val r = 22f * W / 1400 * 1.2f
            cv.drawCircle(ax, ay, r, p)
            val dx = cos(ang).toFloat(); val dy = (sin(ang) * 0.6).toFloat(); val a = r * 0.68f; val w = r * 0.36f
            p.color = Color.rgb(38, 113, 203)
            cv.drawPath(Path().apply { moveTo(ax + dx * a, ay + dy * a); lineTo(ax - dy * w - dx * w, ay + dx * w - dy * w); lineTo(ax + dy * w - dx * w, ay - dx * w - dy * w); close() }, p)
            p.color = Color.argb(242, 255, 255, 255); p.textSize = r * 0.82f; p.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            cv.drawText("N", ax + r * 1.3f, ay + r * 0.3f, p)
        }

        // Crop to the island and add a soft shadow beneath it.
        var top = 0; while (top < H - 1 && (0 until W step 4).none { Color.alpha(bmp.getPixel(it, top)) > 0 }) top++
        var bottom = H - 1; while (bottom > top && (0 until W step 4).none { Color.alpha(bmp.getPixel(it, bottom)) > 0 }) bottom--
        val island = Bitmap.createBitmap(bmp, 0, max(0, top - 10), W, min(H, bottom + 10) - max(0, top - 10))
        bmp.recycle()
        val pad = 40
        val final = Bitmap.createBitmap(W, island.height + pad, Bitmap.Config.ARGB_8888)
        val fc = Canvas(final)
        val blurPaint = Paint().apply { maskFilter = BlurMaskFilter(22f, BlurMaskFilter.Blur.NORMAL) }
        val offset = IntArray(2)
        val alpha = island.extractAlpha(blurPaint, offset)
        fc.drawBitmap(alpha, offset[0].toFloat(), offset[1] + 30f, Paint().apply { color = Color.argb(110, 0, 0, 0) })
        fc.drawBitmap(island, 0f, 0f, null)
        alpha.recycle(); island.recycle()
        return final
    }

    /** A simple box blur, run a few times. */
    private fun blur(a: FloatArray, w: Int, h: Int, r: Int): FloatArray {
        var src = a; val tmp = FloatArray(a.size)
        repeat(2) {
            for (y in 0 until h) { var sum = 0f; for (x in -r..r) sum += src[y * w + x.coerceIn(0, w - 1)]
                for (x in 0 until w) { tmp[y * w + x] = sum / (2 * r + 1); sum += src[y * w + (x + r + 1).coerceAtMost(w - 1)] - src[y * w + (x - r).coerceAtLeast(0)] } }
            val out = FloatArray(a.size)
            for (x in 0 until w) { var sum = 0f; for (y in -r..r) sum += tmp[y.coerceIn(0, h - 1) * w + x]
                for (y in 0 until h) { out[y * w + x] = sum / (2 * r + 1); sum += tmp[(y + r + 1).coerceAtMost(h - 1) * w + x] - tmp[(y - r).coerceAtLeast(0) * w + x] } }
            src = out
        }
        return src
    }
}
