package com.jjraf.ski

import android.content.Context

object Prefs {
    private fun sp(c: Context) = c.getSharedPreferences("prefs", Context.MODE_PRIVATE)

    /** Read-only GitHub token used to download updates from the private repo. Stays on the phone. */
    fun githubToken(c: Context): String = sp(c).getString("ghToken", "")!!
    fun setGithubToken(c: Context, t: String) = sp(c).edit().putString("ghToken", t.trim()).apply()
}
