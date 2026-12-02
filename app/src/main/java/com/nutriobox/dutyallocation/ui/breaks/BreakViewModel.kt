package com.nutriobox.dutyallocation.ui.breaks

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.nutriobox.dutyallocation.DutyApp
import com.nutriobox.dutyallocation.data.DutyLine
import com.nutriobox.dutyallocation.data.Employee
import com.nutriobox.dutyallocation.data.EmployeeDirectory
import com.nutriobox.dutyallocation.data.auth.SupabaseConfig
import com.nutriobox.dutyallocation.data.alarm.AlarmConfig
import com.nutriobox.dutyallocation.data.alarm.AlarmStore
import com.nutriobox.dutyallocation.data.alarm.CustomTone
import com.nutriobox.dutyallocation.data.breaks.BreakDeriver
import com.nutriobox.dutyallocation.data.breaks.BreakRecord
import com.nutriobox.dutyallocation.data.breaks.BreakRepository
import com.nutriobox.dutyallocation.data.breaks.BreakSeed
import com.nutriobox.dutyallocation.data.breaks.BreakType
import com.nutriobox.dutyallocation.data.breaks.ScheduleStore
import com.nutriobox.dutyallocation.data.breaks.BreakWindow
import com.nutriobox.dutyallocation.data.breaks.Shift
import com.nutriobox.dutyallocation.data.breaks.ShiftSchedule
import com.nutriobox.dutyallocation.data.breaks.WashroomRule
import com.nutriobox.dutyallocation.data.breaks.WorkerBreak
import com.nutriobox.dutyallocation.data.remote.SupabaseRest
import com.nutriobox.dutyallocation.data.repo.AllocationRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime

/** A worker on duty (or on break), as shown in the Live section. */
data class LiveWorker(
    val employee: Employee,
    /** Their duty line, or null when they're on break but not allocated. */
    val dutyLine: DutyLine?,
    val breakCount: Int,
    val onBreak: Boolean,
    /** Start + allowance of the current ongoing break, so the row can show when
     *  they go over their time (red). Null when not on break. */
    val ongoingStart: LocalTime? = null,
    val ongoingAllocatedMins: Int = 0
)

data class LiveState(
    val byDepartment: Map<DutyLine, List<LiveWorker>> = emptyMap(),
    /** On-break workers with no duty-line allocation (still removable). */
    val unallocatedOnBreak: List<LiveWorker> = emptyList(),
    val onDuty: Int = 0,
    val onBreak: Int = 0
)

/** Live on/off status of the washroom devices, for the Live tab's status lights. */
data class DeviceHealth(
    val biometricOnline: Boolean = false,
    val monitorOnline: Boolean = false,
    /** False until the first successful read (shown grey, not red). */
    val known: Boolean = false
)

/** A device is "online" if its last heartbeat is within this many seconds. */
private const val DEVICE_ONLINE_SECS = 60.0

/**
 * Drives the Washroom Break app.
 *
 * Live: workers who have been allocated a duty line in Duty Allocation, grouped
 * by that line. The allocation represents "on duty today" and (with the backend
 * fix) survives break-out punches, so a worker stays visible while on a break —
 * flagged "on break" from the punch feed. Tapping one shows their breaks.
 * Report: every worker's completed breaks today, derived from the punch feed.
 */
