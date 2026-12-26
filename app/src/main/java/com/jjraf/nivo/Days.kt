package com.jjraf.nivo

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.util.Locale

/** What the logbook list needs, without loading every GPS point. */
data class DaySummary(
    val id: Long, val runs: Int, val vertical: Double, val distance: Double,
    val maxSpeed: Double, val recordedMs: Long, val totalDistance: Double
)

/**
 * Recordings live in the app's private storage, one CSV per recording named by its start time.
 * Every fix is written straight away, so a crash or dead battery loses a few seconds at most.
 * The .json beside it is only a cache of the stats; raise STATS_VERSION when Tracks.kt changes.
 */
object Days {
    private const val STATS_VERSION = 2
    private const val BREAK = "-"

    private fun dir(c: Context) = File(c.filesDir, "days").apply { mkdirs() }
    fun file(c: Context, id: Long) = File(dir(c), "$id.csv")
    private fun cache(c: Context, id: Long) = File(dir(c), "$id.json")

    fun line(p: Pt) = String.format(
        Locale.US, "%d,%.7f,%.7f,%.1f,%.2f,%.1f\n", p.t, p.lat, p.lon, p.alt, p.speed, p.acc
    )
    const val BREAK_LINE = "$BREAK\n"

    fun load(c: Context, id: Long): List<List<Pt>> {
        val f = file(c, id)
        if (!f.exists()) return emptyList()
        val chunks = ArrayList<MutableList<Pt>>().apply { add(ArrayList()) }
        f.forEachLine { row ->
            if (row == BREAK) {
                if (chunks.last().isNotEmpty()) chunks.add(ArrayList())
            } else {
                val v = row.split(',')
                // A half-written last line after a crash is skipped.
                if (v.size == 6) runCatching {
                    Pt(v[0].toLong(), v[1].toDouble(), v[2].toDouble(), v[3].toDouble(), v[4].toDouble(), v[5].toDouble())
                }.onSuccess { chunks.last().add(it) }
            }
        }
        return chunks.filter { it.isNotEmpty() }
    }

    fun list(c: Context, activeId: Long): List<DaySummary> =
        dir(c).listFiles().orEmpty()
            .filter { it.extension == "csv" }
            .mapNotNull { it.nameWithoutExtension.toLongOrNull() }
            .filter { it != activeId }
            .sortedDescending()
            .map { summary(c, it) }

    private fun summary(c: Context, id: Long): DaySummary {
        runCatching {
            val j = JSONObject(cache(c, id).readText())
            if (j.getInt("v") == STATS_VERSION) return DaySummary(
                id, j.getInt("runs"), j.getDouble("vertical"), j.getDouble("distance"),
                j.getDouble("maxSpeed"), j.getLong("recordedMs"), j.getDouble("totalDistance")
            )
        }
        val s = Tracks.analyze(load(c, id))
        val d = DaySummary(id, s.runs.size, s.vertical, s.distance, s.maxSpeed, s.recordedMs, s.totalDistance)
        runCatching {
            cache(c, id).writeText(
                JSONObject().put("v", STATS_VERSION).put("runs", d.runs).put("vertical", d.vertical)
                    .put("distance", d.distance).put("maxSpeed", d.maxSpeed).put("recordedMs", d.recordedMs)
                    .put("totalDistance", d.totalDistance).toString()
            )
        }
        return d
    }

    /** Skis or Snowboard, chosen when the recording started. */
    fun activity(c: Context, id: Long): String =
        File(dir(c), "$id.meta").takeIf { it.exists() }?.readText()?.trim()?.ifBlank { null } ?: "Skis"
    fun setActivity(c: Context, id: Long, a: String) = File(dir(c), "$id.meta").writeText(a)

    /** Where a recording started, without loading all of it. */
    fun firstPoint(c: Context, id: Long): Pt? = runCatching {
        file(c, id).bufferedReader().useLines { lines ->
            lines.map { it.split(',') }.firstOrNull { it.size == 6 }?.let {
                Pt(it[0].toLong(), it[1].toDouble(), it[2].toDouble(), it[3].toDouble(), it[4].toDouble(), it[5].toDouble())
            }
        }
    }.getOrNull()

