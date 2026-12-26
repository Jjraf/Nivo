package com.jjraf.nivo

import android.annotation.SuppressLint
import android.content.Context
import android.location.LocationManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

data class Resort(val name: String, val place: String, val lat: Double, val lon: Double) {
    /** Stable id for files on the phone. */
    val key get() = String.format(Locale.US, "%.3f_%.3f", lat, lon)
}

data class SnowDay(val date: String, val snowCm: Double, val gustKmh: Double, val high: Double, val low: Double)

/** Lifts and trails ready to draw, plus what's in them. */
data class SkiMap(val geoJson: String, val lifts: Int, val trails: Int, /** west, south, east, north */ val box: List<Double>)

/** Resort list, forecasts (Open-Meteo) and lifts and trails (OpenStreetMap). All free, no account. */
object Resorts {
    private fun sp(c: Context) = c.getSharedPreferences("resorts", Context.MODE_PRIVATE)

    fun saved(c: Context): List<Resort> = runCatching {
        val a = JSONArray(sp(c).getString("list", "[]"))
        (0 until a.length()).map { a.getJSONObject(it) }
            .map { Resort(it.getString("name"), it.getString("place"), it.getDouble("lat"), it.getDouble("lon")) }
    }.getOrDefault(emptyList())

    fun setSaved(c: Context, r: Resort, keep: Boolean) {
        val list = saved(c).filter { it.key != r.key } + if (keep) listOf(r) else emptyList()
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("name", it.name).put("place", it.place).put("lat", it.lat).put("lon", it.lon)) }
        sp(c).edit().putString("list", a.toString()).apply()
    }

    /**
     * A name usually finds the town, which can be 10 km from the slopes. So ski areas around the best
     * match come first, the ones sharing its name on top, and the plain matches after them.
     */
    fun search(text: String): List<Resort> {
        val places = findPlaces(text)
        val best = places.firstOrNull() ?: return emptyList()
        val words = text.lowercase().split(Regex("[^\\p{L}]+")).filter { it.length > 2 && it !in setOf("ski", "mont", "mount", "resort") }
        val areas = runCatching { skiAreas(best.lat, best.lon, 20_000) }.getOrDefault(emptyList())
            .sortedByDescending { (r, _) -> words.any { it in r.name.lowercase() } }
            .map { (r, km) -> r.copy(place = "Ski area, $km km from ${best.name}") }
        return (areas + places).distinctBy { it.key }
    }

    /** Only called when Search is pressed: the service doesn't allow search-as-you-type. */
    private fun findPlaces(text: String): List<Resort> {
        val a = JSONArray(
            Net.get("https://nominatim.openstreetmap.org/search?format=jsonv2&limit=5&accept-language=en&q=${Net.enc(text)}")
        )
        return (0 until a.length()).map { a.getJSONObject(it) }.map {
            val full = it.getString("display_name")
            val name = it.optString("name").ifBlank { full.substringBefore(",") }
            Resort(name, shortPlace(full), it.getDouble("lat"), it.getDouble("lon"))
        }.distinctBy { it.key }
    }

    /** Region and country from the end of a long address, skipping postcodes. */
    private fun shortPlace(full: String) =
        full.split(",").map { it.trim() }.filter { p -> p.none { it.isDigit() } }.drop(1).takeLast(2).joinToString(", ")

    @SuppressLint("MissingPermission")
    fun nearby(c: Context): List<Resort> {
        if (!RecordService.hasLocation(c)) error("Nivo doesn't have location access yet")
        val lm = c.getSystemService(LocationManager::class.java)
        val here = lm.getProviders(true).mapNotNull { lm.getLastKnownLocation(it) }.maxByOrNull { it.time }
            ?: error("your phone doesn't know where it is yet")
        return skiAreas(here.latitude, here.longitude, 80_000).map { (r, km) -> r.copy(place = "$km km away") }
    }

    /** Named ski areas with their distance in km, nearest first. */
    private fun skiAreas(lat0: Double, lon0: Double, radius: Int): List<Pair<Resort, Int>> {
        val around = "(around:$radius,$lat0,$lon0)"
        val json = overpass(
            "[out:json][timeout:30];(nwr[\"landuse\"=\"winter_sports\"][\"name\"]$around;" +
                "relation[\"site\"=\"piste\"][\"name\"]$around;);out center tags 40;"
        )
        val me = Pt(0, lat0, lon0, 0.0, 0.0, 0.0)
        return elements(json).filterNot { e ->
            // Cross-country centres aren't what you want lifts and snow for.
            Regex("ski de fond|nordic|cross.?country|langlauf|loipe", RegexOption.IGNORE_CASE)
                .containsMatchIn(e.getJSONObject("tags").getString("name"))
        }.mapNotNull { e ->
            val at = e.optJSONObject("center") ?: e
            if (!at.has("lat")) return@mapNotNull null
            val lat = at.getDouble("lat")
            val lon = at.getDouble("lon")
            val km = Tracks.meters(me, Pt(0, lat, lon, 0.0, 0.0, 0.0)) / 1000
            Resort(e.getJSONObject("tags").getString("name"), "", lat, lon) to km.toInt()
        }.sortedBy { it.second }.distinctBy { it.first.name }
    }

    // ---- Forecast

    fun forecast(c: Context, r: Resort): List<SnowDay> {
        val cache = File(File(c.cacheDir, "forecast").apply { mkdirs() }, "${r.key}.json")
        val fresh = System.currentTimeMillis() - cache.lastModified() < 3_600_000
        if (!fresh || !cache.exists()) {
            val url = "https://api.open-meteo.com/v1/forecast?latitude=${r.lat}&longitude=${r.lon}" +
                "&daily=snowfall_sum,wind_gusts_10m_max,temperature_2m_max,temperature_2m_min" +
                "&past_days=1&forecast_days=7&timezone=auto"
            val result = runCatching { Net.get(url).also { parseForecast(it) } }
            // Without signal, an old forecast from today or yesterday beats none.
            val tooOld = System.currentTimeMillis() - cache.lastModified() > 86_400_000
            if (result.isSuccess) cache.writeText(result.getOrThrow()) else if (tooOld) result.getOrThrow()
        }
        return parseForecast(cache.readText())
    }

    private fun parseForecast(json: String): List<SnowDay> {
        val d = JSONObject(json).getJSONObject("daily")
        val time = d.getJSONArray("time")
        fun v(name: String, i: Int) = d.getJSONArray(name).optDouble(i, 0.0)
        return (0 until time.length()).map {
            SnowDay(
                time.getString(it), v("snowfall_sum", it), v("wind_gusts_10m_max", it),
                v("temperature_2m_max", it), v("temperature_2m_min", it)
            )
        }
    }

    // ---- Lifts and trails

    private const val RADIUS_M = 7000

    private fun skiFile(c: Context, r: Resort) = File(File(c.filesDir, "ski").apply { mkdirs() }, "${r.key}.json")

    /** Read from the phone when possible, so a resort opened once works without signal. */
    fun skiMap(c: Context, r: Resort, refresh: Boolean = false): SkiMap {
        val f = skiFile(c, r)
        if (refresh || !f.exists()) {
            val at = "(around:$RADIUS_M,${r.lat},${r.lon})"
            val query = "[out:json][timeout:40];(" +
                "way[\"piste:type\"~\"^(downhill|connection)$\"]$at;" +
                "way[\"aerialway\"~\"^(cable_car|gondola|mixed_lift|chair_lift|drag_lift|t-bar|j-bar|platter|rope_tow|magic_carpet)$\"]$at;" +
                ");out tags geom;"
            f.writeText(toGeoJson(overpass(query), northAmerica = r.lon < -30))
        }
        val text = f.readText()
        val j = JSONObject(text)
        val box = j.optJSONArray("box")
        return SkiMap(text, j.getInt("lifts"), j.getInt("trails"), box?.let { b -> (0 until b.length()).map { b.getDouble(it) } }.orEmpty())
    }

    private fun toGeoJson(json: String, northAmerica: Boolean): String {
        val features = JSONArray()
        val names = HashSet<String>()
        var lifts = 0
        val lons = ArrayList<Double>()
        val lats = ArrayList<Double>()
        for (e in elements(json)) {
            val geometry = e.optJSONArray("geometry") ?: continue
            val tags = e.getJSONObject("tags")
            val lift = tags.has("aerialway")
            val name = if (lift) tags.optString("name") else tags.optString("piste:name").ifBlank { tags.optString("name") }
            if (lift) lifts++ else names += name.ifBlank { "way ${e.optLong("id")}" }
            val line = JSONArray()
            for (i in 0 until geometry.length()) {
                val p = geometry.optJSONObject(i) ?: continue
                line.put(JSONArray().put(p.getDouble("lon")).put(p.getDouble("lat")))
                lons += p.getDouble("lon")
                lats += p.getDouble("lat")
            }
            if (line.length() < 2) continue
            features.put(
                JSONObject().put("type", "Feature")
                    .put("geometry", JSONObject().put("type", "LineString").put("coordinates", line))
                    .put(
                        "properties", JSONObject().put("name", name).put("lift", lift)
                            .put("color", if (lift) "#E5484D" else trailColor(tags.optString("piste:difficulty"), northAmerica))
                    )
            )
        }
        val out = JSONObject().put("type", "FeatureCollection").put("features", features)
            .put("lifts", lifts).put("trails", names.size)
        // The middle 90%, so one far-off trail doesn't zoom the map out.
        if (lons.size > 1) {
            lons.sort()
            lats.sort()
            fun at(l: List<Double>, q: Double) = l[(q * (l.size - 1)).toInt()]
            out.put("box", JSONArray().put(at(lons, .05)).put(at(lats, .05)).put(at(lons, .95)).put(at(lats, .95)))
        }
        return out.toString()
    }

    /** The same difficulty has different colours on each continent. Black trails are pale so they show on a dark map. */
    private fun trailColor(d: String, northAmerica: Boolean) = when (d) {
        "novice" -> "#3FB950"
        "easy" -> if (northAmerica) "#3FB950" else "#3B8EEA"
        "intermediate" -> if (northAmerica) "#3B8EEA" else "#FF6B5E"
        "advanced", "expert" -> "#C9D1D9"
        "freeride", "extreme" -> "#F2C14E"
        else -> "#8AA0A6"
    }

    private fun elements(json: String): List<JSONObject> {
        val a = JSONObject(json).getJSONArray("elements")
        return (0 until a.length()).map { a.getJSONObject(it) }
    }

    /** Volunteer-run servers, so one try each and results are kept on the phone. */
    private fun overpass(query: String): String {
        val form = "data=${Net.enc(query)}"
        return runCatching { Net.post("https://overpass-api.de/api/interpreter", form) }
            .getOrElse { Net.post("https://overpass.private.coffee/api/interpreter", form) }
    }
}
