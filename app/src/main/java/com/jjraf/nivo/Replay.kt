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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mapbox.geojson.Point
import kotlin.math.max

/** Your day as a timelapse: the route draws itself on the map while the clock runs. */
@Composable
fun ReplayScreen(id: Long, chunks: List<List<Pt>>, stats: Stats, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val u = remember { units(ctx) }
    BackHandler(onBack = onClose)
    // Points in time order, thinned for smooth drawing.
    val pts = remember(chunks) { chunks.flatten().let { all -> val step = max(1, all.size / 3000); all.filterIndexed { i, _ -> i % step == 0 || i == all.lastIndex } } }
    if (pts.size < 2) { onClose(); return }
    val start = pts.first().t; val end = pts.last().t
    // Playback speeds. Starts at the one that plays the whole day in about a minute.
    val speeds = listOf(1, 3, 10, 30, 60, 120, 300, 600, 1200)
    var speed by remember { mutableIntStateOf(speeds.indices.minBy { kotlin.math.abs((end - start) / speeds[it] - 60_000L) }) }
    var t by remember { mutableLongStateOf(start) }
    var playing by remember { mutableStateOf(true) }
    val fit = remember(pts) { listOf(Point.fromLngLat(pts.minOf { it.lon }, pts.minOf { it.lat }), Point.fromLngLat(pts.maxOf { it.lon }, pts.maxOf { it.lat })) }

    LaunchedEffect(playing, speed) {
        if (!playing) return@LaunchedEffect
        if (t >= end) t = start
        val ratio = speeds[speed].toDouble()
        var last = withFrameMillis { it }
        while (playing && t < end) {
            val now = withFrameMillis { it }
            t = minOf(end, t + ((now - last) * ratio).toLong())
            last = now
        }
        playing = false
    }

    // Where we are, and the route up to here, redrawn about ten times a second.
    val shown by remember { derivedStateOf { (t - start) / max(1L, (end - start) / 600) } }
    val upTo = remember(shown) { chunks.map { c -> c.filter { it.t <= t } }.filter { it.isNotEmpty() } }
    val route = remember(shown) { if (upTo.sumOf { it.size } > 1) routeJson(upTo, stats.trimTo(upTo)) else null }
    val here = remember(shown) { pts.lastOrNull { it.t <= t } ?: pts.first() }
    val sofar = remember(shown) { stats.runs.filter { it.end <= t } }

    Box(Modifier.fillMaxSize().background(N.Bg)) {
        if (mapReady(ctx)) NivoMap(
            Modifier.fillMaxSize(), Prefs.look(ctx), route = route, fit = fit, bottomInset = 900f,
            dot = Point.fromLngLat(here.lon, here.lat)
        )
        Box(Modifier.align(Alignment.TopStart).statusBarsPadding().padding(12.dp)) {
            MapButton("Close", onClose, icon = Icons.Outlined.KeyboardArrowDown)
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
                Chip("Speed", u.speed(here.speed), Modifier.weight(1f))
                Chip("Runs", "${sofar.size}", Modifier.weight(1f))
                Chip("Vertical", u.height(sofar.sumOf { it.vertical }), Modifier.weight(1f))
            }
            Slider(
                value = (t - start).toFloat() / max(1L, end - start), onValueChange = { playing = false; t = start + ((end - start) * it).toLong() },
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
                        Text("whole day in ${duration((end - start) / speeds[speed])}", fontSize = 14.sp, color = N.Sub, modifier = Modifier.padding(bottom = 3.dp))
                    }
                    Slider(
                        value = speed.toFloat(), onValueChange = { speed = it.toInt() }, valueRange = 0f..(speeds.size - 1).toFloat(), steps = speeds.size - 2,
                        colors = SliderDefaults.colors(thumbColor = N.AmberText, activeTrackColor = N.AmberText, inactiveTrackColor = N.Tile)
                    )
                }
            }
        }
    }
}

@Composable
private fun Chip(label: String, value: String, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(16.dp)).background(N.Card).padding(horizontal = 14.dp, vertical = 10.dp)) {
        Text(label, fontSize = 13.sp, color = N.Sub)
        Text(value, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1)
    }
}

/** The day's runs and lifts, cut to the part of the recording that's been replayed so far. */
private fun Stats.trimTo(upTo: List<List<Pt>>) = copy(legs = legs.filter { it.chunk < upTo.size }.map { l -> l.copy(to = minOf(l.to, upTo[l.chunk].lastIndex)) }.filter { it.from < it.to })
