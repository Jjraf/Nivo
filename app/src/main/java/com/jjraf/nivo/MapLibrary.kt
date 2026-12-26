package com.jjraf.nivo

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Trail maps: drawn by the GitHub job into the private "maps" release, read from there with the
 * update token, and kept on the phone so they work without signal. A resort the library doesn't
 * have yet is drawn on the phone instead. Maps not opened for 30 days are deleted, unless the
 * resort is saved.
 */
object MapLibrary {
    private const val OWNER = "Jjraf"
    private const val REPO = "Nivo"
    private const val KEEP_DAYS = 30

    class Entry(val id: String, val name: String, val lat: Double, val lon: Double, val views: List<String>)
    class Loaded(val views: List<String>, val fromLibrary: Boolean)

    fun dir(c: Context) = File(c.filesDir, "papermaps").apply { mkdirs() }
    fun file(c: Context, r: Resort, view: String) = File(dir(c), "${r.key}@$view.jpg")
    private fun meta(c: Context, r: Resort) = File(dir(c), "${r.key}@meta.json")
    private val indexFile = { c: Context -> File(dir(c), "library-index.json") }
    private val assetsFile = { c: Context -> File(dir(c), "library-assets.json") }

    /** What's already on the phone for this resort, or null. */
    fun onPhone(c: Context, r: Resort): Loaded? = runCatching {
        val j = JSONObject(meta(c, r).readText())
        val views = j.getJSONArray("views").let { a -> (0 until a.length()).map { a.getString(it) } }.filter { file(c, r, it).exists() }
        if (views.isEmpty()) null else Loaded(views, j.optBoolean("library"))
    }.getOrNull()

    /** On the phone if there, else from the GitHub library, else drawn here. [step] says what's happening. */
    fun load(c: Context, r: Resort, fresh: Boolean = false, step: (String) -> Unit): Loaded {
        if (!fresh) onPhone(c, r)?.let { touch(c, r); return it }
        val token = Prefs.githubToken(c)
        val entry = if (token.isBlank()) null else runCatching { step("Looking in your map library…"); find(c, r, token) }.getOrNull()
        val loaded = if (entry != null) {
            step("Downloading the trail map…")
            val assets = JSONObject(assetsFile(c).readText())
            for (v in entry.views) {
                val name = if (v == "front") "${entry.id}.jpg" else "${entry.id}-$v.jpg"
                download(assets.getString(name), token, file(c, r, v))
            }
            Loaded(entry.views, true)
        } else {
            step("Drawing the trail map. Only the first time, this takes a moment…")
            Loaded(TrailArt.draw(r, { v -> file(c, r, v) }), false)
        }
        meta(c, r).writeText(JSONObject().put("views", JSONArray(loaded.views)).put("library", loaded.fromLibrary).toString())
        return loaded
    }

    private fun touch(c: Context, r: Resort) {
        val now = System.currentTimeMillis()
        dir(c).listFiles()?.filter { it.name.startsWith("${r.key}@") }?.forEach { it.setLastModified(now) }
    }

    /** The library's list, refreshed once a day; the old copy is used if GitHub can't be reached. */
    private fun find(c: Context, r: Resort, token: String): Entry? {
        val idx = indexFile(c)
        if (!idx.exists() || System.currentTimeMillis() - idx.lastModified() > 86_400_000L) runCatching {
            val rel = open("https://api.github.com/repos/$OWNER/$REPO/releases/tags/maps", token).run {
                setRequestProperty("Accept", "application/vnd.github+json")
                if (responseCode != 200) error("library not found ($responseCode)")
                JSONObject(inputStream.bufferedReader().use { it.readText() })
            }
            val a = rel.getJSONArray("assets")
            val assets = JSONObject()
            for (i in 0 until a.length()) a.getJSONObject(i).let { assets.put(it.getString("name"), it.getString("url")) }
            assetsFile(c).writeText(assets.toString())
            download(assets.getString("index.json"), token, idx)
        }
        if (!idx.exists()) return null
        val maps = JSONObject(idx.readText()).getJSONArray("maps")
        val here = Pt(0, r.lat, r.lon, 0.0, 0.0, 0.0)
        return (0 until maps.length()).map { maps.getJSONObject(it) }
            .map { it to Tracks.meters(here, Pt(0, it.getDouble("lat"), it.getDouble("lon"), 0.0, 0.0, 0.0)) }
            .filter { it.second < 3000 }.minByOrNull { it.second }?.first
            ?.let { m -> Entry(m.getString("id"), m.getString("name"), m.getDouble("lat"), m.getDouble("lon"), m.getJSONArray("views").let { v -> (0 until v.length()).map { v.getString(it) } }) }
    }

    private fun open(url: String, token: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000; readTimeout = 60_000
        setRequestProperty("Authorization", "Bearer $token")
        setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
    }

    /** GitHub sends assets through a temporary link; the token isn't passed along to it. */
    private fun download(assetUrl: String, token: String, to: File) {
        var conn = open(assetUrl, token).apply { setRequestProperty("Accept", "application/octet-stream"); instanceFollowRedirects = false }
        if (conn.responseCode in 300..399) {
            val location = conn.getHeaderField("Location"); conn.disconnect()
            conn = URL(location).openConnection() as HttpURLConnection
        }
        if (conn.responseCode != 200) error("download failed (${conn.responseCode})")
        val tmp = File(to.path + ".part")
        conn.inputStream.use { i -> tmp.outputStream().use { i.copyTo(it) } }
        tmp.renameTo(to)
    }

    /** Deletes maps not opened for 30 days, except saved resorts'. Run when the app starts. */
    fun cleanup(c: Context) {
        val saved = Resorts.saved(c).map { it.key }.toSet()
        val old = System.currentTimeMillis() - KEEP_DAYS * 86_400_000L
        dir(c).listFiles()?.forEach { f ->
            val key = f.name.substringBefore("@", "")
            if (key.isNotEmpty() && key !in saved && f.lastModified() < old) f.delete()
            if (f.name.endsWith(".img") || f.name.endsWith(".part")) f.delete() // left over from older versions
        }
    }

    fun bytes(c: Context) = dir(c).listFiles()?.sumOf { it.length() } ?: 0L

    fun clear(c: Context) { dir(c).listFiles()?.forEach { it.delete() } }
}
