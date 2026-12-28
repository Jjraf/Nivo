package com.jjraf.nivo

import com.mapbox.maps.extension.style.layers.generated.LineLayer
import com.mapbox.maps.extension.style.layers.getLayerAs
import androidx.compose.runtime.SideEffect
import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.runtime.DisposableEffect
import com.mapbox.bindgen.Value
import com.mapbox.common.NetworkRestriction
import com.mapbox.common.TileRegionLoadOptions
import com.mapbox.common.TileStore
import com.mapbox.geojson.Point
import com.mapbox.geojson.Polygon
import com.mapbox.maps.CameraOptions
import com.mapbox.maps.EdgeInsets
import com.mapbox.maps.GlyphsRasterizationMode
import com.mapbox.maps.MapInitOptions
import com.mapbox.maps.MapView
import com.mapbox.maps.OfflineManager
import com.mapbox.maps.Style
import com.mapbox.maps.StylePackLoadOptions
import com.mapbox.maps.TilesetDescriptorOptions
import com.mapbox.maps.extension.style.expressions.generated.Expression
import com.mapbox.maps.extension.style.layers.addLayer
import com.mapbox.maps.extension.style.layers.addLayerBelow
import com.mapbox.maps.extension.style.layers.generated.circleLayer
import com.mapbox.maps.extension.style.layers.generated.lineLayer
import com.mapbox.maps.extension.style.layers.generated.rasterLayer
import com.mapbox.maps.extension.style.layers.generated.symbolLayer
import com.mapbox.maps.extension.style.layers.properties.generated.CirclePitchAlignment
import com.mapbox.maps.extension.style.layers.properties.generated.LineCap
import com.mapbox.maps.extension.style.layers.properties.generated.LineJoin
import com.mapbox.maps.extension.style.layers.properties.generated.SymbolPlacement
import com.mapbox.maps.extension.style.sources.addSource
import com.mapbox.maps.extension.style.sources.generated.GeoJsonSource
import com.mapbox.maps.extension.style.sources.generated.geoJsonSource
import com.mapbox.maps.extension.style.sources.generated.rasterDemSource
import com.mapbox.maps.extension.style.sources.generated.rasterSource
import com.mapbox.maps.extension.style.sources.getSourceAs
import com.mapbox.maps.extension.style.terrain.generated.setTerrain
import com.mapbox.maps.extension.style.terrain.generated.terrain
import com.mapbox.maps.plugin.animation.easeTo
import com.mapbox.maps.plugin.locationcomponent.createDefault2DPuck
import com.mapbox.maps.plugin.locationcomponent.location
import com.mapbox.maps.plugin.scalebar.scalebar
import com.mapbox.maps.plugin.viewport.data.FollowPuckViewportStateOptions
import com.mapbox.maps.plugin.viewport.viewport
import kotlin.math.cos
import kotlin.math.max

enum class MapLook(val label: String, val subtitle: String, val uri: String) {
    Dark("Basic", "Lifts & facilities", Style.DARK),
    Topo("Topo", "Terrain and contour lines", Style.OUTDOORS),
    /** Free Sentinel-2 photos laid over the dark style, because Mapbox's own need a payment card. */
    Satellite("Satellite", "Satellite imagery", Style.DARK)
}

fun mapReady(c: Context) = c.getString(R.string.mapbox_access_token).startsWith("pk.")

/** Somewhere to fly the camera to. A new object moves it again, even to the same place. */
class CameraTarget(val point: Point, val zoom: Double)

private const val EMPTY = """{"type":"FeatureCollection","features":[]}"""

