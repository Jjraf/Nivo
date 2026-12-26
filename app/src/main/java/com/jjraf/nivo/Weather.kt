package com.jjraf.nivo

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

data class Hour(val t: LocalDateTime, val temp: Double, val snow: Double, val code: Int, val gust: Double, val day: Boolean)
data class WDay(val date: LocalDate, val snow: Double, val hi: Double, val lo: Double, val code: Int, val gust: Double)
data class Block(val label: String, val snow: Double, val lo: Double, val hi: Double, val code: Int, val gust: Double, val day: Boolean)

/** Open-Meteo forecast for a resort, in the resort's own time. Free and keyless. */
class Weather(val hours: List<Hour>, val days: List<WDay>, offsetSeconds: Int) {
    val now: LocalDateTime = LocalDateTime.now(ZoneOffset.ofTotalSeconds(offsetSeconds))
    val today: LocalDate = now.toLocalDate()

    fun snow(from: LocalDateTime, to: LocalDateTime) = hours.filter { !it.t.isBefore(from) && it.t.isBefore(to) }.sumOf { it.snow }

    /** Last night, then the three daytime blocks, like a resort snow report. */
    fun blocks(d: LocalDate): List<Block> {
        val at = { day: LocalDate, h: Int -> day.atTime(h, 0) }
        return listOf(
            block("4p–6a", at(d.minusDays(1), 16), at(d, 6)),
            block("6–10a", at(d, 6), at(d, 10)),
            block("10a–1p", at(d, 10), at(d, 13)),
            block("1–4p", at(d, 13), at(d, 16))
        )
    }

    private fun block(label: String, from: LocalDateTime, to: LocalDateTime): Block {
        val h = hours.filter { !it.t.isBefore(from) && it.t.isBefore(to) }
        if (h.isEmpty()) return Block(label, 0.0, 0.0, 0.0, 0, 0.0, true)
        return Block(
            label, h.sumOf { it.snow }, h.minOf { it.temp }, h.maxOf { it.temp },
            h.maxBy { severity(it.code) }.code, h.maxOf { it.gust }, h.count { it.day } * 2 >= h.size
        )
    }

    fun overnight(d: LocalDate) = snow(d.minusDays(1).atTime(16, 0), d.atTime(6, 0))
    fun daytime(d: LocalDate) = snow(d.atTime(6, 0), d.atTime(16, 0))

    /** The most recent snowfall of 1 cm or more a day, as total and how long ago it ended. */
    fun lastStorm(): Triple<Double, Int, Int>? {
        val past = days.filter { it.date.isBefore(today) }.sortedByDescending { it.date }
        val end = past.indexOfFirst { it.snow >= 1 }.takeIf { it >= 0 } ?: return null
        var i = end
        var total = 0.0
        while (i < past.size && past[i].snow >= 1) total += past[i++].snow
        return Triple(total, ChronoUnit.DAYS.between(past[end].date, today).toInt(), i - end)
    }

    fun daysSinceSnow(): Int? {
        val last = days.filter { !it.date.isAfter(today) && it.snow >= 1 }.maxOfOrNull { it.date } ?: return null
        return ChronoUnit.DAYS.between(last, today).toInt()
    }

    fun gustNext24() = hours.filter { it.t.isAfter(now) && it.t.isBefore(now.plusHours(24)) }.maxOfOrNull { it.gust } ?: 0.0

    companion object {
        fun severity(code: Int) = when {
            code >= 95 -> 9
            code in 71..77 || code == 85 || code == 86 -> 8
            code in 61..67 || code in 80..82 -> 7
            code in 51..57 -> 6
            code == 45 || code == 48 -> 5
            code == 3 -> 4
            code == 2 -> 3
            code == 1 -> 2
            else -> 1
        }

        fun load(c: Context, r: Resort): Weather {
            val cache = File(File(c.cacheDir, "weather").apply { mkdirs() }, "${r.key}.json")
            val age = System.currentTimeMillis() - cache.lastModified()
            if (!cache.exists() || age > 3_600_000) {
                val url = "https://api.open-meteo.com/v1/forecast?latitude=${r.lat}&longitude=${r.lon}" +
                    "&hourly=temperature_2m,snowfall,weather_code,wind_gusts_10m,is_day" +
                    "&daily=snowfall_sum,temperature_2m_max,temperature_2m_min,weather_code,wind_gusts_10m_max" +
                    "&past_days=14&forecast_days=8&timezone=auto"
                val result = runCatching { Net.get(url).also { parse(it) } }
                // Without signal, yesterday's forecast beats none.
                if (result.isSuccess) cache.writeText(result.getOrThrow())
                else if (!cache.exists() || age > 2 * 86_400_000) result.getOrThrow()
            }
            return parse(cache.readText())
        }

        private fun parse(json: String): Weather {
            val j = JSONObject(json)
            val h = j.getJSONObject("hourly")
            val ht = h.getJSONArray("time")
            fun hv(n: String, i: Int) = h.getJSONArray(n).optDouble(i, 0.0).let { if (it.isNaN()) 0.0 else it }
            val hours = (0 until ht.length()).map {
                Hour(
                    LocalDateTime.parse(ht.getString(it)), hv("temperature_2m", it), hv("snowfall", it),
                    hv("weather_code", it).toInt(), hv("wind_gusts_10m", it), hv("is_day", it) > 0.5
                )
            }
            val d = j.getJSONObject("daily")
            val dt = d.getJSONArray("time")
            fun dv(n: String, i: Int) = d.getJSONArray(n).optDouble(i, 0.0).let { if (it.isNaN()) 0.0 else it }
            val days = (0 until dt.length()).map {
                WDay(
                    LocalDate.parse(dt.getString(it)), dv("snowfall_sum", it), dv("temperature_2m_max", it),
                    dv("temperature_2m_min", it), dv("weather_code", it).toInt(), dv("wind_gusts_10m_max", it)
                )
            }
            return Weather(hours, days, j.optInt("utc_offset_seconds", 0))
        }
    }
}
