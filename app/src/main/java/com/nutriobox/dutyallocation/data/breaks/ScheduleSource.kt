package com.nutriobox.dutyallocation.data.breaks

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Supplies the break schedule the deriver uses to classify/allowance breaks. */
interface ScheduleSource {
    fun current(): ShiftSchedule
}

/** Fixed built-in schedule (offline/local build). */
class StaticScheduleSource(
    private val schedule: ShiftSchedule = BreakSeed.defaultSchedules().getValue(Shift.SHIFT_1)
) : ScheduleSource {
    override fun current(): ShiftSchedule = schedule
}

/**
 * Polls one shift's saved schedule from Supabase so the report + per-worker break
 * derivation use the SAME schedule the washroom monitor enforces (the one saved
 * from the Schedule tab), not the built-in default. Starts from the built-in
 * default and swaps in the saved schedule once loaded; keeps the last good one on
 * any error.
 */
class SupabaseScheduleSource(
    private val scope: CoroutineScope,
    private val shift: Shift = Shift.SHIFT_1
) : ScheduleSource {

    @Volatile
    private var cur: ShiftSchedule = BreakSeed.defaultSchedules().getValue(shift)

    override fun current(): ShiftSchedule = cur

    fun start() {
        scope.launch(Dispatchers.IO) {
            while (true) {
                val loaded = ScheduleStore.load(shift)
                if (loaded != null && loaded != cur) {
                    cur = loaded
                    Log.i("ScheduleSource", "break schedule updated from Supabase")
                }
                delay(POLL_MS)
            }
        }
    }

    private companion object {
        const val POLL_MS = 10_000L
    }
}
