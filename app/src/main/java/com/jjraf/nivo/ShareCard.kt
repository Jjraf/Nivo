package com.jjraf.nivo

import android.content.Context
import android.graphics.*
import java.io.File
import kotlin.math.*

/**
 * A picture of the day to share: the route painted by speed over shaded terrain, the day's numbers
 * and any personal records. Terrain comes from the free AWS elevation tiles; without signal the
 * route is drawn on a plain background.
 */
object ShareCard {
    private const val W = 1080
    private const val H = 1350
    private const val MAP_H = 930

    fun make(c: Context, id: Long, chunks: List<List<Pt>>, s: Stats, records: List<Records.Record>): File {
        val u = units(c)
        val bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        cv.drawColor(Color.rgb(2, 8, 16))
        val pts = chunks.flatten()
        if (pts.size > 1) drawMap(cv, chunks, s)
        // Fade the map into the panel below.
        cv.drawRect(0f, MAP_H - 260f, W.toFloat(), MAP_H.toFloat(), Paint().apply {
            shader = LinearGradient(0f, MAP_H - 260f, 0f, MAP_H.toFloat(), Color.TRANSPARENT, Color.rgb(2, 8, 16), Shader.TileMode.CLAMP)
        })
        cv.drawRect(0f, MAP_H.toFloat(), W.toFloat(), H.toFloat(), Paint().apply { color = Color.rgb(2, 8, 16) })

        val bold = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = bold }
        fun text(t: String, x: Float, y: Float, size: Float, color: Int, face: Typeface = bold, align: Paint.Align = Paint.Align.LEFT) {
            p.textSize = size; p.color = color; p.typeface = face; p.textAlign = align; cv.drawText(t, x, y, p)
        }
        val resort = pts.firstOrNull()?.let { nearestResort(c, it) }
        text(dayName(id).uppercase(), 64f, MAP_H - 70f, 34f, Color.rgb(160, 200, 254))
        text(resort ?: Days.activity(c, id), 64f, MAP_H - 10f, 58f, Color.WHITE)

