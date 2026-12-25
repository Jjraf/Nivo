package com.jjraf.nivo

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Phones, Xiaomi above all, close background apps to save battery. */
@SuppressLint("BatteryLife")
@Composable
fun BatteryHint() {
    val ctx = LocalContext.current
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Stop your phone from closing Nivo", style = MaterialTheme.typography.titleMedium)
            Text(
                "On Xiaomi, set Nivo's battery saver to \"No restrictions\" and turn on Autostart in the app's settings.",
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val app = Uri.parse("package:${ctx.packageName}")
                val allowed = ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)
                if (!allowed) OutlinedButton(onClick = {
                    runCatching { ctx.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, app)) }
                }) { Text("Allow") }
                TextButton(onClick = {
                    ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app))
                }) { Text("App settings") }
            }
        }
    }
}

@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val update by Updater.state.collectAsState()
    val live by RecordService.live.collectAsState()
    var imperial by remember { mutableStateOf(Prefs.imperial(ctx)) }
    var hasToken by remember { mutableStateOf(Prefs.githubToken(ctx).isNotBlank()) }
    var editing by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 12.dp)) {
        TopRow("Settings", onBack)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Feet and mph")
                    Text("Off uses metres and km/h", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(imperial, onCheckedChange = {
                    imperial = it
                    Prefs.setImperial(ctx, it)
                })
            }
            BatteryHint()
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Updates", style = MaterialTheme.typography.titleMedium)
                    Text("Version ${Updater.currentVersion}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(update.text)
                    val release = update.release
                    if (live.recording && release != null) Text("Finish your recording before updating.")
                    if (hasToken) Button(enabled = !update.busy && !(live.recording && release != null), onClick = {
                        scope.launch {
                            if (release != null) Updater.downloadAndInstall(ctx, release) else Updater.check(ctx)
                        }
                    }) { Text(if (release != null) "Install ${release.versionName}" else "Check for updates") }
                    TextButton(onClick = { editing = true }) {
                        Text(if (hasToken) "Change GitHub token" else "Add GitHub token")
                    }
                }
            }
        }
    }

    if (editing) {
        var draft by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text("GitHub token") },
            text = {
                OutlinedTextField(
                    draft, { draft = it }, singleLine = true,
                    label = { Text("Read-only token") },
                    supportingText = { Text("Must cover the nivo repo. Only used to download updates.") },
                    visualTransformation = PasswordVisualTransformation()
                )
            },
            confirmButton = {
                TextButton(enabled = draft.isNotBlank(), onClick = {
                    Prefs.setGithubToken(ctx, draft)
                    hasToken = true
                    editing = false
                    scope.launch { Updater.check(ctx) }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { editing = false }) { Text("Cancel") } }
        )
    }
}
