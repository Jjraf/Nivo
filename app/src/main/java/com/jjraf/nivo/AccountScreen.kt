package com.jjraf.nivo

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class Page(val title: String) { Main("Account"), Settings("Settings"), Offline("Offline Maps"), Tools("Integrations & Tools"), Thanks("Acknowledgements") }

@Composable
fun AccountScreen(onClose: () -> Unit) {
    var page by remember { mutableStateOf(Page.Main) }
    BackHandler { if (page == Page.Main) onClose() else page = Page.Main }
    Column(Modifier.fillMaxSize().background(N.Bg).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ if (page == Page.Main) onClose() else page = Page.Main }) {
                Icon(if (page == Page.Main) Icons.Outlined.Close else Icons.AutoMirrored.Filled.ArrowBack, "Back")
            }
            Text(page.title, fontSize = 24.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 12.dp))
        }
        when (page) {
            Page.Main -> AccountMain { page = it }
            Page.Settings -> SettingsPage()
            Page.Offline -> OfflinePage()
            Page.Tools -> ToolsPage()
            Page.Thanks -> ThanksPage()
        }
    }
}

@Composable
private fun AccountMain(go: (Page) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val update by Updater.state.collectAsState()
    val live by RecordService.live.collectAsState()
    var name by remember { mutableStateOf(Prefs.name(ctx)) }
    var editing by remember { mutableStateOf(false) }
    LazyColumn(contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            NCard(onClick = { editing = true }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Avatar(name, 64.dp)
                    Spacer(Modifier.width(16.dp))
                    Column {
                        Text(name.ifBlank { "Your name" }, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
                        Text("Edit your name", fontSize = 16.sp, color = N.Sub)
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
        item { ListRow(Icons.Outlined.Settings, Color(0xFF8A8A8A), "Settings") { go(Page.Settings) } }
        item { ListRow(Icons.Filled.Map, Color(0xFF2E9E46), "Offline Maps") { go(Page.Offline) } }
        item { ListRow(Icons.Outlined.SwapHoriz, Color(0xFFB04FE0), "Integrations & Tools") { go(Page.Tools) } }
        item { Spacer(Modifier.height(12.dp)); ListRow(Icons.Outlined.Build, Color(0xFFE5484D), "Acknowledgements") { go(Page.Thanks) } }
        item {
            Spacer(Modifier.height(24.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(68.dp).clip(CircleShape).background(N.Strong), contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.DownhillSkiing, null, Modifier.size(38.dp), tint = Color.White)
                }
                Spacer(Modifier.width(16.dp))
                Column {
                    Text("Nivo", fontSize = 30.sp, fontWeight = FontWeight.Bold)
                    Text("v${Updater.currentVersion}", fontSize = 24.sp, color = N.Sub)
                }
            }
        }
        item {
            Spacer(Modifier.height(8.dp))
            NCard {
                Text("Updates", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                Text(update.text, fontSize = 16.sp, color = N.Sub)
                val release = update.release
                if (live.recording && release != null) Text("Finish your recording before updating.", color = N.AmberText)
                Spacer(Modifier.height(10.dp))
                if (Prefs.githubToken(ctx).isNotBlank()) BigButton(
                    if (release != null) "Install ${release.versionName}" else "Check for updates", Modifier.fillMaxWidth()
                ) {
                    if (update.busy || (live.recording && release != null)) return@BigButton
                    scope.launch { if (release != null) Updater.downloadAndInstall(ctx, release) else Updater.check(ctx) }
                } else Text("Add a GitHub token in Settings to get updates.", color = N.Sub)
            }
        }
    }
    if (editing) {
        var draft by remember { mutableStateOf(name) }
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text("Your name") },
            text = { OutlinedTextField(draft, { draft = it }, singleLine = true) },
            confirmButton = { TextButton({ Prefs.setName(ctx, draft); name = draft.trim(); editing = false; Cloud.nameChanged(ctx) }) { Text("Save") } },
            dismissButton = { TextButton({ editing = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun SettingRow(title: String, value: String, onClick: () -> Unit) {
    NCard(onClick = onClick, padding = 18.dp) {
        Text(title, fontSize = 21.sp)
        Text(value, fontSize = 17.sp, color = N.Sub)
    }
}

@Composable
private fun Group(title: String, content: @Composable ColumnScope.() -> Unit) {
    Text(title, Modifier.padding(start = 4.dp, top = 18.dp, bottom = 8.dp), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = N.Blue)
    Column(Modifier.fillMaxWidth().clip(CardShape).background(N.Card), content = content)
}

@Composable
private fun ChoiceRow(title: String, options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
        Text(title, fontSize = 19.sp)
        Spacer(Modifier.height(10.dp))
        Segmented(options, selected, onSelect)
    }
}

@Composable
private fun SwitchRow(title: String, sub: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!on) }.padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 19.sp)
            Text(sub, fontSize = 15.sp, color = N.Sub)
        }
        Switch(on, onChange, colors = SwitchDefaults.colors(checkedTrackColor = N.Strong))
    }
}

@Composable
private fun TapRow(title: String, sub: String, color: Color = N.Text, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 14.dp)) {
        Text(title, fontSize = 19.sp, color = color)
        Text(sub, fontSize = 15.sp, color = N.Sub)
    }
}

