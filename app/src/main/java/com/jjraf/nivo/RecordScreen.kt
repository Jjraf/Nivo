package com.jjraf.nivo

import android.Manifest
import android.content.Intent
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.*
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
fun RecordScreen(onBack: () -> Unit, onFinished: () -> Unit, onSettings: () -> Unit) {
    val ctx = LocalContext.current
    val live by RecordService.live.collectAsState()
    val social by Cloud.state.collectAsState()
    val u = remember { units(ctx) }
    var denied by remember { mutableStateOf(false) }
    var finishing by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var gpsOn by remember { mutableStateOf(true) }
    var look by remember { mutableStateOf(Prefs.look(ctx)) }
    var showSki by remember { mutableStateOf(true) }
    var options by remember { mutableStateOf(false) }
    var bearing by remember { mutableDoubleStateOf(0.0) }
    var north by remember { mutableIntStateOf(0) }
    var follow by remember { mutableIntStateOf(1) }
    var activity by remember { mutableStateOf(Prefs.activity(ctx)) }
    BackHandler(onBack = onBack)
    val keepOn = remember { Prefs.keepScreenOn(ctx) }
    DisposableEffect(keepOn, live.recording) {
        val w = (ctx as? android.app.Activity)?.window
        if (keepOn && live.recording) w?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { w?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            gpsOn = ctx.getSystemService(LocationManager::class.java).isProviderEnabled(LocationManager.GPS_PROVIDER)
            delay(1000)
        }
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (RecordService.hasLocation(ctx)) RecordService.start(ctx) else denied = true
    }
    var route by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(live.track) {
        val track = live.track
        val stats = live.stats
        route = withContext(Dispatchers.Default) { routeJson(track, stats) }
    }
    // Lifts and trails for a saved resort you're standing at.
    val resort = remember(live.recording, live.track.isEmpty()) {
        val here = live.track.lastOrNull()?.lastOrNull()
        here?.let { p -> Resorts.saved(ctx).minByOrNull { Tracks.meters(p, Pt(0, it.lat, it.lon, 0.0, 0.0, 0.0)) } }
            ?.takeIf { Tracks.meters(here, Pt(0, it.lat, it.lon, 0.0, 0.0, 0.0)) < 10_000 }
    }
    var ski by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(resort) {
        if (resort != null) ski = withContext(Dispatchers.IO) { runCatching { Resorts.skiMap(ctx, resort).geoJson }.getOrNull() }
    }

    Box(Modifier.fillMaxSize().background(N.Bg)) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxWidth().weight(1f)) {
                if (mapReady(ctx) && (live.recording || RecordService.hasLocation(ctx))) {
                    NivoMap(
                        Modifier.fillMaxSize(), look, ski = if (showSki) ski else null, route = route, friends = friendsJson(social.friends), showMe = true, follow = follow,
                        north = north, onBearing = { bearing = it }
                    )
                } else Box(Modifier.fillMaxSize().background(Color(0xFF26353F)))
                Box(Modifier.align(Alignment.TopStart).statusBarsPadding().padding(12.dp)) {
                    MapButton("Close", onBack, icon = Icons.Outlined.KeyboardArrowDown)
                }
                MapControls(
                    Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(12.dp),
                    onOptions = { options = true }, threeD = null, onThreeD = {}, bearing = bearing, onNorth = { north++; follow++ }
                )
                if (!live.recording) {
                    Button(
                        onClick = {
                            denied = false
                            if (RecordService.hasLocation(ctx)) RecordService.start(ctx)
                            else ask.launch(buildList {
                                add(Manifest.permission.ACCESS_FINE_LOCATION); add(Manifest.permission.ACCESS_COARSE_LOCATION)
                                if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
                            }.toTypedArray())
                        },
                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp).height(68.dp).widthIn(min = 190.dp),
                        shape = CircleShape, colors = ButtonDefaults.buttonColors(containerColor = N.Strong, contentColor = Color.White)
                    ) {
                        Icon(Icons.Filled.PlayArrow, null, Modifier.size(32.dp)); Spacer(Modifier.width(12.dp))
                        Text("Start", fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(N.Bg)
                    .heightIn(max = 520.dp).verticalScroll(rememberScrollState()).navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (!gpsOn) Warning("Location is turned off on this phone.", "Turn on") {
                    ctx.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                }
                if (denied) Warning("Nivo needs location set to Precise and \"While using the app\".", "Settings") {
                    ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}")))
                }
                live.error?.let { Text(it, color = N.Red) }
                if (live.recording) {
                    val fresh = live.lastFix != 0L && now - live.lastFix < 10_000
                    Row(verticalAlignment = Alignment.Bottom) {
                        ValueText(if (fresh) u.speedParts(live.speed).let { it.first.substringBefore('.') to it.second } else "–" to "", size = 52.sp)
                        Spacer(Modifier.width(12.dp))
                        Text(
                            when { live.paused -> "Paused"; fresh -> "GPS ±${u.height(live.accuracy)}"; else -> "Looking for GPS…" },
                            fontSize = 17.sp, color = if (live.paused) N.AmberText else N.Sub, modifier = Modifier.padding(bottom = 10.dp)
                        )
                    }
                    val s = live.stats
                    TileGrid(listOf(
                        { m -> StatTile(Icons.Outlined.ArrowDownward, "Vertical", u.heightParts(s.vertical), m) },
                        { m -> StatTile(Icons.Outlined.Replay, "Runs", "${s.runs.size}" to "", m) },
                        { m -> StatTile(Icons.Outlined.Speed, "Top Speed", u.speedParts(s.maxSpeed), m) },
                        { m -> StatTile(Icons.Outlined.Schedule, "Recorded", durationParts(live.recordedMs), m) }
                    ))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        BigButton(if (live.paused) "Resume" else "Pause", Modifier.weight(1f), color = N.Card, icon = if (live.paused) Icons.Filled.PlayArrow else Icons.Filled.Pause) {
                            if (live.paused) RecordService.resume(ctx) else RecordService.pause(ctx)
                        }
                        BigButton("Finish", Modifier.weight(1f), color = N.Blue, icon = Icons.Filled.Stop) { finishing = true }
                    }
                    LastChairRow()
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            Modifier.weight(1f).height(96.dp).clip(RoundedCornerShape(28.dp)).background(N.Card)
                                .clickable { activity = if (activity == "Skis") "Snowboard" else "Skis"; Prefs.setActivity(ctx, activity) }
                                .padding(horizontal = 20.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(activityIcon(activity), null, Modifier.size(44.dp), tint = N.Blue)
                            Spacer(Modifier.width(18.dp))
                            Column(Modifier.weight(1f)) {
                                Text("Activity", fontSize = 18.sp, color = N.Sub)
                                Text(activity, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
                            }
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = N.Sub)
                        }
                        Box(
                            Modifier.size(width = 72.dp, height = 96.dp).clip(RoundedCornerShape(28.dp)).background(N.Card).clickable(onClick = onSettings),
                            contentAlignment = Alignment.Center
                        ) { Icon(Icons.Outlined.Settings, "Settings", Modifier.size(32.dp), tint = N.Blue) }
                    }
                    LastChairRow()
                    Text("Start before your first lift and leave it running all day. You can lock your phone and pause from the lock screen.", fontSize = 16.sp, color = N.Sub)
                }
            }
        }
        if (options) MapOptionsSheet(look, showSki, { look = it; Prefs.setLook(ctx, it); options = false }, { showSki = it }) { options = false }
    }

    if (finishing) AlertDialog(
        onDismissRequest = { finishing = false },
        title = { Text("Finish this day?") },
        text = { Text("It's saved to your logbook. Use Pause instead if you're only stopping for a break.") },
        confirmButton = { TextButton(onClick = { finishing = false; RecordService.finish(ctx); onFinished() }) { Text("Finish") } },
        dismissButton = { TextButton(onClick = { finishing = false }) { Text("Keep recording") } }
    )
}

@Composable
private fun Warning(text: String, action: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(N.Amber).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text, Modifier.weight(1f), color = N.AmberText, fontSize = 16.sp)
        TextButton(onClick) { Text(action, color = N.AmberText) }
    }
}