        val tiles = listOf(
            "VERTICAL" to u.height(s.vertical), "DISTANCE" to u.distance(s.distance),
            "TOP SPEED" to u.speed(s.maxSpeed), "RUNS" to "${s.runs.size}"
        )
        tiles.forEachIndexed { i, (label, value) ->
            val x = 64f + (i % 2) * 490f; val y = MAP_H + 105f + (i / 2) * 150f
            text(label, x, y, 28f, Color.rgb(140, 150, 165))
            text(value, x, y + 66f, 62f, Color.WHITE)
        }
        if (records.isNotEmpty()) {
            var x = 64f; val y = H - 82f
            p.textSize = 30f; p.typeface = bold
            for (r in records.take(3)) {
                val label = "PR · ${r.label}"
                val w = p.measureText(label) + 44f
                if (x + w > W - 64) break
                cv.drawRoundRect(RectF(x, y - 44f, x + w, y + 14f), 29f, 29f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(74, 56, 31) })
                text(label, x + 22f, y - 4f, 30f, Color.rgb(245, 185, 92))
                x += w + 14f
            }
        } else text(duration(s.recordedMs) + " on the mountain", 64f, H - 70f, 32f, Color.rgb(140, 150, 165), Typeface.DEFAULT)
        text("NIVO", W - 64f, H - 70f, 34f, Color.rgb(160, 200, 254), align = Paint.Align.RIGHT)

        val f = File(c.cacheDir, "export/nivo-day-$id.jpg").apply { parentFile?.mkdirs() }
        f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        bmp.recycle()
        return f
    }

    private fun nearestResort(c: Context, p: Pt): String? =
        Resorts.saved(c).map { it to Tracks.meters(p, Pt(0, it.lat, it.lon, 0.0, 0.0, 0.0)) }.filter { it.second < 8000 }.minByOrNull { it.second }?.first?.name

    private fun drawMap(cv: Canvas, chunks: List<List<Pt>>, s: Stats) {
        val pts = chunks.flatten()
        var s0 = pts.minOf { it.lat }; var n0 = pts.maxOf { it.lat }; var w0 = pts.minOf { it.lon }; var e0 = pts.maxOf { it.lon }
        fun mx(lon: Double, z: Int) = (lon + 180) / 360 * 256 * (1 shl z)
        fun my(lat: Double, z: Int): Double { val sn = sin(Math.toRadians(lat)); return (0.5 - ln((1 + sn) / (1 - sn)) / (4 * PI)) * 256 * (1 shl z) }
        // Pick the zoom where the route fills about 80% of the picture.
        var z = 16
        while (z > 8 && (mx(e0, z) - mx(w0, z) > W * 0.8 || my(s0, z) - my(n0, z) > MAP_H * 0.72)) z--
        val cx = (mx(w0, z) + mx(e0, z)) / 2; val cy = (my(n0, z) + my(s0, z)) / 2 + MAP_H * 0.06
        val left = cx - W / 2.0; val top = cy - MAP_H / 2.0
        fun x(p: Pt) = (mx(p.lon, z) - left).toFloat()
        fun y(p: Pt) = (my(p.lat, z) - top).toFloat()

        runCatching { terrain(cv, z, left, top) }

        val lift = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 5f; color = Color.argb(170, 245, 185, 92)
            pathEffect = DashPathEffect(floatArrayOf(14f, 10f), 0f); strokeCap = Paint.Cap.ROUND
        }
        val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 22f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 9f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        val fastest = max(1.0, s.maxSpeed)
        for (l in s.legs.filter { !it.isRun }) {
            val c = chunks.getOrNull(l.chunk) ?: continue
            val path = Path(); var first = true
            for (i in l.from..min(l.to, c.lastIndex)) { val p = c[i]; if (first) path.moveTo(x(p), y(p)) else path.lineTo(x(p), y(p)); first = false }
            cv.drawPath(path, lift)
        }
        // Runs coloured by speed: blue when slow, through white, to orange and red at your fastest.
        for (pass in 0..1) for (l in s.runs) {
            val c = chunks.getOrNull(l.chunk) ?: continue
            val step = max(1, (l.to - l.from) / 400)
            var i = l.from
            while (i + step <= min(l.to, c.lastIndex)) {
                val a = c[i]; val b = c[i + step]
                val col = speedColor((a.speed + b.speed) / 2 / fastest)
                if (pass == 0) { glow.color = Color.argb(60, Color.red(col), Color.green(col), Color.blue(col)); cv.drawLine(x(a), y(a), x(b), y(b), glow) }
                else { line.color = col; cv.drawLine(x(a), y(a), x(b), y(b), line) }
                i += step
            }
        }
        val dot = Paint(Paint.ANTI_ALIAS_FLAG)
        pts.first().let { dot.color = Color.WHITE; cv.drawCircle(x(it), y(it), 14f, dot); dot.color = Color.rgb(38, 113, 203); cv.drawCircle(x(it), y(it), 9f, dot) }
        pts.last().let { dot.color = Color.WHITE; cv.drawCircle(x(it), y(it), 14f, dot); dot.color = Color.rgb(242, 84, 91); cv.drawCircle(x(it), y(it), 9f, dot) }
    }

    private fun speedColor(f: Double): Int {
        val stops = intArrayOf(Color.rgb(70, 130, 230), Color.rgb(160, 200, 254), Color.rgb(255, 255, 255), Color.rgb(255, 170, 60), Color.rgb(242, 70, 70))
        val t = f.coerceIn(0.0, 1.0) * (stops.size - 1)
        val i = min(t.toInt(), stops.size - 2); val k = (t - i).toFloat()
        val a = stops[i]; val b = stops[i + 1]
        return Color.rgb(
            (Color.red(a) + (Color.red(b) - Color.red(a)) * k).toInt(),
            (Color.green(a) + (Color.green(b) - Color.green(a)) * k).toInt(),
            (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * k).toInt()
        )
    }

    /** Shaded relief in Nivo's night blues. */
    private fun terrain(cv: Canvas, z: Int, left: Double, top: Double) {
        val tz = min(z, 14); val f = 1 shl (z - tz)
        val tx0 = floor(left / 256 / f).toInt(); val ty0 = floor(top / 256 / f).toInt()
        val tx1 = floor((left + W) / 256 / f).toInt(); val ty1 = floor((top + MAP_H) / 256 / f).toInt()
        val gw = (tx1 - tx0 + 1) * 256; val gh = (ty1 - ty0 + 1) * 256
        val h = FloatArray(gw * gh)
        val px = IntArray(256 * 256)
        for (ty in ty0..ty1) for (tx in tx0..tx1) {
            val b = Net.bytes("https://s3.amazonaws.com/elevation-tiles-prod/terrarium/$tz/$tx/$ty.png")
            val bm = BitmapFactory.decodeByteArray(b, 0, b.size) ?: continue
            bm.getPixels(px, 0, 256, 0, 0, 256, 256); bm.recycle()
            for (yy in 0 until 256) for (xx in 0 until 256) {
                val c = px[yy * 256 + xx]
                h[((ty - ty0) * 256 + yy) * gw + (tx - tx0) * 256 + xx] = Color.red(c) * 256f + Color.green(c) + Color.blue(c) / 256f - 32768f
            }
        }
        val mpp = (40075016.0 / (256 * (1 shl tz))).toFloat() * 0.7f
        val shade = Bitmap.createBitmap(gw, gh, Bitmap.Config.ARGB_8888)
        val out = IntArray(gw * gh)
        val lx = -0.5f; val ly = -0.6f; val lz = 0.62f
        for (yy in 0 until gh) for (xx in 0 until gw) {
            val dx = (h[yy * gw + min(xx + 1, gw - 1)] - h[yy * gw + max(xx - 1, 0)]) / (2 * mpp)
            val dy = (h[min(yy + 1, gh - 1) * gw + xx] - h[max(yy - 1, 0) * gw + xx]) / (2 * mpp)
            val len = sqrt(dx * dx + dy * dy + 1)
            val lum = ((-dx * lx - dy * ly + lz) / len).coerceIn(0f, 1f)
            out[yy * gw + xx] = Color.rgb((14 + 52 * lum).toInt(), (24 + 64 * lum).toInt(), (38 + 84 * lum).toInt())
        }
        shade.setPixels(out, 0, gw, 0, 0, gw, gh)
        val ox = (tx0 * 256 * f - left).toFloat(); val oy = (ty0 * 256 * f - top).toFloat()
        cv.drawBitmap(shade, null, RectF(ox, oy, ox + gw * f, oy + gh * f), Paint(Paint.FILTER_BITMAP_FLAG))
        shade.recycle()
    }
}