class BreakViewModel(
    private val allocationRepository: AllocationRepository,
    private val breaks: BreakRepository,
    private val directory: EmployeeDirectory
) : ViewModel() {

    // ---- Live roster: allocated workers grouped by duty line, PLUS anyone on a
    // break who isn't allocated (e.g. punched the washroom machine but has no duty
    // line) so they're visible and can be removed, matching the washroom monitor.
    val liveState: StateFlow<LiveState> =
        combine(allocationRepository.observeAllocations(), breaks.updates, directory.employees) { allocations, _, employees ->
            val allocated = ArrayList<LiveWorker>()
            val unallocatedOnBreak = ArrayList<LiveWorker>()
            for (emp in employees) {
                val b = breaks.breaksFor(emp.biometricId)
                val ongoing = b.lastOrNull { it.ongoing }
                val line = allocations[emp.biometricId]
                fun worker(l: DutyLine?) = LiveWorker(
                    emp, l, breakCount = b.size, onBreak = ongoing != null,
                    ongoingStart = ongoing?.start, ongoingAllocatedMins = ongoing?.allocatedMins ?: 0
                )
                when {
                    line != null -> allocated.add(worker(line))
                    ongoing != null -> unallocatedOnBreak.add(worker(null))
                }
            }
            val byDept = allocated
                .groupBy { it.dutyLine!! }
                .toSortedMap(compareBy { it.ordinal })
                .mapValues { (_, list) -> list.sortedBy { it.employee.name } }
            LiveState(
                byDepartment = byDept,
                unallocatedOnBreak = unallocatedOnBreak.sortedBy { it.employee.name },
                onDuty = allocated.size,
                onBreak = allocated.count { it.onBreak } + unallocatedOnBreak.size
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LiveState())

    // ---- Report: completed breaks for the selected date (today by default) ----
    private val _reportDate = MutableStateFlow(LocalDate.now())
    val reportDate: StateFlow<LocalDate> = _reportDate.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    val reportRecords: StateFlow<List<BreakRecord>> =
        _reportDate.flatMapLatest { date ->
            if (date == LocalDate.now()) {
                // Today: live from the punch feed + current allocations.
                combine(allocationRepository.observeAllocations(), breaks.updates, directory.employees) { allocations, _, employees ->
                    employees.flatMap { emp ->
                        val dept = allocations[emp.biometricId]?.displayName ?: emp.department
                        breaks.breaksFor(emp.biometricId).filter { !it.ongoing }.map { recordOf(date, emp.name, dept, it) }
                    }.sortedBy { it.punchTime.toSecondOfDay() }
                }
            } else {
                // Past day: fetch that day's punches from Supabase and derive.
                flow { emit(loadPastRecords(date)) }
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun setReportDate(date: LocalDate) { _reportDate.value = date }

    private fun recordOf(date: LocalDate, name: String, dept: String, b: WorkerBreak) = BreakRecord(
        date = date, punchTime = b.start, name = name, department = dept, type = b.type,
        start = b.start, end = b.end!!, totalMins = b.totalMins!!, allocatedMins = b.allocatedMins,
        mispunch = b.mispunch, systemClosed = b.systemClosed
    )

    private suspend fun loadPastRecords(date: LocalDate): List<BreakRecord> {
        val (punchesMap, sysMap) = fetchPunchesOn(date)
        if (punchesMap.isEmpty()) return emptyList()
        val employees = directory.employees.first()
        val byBio = employees.associateBy { it.biometricId }
        val schedule = _schedules.value.getValue(Shift.SHIFT_1)
        return punchesMap.flatMap { (bio, punches) ->
            val emp = byBio[bio]
            val name = emp?.name ?: bio
            val dept = emp?.department ?: "—"
            val sysTimes = sysMap[bio].orEmpty()
            BreakDeriver.derive(punches, schedule)
                .filter { !it.ongoing }
                .map { if (it.end in sysTimes) it.copy(systemClosed = true) else it }
                .map { recordOf(date, name, dept, it) }
        }.sortedBy { it.punchTime.toSecondOfDay() }
    }

    private suspend fun fetchPunchesOn(date: LocalDate): Pair<Map<String, List<LocalTime>>, Map<String, Set<LocalTime>>> =
        withContext(Dispatchers.IO) {
            val empty = emptyMap<String, List<LocalTime>>() to emptyMap<String, Set<LocalTime>>()
            if (!SupabaseConfig.isConfigured) return@withContext empty
            val text = runCatching { SupabaseRest.rpc("punches_on", JSONObject().put("p_date", date.toString())) }.getOrNull()
                ?: return@withContext empty
            val rows = runCatching { JSONArray(text) }.getOrNull() ?: return@withContext empty
            val map = HashMap<String, MutableList<LocalTime>>()
            val sys = HashMap<String, MutableSet<LocalTime>>()
            for (i in 0 until rows.length()) {
                val o = rows.getJSONObject(i)
                val id = o.optString("biometric_id")
                val t = runCatching { LocalTime.parse(o.getString("t")) }.getOrNull() ?: continue
                if (id.isEmpty()) continue
                map.getOrPut(id) { mutableListOf() }.add(t)
                if (o.optBoolean("sys", false)) sys.getOrPut(id) { mutableSetOf() }.add(t)
            }
            map to sys
        }

    fun breaksFor(biometricId: String): List<WorkerBreak> = breaks.breaksFor(biometricId)

    /**
     * Ends the ongoing break for each worker (closed through system). The next
     * punch poll reflects it: they drop off "on break" and the break shows as a
     * completed, system-closed break in the report.
     */
    fun removeFromBreak(biometricIds: List<String>) {
        if (biometricIds.isEmpty() || !SupabaseConfig.isConfigured) return
        viewModelScope.launch(Dispatchers.IO) {
            val arr = JSONArray().apply { biometricIds.forEach { put(it) } }
            runCatching { SupabaseRest.rpc("close_breaks_system", JSONObject().put("p_ids", arr)) }
        }
    }

    // ---- Schedule (editable, in memory) ----
    private val _selectedShift = MutableStateFlow(Shift.SHIFT_1)
    private val _schedules = MutableStateFlow(BreakSeed.defaultSchedules())

    val selectedShift: StateFlow<Shift> = _selectedShift.asStateFlow()

    val currentSchedule: StateFlow<ShiftSchedule> =
        combine(_selectedShift, _schedules) { shift, map -> map.getValue(shift) }
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(5_000),
                BreakSeed.defaultSchedules().getValue(Shift.SHIFT_1)
            )

    /** Ticks every second so Live timers count up. */
    val now: StateFlow<LocalTime> = flow {
        while (true) {
            emit(LocalTime.now())
            delay(1_000)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LocalTime.now())

    /** Polls the iMin monitor + biometric machine heartbeats for the status lights. */
    val deviceHealth: StateFlow<DeviceHealth> = flow {
        while (true) {
            emit(fetchDeviceHealth())
            delay(10_000)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DeviceHealth())

    private suspend fun fetchDeviceHealth(): DeviceHealth = withContext(Dispatchers.IO) {
        if (!SupabaseConfig.isConfigured) return@withContext DeviceHealth()
        val text = runCatching { SupabaseRest.rpc("get_device_status", JSONObject()) }.getOrNull()
            ?: return@withContext DeviceHealth()
        val rows = runCatching { JSONArray(text) }.getOrNull() ?: return@withContext DeviceHealth()
        var bio = false
        var mon = false
        for (i in 0 until rows.length()) {
            val o = rows.optJSONObject(i) ?: continue
            val secs = o.optDouble("seconds_ago", Double.MAX_VALUE)
            when (o.optString("device")) {
                "washroom_machine" -> bio = secs < DEVICE_ONLINE_SECS
                "imin_monitor" -> mon = secs < DEVICE_ONLINE_SECS
            }
        }
        DeviceHealth(biometricOnline = bio, monitorOnline = mon, known = true)
    }

    // ---- Alarm settings (volume + tone), shared with the washroom monitor ----
    private val _alarm = MutableStateFlow(AlarmConfig())
    val alarm: StateFlow<AlarmConfig> = _alarm.asStateFlow()

    init {
        // Pull any saved schedules from Supabase so edits persist across sessions
        // and this device shows what the washroom monitor is using.
        viewModelScope.launch(Dispatchers.IO) {
            val loaded = Shift.entries.mapNotNull { s -> ScheduleStore.load(s)?.let { s to it } }
            if (loaded.isNotEmpty()) _schedules.update { it + loaded.toMap() }
        }
        // Load alarm config + the custom tone library.
        viewModelScope.launch(Dispatchers.IO) {
            val cfg = runCatching { AlarmStore.load() }.getOrNull() ?: AlarmConfig()
            val tones = runCatching { AlarmStore.listTones() }.getOrNull().orEmpty()
            _alarm.value = cfg.copy(customTones = (cfg.customTones + tones).distinctBy { it.id })
        }
    }

    /** Update the volume while dragging (local only); call [saveAlarm] to persist. */
    fun setAlarmVolumeLocal(v: Int) = _alarm.update { it.copy(volume = v.coerceIn(0, 100)) }

    fun saveAlarm() {
        val c = _alarm.value
        viewModelScope.launch(Dispatchers.IO) { runCatching { AlarmStore.save(c) } }
    }

    fun setAlarmTone(id: String) {
        _alarm.update { it.copy(tone = id) }
        saveAlarm()
    }

    /** Upload a new custom tone (audio bytes), select it, and persist. */
    fun addCustomTone(name: String, bytes: ByteArray) {
        viewModelScope.launch(Dispatchers.IO) {
            val id = "tone_" + java.util.UUID.randomUUID().toString().take(8)
            val b64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
            val ok = runCatching { AlarmStore.addTone(id, name, b64) }.isSuccess
            if (ok) {
                _alarm.update { it.copy(customTones = it.customTones + CustomTone(id, name), tone = id) }
                runCatching { AlarmStore.save(_alarm.value) }
            }
        }
    }

    fun removeCustomTone(id: String) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { AlarmStore.deleteTone(id) }
            _alarm.update {
                it.copy(
                    customTones = it.customTones.filterNot { t -> t.id == id },
                    tone = if (it.tone == id) "factory" else it.tone
                )
            }
            runCatching { AlarmStore.save(_alarm.value) }
        }
    }

    fun selectShift(shift: Shift) { _selectedShift.value = shift }

    /** Saves the currently selected shift's schedule to Supabase (washroom monitor reads it). */
    fun saveSchedule() {
        val shift = _selectedShift.value
        val schedule = _schedules.value.getValue(shift)
        viewModelScope.launch(Dispatchers.IO) { runCatching { ScheduleStore.save(shift, schedule) } }
    }

    fun setWindowTimes(type: BreakType, start: LocalTime, end: LocalTime) =
        editWindow(type) { it.copy(start = start, end = end) }

    fun setAllocated(type: BreakType, mins: Int) =
        editWindow(type) { it.copy(allocatedMins = mins.coerceAtLeast(0)) }

    fun setWashroom(perBreakMins: Int, count: Int) =
        editShift { it.copy(washroom = WashroomRule(perBreakMins.coerceAtLeast(0), count.coerceAtLeast(0))) }

    /** Add a break to the selected shift (kept sorted by start time). No-op if present. */
    fun addWindow(type: BreakType) = editShift { sched ->
        if (sched.windows.any { it.type == type }) sched
        else sched.copy(windows = (sched.windows + BreakSeed.defaultWindowFor(type)).sortedBy { it.start.toSecondOfDay() })
    }

    /** Remove a break from the selected shift. */
    fun removeWindow(type: BreakType) = editShift { sched ->
        sched.copy(windows = sched.windows.filterNot { it.type == type })
    }

    private fun editWindow(type: BreakType, block: (BreakWindow) -> BreakWindow) = editShift { sched ->
        sched.copy(windows = sched.windows.map { if (it.type == type) block(it) else it })
    }

    private fun editShift(block: (ShiftSchedule) -> ShiftSchedule) {
        val shift = _selectedShift.value
        _schedules.update { map -> map + (shift to block(map.getValue(shift))) }
    }

    companion object {
        fun factory(app: DutyApp) = viewModelFactory {
            initializer { BreakViewModel(app.repository, app.breakRepository, app.employeeDirectory) }
        }
    }
}
