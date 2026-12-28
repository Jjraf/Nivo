package com.jjraf.nivo

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mapbox.geojson.Point
import com.mapbox.maps.CameraOptions
import com.mapbox.maps.EdgeInsets
import kotlin.math.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.material.icons.outlined.Movie

/** The day prepared for smooth playback: every point with its distance along the day. */
internal class ReplayPath(val pts: List<Pt>, val along: DoubleArray, val runEnds: List<Long>, val runVert: List<Double>) {
    val total = along.last().coerceAtLeast(1.0)
    val start = pts.first().t
    val end = pts.last().t

    /** Index of the last point at or before time t. */
    fun index(t: Long): Int {
        var lo = 0; var hi = pts.lastIndex
        while (lo < hi) { val mid = (lo + hi + 1) / 2; if (pts[mid].t <= t) lo = mid else hi = mid - 1 }
        return lo
    }

    /** Position, speed and distance along the day at time t, blended between GPS points. */
    fun at(t: Long): DoubleArray {
        val i = index(t); val j = min(i + 1, pts.lastIndex)
        val a = pts[i]; val b = pts[j]
        val f = if (b.t > a.t) ((t - a.t).toDouble() / (b.t - a.t)).coerceIn(0.0, 1.0) else 0.0
        return doubleArrayOf(a.lat + (b.lat - a.lat) * f, a.lon + (b.lon - a.lon) * f, a.speed + (b.speed - a.speed) * f, along[i] + (along[j] - along[i]) * f)
    }

    /** Where you'll be a little further on, for pointing the camera. */
    fun ahead(dist: Double): DoubleArray {
        var lo = 0; var hi = along.lastIndex
        while (lo < hi) { val mid = (lo + hi) / 2; if (along[mid] < dist) lo = mid + 1 else hi = mid }
        val p = pts[lo]; return doubleArrayOf(p.lat, p.lon)
    }
}

internal fun replayBearing(a: DoubleArray, b: DoubleArray): Double {
    val la1 = Math.toRadians(a[0]); val la2 = Math.toRadians(b[0]); val dl = Math.toRadians(b[1] - a[1])
    return Math.toDegrees(atan2(sin(dl) * cos(la2), cos(la1) * sin(la2) - sin(la1) * cos(la2) * cos(dl)))
}

