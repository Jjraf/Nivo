package com.jjraf.nivo

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DownhillSkiing
import androidx.compose.material.icons.filled.Flight
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Snowboarding
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId

fun activityIcon(a: String) = if (a == "Snowboard") Icons.Filled.Snowboarding else Icons.Filled.DownhillSkiing

@Composable
fun LogbookContent(reload: Int, onOpen: (Long) -> Unit, onRecord: () -> Unit, onPlan: () -> Unit, onImported: () -> Unit) {
    val ctx = LocalContext.current
    val u = remember { units(ctx) }
    var days by remember { mutableStateOf<List<Pair<DaySummary, String>>?>(null) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var perms by remember { mutableIntStateOf(0) }
    LaunchedEffect(reload) {
        days = withContext(Dispatchers.IO) { Days.list(ctx, Prefs.activeId(ctx)).map { it to Days.activity(ctx, it.id) } }
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { perms++ }
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    var importMessage by remember { mutableStateOf<String?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            runCatching { withContext(Dispatchers.IO) { Days.importGpx(ctx, uri) } }
                .onSuccess { importMessage = "Added ${dayName(it)}"; onImported() }
                .onFailure { importMessage = "Couldn't import: ${it.message}" }
        }
    }
    val ready = remember(perms) {
        RecordService.hasLocation(ctx) &&
            ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)
    }

    LazyColumn(
        Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 140.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SheetHeader("Logbook") {
                HeaderIcon(Icons.Outlined.Search, "Search days") { searching = !searching; query = "" }
                Box {
                    HeaderIcon(Icons.Outlined.Add, "Add") { menu = true }
                    DropdownMenu(menu, { menu = false }, containerColor = N.Card) {
                        DropdownMenuItem({ Text("Record a day", fontSize = 18.sp) }, { menu = false; onRecord() }, leadingIcon = { Icon(Icons.Outlined.RadioButtonChecked, null) })
                        DropdownMenuItem({ Text("Import from file (GPX)", fontSize = 18.sp) }, { menu = false; pick.launch(arrayOf("*/*")) }, leadingIcon = { Icon(Icons.Outlined.FileOpen, null) })
                    }
                }
            }
        }
        importMessage?.let { item { Text(it, color = if (it.startsWith("Couldn't")) N.Red else N.GreenText, fontSize = 17.sp) } }
        if (searching) item {
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Search by day or month") })
        }
        val list = days.orEmpty().filter { query.isBlank() || dayName(it.first.id).contains(query, true) || it.second.contains(query, true) }
        if (days != null && days.orEmpty().isEmpty()) {
            item { Text("Days you track with Nivo will appear here. In the meantime …", fontSize = 20.sp, lineHeight = 26.sp) }
            item {
                SetupCard(Icons.Filled.LocationOn, "Get Ready to Record", "Grant permissions so there's no fuss when you're at the ski resort.", done = ready) {
                    if (!RecordService.hasLocation(ctx)) {
                        ask.launch(buildList {
                            add(Manifest.permission.ACCESS_FINE_LOCATION); add(Manifest.permission.ACCESS_COARSE_LOCATION)
                            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
                        }.toTypedArray())
                    } else runCatching {
                        ctx.startActivity(
                            Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:${ctx.packageName}"))
                        )
                    }
                }
            }
            item { SetupCard(Icons.Filled.Flight, "Plan Your Next Trip", "Check conditions and plan your runs on interactive trail maps.", onClick = onPlan) }
            item { SetupCard(Icons.Outlined.RadioButtonChecked, "Start Recording", "At the resort? Tap Record below to start tracking your day.", onClick = onRecord) }
        }
        if (days.orEmpty().isNotEmpty() && !searching) item { SeasonCard(days.orEmpty().map { it.first }, u) }
        items(list, key = { it.first.id }) { (d, activity) -> DayCard(d, activity, u) { onOpen(d.id) } }
    }
}

@Composable
private fun SetupCard(icon: ImageVector, title: String, text: String, done: Boolean = false, onClick: () -> Unit) {
    NCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(52.dp), tint = N.Blue)
            Spacer(Modifier.width(20.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
                Text(text, fontSize = 18.sp, color = N.Text, lineHeight = 24.sp)
            }
            if (done) Icon(Icons.Filled.CheckCircle, "Done", Modifier.padding(start = 8.dp).size(30.dp), tint = Color.White)
        }
    }
}

