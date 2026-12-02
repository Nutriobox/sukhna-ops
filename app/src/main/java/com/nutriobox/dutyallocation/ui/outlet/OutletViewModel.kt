package com.nutriobox.dutyallocation.ui.outlet

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.nutriobox.dutyallocation.DutyApp
import com.nutriobox.dutyallocation.data.EmployeeDirectory
import com.nutriobox.dutyallocation.data.auth.AuthRepository
import com.nutriobox.dutyallocation.data.outlet.BioDevice
import com.nutriobox.dutyallocation.data.outlet.OutletAttendance
import com.nutriobox.dutyallocation.data.outlet.OutletAttendanceRow
import com.nutriobox.dutyallocation.data.outlet.OutletDevice
import com.nutriobox.dutyallocation.data.outlet.OutletStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.ChronoUnit

data class OutletUiState(
    val outlets: List<String> = emptyList(),
    val selectedOutlet: String? = null,
    val from: LocalDate = LocalDate.now(),
    val to: LocalDate = LocalDate.now(),
    val rows: List<OutletAttendanceRow> = emptyList(),
    val presentCount: Int = 0,
    val lateCount: Int = 0,
    val shiftStart: LocalTime = LocalTime.of(9, 0),
    val shiftEnd: LocalTime = LocalTime.of(18, 0),
    val devices: List<OutletDevice> = emptyList(),
    /** All biometric machines with online/offline status (Devices panel). */
    val bioDevices: List<BioDevice> = emptyList(),
    val isAdmin: Boolean = false,
    val loading: Boolean = true,
    val error: String? = null,
    /** Set after a "Download" range is loaded; the screen then opens the save dialog. */
    val pendingDownload: Boolean = false
) {
    val singleDay: Boolean get() = from == to
    val dayCount: Long get() = ChronoUnit.DAYS.between(from, to) + 1
    val staffCount: Int get() = rows.map { it.biometricId }.distinct().size
}

class OutletViewModel(
    private val directory: EmployeeDirectory,
    private val auth: AuthRepository
) : ViewModel() {

    private val _state = MutableStateFlow(OutletUiState(isAdmin = auth.currentUser.value?.isAdmin == true))
    val state: StateFlow<OutletUiState> = _state.asStateFlow()

    private val token get() = auth.currentUser.value?.token.orEmpty()

    init { loadOutlets(); loadBioDevices() }

    /** Refresh the machines' online/offline status (also called by the screen every 15 s). */
    fun loadBioDevices() {
        viewModelScope.launch {
            runCatching {
                val beats = withContext(Dispatchers.IO) { OutletStore.deviceHeartbeats() }
                val outletDevices = withContext(Dispatchers.IO) { OutletStore.listDevices() }
                _state.update { it.copy(bioDevices = BioDevice.build(beats, outletDevices), devices = outletDevices) }
            }
        }
    }

    fun loadOutlets() {
        viewModelScope.launch {
            try {
                if (_state.value.isAdmin) withContext(Dispatchers.IO) { autoNameKnownDevices() }
                val outlets = withContext(Dispatchers.IO) { OutletStore.listOutlets() }
                val devices = withContext(Dispatchers.IO) { OutletStore.listDevices() }
                val selected = _state.value.selectedOutlet ?: outlets.firstOrNull()
                _state.update { it.copy(outlets = outlets, devices = devices, selectedOutlet = selected) }
                if (selected != null) loadAttendance() else _state.update { it.copy(loading = false) }
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, error = "Couldn't load outlets.") }
            }
        }
    }

    /**
     * Admin only: give unnamed outlet machines their known outlet name (so they show in the
     * picker without typing), and drop factory/washroom machines that slipped into the list.
     */
    private fun autoNameKnownDevices() {
        val devices = runCatching { OutletStore.listDevices() }.getOrDefault(emptyList())
        for (d in devices) {
            if (d.outlet != null) continue
            val known = BioDevice.KNOWN[d.serial] ?: continue
            runCatching {
                if (known.second == "Outlet") OutletStore.setDevice(token, d.serial, known.first)
                else OutletStore.deleteDevice(token, d.serial)
            }
        }
    }

    fun selectOutlet(outlet: String) {
        _state.update { it.copy(selectedOutlet = outlet) }
        loadAttendance()
    }

    /** Single day (arrows / Today). */
    fun setDate(date: LocalDate) = setRange(date, date)

    /** Date range from the calendar. [download] = open the save dialog once loaded. */
    fun setRange(from: LocalDate, to: LocalDate, download: Boolean = false) {
        val today = LocalDate.now()
        val a = minOf(from, to).coerceAtMost(today)
        val b = maxOf(from, to).coerceAtMost(today)
        _state.update { it.copy(from = a, to = b) }
        loadAttendance(download)
    }

    fun downloadHandled() = _state.update { it.copy(pendingDownload = false) }

    /** Re-pull punches + recompute (also used for the live auto-refresh). */
    fun loadAttendance(download: Boolean = false) {
        val outlet = _state.value.selectedOutlet ?: return
        val from = _state.value.from
        val to = _state.value.to
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            try {
                val (shiftStart, shiftEnd) = withContext(Dispatchers.IO) { OutletStore.getShift(outlet) }
                // Fetch the range + 1 day after, so after-midnight outs (before 5 AM) are counted.
                val days = generateSequence(from.minusDays(OutletAttendance.CONTEXT_DAYS_BEFORE)) { it.plusDays(1) }
                    .takeWhile { !it.isAfter(to.plusDays(1)) }.toList()
                val gate = Semaphore(6)
                val punchesByDate = withContext(Dispatchers.IO) {
                    days.map { d -> async { gate.withPermit { d to OutletStore.punchesOn(outlet, d) } } }.awaitAll().toMap()
                }
                val employees = directory.employees.first()
                val byBio = employees.associateBy { it.biometricId }
                val outletNames = withContext(Dispatchers.IO) { OutletStore.listEmployees() }
                val rows = OutletAttendance.deriveRange(
                    punchesByDate, from, to,
                    nameOf = { bio -> outletNames[bio] ?: byBio[bio]?.name ?: bio },
                    shiftStart = shiftStart,
                    now = LocalDateTime.now()
                ).sortedWith(compareBy<OutletAttendanceRow> { it.date }.thenBy { it.arrival?.toSecondOfDay() ?: 0 })
                // Ignore a stale result if the range changed while loading.
                if (_state.value.from != from || _state.value.to != to || _state.value.selectedOutlet != outlet) return@launch
                _state.update {
                    it.copy(
                        rows = rows,
                        presentCount = rows.count { r -> r.ongoing },
                        lateCount = rows.count { r -> r.late },
                        shiftStart = shiftStart,
                        shiftEnd = shiftEnd,
                        loading = false,
                        pendingDownload = download
                    )
                }
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, error = "Couldn't load attendance.") }
            }
        }
    }

    // ---- admin: device + shift management ----
    fun nameDevice(serial: String, outlet: String) {
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { OutletStore.setDevice(token, serial, outlet.trim()) } }
            loadOutlets()
        }
    }

    fun deleteDevice(serial: String) {
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { OutletStore.deleteDevice(token, serial) } }
            loadOutlets()
        }
    }

    fun setShift(start: String, end: String) {
        val outlet = _state.value.selectedOutlet ?: return
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { OutletStore.setShift(token, outlet, start, end) } }
            loadAttendance()
        }
    }

    companion object {
        fun factory(app: DutyApp) = viewModelFactory {
            initializer { OutletViewModel(app.employeeDirectory, app.authRepository) }
        }
    }
}