/** The one map used everywhere. Everything passed in can change while it's on screen. */
@Composable
fun NivoMap(
    modifier: Modifier = Modifier,
    look: MapLook = MapLook.Dark,
    threeD: Boolean = false,
    /** GeoJSON from Resorts.skiMap. */
    ski: String? = null,
    /** GeoJSON from routeJson. */
    route: String? = null,
    /** GeoJSON from friendsJson. */
    friends: String? = null,
    /** A single moving dot, for replays. */
    dot: Point? = null,
    /** Replays: the whole day as one GeoJSON line, colour steps along it, and how much of it is drawn (0 to 1). */
    replayLine: String? = null,
    replayColors: List<Pair<Double, String>> = emptyList(),
    replayProgress: Double = 0.0,
    /** Replays: a camera moved every frame. */
    chase: CameraOptions? = null,
    center: Point? = null,
    /** Zoom to show all of these. */
    fit: List<Point> = emptyList(),
    showMe: Boolean = false,
    /** Follow your position. Raise the number to go back to it after moving the map. */
    follow: Int = 0,
    camera: CameraTarget? = null,
    /** Pixels hidden at the bottom by a sheet, kept clear when zooming to something. */
    bottomInset: Float = 0f,
    /** Raise to turn the map back to north. */
    north: Int = 0,
    onBearing: (Double) -> Unit = {}
) {
    val ctx = LocalContext.current
    val view = remember {
        MapView(ctx, MapInitOptions(ctx, styleUri = null, textureView = true)).apply {
            scalebar.enabled = false
            center?.let { mapboxMap.setCamera(CameraOptions.Builder().center(it).zoom(12.5).build()) }
        }
    }
    var style by remember { mutableStateOf<Style?>(null) }

    AndroidView({ view }, modifier)

    DisposableEffect(view) {
        val c = view.mapboxMap.subscribeCameraChanged { onBearing(view.mapboxMap.cameraState.bearing) }
        onDispose { c.cancel() }
    }
    LaunchedEffect(north) { if (north > 0) view.mapboxMap.easeTo(CameraOptions.Builder().bearing(0.0).build()) }
    LaunchedEffect(camera) {
        // Waits for the map to have a size, or the sheet padding can be bigger than the map.
        camera?.let { c ->
            view.mapboxMap.whenSizeReady {
                val pad = minOf(bottomInset.toDouble(), view.height * 0.7)
                view.mapboxMap.setCamera(CameraOptions.Builder().center(c.point).zoom(c.zoom).padding(EdgeInsets(0.0, 0.0, pad, 0.0)).build())
            }
        }
    }

    LaunchedEffect(look) {
        style = null
        view.mapboxMap.loadStyle(look.uri) {
            if (look != MapLook.Topo) paintDark(it)
            if (look == MapLook.Satellite) addPhotos(it)
            addNivoLayers(it)
            style = it
        }
    }
    LaunchedEffect(style, ski) { style?.getSourceAs<GeoJsonSource>("ski")?.data(ski ?: EMPTY) }
    LaunchedEffect(style, route) { style?.getSourceAs<GeoJsonSource>("route")?.data(route ?: EMPTY) }
    LaunchedEffect(style, friends) { style?.getSourceAs<GeoJsonSource>("friends")?.data(friends ?: EMPTY) }
    LaunchedEffect(style, dot) {
        style?.getSourceAs<GeoJsonSource>("dot")?.data(dot?.let { """{"type":"Point","coordinates":[${it.longitude()},${it.latitude()}]}""" } ?: EMPTY)
    }
    LaunchedEffect(style, replayLine, replayColors) {
        val s = style ?: return@LaunchedEffect
        s.getSourceAs<GeoJsonSource>("replay")?.data(replayLine ?: EMPTY)
        if (replayColors.isNotEmpty()) s.getLayerAs<LineLayer>("replay")?.lineGradient(
            Expression.step(Expression.lineProgress(), Expression.color(android.graphics.Color.parseColor(replayColors.first().second)),
                *replayColors.drop(1).flatMap { (at, c) -> listOf(Expression.literal(at), Expression.color(android.graphics.Color.parseColor(c))) }.toTypedArray())
        )
    }
    SideEffect {
        style?.getLayerAs<LineLayer>("replay")?.lineTrimOffset(listOf(replayProgress.coerceIn(0.0, 1.0), 1.0))
        chase?.let { view.mapboxMap.setCamera(it) }
    }
    LaunchedEffect(style, threeD) {
        val s = style ?: return@LaunchedEffect
        if (threeD) s.setTerrain(terrain("dem") { exaggeration(1.3) }) else s.setStyleTerrain(Value.nullValue())
        view.mapboxMap.easeTo(CameraOptions.Builder().pitch(if (threeD) 62.0 else 0.0).build())
    }
    LaunchedEffect(fit) {
        if (fit.size > 1) view.mapboxMap.whenSizeReady {
            view.mapboxMap.setCamera(
                view.mapboxMap.cameraForCoordinates(
                    fit, CameraOptions.Builder().build(), EdgeInsets(160.0, 60.0, minOf(bottomInset.toDouble(), view.height * 0.7) + 40.0, 110.0), 16.0, null
                )
            )
        }
    }
    LaunchedEffect(showMe, follow) {
        view.location.updateSettings {
            enabled = showMe
            locationPuck = createDefault2DPuck(withBearing = false)
        }
        if (showMe && follow > 0) {
            // Moving the map by hand stops the following on its own.
            view.viewport.transitionTo(
                view.viewport.makeFollowPuckViewportState(
                    FollowPuckViewportStateOptions.Builder().zoom(14.5).pitch(0.0).bearing(null).build()
                )
            )
        }
    }
}