private fun seasonOf(id: Long): String {
    val d = Instant.ofEpochMilli(id).atZone(ZoneId.systemDefault()).toLocalDate()
    val start = if (d.monthValue >= 7) d.year else d.year - 1
    return "$start–${(start + 1) % 100}"
}

@Composable
private fun SeasonCard(days: List<DaySummary>, u: Units) {
    val season = seasonOf(days.first().id)
    val these = days.filter { seasonOf(it.id) == season }
    NCard {
        Text("$season Season", fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
        Text("${these.size} ${if (these.size == 1) "day" else "days"} on the mountain", fontSize = 17.sp, color = N.Sub)
        Spacer(Modifier.height(14.dp))
        TileGrid(listOf(
            { m -> StatTile(Icons.Outlined.ArrowDownward, "Vertical", u.heightParts(these.sumOf { it.vertical }), m) },
            { m -> StatTile(Icons.Outlined.Replay, "Runs", "${these.sumOf { it.runs }}" to "", m) },
            { m -> StatTile(Icons.Outlined.Speed, "Top Speed", u.speedParts(these.maxOf { it.maxSpeed }), m) },
            { m -> StatTile(Icons.AutoMirrored.Filled.ArrowForward, "Distance", u.distanceParts(these.sumOf { it.distance }), m) }
        ))
    }
}

@Composable
private fun DayCard(d: DaySummary, activity: String, u: Units, onClick: () -> Unit) {
    NCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).clip(CircleShape).background(N.Indicator), contentAlignment = Alignment.Center) {
                Icon(activityIcon(activity), null, tint = N.Blue)
            }
            Spacer(Modifier.width(14.dp))
            Column {
                Text(dayName(d.id), fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
                Text("$activity · ${runs(d.runs)}", fontSize = 17.sp, color = N.Sub)
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatTile(Icons.Outlined.ArrowDownward, "Vertical", u.heightParts(d.vertical))
            StatTile(Icons.Outlined.Speed, "Top Speed", u.speedParts(d.maxSpeed))
            StatTile(Icons.Outlined.Schedule, "Recorded", durationParts(d.recordedMs))
        }
    }
}

@Composable
fun DayContent(id: Long, data: Pair<List<List<Pt>>, Stats>?, onBack: () -> Unit, onDeleted: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val u = remember { units(ctx) }
    var deleting by remember { mutableStateOf(false) }
    val activity = remember(id) { Days.activity(ctx, id) }

    LazyColumn(
        Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 140.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onBack, Modifier.offset(x = (-12).dp)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                Column {
                    Text(dayName(id), fontSize = 28.sp, fontWeight = FontWeight.Bold)
                    val (chunks, _) = data ?: (emptyList<List<Pt>>() to Stats())
                    val first = chunks.firstOrNull()?.firstOrNull()?.t
                    val last = chunks.lastOrNull()?.lastOrNull()?.t
                    Text(activity + if (first != null && last != null) " · ${clock(first)}–${clock(last)}" else "", fontSize = 18.sp, color = N.Sub)
                }
            }
        }
        val (chunks, s) = data ?: run {
            item { CircularProgressIndicator(Modifier.padding(24.dp)) }
            return@LazyColumn
        }
        item {
            NCard {
                TileGrid(listOf(
                    { m -> StatTile(Icons.Outlined.ArrowDownward, "Vertical", u.heightParts(s.vertical), m) },
                    { m -> StatTile(Icons.AutoMirrored.Filled.ArrowForward, "Distance", u.distanceParts(s.distance), m) },
                    { m -> StatTile(Icons.Outlined.Schedule, "Time on Runs", durationParts(s.skiMs), m) },
                    { m -> StatTile(Icons.Outlined.Schedule, "Time on Lifts", durationParts(s.liftMs), m) },
                    { m -> StatTile(Icons.Outlined.Speed, "Top Speed", u.speedParts(s.maxSpeed), m) },
                    { m -> StatTile(Icons.Outlined.Speed, "Avg Speed", u.speedParts(if (s.skiMs > 0) s.distance / (s.skiMs / 1000.0) else 0.0), m) },
                    { m -> StatTile(Icons.Outlined.Replay, "Recorded", "${s.runs.size}" to "RUNS", m) },
                    { m -> StatTile(Icons.Outlined.Timer, "Total Time", durationParts(s.recordedMs), m) }
                ))
            }
        }
        item {
            NCard {
                Text("Altitude", fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                AltitudeView(chunks, s, Modifier.fillMaxWidth().height(130.dp).padding(top = 8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Legend(RunColor, "Runs"); Legend(LiftColor, "Lifts")
                }
            }
        }
        item {
            NCard {
                Text("Runs", fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                var n = 0
                s.legs.forEach { l ->
                    if (l.isRun) n++
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(if (l.isRun) RunColor else LiftColor))
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(if (l.isRun) "Run $n" else "Lift", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                            Text("${clock(l.start)} · ${duration(l.end - l.start)}", fontSize = 15.sp, color = N.Sub)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text((if (l.isRun) "↓ " else "↑ ") + u.height(l.vertical), fontSize = 17.sp)
                            if (l.isRun) Text(u.speed(l.maxSpeed) + " top", fontSize = 15.sp, color = N.Sub)
                        }
                    }
                }
                if (s.legs.isEmpty()) Text("No runs found in this recording.", color = N.Sub)
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                BigButton("Share GPX", Modifier.weight(1f), icon = Icons.Outlined.Share) {
                    scope.launch {
                        val f = withContext(Dispatchers.IO) { Days.exportGpx(ctx, id) }
                        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
                        ctx.startActivity(Intent.createChooser(
                            Intent(Intent.ACTION_SEND).setType("application/gpx+xml").putExtra(Intent.EXTRA_STREAM, uri)
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share GPX"
                        ))
                    }
                }
                BigButton("Delete", Modifier.weight(1f), color = N.Card, icon = Icons.Outlined.Delete) { deleting = true }
            }
        }
    }

    if (deleting) AlertDialog(
        onDismissRequest = { deleting = false },
        title = { Text("Delete this day?") },
        text = { Text("The recording is only on this phone, so it can't be brought back.") },
        confirmButton = { TextButton(onClick = { Days.delete(ctx, id); onDeleted() }) { Text("Delete", color = N.Red) } },
        dismissButton = { TextButton(onClick = { deleting = false }) { Text("Keep") } }
    )
}

