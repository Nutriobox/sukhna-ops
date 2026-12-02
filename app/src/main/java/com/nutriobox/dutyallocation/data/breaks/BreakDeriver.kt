package com.nutriobox.dutyallocation.data.breaks

import java.time.LocalTime

/**
 * Turns a worker's washroom-machine punches for a day into the breaks they took.
 *
 * This machine is dedicated to breaks, so **every punch is a break punch** (there
 * is no arrival punch to skip): a break is an out-punch (leaving) followed by the
 * next in-punch (returning), paired from the first punch. A trailing out-punch
 * with no return is an ongoing break. Each break is classified by the time-of-day
 * window its out-punch falls in — or a washroom break if it falls in none — which
 * sets its allowed minutes.
 *
 * Mispunch: a punch within [mispunchThresholdSeconds] of the previous kept punch
 * is ignored for pairing (so a double-tap doesn't open/close a stray break) and
 * recorded as a zero-length mispunch for the report.
 *
 * Auto-deduction: when a break runs over, the overrun is deducted from the next
 * break's allowance (and any resulting overrun carries on in turn).
 */
object BreakDeriver {

    /** A punch within this many seconds of the previous kept punch is a mispunch. */
    const val MISPUNCH_SECONDS = 30

    fun derive(
        punches: List<LocalTime>,
        schedule: ShiftSchedule,
        mispunchThresholdSeconds: Int = MISPUNCH_SECONDS
    ): List<WorkerBreak> {
        if (punches.isEmpty()) return emptyList()

        // Every punch is a break punch: out, in, out, in, … paired from the first.
        // Debounce mispunches: a punch within [mispunchThresholdSeconds] of the
        // previous kept punch is IGNORED (not registered), so a double-tap or an
        // accidental re-punch doesn't open or close a stray break.
        val sorted = punches.sortedBy { it.toSecondOfDay() }
        val breakPunches = mutableListOf<LocalTime>()
        val mispunched = mutableListOf<LocalTime>()
        for (p in sorted) {
            val last = breakPunches.lastOrNull()
            if (last == null || secondsApart(last, p) >= mispunchThresholdSeconds) breakPunches.add(p)
            else mispunched.add(p) // too soon after the last → a mispunch, not a real toggle
        }

        var carry = 0 // minutes of overrun carried from the previous break
        val result = mutableListOf<WorkerBreak>()
        var i = 0
        while (i < breakPunches.size) {
            val out = breakPunches[i]
            val back = breakPunches.getOrNull(i + 1) // null ⇒ still out (ongoing)

            val window = schedule.windows.firstOrNull { containsTime(it, out) }
            val type = window?.type ?: BreakType.WASHROOM
            val baseAllowance = window?.allocatedMins ?: schedule.washroom.perBreakMins
            val effectiveAllowance = (baseAllowance - carry).coerceAtLeast(0)

            val wb = WorkerBreak(type = type, start = out, end = back, allocatedMins = effectiveAllowance, mispunch = false)
            // A finished break passes its overrun (vs the effective allowance) to the next.
            carry = wb.totalMins?.let { (it - effectiveAllowance).coerceAtLeast(0) } ?: 0
            result.add(wb)
            i += 2
        }

        // Each ignored (too-soon) punch is recorded as a closed, zero-length mispunch:
        // the monitor shows only ongoing breaks so it skips these, but the report
        // counts them under "missed punch".
        for (m in mispunched) {
            val window = schedule.windows.firstOrNull { containsTime(it, m) }
            val type = window?.type ?: BreakType.WASHROOM
            result.add(WorkerBreak(type = type, start = m, end = m, allocatedMins = 0, mispunch = true))
        }
        return result
    }

    private fun containsTime(window: BreakWindow, time: LocalTime): Boolean {
        val s = window.start.toSecondOfDay()
        val e = window.end.toSecondOfDay()
        val x = time.toSecondOfDay()
        return x in s..e
    }

    private fun secondsApart(a: LocalTime, b: LocalTime): Int {
        val d = b.toSecondOfDay() - a.toSecondOfDay()
        return if (d < 0) d + 24 * 60 * 60 else d
    }
}
