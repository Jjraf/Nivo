package com.jjraf.nivo

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Small HTTP helper for the free, keyless services Nivo reads from. */
object Net {
    private val AGENT = "Nivo/${BuildConfig.VERSION_NAME} (personal ski tracker; github.com/Jjraf)"

    fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    fun get(url: String): String = read(open(url))

    fun bytes(url: String): ByteArray = open(url).run {
        readTimeout = 30_000
        if (responseCode != 200) error("server answered $responseCode")
        inputStream.use { it.readBytes() }
    }

    fun post(url: String, form: String): String = read(open(url).apply {
        requestMethod = "POST"
        doOutput = true
        readTimeout = 60_000
        setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        outputStream.use { it.write(form.toByteArray()) }
    })

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 20_000
        setRequestProperty("User-Agent", AGENT)
    }

    private fun read(c: HttpURLConnection): String {
        if (c.responseCode != 200) error("server answered ${c.responseCode}")
        return c.inputStream.bufferedReader().use { it.readText() }
    }
}
