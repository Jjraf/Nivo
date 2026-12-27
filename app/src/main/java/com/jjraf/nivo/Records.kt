package com.jjraf.nivo

/** Personal records: a day that beats every earlier day in one of these. */
object Records {
    class Record(val label: String, val value: String)

    private class Kind(val label: String, val of: (DaySummary) -> Double, val show: (Units, Double) -> String)

    private val kinds = listOf(
        Kind("Top speed", { it.maxSpeed }) { u, v -> u.speed(v) },
        Kind("Most vertical", { it.vertical }) { u, v -> u.height(v) },
        Kind("Longest distance", { it.distance }) { u, v -> u.distance(v) },
        Kind("Most runs", { it.runs.toDouble() }) { _, v -> "${v.toInt()}" },
        Kind("Longest day", { it.recordedMs.toDouble() }) { _, v -> duration(v.toLong()) }
    )

    /** Records set on this day, compared with the days before it. None on your first day. */
    fun forDay(all: List<DaySummary>, id: Long, u: Units): List<Record> {
        val day = all.firstOrNull { it.id == id } ?: return emptyList()
        val earlier = all.filter { it.id < id && it.runs > 0 }
        if (earlier.isEmpty() || day.runs == 0) return emptyList()
        return kinds.filter { k -> k.of(day) > earlier.maxOf { k.of(it) } * 1.001 }.map { Record(it.label, it.show(u, it.of(day))) }
    }

    /** Your best ever in each, for the season goals and the Logbook. */
    fun bests(all: List<DaySummary>, u: Units): List<Record> =
        if (all.none { it.runs > 0 }) emptyList()
        else kinds.map { k -> Record(k.label, k.show(u, all.maxOf { k.of(it) })) }
}