@Composable
private fun Divider() = HorizontalDivider(Modifier.padding(horizontal = 18.dp), color = N.Line)

@SuppressLint("BatteryLife")
@Composable
private fun SettingsPage() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var imperial by remember { mutableStateOf(Prefs.imperial(ctx)) }
    var fahrenheit by remember { mutableStateOf(Prefs.fahrenheit(ctx)) }
    var activity by remember { mutableStateOf(Prefs.activity(ctx)) }
    var screenOn by remember { mutableStateOf(Prefs.keepScreenOn(ctx)) }
    var look by remember { mutableStateOf(Prefs.look(ctx)) }
    var hasToken by remember { mutableStateOf(Prefs.githubToken(ctx).isNotBlank()) }
    var editing by remember { mutableStateOf(false) }
    var wiping by remember { mutableStateOf(false) }
    var mapBytes by remember { mutableLongStateOf(MapLibrary.bytes(ctx)) }
    val social by Cloud.state.collectAsState()
    var share by remember { mutableStateOf(Prefs.shareLive(ctx)) }
    var chair by remember { mutableIntStateOf(Prefs.lastChair(ctx)) }
    var check by remember { mutableIntStateOf(0) }
    val update by Updater.state.collectAsState()
    // Re-checked when you come back from Android's settings.
    val background = remember(check) { ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName) }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycle) {
        val o = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) check++ }
        lifecycle.lifecycle.addObserver(o)
        onDispose { lifecycle.lifecycle.removeObserver(o) }
    }

    LazyColumn(contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 40.dp)) {
        item {
            Group("Units") {
                ChoiceRow("Distance, height and speed", listOf("Metric", "Imperial"), if (imperial) 1 else 0) { imperial = it == 1; Prefs.setImperial(ctx, imperial) }
                Divider()
                ChoiceRow("Temperature", listOf("°C", "°F"), if (fahrenheit) 1 else 0) { fahrenheit = it == 1; Prefs.setFahrenheit(ctx, fahrenheit) }
            }
        }
        item {
            Group("Recording") {
                ChoiceRow("Activity", listOf("Skis", "Snowboard"), if (activity == "Skis") 0 else 1) { activity = if (it == 0) "Skis" else "Snowboard"; Prefs.setActivity(ctx, activity) }
                Divider()
                SwitchRow("Keep screen on", "While the recording screen is open. Uses more battery.", screenOn) { screenOn = it; Prefs.setKeepScreenOn(ctx, it) }
                Divider()
                TapRow("Last chair reminder · ${lastChairText(chair)}", "A warning 30 and 10 minutes before lifts close, while recording.") { pickLastChair(ctx) { chair = it } }
                Divider()
                if (background) TapRow("Record with the screen off", "Allowed. Recording continues while the screen is off.") {}
                else TapRow("Record with the screen off", "Not allowed yet. Tap to let Nivo record while the screen is off.", N.AmberText) {
                    runCatching { ctx.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))) }
                }
            }
        }
        if (social.signedIn) item {
            Group("Friends") {
                SwitchRow("Share my location", "Friends see where you are while you record. Hidden 10 minutes after you stop.", share) { share = it; Prefs.setShareLive(ctx, it); if (!it) Cloud.stopSharing(ctx) }
                Divider()
                TapRow("Sign out", "Signed in as ${social.name.ifBlank { "Skier" }}. Your recordings stay on this phone.") { Cloud.signOut(ctx) }
            }
        }
        item {
            Group("Map") {
                ChoiceRow("Map style", MapLook.entries.map { it.label }, look.ordinal) { look = MapLook.entries[it]; Prefs.setLook(ctx, look) }
            }
        }
        item {
            Group("Updates") {
                TapRow("Version ${Updater.currentVersion}", update.text) {
                    val release = update.release
                    if (!hasToken || update.busy) return@TapRow
                    scope.launch { if (release != null) Updater.downloadAndInstall(ctx, release) else Updater.check(ctx) }
                }
                Divider()
                TapRow("GitHub token", if (hasToken) "Saved on this phone. Tap to replace it." else "Needed to get updates. Tap to add it.") { editing = true }
            }
        }
        item {
            Group("Trail maps") {
                TapRow(
                    "Trail maps on this phone · ${"%.0f".format(mapBytes / 1_048_576.0)} MB",
                    "Opened maps are kept offline for 30 days; saved resorts keep theirs. Tap to delete all."
                ) { MapLibrary.clear(ctx); mapBytes = 0 }
            }
        }
        item {
            Group("Your Data") {
                TapRow("Delete all recordings", "Removes every day from this phone. Can't be undone.", N.Red) { wiping = true }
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
                    draft, { draft = it }, singleLine = true, label = { Text("Read-only token") },
                    supportingText = { Text("Used to download app updates and trail maps.") },
                    visualTransformation = PasswordVisualTransformation()
                )
            },
            confirmButton = {
                TextButton(enabled = draft.isNotBlank(), onClick = {
                    Prefs.setGithubToken(ctx, draft); hasToken = true; editing = false
                    scope.launch { Updater.check(ctx) }
                }) { Text("Save") }
            },
            dismissButton = { TextButton({ editing = false }) { Text("Cancel") } }
        )
    }
    if (wiping) AlertDialog(
        onDismissRequest = { wiping = false },
        title = { Text("Delete all recordings?") },
        text = { Text("Every day in your logbook will be removed from this phone. Export them first if you want a copy.") },
        confirmButton = { TextButton({ Days.deleteAll(ctx); wiping = false }) { Text("Delete all", color = N.Red) } },
        dismissButton = { TextButton({ wiping = false }) { Text("Keep") } }
    )
}