/** Mapbox's dark style is nearly black. This lights it fully and gives it Nivo's own slate colours. */
internal fun paintDark(s: Style) {
    Value.fromJson(
        """[{"id":"ambient","type":"ambient","properties":{"color":"#ffffff","intensity":1}},""" +
            """{"id":"sun","type":"directional","properties":{"color":"#ffffff","intensity":0}}]"""
    ).value?.let { s.setStyleLights(it) }
    fun set(layer: String, property: String, color: String) = s.setStyleLayerProperty(layer, property, Value(color))
    s.styleLayers.forEach { l ->
        val id = l.id
        when (l.type) {
            "background" -> set(id, "background-color", "#26353F")
            "fill" -> when {
                "water" in id -> set(id, "fill-color", "#16283F")
                "building" in id -> set(id, "fill-color", "#46606F")
                "land" in id || "park" in id -> set(id, "fill-color", "#24433F")
            }
            "symbol" -> {
                set(id, "text-color", "#D3DEE2")
                set(id, "text-halo-color", "#1B2830")
            }
            "line" -> when {
                "water" in id -> set(id, "line-color", "#16283F")
                "road" in id || "bridge" in id || "tunnel" in id || "path" in id -> set(id, "line-color", "#4C626E")
            }
        }
    }
}

private fun addPhotos(s: Style) {
    s.addSource(rasterSource("photos") {
        tiles(listOf("https://tiles.maps.eox.at/wmts/1.0.0/s2cloudless-2024_3857/default/g/{z}/{y}/{x}.jpg"))
        tileSize(256)
        maxzoom(14)
        attribution("EOxCloudless https://cloudless.eox.at (Contains modified Copernicus Sentinel data 2024)")
    })
    // Under the roads and names, over the plain ground colours.
    val firstRoad = s.styleLayers.firstOrNull { it.type == "line" && ("road" in it.id || "tunnel" in it.id) }?.id
    val photos = rasterLayer("photos", "photos") { rasterEmissiveStrength(1.0) }
    if (firstRoad != null) s.addLayerBelow(photos, firstRoad) else s.addLayer(photos)
}

