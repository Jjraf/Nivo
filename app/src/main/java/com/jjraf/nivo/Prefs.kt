package com.jjraf.nivo

import android.content.Context

object Prefs {
    private fun sp(c: Context) = c.getSharedPreferences("prefs", Context.MODE_PRIVATE)

    /** Read-only GitHub token used to download updates from the private repo. Stays on the phone. */
    fun githubToken(c: Context): String = sp(c).getString("ghToken", "")!!
    fun setGithubToken(c: Context, t: String) = sp(c).edit().putString("ghToken", t.trim()).apply()

    fun imperial(c: Context) = sp(c).getBoolean("imperial", false)
    fun setImperial(c: Context, v: Boolean) = sp(c).edit().putBoolean("imperial", v).apply()

    fun fahrenheit(c: Context) = sp(c).getBoolean("fahrenheit", false)
    fun setFahrenheit(c: Context, v: Boolean) = sp(c).edit().putBoolean("fahrenheit", v).apply()

    fun keepScreenOn(c: Context) = sp(c).getBoolean("screenOn", false)
    fun setKeepScreenOn(c: Context, v: Boolean) = sp(c).edit().putBoolean("screenOn", v).apply()

    /** Minutes after midnight, or -1 for no reminder. */
    fun lastChair(c: Context) = sp(c).getInt("lastChair", -1)
    fun setLastChair(c: Context, v: Int) = sp(c).edit().putInt("lastChair", v).apply()

    fun shareLive(c: Context) = sp(c).getBoolean("shareLive", true)
    fun setShareLive(c: Context, v: Boolean) = sp(c).edit().putBoolean("shareLive", v).apply()

    fun name(c: Context) = sp(c).getString("name", "")!!
    fun setName(c: Context, v: String) = sp(c).edit().putString("name", v.trim()).apply()

    fun look(c: Context) = runCatching { MapLook.valueOf(sp(c).getString("look", "Dark")!!) }.getOrDefault(MapLook.Dark)
    fun setLook(c: Context, v: MapLook) = sp(c).edit().putString("look", v.name).apply()

    /** "Skis" or "Snowboard". */
    fun activity(c: Context) = sp(c).getString("activity", "Skis")!!
    fun setActivity(c: Context, v: String) = sp(c).edit().putString("activity", v).apply()

    /** The recording in progress, or 0. Kept on disk so it can continue if Android kills the app. */
    fun activeId(c: Context) = sp(c).getLong("activeId", 0)
    fun paused(c: Context) = sp(c).getBoolean("paused", false)
    fun setActive(c: Context, id: Long, paused: Boolean) {
        sp(c).edit().putLong("activeId", id).putBoolean("paused", paused).commit()
    }
}
