package com.jjraf.ski

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Self-update from this app's private GitHub repo.
 *
 * GitHub Actions publishes every build as a release tagged v1.0.<build number>. The app reads the
 * latest release with a read-only token (saved on the phone), downloads the APK and hands it to
 * Android's installer, which asks you to confirm.
 */
object Updater {
    private const val OWNER = "Jjraf"
    private const val REPO = "ski-tracker"

    data class Release(val versionName: String, val versionCode: Int, val assetApiUrl: String)
    data class State(val text: String = "Tap to check", val release: Release? = null, val busy: Boolean = false)

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    val currentVersion: String get() = BuildConfig.VERSION_NAME

    suspend fun check(ctx: Context) = withContext(Dispatchers.IO) {
        val token = Prefs.githubToken(ctx)
        if (token.isBlank()) {
            _state.value = State("Add your GitHub token to get updates")
            return@withContext
        }
        _state.value = _state.value.copy(text = "Checking…", busy = true)
        _state.value = runCatching {
            val conn = open("https://api.github.com/repos/$OWNER/$REPO/releases/latest", token)
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            when (val code = conn.responseCode) {
                200 -> {}
                401, 403 -> return@runCatching State("GitHub token was rejected, check it")
                404 -> return@runCatching State("No builds published yet")
                else -> error("GitHub answered $code")
            }
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val tag = json.getString("tag_name") // e.g. v1.0.12
            val assets = json.getJSONArray("assets")
            val apk = (0 until assets.length()).map { assets.getJSONObject(it) }
                .firstOrNull { it.getString("name").endsWith(".apk") } ?: error("release has no APK")
            val release = Release(
                versionName = tag.removePrefix("v"),
                versionCode = tag.substringAfterLast('.').toIntOrNull() ?: 0,
                assetApiUrl = apk.getString("url")
            )
            if (release.versionCode > BuildConfig.VERSION_CODE) {
                State("Version ${release.versionName} available · tap to install", release)
            } else {
                State("Up to date · $currentVersion")
            }
        }.getOrElse { State("Couldn't check for updates (${it.message})") }
    }

    suspend fun downloadAndInstall(ctx: Context, release: Release) {
        val file = withContext(Dispatchers.IO) {
            runCatching {
                _state.value = State("Downloading… 0%", release, busy = true)
                var conn = open(release.assetApiUrl, Prefs.githubToken(ctx)).apply {
                    setRequestProperty("Accept", "application/octet-stream")
                    instanceFollowRedirects = false
                }
                // GitHub redirects to a temporary download link; follow it without sending the token along.
                if (conn.responseCode in 300..399) {
                    val location = conn.getHeaderField("Location")
                    conn.disconnect()
                    conn = URL(location).openConnection() as HttpURLConnection
                }
                if (conn.responseCode != 200) error("download failed (${conn.responseCode})")

                val total = conn.contentLengthLong
                val out = File(File(ctx.cacheDir, "updates").apply { mkdirs() }, "ski-update.apk")
                conn.inputStream.use { input ->
                    out.outputStream().use { output ->
                        val buf = ByteArray(64 * 1024)
                        var done = 0L
                        var lastPct = -1
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            output.write(buf, 0, n)
                            done += n
                            if (total > 0) {
                                val pct = (done * 100 / total).toInt()
                                if (pct != lastPct) {
                                    lastPct = pct
                                    _state.value = State("Downloading… $pct%", release, busy = true)
                                }
                            }
                        }
                    }
                }
                out
            }.getOrElse {
                _state.value = State("Update download failed (${it.message}) · tap to retry", release)
                null
            }
        } ?: return

        _state.value = State("Version ${release.versionName} ready · tap to install", release)
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    private fun open(url: String, token: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        }
}
