package com.jjraf.nivo

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

fun weatherIcon(code: Int, day: Boolean = true): ImageVector = when (code) {
    0, 1 -> if (day) Icons.Outlined.WbSunny else Icons.Outlined.Bedtime
    2 -> Icons.Outlined.WbCloudy
    3, 45, 48 -> Icons.Outlined.Cloud
    in 71..77, 85, 86 -> Icons.Outlined.AcUnit
    in 95..99 -> Icons.Outlined.FlashOn
    else -> Icons.Outlined.Umbrella
}

private const val WINDY_KMH = 40.0
private val logoColors = listOf(Color(0xFF2F6FDE), Color(0xFFD9443C), Color(0xFF2E9E6A), Color(0xFF8E5BD8), Color(0xFFE08A1E), Color(0xFF1C8FA8))

@Composable
private fun Logo(r: Resort, size: Int = 64) {
    Box(
        Modifier.size(size.dp).clip(RoundedCornerShape(10.dp)).background(logoColors[abs(r.name.hashCode()) % logoColors.size]),
        contentAlignment = Alignment.Center
    ) { Text(r.name.filter { it.isLetter() }.take(2).uppercase(), color = Color.White, fontSize = (size * 0.36).sp, fontWeight = FontWeight.Bold) }
}

@Composable
fun GuideContent(onOpen: (Resort) -> Unit, onSearchOpen: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val u = remember { units(ctx) }
    var section by remember { mutableIntStateOf(0) }
    var saved by remember { mutableStateOf(Resorts.saved(ctx)) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<Resort>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }

    fun find(what: () -> List<Resort>) {
        focus.clearFocus()
        busy = true
        problem = null
        searching = true
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { what() } }
                .onSuccess { results = it }
                .onFailure { problem = "Couldn't look up resorts: ${it.message}" }
            busy = false
        }
    }
    var nearby by remember { mutableStateOf<List<Resort>?>(null) }
    var nearbyProblem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        if (RecordService.hasLocation(ctx)) runCatching { withContext(Dispatchers.IO) { Resorts.nearby(ctx) } }
            .onSuccess { nearby = it }.onFailure { nearbyProblem = it.message }
        else nearbyProblem = "Allow location to see resorts near you"
    }
    fun openSearch() { searching = true; section = 0; onSearchOpen() }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 140.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            SheetHeader("Guide") {
                HeaderIcon(Icons.Outlined.Search, "Search") { if (searching) { searching = false; results = null; query = "" } else openSearch() }
            }
        }
        item { Segmented(listOf("Resorts", "Library"), section) { section = it } }
        if (section == 1) {
            item { Text("Library", fontSize = 24.sp, fontWeight = FontWeight.SemiBold) }
            listOf(
                Triple(Icons.Outlined.Route, "Routes", Color(0xFF4A2F63)), Triple(Icons.Outlined.Place, "Places", Color(0xFF4A2F63)),
                Triple(Icons.Outlined.Pentagon, "Areas", Color(0xFF4A2F63)), Triple(Icons.Outlined.Folder, "Collections", Color(0xFF1F4A55))
            ).forEach { (icon, label, bg) ->
                item { ListRow(icon, bg, label, "Coming soon") {} }
            }
            return@LazyColumn
        }
        if (searching) {
            item {
                OutlinedTextField(
                    query, { query = it }, Modifier.fillMaxWidth().onFocusChanged { if (it.isFocused) onSearchOpen() }, singleLine = true,
                    label = { Text("Search resorts") }, shape = RoundedCornerShape(28.dp),
                    leadingIcon = { Icon(Icons.Outlined.Search, null) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { if (query.isNotBlank()) find { Resorts.search(query.trim()) } })
                )
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Pill("Search", false) { if (query.isNotBlank()) find { Resorts.search(query.trim()) } }
                    Pill("Near me", false) { find { Resorts.nearby(ctx) } }
                    if (busy) CircularProgressIndicator(Modifier.size(26.dp))
                }
            }
            problem?.let { item { Text(it, color = N.Red) } }
            results?.let { found ->
                if (found.isEmpty()) item { Text("Nothing found. Try the mountain's name or the nearest town.", color = N.Sub) }
                items(found) { r ->
                    NCard(onClick = { onOpen(r) }, padding = 16.dp) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Logo(r, 52)
                            Spacer(Modifier.width(14.dp))
                            Column {
                                Text(r.name, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                                Text(r.place, fontSize = 16.sp, color = N.Sub)
                            }
                        }
                    }
                }
            }
            return@LazyColumn
        }
        if (saved.isEmpty()) item {
            NCard {
                Row {
                    Icon(Icons.Filled.Star, null, Modifier.size(44.dp), tint = Color(0xFFFF9800))
                    Spacer(Modifier.width(16.dp))
                    Column {
                        Text("Watch Your Favorite Resorts", fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
                        Text("Add a resort to see its conditions at a glance.", fontSize = 19.sp, color = N.Sub)
                    }
                }
                Spacer(Modifier.height(18.dp))
                BigButton("Find a Resort", Modifier.fillMaxWidth(), color = N.Orange) { openSearch() }
            }
        }
        items(saved, key = { it.key }) { r -> ResortCard(r, u) { onOpen(r) } }
        item { SectionTitle("Near You") }
        val near = nearby
        when {
            near == null && nearbyProblem == null -> item { Text("Finding resorts near you…", color = N.Sub) }
            near == null -> item { Text(nearbyProblem!!, color = N.Sub) }
            near.isEmpty() -> item { Text("No downhill resorts within 150 km.", color = N.Sub) }
            else -> items(near.filter { n -> saved.none { it.key == n.key } }, key = { "near" + it.key }) { r -> ResortCard(r, u) { onOpen(r) } }
        }
        if (saved.isNotEmpty()) item {
            BigButton("Customize", Modifier.fillMaxWidth(), color = N.Seg, icon = Icons.Outlined.Tune) { openSearch() }
        }
        if (saved.isNotEmpty()) item { Text("Forecasts: Open-Meteo.com", fontSize = 13.sp, color = N.Faint) }
    }
    LaunchedEffect(Unit) { saved = Resorts.saved(ctx) }
}

