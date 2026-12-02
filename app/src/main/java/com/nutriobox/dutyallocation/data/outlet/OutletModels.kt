package com.nutriobox.dutyallocation.data.outlet

import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** A biometric device the bridge has seen. [outlet] is null until an admin names it. */
data class OutletDevice(
    val serial: String,
    val outlet: String?,
    val secondsAgo: Double
) {
    /** Online if it pinged the bridge recently. */
    val online: Boolean get() = secondsAgo < 120
}

/** One worker's attendance for one working day at an outlet, derived from their punches. */
data class OutletAttendanceRow(
    val date: LocalDate,         // the working day (shift start day)
    val biometricId: String,
    val name: String,
    val arrival: LocalTime?,
    val departure: LocalTime?,   // null while still in / no out punch
    val departureNextDay: Boolean, // out punch fell after midnight (night shift)
    val present: Boolean,        // odd number of punches (still in, or missed out)
    val ongoing: Boolean,        // still in right now (live session)
    val totalMins: Int,          // worked minutes from in/out pairs
    val late: Boolean
) {
    val key: String get() = "$date|$biometricId"
}

/**
 * Derives per-worker, per-day attendance from raw outlet punches.
 *
 * A working day runs from [DAY_START_HOUR]:00 to [DAY_START_HOUR]:00 the next morning,
 * so a shift like 7 AM -> 2 AM next day counts as ONE day (the day it started):
 *   In 1 Nov 07:00, Out 2 Nov 02:00  ->  one row on 1 Nov, 19:00 hrs.
 * Within a day punches pair up In/Out in order; taps within [DEBOUNCE_SECONDS] are one punch.
 */
object OutletAttendance {
    const val DEBOUNCE_SECONDS = 300L
    /** Punches before this hour belong to the previous working day. */
    const val DAY_START_HOUR = 5L
    /** Days to load before the selected range (none needed with fixed working-day windows). */
    const val CONTEXT_DAYS_BEFORE = 0L

    /** The working day a punch belongs to. */
    fun workDay(p: LocalDateTime): LocalDate = p.minusHours(DAY_START_HOUR).toLocalDate()

    /**
     * [punchesByDate]: date -> (biometricId -> punch times on that calendar date).
     * Include the day after [to] so after-midnight outs are counted.
     * Returns one row per worker per working day in [from]..[to].
     */
    fun deriveRange(
        punchesByDate: Map<LocalDate, Map<String, List<LocalTime>>>,
        from: LocalDate,
        to: LocalDate,
        nameOf: (String) -> String,
        shiftStart: LocalTime,
        now: LocalDateTime
    ): List<OutletAttendanceRow> {
        val byWorker = HashMap<String, MutableList<LocalDateTime>>()
        for ((date, perWorker) in punchesByDate) {
            for ((bio, times) in perWorker) {
                val list = byWorker.getOrPut(bio) { mutableListOf() }
                times.forEach { list.add(LocalDateTime.of(date, it)) }
            }
        }
        val rows = ArrayList<OutletAttendanceRow>()
        for ((bio, all) in byWorker) {
            val kept = ArrayList<LocalDateTime>()
            for (p in all.sorted()) {
                val last = kept.lastOrNull()
                if (last == null || Duration.between(last, p).seconds >= DEBOUNCE_SECONDS) kept.add(p)
            }
            for ((day, punches) in kept.groupBy { workDay(it) }) {
                if (day < from || day > to) continue
                rows.add(buildRow(day, bio, nameOf(bio), punches, shiftStart, now))
            }
        }
        return rows
    }

    private fun buildRow(
        day: LocalDate,
        bio: String,
        name: String,
        punches: List<LocalDateTime>,
        shiftStart: LocalTime,
        now: LocalDateTime
    ): OutletAttendanceRow {
        val first = punches.first()
        val last = punches.last()
        val present = punches.size % 2 == 1
        var total = 0L
        var i = 0
        while (i + 1 < punches.size) {
            total += Duration.between(punches[i], punches[i + 1]).toMinutes()
            i += 2
        }
        // Still inside right now: odd punches during the current working day.
        val ongoing = present && day == workDay(now) && !now.isBefore(last)
        if (ongoing) total += Duration.between(last, now).toMinutes()
        val out = if (present) null else last
        return OutletAttendanceRow(
            date = day,
            biometricId = bio,
            name = name,
            arrival = first.toLocalTime(),
            departure = out?.toLocalTime(),
            departureNextDay = out != null && out.toLocalDate().isAfter(day),
            present = present,
            ongoing = ongoing,
            totalMins = total.toInt(),
            late = first.toLocalTime() > shiftStart
        )
    }
}

/** A biometric machine as shown in the Devices panel (like the eSSL portal's device list). */
data class BioDevice(
    val serial: String,
    val name: String,
    val kind: String,          // Outlet / Factory / Washroom
    val secondsAgo: Double?    // since last heartbeat; null = never connected to the bridge
) {
    val online: Boolean get() = secondsAgo != null && secondsAgo < ONLINE_SECS

    companion object {
        const val ONLINE_SECS = 90.0

        /** Machines we expect, with a label used until an outlet is named in ⚙. */
        val KNOWN: Map<String, Pair<String, String>> = linkedMapOf(
            "ADZV232760056" to ("Factory -1" to "Factory"),
            "ADZV232760938" to ("Factory 2nd (Noida)" to "Factory"),
            "ADZV221360768" to ("Washroom" to "Washroom"),
            "RAG8262600266" to ("Karkardooma" to "Outlet"),
            "RAG8262600260" to ("Janakpuri" to "Outlet"),
            "EUF7261000618" to ("Rajinder Nagar" to "Outlet"),
            "RAG8262600252" to ("Advant" to "Outlet"),
            "ADZV222560516" to ("Shivalik" to "Outlet"),
            "ADZV222560506" to ("Rohini" to "Outlet"),
            "TFEE251400172" to ("Sec 15 Gurugram" to "Outlet"),
            "TFEE251400173" to ("DLF Gurugram" to "Outlet"),
            "EUF7254500154" to ("Dwarka" to "Outlet"),
        )
        private val SERIAL = Regex("^[A-Z]{3,4}[0-9]{8,}$")

        /** Merge heartbeats + outlet device names + the known list into one sorted list. */
        fun build(heartbeats: Map<String, Double>, outletDevices: List<OutletDevice>): List<BioDevice> {
            val byOutlet = outletDevices.associateBy { it.serial }
            val serials = LinkedHashSet<String>()
            serials += KNOWN.keys
            serials += heartbeats.keys.filter { SERIAL.matches(it) }
            serials += outletDevices.map { it.serial }
            return serials.map { sn ->
                val known = KNOWN[sn]
                val kind = known?.second ?: "Outlet"
                val name = (if (kind == "Outlet") byOutlet[sn]?.outlet else null) ?: known?.first ?: "Unnamed outlet"
                val lastPunch = byOutlet[sn]?.secondsAgo?.takeIf { it.isFinite() && it < 1e9 }
                BioDevice(sn, name, kind, heartbeats[sn] ?: lastPunch)
            }.sortedWith(compareBy<BioDevice>({ !it.online }, { it.name.lowercase() }))
        }
    }
}
