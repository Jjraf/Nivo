package com.jjraf.nivo

import android.annotation.SuppressLint
import android.location.LocationManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.RadioButtonChecked
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mapbox.geojson.Point
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Where the map starts before anything is chosen: your last known position, zoomed out. */
@SuppressLint("MissingPermission")
private fun startCamera(ctx: android.content.Context): CameraTarget {
    val here = if (RecordService.hasLocation(ctx)) runCatching {
        val lm = ctx.getSystemService(LocationManager::class.java)
        lm.getProviders(true).mapNotNull { lm.getLastKnownLocation(it) }.maxByOrNull { it.time }
    }.getOrNull() else null
    return if (here != null) CameraTarget(Point.fromLngLat(here.longitude, here.latitude), 3.6)
    else CameraTarget(Point.fromLngLat(-80.0, 43.0), 3.0)
}

private val MiniBarHeight = 84.dp

/** The map with a sheet over it and the tab bar. Drag the sheet down for a full-screen map. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Home(onRecord: () -> Unit, onAccount: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val live by RecordService.live.collectAsState()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var resort by remember { mutableStateOf<Resort?>(null) }
    var paperMap by remember { mutableStateOf<Resort?>(null) }
    var replay by remember { mutableLongStateOf(0L) }
    var sharing by remember { mutableLongStateOf(0L) }
    var day by remember { mutableLongStateOf(0L) }
    var refresh by remember { mutableIntStateOf(0) }
    var look by remember { mutableStateOf(Prefs.look(ctx)) }
    var showSki by remember { mutableStateOf(true) }
    var threeD by remember { mutableStateOf(false) }
    var options by remember { mutableStateOf(false) }
    var bearing by remember { mutableDoubleStateOf(0.0) }
    var north by remember { mutableIntStateOf(0) }
    var ski by remember { mutableStateOf<SkiMap?>(null) }
    var skiError by remember { mutableStateOf<String?>(null) }
    var dayData by remember { mutableStateOf<Pair<List<List<Pt>>, Stats>?>(null) }
    var camera by remember { mutableStateOf<CameraTarget?>(startCamera(ctx)) }
    val social by Cloud.state.collectAsState()

    val sheet = rememberBottomSheetScaffoldState(rememberStandardBottomSheetState(skipHiddenState = false))
    val screen = LocalConfiguration.current.screenHeightDp.dp
    val peek = screen * 0.5f
    val hidden = sheet.bottomSheetState.targetValue == SheetValue.Hidden
    val expanded = sheet.bottomSheetState.targetValue == SheetValue.Expanded
    val inset = with(LocalDensity.current) { (if (hidden) MiniBarHeight else peek).toPx() }

    fun half() = scope.launch { runCatching { sheet.bottomSheetState.partialExpand() } }
    fun expand() = scope.launch { runCatching { sheet.bottomSheetState.expand() } }
    fun hide() = scope.launch { runCatching { sheet.bottomSheetState.hide() } }

    BackHandler(resort != null || day != 0L || tab != 0 || hidden || expanded) {
        when {
            expanded || hidden -> half()
            day != 0L -> day = 0
            resort != null -> resort = null
            else -> tab = 0
        }
    }

    LaunchedEffect(resort) {
        ski = null
        skiError = null
        val r = resort ?: return@LaunchedEffect
        camera = CameraTarget(Point.fromLngLat(r.lon, r.lat), 12.0)
        runCatching { withContext(Dispatchers.IO) { Resorts.skiMap(ctx, r) } }
            .onSuccess { ski = it }.onFailure { skiError = it.message }
    }
    LaunchedEffect(day) {
        dayData = null
        if (day != 0L) dayData = withContext(Dispatchers.Default) { Days.load(ctx, day).let { it to Tracks.analyze(it) } }
    }
    val route = remember(dayData) { dayData?.let { routeJson(it.first, it.second) } }
    val fit = remember(ski, dayData) {
        val d = dayData
        val b = ski?.box
        when {
            d != null -> corners(d.first)
            b != null && b.size == 4 -> listOf(Point.fromLngLat(b[0], b[1]), Point.fromLngLat(b[2], b[3]))
            else -> emptyList()
        }
    }
    val title = when {
        day != 0L -> dayName(day)
        resort != null -> resort!!.name
        else -> listOf("Logbook", "Guide", "Friends")[tab]
    }

    Scaffold(
        containerColor = N.Bg,
        contentWindowInsets = WindowInsets(0),
        bottomBar = {
            TabBar(
                tab = tab, onTab = resort == null && day == 0L, recording = live.recording,
                onSelect = { i -> tab = i; resort = null; day = 0; half() }, onRecord = onRecord, onAccount = onAccount
            )
        }
    ) { inner ->
        Box(Modifier.fillMaxSize().padding(bottom = inner.calculateBottomPadding())) {
            BottomSheetScaffold(
                modifier = Modifier.fillMaxSize(),
                scaffoldState = sheet,
                sheetPeekHeight = peek,
                sheetContainerColor = N.Bg,
                sheetContentColor = N.Text,
                sheetShadowElevation = 0.dp,
                sheetShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                sheetDragHandle = {
                    Box(Modifier.padding(top = 10.dp, bottom = 6.dp).size(width = 40.dp, height = 4.dp).clip(CircleShape).background(N.Faint))
                },
                containerColor = N.Bg,
                sheetContent = {
                    Box(Modifier.fillMaxWidth().fillMaxHeight(0.94f)) {
                        AnimatedContent(Triple(tab, resort, day), label = "sheet") { (t, r, d) ->
                            when {
                                d != 0L -> DayContent(d, dayData?.takeIf { day == d }, onBack = { day = 0 }, onDeleted = { day = 0; refresh++ }, onReplay = { replay = d }, onShare = { sharing = d })
                                r != null -> ResortContent(
                                    r, ski, skiError, onBack = { resort = null },
                                    onExplore = { hide() }, onPaperMap = { paperMap = r }
                                )
                                t == 0 -> LogbookContent(refresh + live.id.hashCode(), onOpen = { day = it }, onRecord = onRecord, onPlan = { tab = 1 }, onImported = { refresh++ })
                                t == 1 -> GuideContent(onOpen = { resort = it }, onSearchOpen = { expand() })
                                else -> FriendsContent(refresh, onLocate = { camera = CameraTarget(Point.fromLngLat(it.lon, it.lat), 15.0); half() })
                            }
                        }
                    }
                }
            ) {
                Box(Modifier.fillMaxSize()) {
                    if (mapReady(ctx)) {
                        NivoMap(
                            Modifier.fillMaxSize(), look, threeD && resort != null,
                            ski = if (showSki && resort != null) ski?.geoJson else null,
                            route = route, friends = friendsJson(social.friends), fit = fit, showMe = RecordService.hasLocation(ctx),
                            camera = camera, bottomInset = inset, north = north, onBearing = { bearing = it }
                        )
                    } else Box(Modifier.fillMaxSize().background(Color(0xFF26353F)))
                    MapControls(
                        Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(12.dp),
                        onOptions = { options = true }, threeD = if (resort != null) threeD else null,
                        onThreeD = { threeD = !threeD }, bearing = bearing, onNorth = { north++ }
                    )
                    if (resort != null || day != 0L) Box(Modifier.align(Alignment.TopStart).statusBarsPadding().padding(12.dp)) {
                        MapButton("Back", { if (day != 0L) day = 0 else resort = null }, icon = Icons.AutoMirrored.Filled.ArrowBack)
                    }
                    if (hidden) MiniBar(title, Modifier.align(Alignment.BottomCenter)) { half() }
                }
            }
        }
        if (options) MapOptionsSheet(
            look, showSki, onLook = { look = it; Prefs.setLook(ctx, it); options = false },
            onSki = { showSki = it }, onDismiss = { options = false }
        )
    }
    paperMap?.let { PaperMapScreen(it) { paperMap = null } }
    if (replay != 0L) dayData?.takeIf { day == replay }?.let { ReplayScreen(replay, it.first, it.second) { replay = 0 } }
    if (sharing != 0L) dayData?.takeIf { day == sharing }?.let { ShareStatsScreen(sharing, it.first, it.second) { sharing = 0 } }
}

/** What's left of the sheet in full-screen map mode. Tap or swipe up to bring it back. */
@Composable
private fun MiniBar(title: String, modifier: Modifier, onOpen: () -> Unit) {
    Column(
        modifier.fillMaxWidth().height(MiniBarHeight).clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(N.Bg)
            .clickable(onClick = onOpen)
            .pointerInput(Unit) { detectVerticalDragGestures { _, drag -> if (drag < -8) onOpen() } }
            .semantics { contentDescription = "Show $title" },
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(Modifier.padding(top = 10.dp, bottom = 10.dp).size(width = 40.dp, height = 4.dp).clip(CircleShape).background(N.Faint))
        Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(Icons.Outlined.KeyboardArrowUp, null, tint = N.Sub)
        }
    }
}

