package com.jjraf.nivo

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.mapbox.geojson.Point
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun GuideScreen(onOpen: (Resort) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val u = remember { Units(Prefs.imperial(ctx)) }
    val saved = remember { Resorts.saved(ctx) }
    var query by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<Resort>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }

    fun find(what: () -> List<Resort>) {
        focus.clearFocus()
        busy = true
        problem = null
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { what() } }
                .onSuccess { results = it }
                .onFailure { problem = "Couldn't look up resorts: ${it.message}" }
            busy = false
        }
    }

    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 20.dp),
        contentPadding = PaddingValues(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { Text("Guide", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold) }
        item {
            OutlinedTextField(
                query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("Find a resort") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { if (query.isNotBlank()) find { Resorts.search(query.trim()) } })
            )
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(enabled = !busy && query.isNotBlank(), onClick = { find { Resorts.search(query.trim()) } }) { Text("Search") }
                OutlinedButton(enabled = !busy, onClick = { find { Resorts.nearby(ctx) } }) { Text("Near me") }
                if (results != null) TextButton(onClick = { results = null; query = "" }) { Text("Clear") }
                if (busy) CircularProgressIndicator(Modifier.size(24.dp))
            }
        }
        problem?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }

        val found = results
        if (found != null) {
            if (found.isEmpty()) item { Text("Nothing found. Try the name of the mountain or the nearest town.") }
            items(found) { r ->
                Card(Modifier.fillMaxWidth().clickable { onOpen(r) }) {
                    Column(Modifier.padding(16.dp)) {
                        Text(r.name, fontWeight = FontWeight.Bold)
                        Text(r.place, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        } else {
            if (saved.isEmpty()) item {
                Text(
                    "Find a resort and save it to see its snow forecast here.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            items(saved, key = { it.key }) { r ->
                Card(Modifier.fillMaxWidth().clickable { onOpen(r) }) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column {
                            Text(r.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text(r.place, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Forecast(r, u)
                    }
                }
            }
            if (saved.isNotEmpty()) item {
                Text("Forecasts: Open-Meteo.com", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Snow per day as bars, with temperature and strong wind underneath. */
@Composable
fun Forecast(r: Resort, u: Units) {
    val ctx = LocalContext.current
    var days by remember(r) { mutableStateOf<List<SnowDay>?>(null) }
    var problem by remember(r) { mutableStateOf<String?>(null) }
    LaunchedEffect(r) {
        runCatching { withContext(Dispatchers.IO) { Resorts.forecast(ctx, r) } }
            .onSuccess { days = it }
            .onFailure { problem = "No forecast right now (${it.message})" }
    }
    problem?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    val list = days ?: return
    val ahead = list.filter { it.date >= LocalDate.now().toString() }
    val most = maxOf(10.0, list.maxOf { it.snowCm })
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "${u.snow(ahead.sumOf { it.snowCm })} of snow in the next ${ahead.size} days",
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(Modifier.fillMaxWidth()) {
            list.forEach { d ->
                val date = LocalDate.parse(d.date)
                val today = date == LocalDate.now()
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        u.snowNumber(d.snowCm), style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (d.snowCm >= 1) FontWeight.Bold else FontWeight.Normal,
                        color = if (d.snowCm >= 1) RunColor else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Box(Modifier.height(48.dp), contentAlignment = Alignment.BottomCenter) {
                        Box(
                            Modifier.width(16.dp).height((48 * d.snowCm / most).dp.coerceAtLeast(2.dp))
                                .clip(RoundedCornerShape(3.dp)).background(RunColor)
                        )
                    }
                    Text(
                        if (today) "Now" else date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.ENGLISH),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (today) FontWeight.Bold else FontWeight.Normal
                    )
                    Text(
                        "${u.temperature(d.high)}\n${u.temperature(d.low)}", textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (d.gustKmh >= 50) Text("Windy", style = MaterialTheme.typography.labelSmall, color = LiftColor)
                }
            }
        }
    }
}

@Composable
fun ResortScreen(r: Resort, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val u = remember { Units(Prefs.imperial(ctx)) }
    var isSaved by remember { mutableStateOf(Resorts.saved(ctx).any { it.key == r.key }) }
    var look by remember { mutableStateOf(MapLook.Dark) }
    var threeD by remember { mutableStateOf(false) }
    var ski by remember { mutableStateOf<SkiMap?>(null) }
    var status by remember { mutableStateOf<String?>("Loading lifts and trails…") }
    var progress by remember { mutableStateOf<Int?>(null) }
    var follow by remember { mutableIntStateOf(0) }

    fun load(refresh: Boolean) = scope.launch {
        status = "Loading lifts and trails…"
        runCatching { withContext(Dispatchers.IO) { Resorts.skiMap(ctx, r, refresh) } }
            .onSuccess {
                ski = it
                status = null
            }
            .onFailure { status = "Couldn't load lifts and trails (${it.message})" }
    }
    LaunchedEffect(r) { load(false) }

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Box(Modifier.padding(horizontal = 12.dp)) { TopRow(r.name, onBack) }
        if (mapReady(ctx)) {
            val fit = remember(ski) {
                ski?.box?.takeIf { it.size == 4 }
                    ?.let { listOf(Point.fromLngLat(it[0], it[1]), Point.fromLngLat(it[2], it[3])) }.orEmpty()
            }
            NivoMap(
                Modifier.fillMaxWidth().weight(1f), look, threeD, ski?.geoJson, fit = fit,
                center = Point.fromLngLat(r.lon, r.lat), showMe = RecordService.hasLocation(ctx), follow = follow
            )
        } else {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) { NoMap() }
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            MapLook.entries.forEach { l -> FilterChip(look == l, { look = l }, { Text(l.label) }) }
            FilterChip(threeD, { threeD = !threeD }, { Text("3D") })
            if (RecordService.hasLocation(ctx)) FilterChip(false, { follow++ }, { Text("My location") })
        }
        LazyColumn(
            Modifier.fillMaxWidth().heightIn(max = 300.dp).padding(horizontal = 16.dp),
            contentPadding = PaddingValues(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Text(
                    status ?: ski?.let {
                        if (it.lifts + it.trails == 0) "OpenStreetMap has no lifts or trails here. Try the mountain's own name."
                        else "${it.lifts} lifts · ${it.trails} trails"
                    }.orEmpty(),
                    fontWeight = FontWeight.Bold
                )
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val change = {
                        isSaved = !isSaved
                        Resorts.setSaved(ctx, r, isSaved)
                        if (!isSaved) Offline.remove(ctx, r)
                    }
                    if (isSaved) OutlinedButton(onClick = change) { Text("Remove") }
                    else Button(onClick = change) { Text("Save resort") }
                    // The satellite photos come from a free service that isn't for bulk downloads.
                    if (mapReady(ctx) && look != MapLook.Satellite) {
                        val done = remember(look, progress) { Offline.has(ctx, r, look) }
                        OutlinedButton(enabled = progress == null, onClick = {
                            progress = 0
                            if (!isSaved) change()
                            Offline.download(ctx, r, look, { progress = it }) { e ->
                                progress = null
                                status = if (e == null) null else "Download failed: $e"
                            }
                        }) {
                            Text(
                                progress?.let { "Downloading $it%" }
                                    ?: if (done) "${look.label} saved offline" else "Download ${look.label}"
                            )
                        }
                    }
                }
            }
            item { Forecast(r, u) }
            item {
                TextButton(onClick = { load(true) }) { Text("Refresh lifts and trails") }
                Text(
                    "Lifts and trails © OpenStreetMap contributors. Satellite: EOxCloudless (cloudless.eox.at), contains modified " +
                        "Copernicus Sentinel data 2024. Check signs on the mountain for what's open.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
fun NoMap() {
    Text(
        "This build has no Mapbox token, so the map is off.",
        Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}