internal fun addNivoLayers(s: Style) {
    s.addSource(rasterDemSource("dem") { url("mapbox://mapbox.mapbox-terrain-dem-v1"); tileSize(514) })
    s.addSource(geoJsonSource("ski") { data(EMPTY) })
    s.addSource(geoJsonSource("route") { data(EMPTY) })
    val isLift = Expression.eq(Expression.get("lift"), Expression.literal(true))
    val isTrail = Expression.neq(Expression.get("lift"), Expression.literal(true))
    s.addLayer(lineLayer("trails", "ski") {
        filter(isTrail)
        lineColor(Expression.get("color"))
        lineWidth(2.5)
        lineOpacity(0.85)
        lineEmissiveStrength(1.0)
        lineCap(LineCap.ROUND)
        lineJoin(LineJoin.ROUND)
    })
    s.addLayer(lineLayer("lifts", "ski") {
        filter(isLift)
        lineColor(Expression.get("color"))
        lineWidth(3.0)
        lineEmissiveStrength(1.0)
        lineCap(LineCap.ROUND)
    })
    s.addLayer(lineLayer("route-edge", "route") {
        lineColor("#0B1416")
        lineWidth(7.0)
        lineOpacity(0.7)
        lineEmissiveStrength(1.0)
        lineCap(LineCap.ROUND)
        lineJoin(LineJoin.ROUND)
    })
    s.addLayer(lineLayer("route", "route") {
        lineColor(Expression.get("color"))
        lineWidth(4.0)
        lineEmissiveStrength(1.0)
        lineCap(LineCap.ROUND)
        lineJoin(LineJoin.ROUND)
    })
    s.addSource(geoJsonSource("replay") { data(EMPTY); lineMetrics(true) })
    s.addLayer(lineLayer("replay", "replay") {
        lineWidth(6.0); lineCap(LineCap.ROUND); lineJoin(LineJoin.ROUND); lineEmissiveStrength(1.0)
        lineTrimOffset(listOf(0.0, 1.0))
    })
    s.addSource(geoJsonSource("dot") { data(EMPTY) })
    s.addLayer(circleLayer("dot", "dot") {
        circleRadius(9.0)
        circleColor("#FFFFFF")
        circleStrokeColor("#2671CB")
        circleStrokeWidth(5.0)
        circleEmissiveStrength(1.0)
        circlePitchAlignment(CirclePitchAlignment.VIEWPORT)
    })
    s.addSource(geoJsonSource("friends") { data(EMPTY) })
    s.addLayer(circleLayer("friend-dots", "friends") {
        circleRadius(15.0)
        circleColor("#F5B95C")
        circleStrokeColor("#0B1416")
        circleStrokeWidth(2.5)
        circleEmissiveStrength(1.0)
        circlePitchAlignment(CirclePitchAlignment.VIEWPORT)
    })
    s.addLayer(symbolLayer("friend-initials", "friends") {
        textField(Expression.get("initials"))
        textSize(13.0)
        textColor("#2A1A05")
        textFont(listOf("DIN Pro Bold", "Arial Unicode MS Bold"))
        textAllowOverlap(true)
        textIgnorePlacement(true)
        textEmissiveStrength(1.0)
    })
    s.addLayer(symbolLayer("friend-names", "friends") {
        textField(Expression.get("label"))
        textSize(13.0)
        textOffset(listOf(0.0, 2.0))
        textColor("#FFFFFF")
        textHaloColor("#0B1416")
        textHaloWidth(1.6)
        textAllowOverlap(true)
        textEmissiveStrength(1.0)
    })
    s.addLayer(symbolLayer("ski-names", "ski") {
        symbolPlacement(SymbolPlacement.LINE)
        textField(Expression.get("name"))
        textSize(12.0)
        textColor("#FFFFFF")
        textHaloColor("#0B1416")
        textHaloWidth(1.6)
        textEmissiveStrength(1.0)
        minZoom(12.5)
    })
}

private fun hex(kind: Int) = when (kind) { 1 -> "#A0C8FE"; 2 -> "#F5B95C"; else -> "#8AA0A6" }

/** Friends who are recording, as dots with their initials. */
fun friendsJson(friends: List<Friend>): String? {
    val live = friends.filter { it.live }
    if (live.isEmpty()) return null
    return live.joinToString(",", """{"type":"FeatureCollection","features":[""", "]}") { f ->
        val sp = f.spot!!
        val initials = f.name.split(" ").filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1).uppercase() }.ifBlank { "?" }
        val label = org.json.JSONObject.quote(f.name.substringBefore(" ") + (if (sp.state.isNotBlank()) " · " + sp.state else ""))
        """{"type":"Feature","properties":{"initials":${org.json.JSONObject.quote(initials)},"label":$label},"geometry":{"type":"Point","coordinates":[${sp.lon},${sp.lat}]}}"""
    }
}