@Composable
private fun ResortCard(r: Resort, u: Units, onClick: () -> Unit) {
    val ctx = LocalContext.current
    var w by remember(r) { mutableStateOf<Weather?>(null) }
    LaunchedEffect(r) { w = withContext(Dispatchers.IO) { runCatching { Weather.load(ctx, r) }.getOrNull() } }
    NCard(onClick = onClick, padding = 18.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Logo(r)
            Spacer(Modifier.width(16.dp))
            Column {
                Text(r.name, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
                Text(r.place, fontSize = 18.sp, color = N.Sub)
            }
        }
        Spacer(Modifier.height(12.dp))
        w?.let { MiniForecast(it, u) } ?: Box(Modifier.height(150.dp))
    }
}

/** Yesterday plus the next week: snow per day, with wind and warm days marked. */
@Composable
private fun MiniForecast(w: Weather, u: Units) {
    val days = w.days.filter { !it.date.isBefore(w.today.minusDays(1)) }.take(8)
    val most = maxOf(10.0, days.maxOfOrNull { it.snow } ?: 0.0)
    Row(Modifier.fillMaxWidth()) {
        days.forEach { d ->
            val today = d.date == w.today
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(if (today) N.Tile else Color.Transparent).padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                val v = if (u.imperial) d.snow / 2.54 else d.snow
                Text("${v.roundToInt()}", fontSize = 16.sp, fontWeight = if (v >= 1) FontWeight.Bold else FontWeight.Normal, color = if (v >= 1) N.Text else N.Faint)
                Box(Modifier.height(64.dp).fillMaxWidth().padding(horizontal = 8.dp), contentAlignment = Alignment.BottomCenter) {
                    Box(Modifier.fillMaxWidth().height(1.dp).background(N.Line).align(Alignment.BottomCenter))
                    if (d.snow > 0.2) Box(Modifier.width(12.dp).fillMaxHeight((d.snow / most).toFloat().coerceIn(0.04f, 1f)).background(N.Blue))
                }
                Text(d.date.dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.ENGLISH), fontSize = 15.sp, color = N.Faint)
                Spacer(Modifier.height(6.dp))
                Box(Modifier.height(22.dp)) {
                    if (d.gust >= WINDY_KMH) Icon(Icons.Outlined.Air, "Windy", Modifier.size(20.dp), tint = N.AmberText)
                    else if (d.hi >= 3) Icon(Icons.Outlined.Thermostat, "Warm", Modifier.size(20.dp), tint = N.AmberText)
                }
            }
        }
    }
}

