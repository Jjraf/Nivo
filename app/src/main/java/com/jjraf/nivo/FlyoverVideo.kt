package com.jjraf.nivo

import android.content.ContentValues
import android.content.Context
import android.graphics.*
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import android.provider.MediaStore
import com.mapbox.bindgen.Value
import com.mapbox.geojson.Point
import com.mapbox.maps.*
import com.mapbox.maps.extension.style.expressions.generated.Expression
import com.mapbox.maps.extension.style.layers.generated.LineLayer
import com.mapbox.maps.extension.style.layers.getLayerAs
import com.mapbox.maps.extension.style.sources.generated.GeoJsonSource
import com.mapbox.maps.extension.style.sources.getSourceAs
import com.mapbox.maps.extension.style.terrain.generated.terrain
import com.mapbox.maps.extension.style.terrain.generated.setTerrain
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.*

/**
 * The Follow replay as a video: each frame is a picture of the Topo map in 3D, taken off screen,
 * with the route drawn up to that moment and your stats counting up. Saved as an MP4.
 */
object FlyoverVideo {
    private const val VW = 720
    private const val VH = 1280
    private const val FPS = 24
    private const val SECONDS = 15

    suspend fun make(c: Context, id: Long, chunks: List<List<Pt>>, stats: Stats, progress: (Float) -> Unit): File {
        val pts = chunks.flatten()
        if (pts.size < 2) error("this day has no route to film")
        val along = DoubleArray(pts.size)
        for (i in 1 until pts.size) along[i] = along[i - 1] + Tracks.meters(pts[i - 1], pts[i])
        val path = ReplayPath(pts, along, stats.runs.map { it.end }, stats.runs.map { it.vertical })
        val u = units(c)

        val line = pts.joinToString(",", """{"type":"Feature","properties":{},"geometry":{"type":"LineString","coordinates":[""", "]}}") { "[${it.lon},${it.lat}]" }
        val kind = IntArray(pts.size)
        var offset = 0
        chunks.forEachIndexed { ci, ch ->
            for (l in stats.legs.filter { it.chunk == ci }) for (i in l.from..min(l.to, ch.lastIndex)) kind[offset + i] = if (l.isRun) 1 else 2
            offset += ch.size
        }
        // Darker blue and amber so the line stands out on the light Topo map.
        val hex = intArrayOf(Color.rgb(110, 122, 138), Color.rgb(38, 113, 203), Color.rgb(222, 140, 30))
        val stops = ArrayList<Pair<Double, Int>>(); var last = -1
        for (i in pts.indices) if (kind[i] != last) {
            val at = if (stops.isEmpty()) 0.0 else along[i] / path.total
            // Colour changes must be in strictly rising order; a change at the same spot replaces the one before.
            if (stops.isNotEmpty() && at <= stops.last().first) stops[stops.lastIndex] = stops.last().first to hex[kind[i]] else stops += at to hex[kind[i]]
            last = kind[i]
        }

        val file = File(c.cacheDir, "export/nivo-$id.mp4").apply { parentFile?.mkdirs(); delete() }
        val frames = FPS * SECONDS

        val snap = withContext(Dispatchers.Main) {
            Snapshotter(c, MapSnapshotOptions.Builder().size(Size(VW.toFloat(), VH.toFloat())).pixelRatio(1f).build())
        }
        try {
            val style: Style = withContext(Dispatchers.Main) {
                suspendCancellableCoroutine { cont ->
                    snap.setStyleListener(object : SnapshotStyleListener {
                        override fun onDidFinishLoadingStyle(style: Style) {
                            addNivoLayers(style)
                            style.setTerrain(terrain("dem") { exaggeration(1.3) })
                            style.getSourceAs<GeoJsonSource>("replay")?.data(line)
                            style.getLayerAs<LineLayer>("replay")?.lineGradient(
                                Expression.step(Expression.lineProgress(), Expression.color(stops.first().second),
                                    *stops.drop(1).flatMap { (at, col) -> listOf(Expression.literal(at), Expression.color(col)) }.toTypedArray())
                            )
                            if (cont.isActive) cont.resume(style)
                        }
                    })
                    snap.setStyleUri(Style.OUTDOORS)
                }
            }

            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, VW, VH).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, 8_000_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val surface = codec.createInputSurface()
            codec.start()
            val muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var track = -1; var written = 0
            val info = MediaCodec.BufferInfo()
            fun drain(end: Boolean) {
                while (true) {
                    val i = codec.dequeueOutputBuffer(info, if (end) 10_000 else 0)
                    when {
                        i == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!end) return
                        i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> { track = muxer.addTrack(codec.outputFormat); muxer.start() }
                        i >= 0 -> {
                            val buf = codec.getOutputBuffer(i)!!
                            if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                            if (info.size > 0 && track >= 0) {
                                // Frames take longer than real time to make, so timestamps are set here.
                                info.presentationTimeUs = written * 1_000_000L / FPS; written++
                                buf.position(info.offset); buf.limit(info.offset + info.size)
                                muxer.writeSampleData(track, buf, info)
                            }
                            codec.releaseOutputBuffer(i, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                        }
                    }
                }
            }

            var heading = replayBearing(path.at(path.start), path.ahead(150.0))
            val dtDay = (path.end - path.start).toDouble() / (frames - 1)
            for (f in 0 until frames) {
                coroutineContext.ensureActive()
                val t = path.start + (f * dtDay).toLong()
                val here = path.at(t)
                val want = replayBearing(here, path.ahead(here[3] + 150.0))
                heading += (((want - heading + 540) % 360) - 180) * 0.12
                val bitmap = withContext(Dispatchers.Main) {
                    style.getLayerAs<LineLayer>("replay")?.lineTrimOffset(listOf((here[3] / path.total).coerceIn(0.0005, 1.0), 1.0))
                    style.getSourceAs<GeoJsonSource>("dot")?.data("""{"type":"Point","coordinates":[${here[1]},${here[0]}]}""")
                    snap.setCamera(CameraOptions.Builder().center(Point.fromLngLat(here[1], here[0])).zoom(15.0).pitch(62.0).bearing(heading)
                        .padding(EdgeInsets(VH * 0.25, 0.0, 0.0, 0.0)).build())
                    suspendCancellableCoroutine<Bitmap> { cont ->
                        snap.start(null) { bmp, err -> if (bmp != null) cont.resume(bmp) else cont.resumeWithException(IllegalStateException(err ?: "the map couldn't be drawn")) }
                    }
                }
                val canvas = surface.lockHardwareCanvas()
                canvas.drawBitmap(bitmap, null, Rect(0, 0, VW, VH), null)
                overlay(canvas, u, here, path, t)
                surface.unlockCanvasAndPost(canvas)
                drain(false)
                progress((f + 1).toFloat() / frames)
            }
            codec.signalEndOfInputStream()
            drain(true)
            codec.stop(); codec.release(); surface.release()
            if (track >= 0) muxer.stop()
            muxer.release()
            return file
        } finally {
            withContext(Dispatchers.Main) { runCatching { snap.cancel() }; runCatching { snap.destroy() } }
        }
    }

    /** Stats counting up along the bottom, and the wordmark at the top. */
    private fun overlay(c: Canvas, u: Units, here: DoubleArray, path: ReplayPath, t: Long) {
        val shade = Paint().apply { shader = LinearGradient(0f, VH - 330f, 0f, VH.toFloat(), Color.TRANSPARENT, Color.argb(200, 2, 8, 16), Shader.TileMode.CLAMP) }
        c.drawRect(0f, VH - 330f, VW.toFloat(), VH.toFloat(), shade)
        val top = Paint().apply { shader = LinearGradient(0f, 0f, 0f, 200f, Color.argb(150, 2, 8, 16), Color.TRANSPARENT, Shader.TileMode.CLAMP) }
        c.drawRect(0f, 0f, VW.toFloat(), 200f, top)
        drawWordmark(c, VW / 2f, 120f, 64f, Color.rgb(160, 200, 254), shadow = true)
        val runs = path.runEnds.count { it <= t }
        val stats = listOf("Distance" to u.distance(here[3]), "Vertical" to u.height(path.runVert.take(runs).sum()), "Time" to duration(t - path.start))
        val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(215, 255, 255, 255); textSize = 26f; textAlign = Paint.Align.CENTER }
        val value = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 54f; textAlign = Paint.Align.CENTER; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
        stats.forEachIndexed { i, (l, v) ->
            val x = VW * (i + 0.5f) / 3
            c.drawText(l, x, VH - 130f, label)
            c.drawText(v, x, VH - 70f, value)
        }
    }

    /** Copies the video to Movies/Nivo in the gallery. */
    fun save(c: Context, f: File, id: Long) {
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "Nivo ${dayName(id)}.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= 29) put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/Nivo")
        }
        val uri = c.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: error("couldn't save to the gallery")
        c.contentResolver.openOutputStream(uri)?.use { o -> f.inputStream().use { it.copyTo(o) } }
    }
}