/** A recording as coloured lines, thinned so a whole day stays quick to draw. */
fun routeJson(chunks: List<List<Pt>>, stats: Stats): String {
    val step = max(1, chunks.sumOf { it.size } / 4000)
    val out = StringBuilder("""{"type":"FeatureCollection","features":[""")
    var first = true
    fun flush(kind: Int, pts: List<Pt>) {
        if (pts.size < 2) return
        if (!first) out.append(',')
        first = false
        out.append("""{"type":"Feature","properties":{"color":"${hex(kind)}"},"geometry":{"type":"LineString","coordinates":[""")
        pts.joinTo(out, ",") { "[${it.lon},${it.lat}]" }
        out.append("]}}")
    }
    chunks.forEachIndexed { c, pts ->
        val legs = stats.legs.filter { it.chunk == c }
        var kind = -1
        var line = ArrayList<Pt>()
        pts.forEachIndexed { i, p ->
            val leg = legs.firstOrNull { i > it.from && i <= it.to }
            val k = if (leg == null) 0 else if (leg.isRun) 1 else 2
            if (k != kind) {
                val last = line.lastOrNull()
                flush(kind, line)
                line = ArrayList()
                last?.let { line.add(it) }
                kind = k
                line.add(p)
            } else if (i % step == 0 || i == pts.lastIndex) line.add(p)
        }
        flush(kind, line)
    }
    return out.append("]}").toString()
}

/** Corner points of a recording, for zooming to it. */
fun corners(chunks: List<List<Pt>>): List<Point> {
    val all = chunks.flatten()
    if (all.isEmpty()) return emptyList()
    return listOf(
        Point.fromLngLat(all.minOf { it.lon }, all.minOf { it.lat }),
        Point.fromLngLat(all.maxOf { it.lon }, all.maxOf { it.lat })
    )
}

/** Downloads one resort in one map look. About 6 km each way, to stay far inside Mapbox's free allowance. */
object Offline {
    private const val HALF_KM = 6.0
    private fun sp(c: Context) = c.getSharedPreferences("offline", Context.MODE_PRIVATE)
    private fun id(r: Resort, look: MapLook) = "${r.key}-${look.name}"

    fun has(c: Context, r: Resort, look: MapLook) = sp(c).getBoolean(id(r, look), false)

    /** onProgress gets 0-100. onDone gets null when it worked, otherwise what went wrong. Both on the main thread. */
    fun download(c: Context, r: Resort, look: MapLook, onProgress: (Int) -> Unit, onDone: (String?) -> Unit) {
        val main = c.mainExecutor
        val manager = OfflineManager()
        val dLat = HALF_KM / 111.32
        val dLon = dLat / cos(Math.toRadians(r.lat))
        fun at(x: Int, y: Int) = Point.fromLngLat(r.lon + x * dLon, r.lat + y * dLat)
        val box = Polygon.fromLngLats(listOf(listOf(at(-1, -1), at(1, -1), at(1, 1), at(-1, 1), at(-1, -1))))

        val style = StylePackLoadOptions.Builder()
            .glyphsRasterizationMode(GlyphsRasterizationMode.IDEOGRAPHS_RASTERIZED_LOCALLY)
            .build()
        manager.loadStylePack(look.uri, style, {}) { pack ->
            pack.error?.let { e -> main.execute { onDone(e.message) }; return@loadStylePack }
            val tiles = manager.createTilesetDescriptor(
                TilesetDescriptorOptions.Builder().styleURI(look.uri).minZoom(6).maxZoom(15).build()
            )
            val options = TileRegionLoadOptions.Builder()
                .geometry(box)
                .descriptors(listOf(tiles))
                .acceptExpired(true)
                .networkRestriction(NetworkRestriction.NONE)
                .build()
            TileStore.create().loadTileRegion(id(r, look), options, { p ->
                val pct = if (p.requiredResourceCount > 0) (p.completedResourceCount * 100 / p.requiredResourceCount).toInt() else 0
                main.execute { onProgress(pct) }
            }) { region ->
                main.execute {
                    val e = region.error
                    if (e == null) sp(c).edit().putBoolean(id(r, look), true).apply()
                    onDone(e?.message)
                }
            }
        }
    }

    fun remove(c: Context, r: Resort) {
        MapLook.entries.forEach {
            if (has(c, r, it)) TileStore.create().removeTileRegion(id(r, it))
            sp(c).edit().remove(id(r, it)).apply()
        }
    }
}
