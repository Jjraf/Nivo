package com.jjraf.nivo

import android.Manifest
import android.content.Intent
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

@Composable
fun RecordScreen(onBack: () -> Unit, onFinished: () -> Unit) {
    val ctx = LocalContext.current
    val live by RecordService.live.collectAsState()
    val u = remember { Units(Prefs.imperial(ctx)) }
    var denied by remember { mutableStateOf(false) }
    var finishing by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var gpsOn by remember { mutableStateOf(true) }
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

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 12.dp)) {
        TopRow(if (live.recording) (if (live.paused) "Paused" else "Recording") else "New recording", onBack)
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            val fresh = live.lastFix != 0L && now - live.lastFix < 10_000
            if (!gpsOn) {
                Text("Location is turned off on this phone.", color = MaterialTheme.colorScheme.error)
                OutlinedButton(onClick = { ctx.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }) {
                    Text("Turn on location")
                }
            }
            if (denied) {
                Text(
                    "Nivo needs location set to Precise and \"While using the app\". It keeps recording with the screen off.",
                    color = MaterialTheme.colorScheme.error
                )
                OutlinedButton(onClick = {
                    ctx.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))
                    )
                }) { Text("Open app settings") }
            }
            live.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

            if (live.recording) {
                Column {
                    Text(
                        if (fresh) u.speed(live.speed) else "–",
                        fontSize = 64.sp, lineHeight = 70.sp, fontWeight = FontWeight.Bold
                    )
                    Text(
                        when {
                            live.paused -> "Paused"
                            fresh -> "GPS accurate to ${u.height(live.accuracy)}"
                            else -> "Looking for GPS. Go outside with a clear view of the sky."
                        },
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                StatsGrid(live.stats, live.recordedMs, u)
                Text(
                    "A run shows up after about 15 m of downhill, and stats refresh every few seconds.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Text("Start before your first lift and leave it running all day. You can lock your phone.")
                BatteryHint()
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically
        ) {
            val big = Modifier.weight(1f).height(60.dp)
            if (!live.recording) {
                Button(modifier = big, onClick = {
                    val wanted = buildList {
                        add(Manifest.permission.ACCESS_FINE_LOCATION)
                        add(Manifest.permission.ACCESS_COARSE_LOCATION)
                        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
                    }
                    denied = false
                    if (RecordService.hasLocation(ctx)) RecordService.start(ctx) else ask.launch(wanted.toTypedArray())
                }) { Text("Start", style = MaterialTheme.typography.titleMedium) }
            } else {
                OutlinedButton(modifier = big, onClick = {
                    if (live.paused) RecordService.resume(ctx) else RecordService.pause(ctx)
                }) { Text(if (live.paused) "Resume" else "Pause") }
                Button(modifier = big, onClick = { finishing = true }) { Text("Finish") }
            }
        }
    }

    if (finishing) AlertDialog(
        onDismissRequest = { finishing = false },
        title = { Text("Finish this day?") },
        text = { Text("It's saved to your logbook. Use Pause instead if you're only stopping for a break.") },
        confirmButton = {
            TextButton(onClick = {
                finishing = false
                RecordService.finish(ctx)
                onFinished()
            }) { Text("Finish") }
        },
        dismissButton = { TextButton(onClick = { finishing = false }) { Text("Keep recording") } }
    )
}
