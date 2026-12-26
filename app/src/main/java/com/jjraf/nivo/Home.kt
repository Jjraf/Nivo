package com.jjraf.nivo

import android.annotation.SuppressLint
import android.location.LocationManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.outlined.RadioButtonChecked
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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

/** The map with a sheet over it, three tabs and the Record button, like the reference app. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Home(onRecord: () -> Unit, onAccount: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val live by RecordService.live.collectAsState()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var resort by remember { mutableStateOf<Resort?>(null) }
    var day by remember { mutableLongStateOf(0L) }
    var refresh by remember { mutableIntStateOf(0) }
    var look by remember { mutableStateOf(Prefs.look(ctx)) }
    var showSki by remember { mutableStateOf(true) }
    var threeD by remember { mutableStateOf(false) }
    var options by remember { mutableStateOf(false) }
    var bearing by remember { mutableDoubleStateOf(0.0) }
    var north by remember { mutableIntStateOf(0) }
    var low by remember { mutableStateOf(false) }
    var ski by remember { mutableStateOf<SkiMap?>(null) }
    var skiError by remember { mutableStateOf<String?>(null) }
    var dayData by remember { mutableStateOf<Pair<List<List<Pt>>, Stats>?>(null) }
    var camera by remember { mutableStateOf<CameraTarget?>(startCamera(ctx)) }

    val sheet = rememberBottomSheetScaffoldState()
    val screen = LocalConfiguration.current.screenHeightDp.dp
    val peek = if (low) 230.dp else screen * 0.5f
    val inset = with(LocalDensity.current) { peek.toPx() }
    val expanded = sheet.bottomSheetState.targetValue == SheetValue.Expanded
    LaunchedEffect(expanded) { if (expanded) low = false }

    fun collapse() = scope.launch { runCatching { sheet.bottomSheetState.partialExpand() } }
    fun expand() = scope.launch { runCatching { sheet.bottomSheetState.expand() } }

    BackHandler(resort != null || day != 0L || tab != 0 || low || expanded) {
        when {
            expanded -> collapse()
            low -> low = false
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

    Scaffold(
        containerColor = N.Bg,
        contentWindowInsets = WindowInsets(0),
        bottomBar = { NavBar(tab, resort == null && day == 0L) { i -> tab = i; resort = null; day = 0; low = false; collapse() } }
    ) { inner ->
    Box(Modifier.fillMaxSize().padding(bottom = inner.calculateBottomPadding())) {
        Box(Modifier.fillMaxSize()) {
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
                                d != 0L -> DayContent(d, dayData?.takeIf { day == d }, onBack = { day = 0 }, onDeleted = { day = 0; refresh++ })
                                r != null -> ResortContent(
                                    r, ski, skiError, onBack = { resort = null },
                                    onExplore = { scope.launch { runCatching { sheet.bottomSheetState.partialExpand() }; low = true } }, onExpand = { expand() }
                                )
                                t == 0 -> LogbookContent(
                                    refresh + live.id.hashCode(), onOpen = { day = it }, onRecord = onRecord,
                                    onAccount = onAccount, onPlan = { tab = 1 }
                                )
                                t == 1 -> GuideContent(onOpen = { resort = it }, onAccount = onAccount, onSearchOpen = { expand() })
                                else -> FriendsContent(refresh, onAccount)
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
                            route = route, fit = fit, showMe = RecordService.hasLocation(ctx),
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
                }
            }
        }
        RecordFab(
            Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 16.dp),
            small = expanded, recording = live.recording, onClick = onRecord
        )
        if (options) MapOptionsSheet(
            look, showSki, onLook = { look = it; Prefs.setLook(ctx, it); options = false },
            onSki = { showSki = it }, onDismiss = { options = false }
        )
    }
    }
}

@Composable
private fun NavBar(tab: Int, onTab: Boolean, onSelect: (Int) -> Unit) {
    NavigationBar(containerColor = N.Nav, tonalElevation = 0.dp) {
        val colors = NavigationBarItemDefaults.colors(
            selectedIconColor = N.Blue, selectedTextColor = N.Blue, indicatorColor = N.Indicator,
            unselectedIconColor = N.Sub, unselectedTextColor = N.Sub
        )
        listOf(
            Triple("Logbook", Icons.AutoMirrored.Filled.MenuBook, 0),
            Triple("Guide", Icons.Filled.Map, 1),
            Triple("Friends", Icons.Filled.Group, 2)
        ).forEach { (label, icon, i) ->
            NavigationBarItem(
                selected = tab == i && onTab, onClick = { onSelect(i) },
                icon = { Icon(icon, null) }, label = { Text(label, fontSize = 15.sp) }, colors = colors
            )
        }
    }
}

@Composable
private fun RecordFab(modifier: Modifier, small: Boolean, recording: Boolean, onClick: () -> Unit) {
    ExtendedFloatingActionButton(
        onClick = onClick, expanded = !small, modifier = modifier.height(64.dp).semantics { contentDescription = "Record" },
        containerColor = N.Blue, contentColor = N.OnBlue, shape = RoundedCornerShape(22.dp),
        icon = { Icon(Icons.Outlined.RadioButtonChecked, null, Modifier.size(30.dp), tint = if (recording) Color(0xFFD32F2F) else N.OnBlue) },
        text = { Text(if (recording) "Recording" else "Record", fontSize = 20.sp, fontWeight = FontWeight.SemiBold) }
    )
}
