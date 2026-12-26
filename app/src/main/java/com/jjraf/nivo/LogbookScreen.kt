package com.jjraf.nivo

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun LogbookScreen(onOpen: (Long) -> Unit, onRecord: () -> Unit, onSettings: () -> Unit) {
    val ctx = LocalContext.current
    val live by RecordService.live.collectAsState()
    val update by Updater.state.collectAsState()
    val u = remember { Units(Prefs.imperial(ctx)) }
    var days by remember { mutableStateOf<List<DaySummary>?>(null) }
    LaunchedEffect(live.id) { days = withContext(Dispatchers.IO) { Days.list(ctx, Prefs.activeId(ctx)) } }

    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Logbook", Modifier.weight(1f), style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
            TextButton(onClick = onSettings) { Text(if (update.release != null) "Update ready" else "Settings") }
        }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            val list = days.orEmpty()
            if (days != null && list.isEmpty()) item {
                Text(
                    "No days yet. Tap Record before your first lift, then put your phone away. " +
                        "Nivo sorts out the runs and lifts.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (list.isNotEmpty()) item {
                Row(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                    Stat("Vertical", u.height(list.sumOf { it.vertical }), Modifier.weight(1f))
                    Stat("Runs", "${list.sumOf { it.runs }}", Modifier.weight(1f))
                    Stat("Top speed", u.speed(list.maxOf { it.maxSpeed }), Modifier.weight(1f))
                }
            }
            items(list, key = { it.id }) { d ->
                Card(Modifier.fillMaxWidth().clickable { onOpen(d.id) }) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(dayName(d.id), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            if (d.runs > 0) "${runs(d.runs)} · ${u.height(d.vertical)} · ${u.speed(d.maxSpeed)} top"
                            else "No runs · ${u.distance(d.totalDistance)} in ${duration(d.recordedMs)}",
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
        if (live.recording) Button(onClick = onRecord, modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp).height(60.dp)) {
            Text(
                if (live.paused) "Paused, open recording" else "Recording, open",
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
fun DayScreen(id: Long, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val u = remember { Units(Prefs.imperial(ctx)) }
    var data by remember { mutableStateOf<Pair<List<List<Pt>>, Stats>?>(null) }
    var deleting by remember { mutableStateOf(false) }
    LaunchedEffect(id) {
        data = withContext(Dispatchers.Default) { Days.load(ctx, id).let { it to Tracks.analyze(it) } }
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 12.dp)) {
        TopRow(dayName(id), onBack)
        val (chunks, stats) = data ?: return@Column
        // Outside the list, so dragging the map doesn't scroll the page.
        if (mapReady(ctx)) {
            var look by remember { mutableStateOf(MapLook.Dark) }
            var threeD by remember { mutableStateOf(false) }
            val route = remember(data) { routeJson(chunks, stats) }
            val fit = remember(data) { corners(chunks) }
            NivoMap(Modifier.fillMaxWidth().height(300.dp), look, threeD, route = route, fit = fit)
            Row(Modifier.padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MapLook.entries.forEach { l -> FilterChip(look == l, { look = l }, { Text(l.label) }) }
                FilterChip(threeD, { threeD = !threeD }, { Text("3D") })
            }
        } else Card { RouteView(chunks, stats, Modifier.fillMaxWidth().height(280.dp).padding(8.dp)) }
        LazyColumn(
            Modifier.fillMaxSize().padding(horizontal = 8.dp),
            contentPadding = PaddingValues(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item { StatsGrid(stats, stats.recordedMs, u) }
            item {
                Text("Altitude", style = MaterialTheme.typography.titleMedium)
                AltitudeView(chunks, stats, Modifier.fillMaxWidth().height(120.dp))
                Text("Green is runs, orange is lifts", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            item { LegList(stats, u) }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = {
                        scope.launch {
                            val f = withContext(Dispatchers.IO) { Days.exportGpx(ctx, id) }
                            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
                            ctx.startActivity(
                                Intent.createChooser(
                                    Intent(Intent.ACTION_SEND).setType("application/gpx+xml")
                                        .putExtra(Intent.EXTRA_STREAM, uri)
                                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                                    "Share GPX"
                                )
                            )
                        }
                    }) { Text("Share GPX") }
                    TextButton(onClick = { deleting = true }) { Text("Delete day", color = MaterialTheme.colorScheme.error) }
                }
            }
        }
    }

    if (deleting) AlertDialog(
        onDismissRequest = { deleting = false },
        title = { Text("Delete this day?") },
        text = { Text("The recording is only on this phone, so it can't be brought back.") },
        confirmButton = {
            TextButton(onClick = {
                Days.delete(ctx, id)
                onBack()
            }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = { deleting = false }) { Text("Keep") } }
    )
}

@Composable
fun StatsGrid(s: Stats, recordedMs: Long, u: Units) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Stat("Vertical", u.height(s.vertical), Modifier.weight(1f), RunColor)
            Stat("Runs", "${s.runs.size}", Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth()) {
            Stat("Top speed", u.speed(s.maxSpeed), Modifier.weight(1f))
            Stat("Ski distance", u.distance(s.distance), Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth()) {
            Stat("Skiing", duration(s.skiMs), Modifier.weight(1f))
            Stat("On lifts", duration(s.liftMs), Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth()) {
            Stat("Recorded", duration(recordedMs), Modifier.weight(1f))
            Stat("Total distance", u.distance(s.totalDistance), Modifier.weight(1f))
        }
    }
}

@Composable
private fun LegList(s: Stats, u: Units) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        var run = 0
        s.legs.forEach { l ->
            if (l.isRun) run++
            Row(Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text(
                        if (l.isRun) "Run $run" else "Lift",
                        color = if (l.isRun) RunColor else LiftColor, fontWeight = FontWeight.Bold
                    )
                    Text("${clock(l.start)} · ${duration(l.end - l.start)}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text((if (l.isRun) "↓ " else "↑ ") + u.height(l.vertical))
                    if (l.isRun) Text(
                        "${u.speed(l.maxSpeed)} top · ${u.speed(l.avgSpeed)} avg",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