@Composable
fun ResortContent(r: Resort, ski: SkiMap?, skiError: String?, onBack: () -> Unit, onExplore: () -> Unit, onPaperMap: () -> Unit) {
    val ctx = LocalContext.current
    val u = remember { units(ctx) }
    var isSaved by remember(r) { mutableStateOf(Resorts.saved(ctx).any { it.key == r.key }) }
    var w by remember(r) { mutableStateOf<Weather?>(null) }
    var weatherError by remember(r) { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf<Int?>(null) }
    var downloaded by remember(r) { mutableStateOf(Offline.has(ctx, r, MapLook.Dark)) }
    var downloadError by remember { mutableStateOf<String?>(null) }
    var mine by remember(r) { mutableStateOf<List<DaySummary>>(emptyList()) }
    LaunchedEffect(r) {
        runCatching { withContext(Dispatchers.IO) { Weather.load(ctx, r) } }.onSuccess { w = it }.onFailure { weatherError = it.message }
        mine = withContext(Dispatchers.IO) {
            val here = Pt(0, r.lat, r.lon, 0.0, 0.0, 0.0)
            Days.list(ctx, Prefs.activeId(ctx)).filter { d -> Days.firstPoint(ctx, d.id)?.let { Tracks.meters(it, here) < 15_000 } == true }
        }
    }
    fun save(keep: Boolean) { isSaved = keep; Resorts.setSaved(ctx, r, keep); if (!keep) { Offline.remove(ctx, r); downloaded = false } }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 140.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(r.name, fontSize = 36.sp, fontWeight = FontWeight.Bold, lineHeight = 40.sp)
                    Text(r.place.removePrefix("Ski area, ").ifBlank { " " }, fontSize = 21.sp, color = N.Sub)
                }
                IconButton({ save(!isSaved) }) {
                    Icon(if (isSaved) Icons.Filled.Star else Icons.Outlined.StarBorder, if (isSaved) "Saved" else "Save resort", Modifier.size(30.dp), tint = if (isSaved) Color(0xFFFF9800) else N.Text)
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                CircleAction(Icons.Outlined.Search, "Explore", onClick = onExplore)
                CircleAction(Icons.Filled.Map, "Paper Map", onClick = onPaperMap)
                CircleAction(
                    if (downloaded) Icons.Outlined.DownloadDone else Icons.Outlined.Download,
                    progress?.let { "$it%" } ?: if (downloaded) "Saved" else "Download"
                ) {
                    if (progress != null || !mapReady(ctx)) return@CircleAction
                    progress = 0
                    downloadError = null
                    if (!isSaved) save(true)
                    Offline.download(ctx, r, MapLook.Dark, { progress = it }) { e ->
                        progress = null
                        if (e == null) downloaded = true else downloadError = "Download failed: $e"
                    }
                }
            }
        }
        downloadError?.let { item { Text(it, color = N.Red) } }
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val s = ski
                if (s == null) item {
                    Text(skiError?.let { "Couldn't load lifts and trails ($it)" } ?: "Loading lifts and trails…", color = N.Sub, modifier = Modifier.padding(8.dp))
                } else {
                    if (s.summit > 0) item { StatTile(Icons.Outlined.ArrowDownward, "Vertical", u.heightParts(s.vertical), bg = N.Card) }
                    item { StatTile(Icons.Outlined.Tag, "Trails", "${s.trails}" to "", bg = N.Card) }
                    item { StatTile(Icons.Outlined.Tag, "Lifts", "${s.lifts}" to "", bg = N.Card) }
                    if (s.summit > 0) item { StatTile(Icons.Outlined.Landscape, "Base Alt", u.heightParts(s.base), bg = N.Card) }
                    if (s.summit > 0) item { StatTile(Icons.Outlined.Terrain, "Summit Alt", u.heightParts(s.summit), bg = N.Card) }
                    if (s.trailMeters > 0) item { StatTile(Icons.AutoMirrored.Filled.ArrowForward, "Of Trails", u.distanceParts(s.trailMeters), bg = N.Card) }
                }
            }
        }
        if (ski != null && ski.lifts + ski.trails == 0) item {
            Text("OpenStreetMap has no lifts or trails here. Try searching for the mountain's own name.", color = N.Sub)
        }
        item { SectionTitle("Conditions") }
        val weather = w
        if (weather == null) item {
            Text(weatherError?.let { "No forecast right now ($it)" } ?: "Loading the forecast…", color = N.Sub)
        } else {
            item { DayCards(weather, u) }
            weather.lastStorm()?.let { (cm, ago, len) ->
                val when_ = when (ago) { 1 -> "ending yesterday"; else -> "$ago days ago" }
                val kind = if (len > 1) "a $len-day storm" else "a storm"
                item { Banner(Icons.Outlined.AcUnit, "${u.snowShort(cm)} from $kind $when_", N.Green, N.GreenText) }
            }
            val gust = weather.gustNext24()
            if (gust >= WINDY_KMH) item {
                Banner(Icons.Outlined.Air, "Gusts to ${u.speed(gust / 3.6)}" + if (gust >= 60) ", upper lifts may be affected" else "", N.Amber, N.AmberText)
            }
            item { Outlook(weather, u) }
            weather.daysSinceSnow()?.let { n ->
                item {
                    NCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(44.dp).clip(CircleShape).background(N.Tile), contentAlignment = Alignment.Center) {
                                Text("$n", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                            }
                            Spacer(Modifier.width(16.dp))
                            Column {
                                Text("Snow", fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
                                Text(if (n == 0) "Snowing today" else "$n ${if (n == 1) "day" else "days"} since the last snow", fontSize = 18.sp, color = N.Sub)
                            }
                        }
                    }
                }
            }
        }
        if (mine.isNotEmpty()) item {
            SectionTitle("Your Days Here")
            Spacer(Modifier.height(10.dp))
            NCard {
                TileGrid(listOf(
                    { m -> StatTile(Icons.Outlined.CalendarMonth, "Days", "${mine.size}" to "", m) },
                    { m -> StatTile(Icons.Outlined.ArrowDownward, "Vertical", u.heightParts(mine.sumOf { it.vertical }), m) },
                    { m -> StatTile(Icons.Outlined.Replay, "Runs", "${mine.sumOf { it.runs }}" to "", m) },
                    { m -> StatTile(Icons.Outlined.Speed, "Top Speed", u.speedParts(mine.maxOf { it.maxSpeed }), m) }
                ))
            }
        }
        if (r.website.isNotBlank()) item {
            InfoRow("Website", r.website, Icons.Outlined.Explore, N.Blue) {
                ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(if (r.website.startsWith("http")) r.website else "https://${r.website}")))
            }
        }
        if (r.phone.isNotBlank()) item {
            InfoRow("Call the resort", r.phone, Icons.Outlined.Call, N.Red) {
                ctx.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + r.phone.filter { it.isDigit() || it == '+' })))
            }
        }
        item {
            Text(
                "Lifts and trails © OpenStreetMap contributors. Weather by Open-Meteo.com. Satellite: EOxCloudless (cloudless.eox.at), " +
                    "contains modified Copernicus Sentinel data 2024. Check signs on the mountain for what's open.",
                fontSize = 13.sp, color = N.Faint
            )
        }
    }
}