@Composable
private fun OfflinePage() {
    val ctx = LocalContext.current
    val saved = remember { Resorts.saved(ctx) }
    var progress by remember { mutableStateOf<Pair<String, Int>?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    var problem by remember { mutableStateOf<String?>(null) }
    LazyColumn(contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text("View resort maps and trails without an internet connection. Downloads cover about 12 km around each resort.", fontSize = 18.sp, color = N.Sub)
            Spacer(Modifier.height(8.dp))
        }
        problem?.let { item { Text(it, color = N.Red) } }
        if (saved.isEmpty()) item { Text("Save a resort in the Guide to download it here.", color = N.Sub) }
        items(saved, key = { it.key }) { r ->
            val done = remember(tick) { Offline.has(ctx, r, MapLook.Dark) }
            NCard(padding = 16.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(r.name, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            progress?.takeIf { it.first == r.key }?.let { "Downloading ${it.second}%" } ?: if (done) "Downloaded" else "Not downloaded",
                            fontSize = 16.sp, color = N.Sub
                        )
                    }
                    IconButton({
                        if (progress != null || !mapReady(ctx)) return@IconButton
                        if (done) { Offline.remove(ctx, r); tick++; return@IconButton }
                        progress = r.key to 0
                        Offline.download(ctx, r, MapLook.Dark, { progress = r.key to it }) { e -> progress = null; tick++; problem = e?.let { "Download failed: $it" } }
                    }) { Icon(if (done) Icons.Outlined.Delete else Icons.Outlined.Download, if (done) "Remove download" else "Download", tint = N.Blue) }
                }
            }
        }
    }
}

@Composable
private fun ToolsPage() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    LazyColumn(contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item {
            SettingRow("Export All Recordings", "Every day as GPX in one zip file") {
                scope.launch {
                    val f = withContext(Dispatchers.IO) { Days.exportAll(ctx) }
                    val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
                    ctx.startActivity(Intent.createChooser(
                        Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                        "Export recordings"
                    ))
                }
            }
        }
    }
}

private data class Library(val name: String, val by: String, val about: String, val license: String)

private val libraries = listOf(
    Library("Jetpack Compose & AndroidX", "The Android Open Source Project", "The toolkit Nivo's screens are built with.", "Apache License 2.0"),
    Library("Kotlin Coroutines", "JetBrains", "Runs downloads and GPS work in the background.", "Apache License 2.0"),
    Library("Mapbox Maps SDK", "Mapbox", "Draws the map, 3D terrain and offline maps.", "Mapbox Terms of Service"),
    Library("Material Symbols", "Google", "The icons.", "Apache License 2.0"),
    Library("OpenStreetMap", "OpenStreetMap contributors", "Lifts, trails and resort names, through Overpass and Nominatim.", "ODbL 1.0"),
    Library("Open-Meteo", "Open-Meteo.com", "Snow and weather forecasts, and mountain heights.", "CC BY 4.0"),
    Library("EOxCloudless", "EOX IT Services", "Satellite photos. Contains modified Copernicus Sentinel data 2024.", "CC BY-NC-SA 4.0")
)

@Composable
private fun ThanksPage() {
    LazyColumn(contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        items(libraries) { l ->
            Column(Modifier.fillMaxWidth().border(1.dp, N.Line, CardShape)) {
                Column(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(20.dp)) {
                        Text(l.name, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
                        Text(l.by, fontSize = 20.sp, color = N.Sub)
                    }
                    HorizontalDivider(color = N.Line)
                    Text(l.about, Modifier.padding(20.dp), fontSize = 18.sp, color = N.Sub)
                    HorizontalDivider(color = N.Line)
                    Text(l.license, Modifier.fillMaxWidth().padding(20.dp), fontSize = 18.sp, color = N.Sub, textAlign = androidx.compose.ui.text.style.TextAlign.End)
                }
            }
        }
    }
}