    /** Reads a GPX file from another app into a new day. Returns the day's id. */
    fun importGpx(c: Context, uri: android.net.Uri): Long {
        val pts = ArrayList<Pt>()
        c.contentResolver.openInputStream(uri)!!.use { input ->
            val x = android.util.Xml.newPullParser()
            x.setInput(input, null)
            var lat = 0.0; var lon = 0.0; var ele = Double.NaN; var time = 0L; var inPt = false; var tag = ""
            while (x.next() != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                when (x.eventType) {
                    org.xmlpull.v1.XmlPullParser.START_TAG -> {
                        tag = x.name
                        if (tag == "trkpt") {
                            inPt = true; ele = Double.NaN; time = 0
                            lat = x.getAttributeValue(null, "lat").toDouble(); lon = x.getAttributeValue(null, "lon").toDouble()
                        }
                    }
                    org.xmlpull.v1.XmlPullParser.TEXT -> if (inPt) when (tag) {
                        "ele" -> x.text.trim().toDoubleOrNull()?.let { ele = it }
                        "time" -> runCatching { time = Instant.parse(x.text.trim()).toEpochMilli() }
                    }
                    org.xmlpull.v1.XmlPullParser.END_TAG -> {
                        if (x.name == "trkpt") {
                            inPt = false
                            if (time > 0 && !ele.isNaN() && (pts.isEmpty() || time > pts.last().t)) {
                                val speed = pts.lastOrNull()?.let { Tracks.meters(it, Pt(time, lat, lon, ele, 0.0, 0.0)) / ((time - it.t) / 1000.0) } ?: 0.0
                                pts += Pt(time, lat, lon, ele, speed, 5.0)
                            }
                        }
                        tag = ""
                    }
                }
            }
        }
        if (pts.size < 2) error("no track with times and heights in that file")
        val id = pts.first().t
        if (file(c, id).exists()) error("this day is already in your logbook")
        file(c, id).bufferedWriter().use { w -> pts.forEach { w.write(line(it)) } }
        return id
    }

    /** Every day as GPX in one zip, for backups or other apps. */
    fun exportAll(c: Context): File {
        val out = File(File(c.cacheDir, "export").apply { mkdirs() }, "nivo-days.zip")
        java.util.zip.ZipOutputStream(out.outputStream()).use { zip ->
            list(c, Prefs.activeId(c)).forEach { d ->
                zip.putNextEntry(java.util.zip.ZipEntry("nivo-${d.id}.gpx"))
                exportGpx(c, d.id).inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
        return out
    }

    fun deleteAll(c: Context) = list(c, Prefs.activeId(c)).forEach { delete(c, it.id) }

    fun delete(c: Context, id: Long) {
        File(dir(c), "$id.meta").delete()
        file(c, id).delete()
        cache(c, id).delete()
    }

    /** Writes a GPX copy that other ski and map apps can open. */
    fun exportGpx(c: Context, id: Long): File {
        val out = File(File(c.cacheDir, "export").apply { mkdirs() }, "nivo-$id.gpx")
        out.bufferedWriter().use { w ->
            w.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
            w.write("<gpx version=\"1.1\" creator=\"Nivo\" xmlns=\"http://www.topografix.com/GPX/1/1\"><trk><name>Nivo</name>\n")
            load(c, id).forEach { chunk ->
                w.write("<trkseg>\n")
                chunk.forEach {
                    w.write("<trkpt lat=\"${it.lat}\" lon=\"${it.lon}\"><ele>${it.alt}</ele><time>${Instant.ofEpochMilli(it.t)}</time></trkpt>\n")
                }
                w.write("</trkseg>\n")
            }
            w.write("</trk></gpx>\n")
        }
        return out
    }
}