@Composable
private fun InfoRow(title: String, value: String, icon: ImageVector, tint: Color, onClick: () -> Unit) {
    NCard(onClick = onClick, padding = 18.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 21.sp)
                Text(value, fontSize = 16.sp, color = if (tint == N.Red) N.Red else N.Blue)
            }
            Icon(icon, null, tint = tint)
        }
    }
}

/** Today, tomorrow and the rest of the week, side by side like a snow report. */
@Composable
private fun DayCards(w: Weather, u: Units) {
    val dates = (0L..5L).map { w.today.plusDays(it) }
    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(dates) { d ->
            val title = when (d) { w.today -> "Today"; w.today.plusDays(1) -> "Tomorrow"; else -> d.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH) }
            val first = if (d == w.today) "Overnight" else "Tonight"
            Column(Modifier.width(340.dp).clip(CardShape).background(N.Card).padding(20.dp)) {
                Text(title, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                val night = w.overnight(d)
                val day = w.daytime(d)
                Row(verticalAlignment = Alignment.Top) {
                    SnowSum(u.snowShort(night), first)
                    Text("+", Modifier.padding(horizontal = 12.dp), fontSize = 20.sp, color = N.Sub)
                    SnowSum(u.snowShort(day), "Daytime")
                    Text("=", Modifier.padding(horizontal = 12.dp), fontSize = 20.sp, color = N.Sub)
                    SnowSum(u.snowShort(night + day), "Total")
                }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    w.blocks(d).forEach { b ->
                        val windy = b.gust >= WINDY_KMH
                        Column(Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(if (windy) N.Amber else N.Tile).padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(b.label, fontSize = 14.sp, color = N.Sub, maxLines = 1)
                            Spacer(Modifier.height(6.dp))
                            Icon(weatherIcon(b.code, b.day), null, Modifier.size(26.dp), tint = if (windy) N.AmberText else N.Sub)
                            Spacer(Modifier.height(6.dp))
                            Text(tempRange(b.lo, b.hi, u), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                            Box(Modifier.height(24.dp).padding(top = 4.dp)) {
                                if (windy) Icon(Icons.Outlined.Air, "Windy", Modifier.size(18.dp), tint = N.AmberText)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SnowSum(value: String, label: String) = Column {
    Text(value, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
    Text(label, fontSize = 17.sp, color = N.Sub)
}

private fun tempRange(lo: Double, hi: Double, u: Units): String {
    val a = u.temperature(lo).removeSuffix("°")
    val b = u.temperature(hi)
    return when {
        a == b.removeSuffix("°") -> b
        a.startsWith("-") || b.startsWith("-") -> "$a / $b"
        else -> "$a–$b"
    }
}

/** The week ahead: snow overnight and by day, sky, temperature and wind. */
@Composable
private fun Outlook(w: Weather, u: Units) {
    val days = w.days.filter { it.date.isAfter(w.today) }.take(7)
    val most = maxOf(10.0, days.maxOfOrNull { w.overnight(it.date) + w.daytime(it.date) } ?: 0.0)
    NCard {
        Text("Outlook", fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
        Row(Modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Key(N.Night, "Overnight"); Key(N.Blue, "Daytime")
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            days.forEach { d ->
                val night = w.overnight(d.date)
                val day = w.daytime(d.date)
                val windy = d.gust >= WINDY_KMH
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(u.snowShort(night + day).replace(" cm", ""), fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    Box(Modifier.height(90.dp).fillMaxWidth().padding(horizontal = 8.dp), contentAlignment = Alignment.BottomCenter) {
                        Box(Modifier.fillMaxWidth().height(1.dp).background(N.Line))
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            if (day > 0.2) Box(Modifier.fillMaxWidth(0.6f).height((90 * day / most).dp).background(N.Blue))
                            if (night > 0.2) Box(Modifier.fillMaxWidth(0.6f).height((90 * night / most).dp).background(N.Night))
                        }
                    }
                    Column(
                        Modifier.padding(top = 6.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (windy) N.Amber else N.Tile).padding(vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(d.date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.ENGLISH), fontSize = 13.sp, color = N.Sub, maxLines = 1)
                        Text("${d.date.dayOfMonth}", fontSize = 13.sp, color = N.Sub, maxLines = 1)
                        Spacer(Modifier.height(4.dp))
                        Icon(weatherIcon(d.code), null, Modifier.size(22.dp), tint = if (windy) N.AmberText else N.Sub)
                        Spacer(Modifier.height(4.dp))
                        Text(u.temperature(d.hi), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Text(u.temperature(d.lo), fontSize = 13.sp, color = N.Sub, maxLines = 1)
                        Box(Modifier.height(20.dp).padding(top = 2.dp)) {
                            if (windy) Icon(Icons.Outlined.Air, "Windy", Modifier.size(16.dp), tint = N.AmberText)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Key(c: Color, label: String) = Row(verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.size(14.dp).background(c)); Spacer(Modifier.width(6.dp)); Text(label, fontSize = 17.sp, color = N.Sub)
}