@Composable
private fun Legend(c: Color, text: String) = Row(verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.size(10.dp).clip(CircleShape).background(c)); Spacer(Modifier.width(6.dp)); Text(text, color = N.Sub, fontSize = 15.sp)
}

/** Leaderboards. Only you for now: friends need an online server. */
@Composable
fun FriendsContent(reload: Int) {
    val ctx = LocalContext.current
    val u = remember { units(ctx) }
    var days by remember { mutableStateOf<List<DaySummary>>(emptyList()) }
    var board by remember { mutableIntStateOf(0) }
    LaunchedEffect(reload) { days = withContext(Dispatchers.IO) { Days.list(ctx, Prefs.activeId(ctx)) } }
    val boards = listOf("Days", "Vertical", "Daily Vertical", "Runs", "Time", "Distance", "Daily Distance", "Speed")
    val titles = listOf("Days on Mountain", "Total Vertical", "Most Vertical in a Day", "Runs", "Time on Mountain", "Total Distance", "Longest Day", "Top Speed")
    val value: String? = if (days.isEmpty()) null else when (board) {
        0 -> "${days.size}"
        1 -> u.height(days.sumOf { it.vertical })
        2 -> u.height(days.maxOf { it.vertical })
        3 -> "${days.sumOf { it.runs }}"
        4 -> duration(days.sumOf { it.recordedMs })
        5 -> u.distance(days.sumOf { it.distance })
        6 -> u.distance(days.maxOf { it.distance })
        else -> u.speed(days.maxOf { it.maxSpeed })
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 140.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            SheetHeader("Friends")
        }
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                boards.forEachIndexed { i, b -> Pill(b, board == i) { board = i } }
            }
        }
        item { Text(titles[board], fontSize = 28.sp, fontWeight = FontWeight.SemiBold) }
        item {
            if (value == null) Text(
                "Now would be an easy time to take the lead! Get out there and put some points on the board.",
                fontSize = 19.sp, color = N.Sub, lineHeight = 26.sp
            ) else NCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("1", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = N.Blue)
                    Spacer(Modifier.width(16.dp))
                    Avatar(Prefs.name(ctx), 40.dp)
                    Spacer(Modifier.width(12.dp))
                    Text(Prefs.name(ctx).ifBlank { "You" }, Modifier.weight(1f), fontSize = 20.sp)
                    Text(value, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        item {
            Text("Friends need an online server, which Nivo doesn't have yet. These boards show your own stats.", fontSize = 15.sp, color = N.Faint)
        }
    }
}