/** Logbook, Guide, a big Record button in the middle, Friends and You. */
@Composable
private fun TabBar(tab: Int, onTab: Boolean, recording: Boolean, onSelect: (Int) -> Unit, onRecord: () -> Unit, onAccount: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(N.Nav).navigationBarsPadding().height(80.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        TabItem("Logbook", Icons.AutoMirrored.Filled.MenuBook, tab == 0 && onTab, Modifier.weight(1f)) { onSelect(0) }
        TabItem("Guide", Icons.Filled.Map, tab == 1 && onTab, Modifier.weight(1f)) { onSelect(1) }
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            Column(
                Modifier.clip(RoundedCornerShape(16.dp)).clickable(onClick = onRecord).padding(horizontal = 6.dp, vertical = 2.dp)
                    .semantics { contentDescription = "Record" },
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(Modifier.size(52.dp).clip(CircleShape).background(if (recording) N.Red else N.Blue), contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.RadioButtonChecked, null, Modifier.size(30.dp), tint = if (recording) Color.White else N.OnBlue)
                }
                Text(if (recording) "Recording" else "Record", fontSize = 13.sp, color = if (recording) N.Red else N.Blue, fontWeight = FontWeight.SemiBold)
            }
        }
        TabItem("Friends", Icons.Filled.Group, tab == 2 && onTab, Modifier.weight(1f)) { onSelect(2) }
        Box(Modifier.weight(1f).clickable(onClick = onAccount).semantics { contentDescription = "Account" }, contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Avatar(Prefs.name(LocalContext.current), 30.dp)
                Spacer(Modifier.height(6.dp))
                Text("You", fontSize = 14.sp, color = N.Sub)
            }
        }
    }
}

@Composable
private fun TabItem(label: String, icon: ImageVector, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.clickable(onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(width = 60.dp, height = 32.dp).clip(CircleShape).background(if (selected) N.Indicator else Color.Transparent),
            contentAlignment = Alignment.Center
        ) { Icon(icon, null, tint = if (selected) N.Blue else N.Sub) }
        Spacer(Modifier.height(4.dp))
        Text(label, fontSize = 14.sp, color = if (selected) N.Blue else N.Sub, maxLines = 1)
    }
}