/** Your day as a flyover: the line grows smoothly and the camera rides along in 3D. */
@Composable
fun ReplayScreen(id: Long, chunks: List<List<Pt>>, stats: Stats, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val u = remember { units(ctx) }
    val density = LocalDensity.current
    BackHandler(onBack = onClose)

    val path = remember(chunks) {
        val pts = chunks.flatten()
        if (pts.size < 2) null else {
            val along = DoubleArray(pts.size)
            for (i in 1 until pts.size) along[i] = along[i - 1] + Tracks.meters(pts[i - 1], pts[i])
            ReplayPath(pts, along, stats.runs.map { it.end }, stats.runs.map { it.vertical })
        }
    }
    if (path == null) { LaunchedEffect(Unit) { onClose() }; return }

    // The whole day as one line, coloured by what you were doing: runs blue, lifts amber.
    val line = remember(path) {
        path.pts.joinToString(",", """{"type":"Feature","properties":{},"geometry":{"type":"LineString","coordinates":[""", "]}}") { "[${it.lon},${it.lat}]" }
    }
    val colors = remember(path) {
        val kind = IntArray(path.pts.size)
        var offset = 0
        chunks.forEachIndexed { c, pts ->
            for (l in stats.legs.filter { it.chunk == c }) for (i in l.from..min(l.to, pts.lastIndex)) kind[offset + i] = if (l.isRun) 1 else 2
            offset += pts.size
        }
        val hex = arrayOf("#8FA3B8", "#A0C8FE", "#F5B95C")
        val out = ArrayList<Pair<Double, String>>()
        var last = -1
        for (i in path.pts.indices) if (kind[i] != last) { out += path.along[i] / path.total to hex[kind[i]]; last = kind[i] }
        if (out.isNotEmpty()) out[0] = 0.0 to out[0].second
        // Strictly rising, keeping the latest colour where two changes land on the same spot.
        val clean = ArrayList<Pair<Double, String>>()
        for (o in out) if (clean.isNotEmpty() && o.first <= clean.last().first) clean[clean.lastIndex] = clean.last().first to o.second else clean += o
        clean
    }

    val speeds = listOf(1, 3, 10, 30, 60, 120, 300, 600, 1200)
    var speed by remember { mutableIntStateOf(speeds.indices.minBy { abs((path.end - path.start) / speeds[it] - 60_000L) }) }
    var t by remember { mutableLongStateOf(path.start) }
    var playing by remember { mutableStateOf(true) }
    var follow by remember { mutableStateOf(true) }
    val scope = rememberCoroutineScope()
    var exporting by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var exportProgress by remember { mutableFloatStateOf(0f) }
    var exportNote by remember { mutableStateOf<String?>(null) }
    fun export() {
        playing = false; exportProgress = 0f; exportNote = null
        exporting = scope.launch {
            runCatching {
                val f = FlyoverVideo.make(ctx, id, chunks, stats) { p -> exportProgress = p }
                withContext(kotlinx.coroutines.Dispatchers.IO) { FlyoverVideo.save(ctx, f, id) }
                val uri = androidx.core.content.FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
                ctx.startActivity(android.content.Intent.createChooser(
                    android.content.Intent(android.content.Intent.ACTION_SEND).setType("video/mp4").putExtra(android.content.Intent.EXTRA_STREAM, uri)
                        .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share your flyover"
                ))
                exportNote = "Saved to your gallery in Movies/Nivo."
            }.onFailure { if (it !is kotlinx.coroutines.CancellationException) exportNote = "Couldn't make the video: ${it.message}" }
            exporting = null
        }
    }
    var heading by remember { mutableDoubleStateOf(replayBearing(path.at(path.start), path.ahead(120.0))) }
    val fit = remember(path) { listOf(Point.fromLngLat(path.pts.minOf { it.lon }, path.pts.minOf { it.lat }), Point.fromLngLat(path.pts.maxOf { it.lon }, path.pts.maxOf { it.lat })) }

    LaunchedEffect(playing, speed) {
        if (!playing) return@LaunchedEffect
        if (t >= path.end) t = path.start
        var last = withFrameMillis { it }
        while (playing && t < path.end) {
            val now = withFrameMillis { it }
            val dt = now - last; last = now
            t = minOf(path.end, t + (dt * speeds[speed].toDouble()).toLong())
            // Turn the camera gently toward where you're heading.
            val here = path.at(t)
            val want = replayBearing(here, path.ahead(here[3] + 150.0))
            val diff = ((want - heading + 540) % 360) - 180
            heading += diff * min(1.0, dt / 900.0)
        }
        playing = false
    }

    val here = path.at(t)
    val progress = here[3] / path.total
    val runsDone = path.runEnds.count { it <= t }
    val vertDone = path.runVert.take(runsDone).sum()
    val panel = with(density) { 330.dp.toPx() }.toDouble()
    val chase = if (follow) CameraOptions.Builder().center(Point.fromLngLat(here[1], here[0])).zoom(15.3).pitch(62.0).bearing(heading)
        .padding(EdgeInsets(0.0, 0.0, panel, 0.0)).build() else null

    Box(Modifier.fillMaxSize().background(N.Bg)) {
        if (mapReady(ctx)) NivoMap(
            Modifier.fillMaxSize(), Prefs.look(ctx), threeD = follow,
            fit = if (follow) emptyList() else fit, bottomInset = panel.toFloat(),
            dot = Point.fromLngLat(here[1], here[0]),
            replayLine = line, replayColors = colors, replayProgress = max(progress, 0.0005), chase = chase
        )
        Box(Modifier.align(Alignment.TopStart).statusBarsPadding().padding(12.dp)) {
            MapButton("Close", onClose, icon = Icons.Outlined.KeyboardArrowDown)
        }
        Box(Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(12.dp)) {
            Segmented(listOf("Follow", "Overview"), if (follow) 0 else 1) { follow = it == 0 }
        }
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                .background(N.Bg).navigationBarsPadding().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(clock(t), fontSize = 44.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(12.dp))
                Text(dayName(id), fontSize = 17.sp, color = N.Sub, modifier = Modifier.padding(bottom = 8.dp))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Chip("Speed", u.speed(here[2]), Modifier.weight(1f))
                Chip("Runs", "$runsDone", Modifier.weight(1f))
                Chip("Vertical", u.height(vertDone), Modifier.weight(1f))
            }
            Slider(
                value = (t - path.start).toFloat() / max(1L, path.end - path.start),
                onValueChange = { playing = false; t = path.start + ((path.end - path.start) * it).toLong() },
                colors = SliderDefaults.colors(thumbColor = N.Blue, activeTrackColor = N.Blue, inactiveTrackColor = N.Tile)
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                FilledIconButton(
                    { playing = !playing }, Modifier.size(64.dp), shape = CircleShape,
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = N.Blue, contentColor = N.OnBlue)
                ) { Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (playing) "Pause" else "Play", Modifier.size(34.dp)) }
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text("${speeds[speed]}×", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.width(8.dp))
                        Text("whole day in ${duration((path.end - path.start) / speeds[speed])}", fontSize = 14.sp, color = N.Sub, modifier = Modifier.padding(bottom = 3.dp))
                    }
                    Slider(
                        value = speed.toFloat(), onValueChange = { speed = it.toInt() }, valueRange = 0f..(speeds.size - 1).toFloat(), steps = speeds.size - 2,
                        colors = SliderDefaults.colors(thumbColor = N.AmberText, activeTrackColor = N.AmberText, inactiveTrackColor = N.Tile)
                    )
                }
            }
            BigButton("Export video", Modifier.fillMaxWidth(), color = N.Card, icon = androidx.compose.material.icons.Icons.Outlined.Movie) { export() }
            exportNote?.let { Text(it, color = N.Sub, fontSize = 14.sp) }
        }
    }
    exporting?.let { job ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Making your video") },
            text = {
                Column {
                    LinearProgressIndicator(progress = { exportProgress }, Modifier.fillMaxWidth(), color = N.Blue, trackColor = N.Tile)
                    Text("${(exportProgress * 100).toInt()}% · Keep Nivo open. This takes a minute or two and needs an internet connection.", Modifier.padding(top = 12.dp), color = N.Sub)
                }
            },
            confirmButton = { TextButton({ job.cancel(); exporting = null }) { Text("Cancel") } }
        )
    }
}
@Composable
private fun Chip(label: String, value: String, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(16.dp)).background(N.Card).padding(horizontal = 14.dp, vertical = 10.dp)) {
        Text(label, fontSize = 13.sp, color = N.Sub)
        Text(value, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1)
    }
}
