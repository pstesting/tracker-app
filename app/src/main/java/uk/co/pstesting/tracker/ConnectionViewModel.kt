package uk.co.pstesting.tracker

import android.app.Application
import android.app.PendingIntent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import uk.co.pstesting.tracker.data.SyncStore
import uk.co.pstesting.tracker.data.WorkoutRepository
import uk.co.pstesting.tracker.sheets.CheckReport
import uk.co.pstesting.tracker.sheets.Cleanup
import uk.co.pstesting.tracker.sheets.GoogleSheetsTransport
import uk.co.pstesting.tracker.sheets.PendingProbe
import uk.co.pstesting.tracker.sheets.PlanIdJournal
import uk.co.pstesting.tracker.sheets.PlanIds
import uk.co.pstesting.tracker.sheets.ProbeFailure
import uk.co.pstesting.tracker.sheets.ProbeJournal
import uk.co.pstesting.tracker.sheets.SheetsProbe
import uk.co.pstesting.tracker.sheets.SyncFailure
import uk.co.pstesting.tracker.sheets.WorkbookContract
import uk.co.pstesting.tracker.sheets.spreadsheetId
import uk.co.pstesting.tracker.workout.ResolutionHandoff

enum class CheckAction {
    READ,
    WRITE,
    RECOVER,
    REFRESH,
    SYNC,
    ASSIGN_IDS,
}

class ConnectionViewModel(
    app: Application,
    private val state: SavedStateHandle,
    private val authorizer: GoogleAuthorizer,
    private val repository: WorkoutRepository,
    private val syncStore: SyncStore? = null,
) : AndroidViewModel(app) {
    constructor(
        app: Application,
        state: SavedStateHandle,
    ) : this(
        app,
        state,
        PlayServicesAuthorizer(app),
        (app as TrackerApplication).workouts,
        app.sync,
    )

    private val handoff = ResolutionHandoff<PendingIntent>()
    private val resolutionState = MutableStateFlow<ResolutionHandoff.Ticket<PendingIntent>?>(null)
    val pendingResolution = resolutionState.asStateFlow()
    private var generation = 0L
    private var action: CheckAction? = null
    private var actionWorkbook = ""

    private val preferences = app.getSharedPreferences("et0_connection", 0)
    private val journal =
        object : ProbeJournal {
            override fun read(): PendingProbe? {
                val value = preferences.getString("pending_probe", null) ?: return null
                return try {
                    val json = JSONObject(value)
                    PendingProbe(
                        json.getString("workbookId"),
                        json.getInt("sheetId"),
                        json.getString("title"),
                        json.getString("runId"),
                    )
                } catch (_: Exception) {
                    throw ProbeFailure(
                        "The recovery record is unreadable. Inspect the test workbook before clearing app storage."
                    )
                }
            }

            override fun save(probe: PendingProbe) {
                val json =
                    JSONObject()
                        .put("workbookId", probe.workbookId)
                        .put("sheetId", probe.sheetId)
                        .put("title", probe.title)
                        .put("runId", probe.runId)
                if (!preferences.edit().putString("pending_probe", json.toString()).commit()) {
                    throw ProbeFailure(
                        "Could not save the recovery record. No write was attempted."
                    )
                }
            }

            override fun clear() {
                if (!preferences.edit().remove("pending_probe").commit())
                    throw ProbeFailure("Could not clear the recovery record.")
            }
        }

    var workbook by
        mutableStateOf(
            state.get<String>("workbook") ?: preferences.getString("workbook", "").orEmpty()
        )
        private set

    var accountName by
        mutableStateOf(state.get<String>("account") ?: preferences.getString("account", null))
        private set

    var accountChoice by mutableStateOf(state.get<String>("accountChoice") ?: accountName.orEmpty())
        private set

    fun chooseForSettings(name: String?) {
        accountChoice = name.orEmpty()
        state["accountChoice"] = accountChoice
    }

    fun saveConnection(input: String) {
        if (busy) return
        val id = if (input.isBlank()) "" else try { spreadsheetId(input) } catch (e: ProbeFailure) {
            status = e.message.orEmpty()
            return
        }
        val pause = accountName.orEmpty() != accountChoice || (syncEnabled && id != syncWorkbook)
        val account = accountChoice.takeIf { it.isNotBlank() }
        val edit = preferences.edit().putString("workbook", id).putString("account", account)
        if (pause) edit.putBoolean("sync_enabled", false)
        edit.apply()
        if (pause) syncEnabled = false
        workbook = id
        state["workbook"] = id
        accountName = account
        state["account"] = account
        status = "Google Sheets settings saved on this phone."
    }

    var busy by mutableStateOf(false)
        private set

    var status by mutableStateOf("Choose the Google account with access to your workout spreadsheet.")
        private set

    var pending by mutableStateOf<PendingProbe?>(null)
        private set

    var recoveryBlocked by mutableStateOf(false)
        private set

    var canClearRecovery by mutableStateOf(false)
        private set

    private var syncWorkbook by mutableStateOf(preferences.getString("sync_workbook", null))
    val syncConfigured: Boolean
        get() = runCatching { spreadsheetId(workbook) == syncWorkbook }.getOrDefault(false)

    private var pendingBooks = emptySet<String>()
    var syncEnabled by mutableStateOf(preferences.getBoolean("sync_enabled", false))
        private set

    var pendingUploads by mutableStateOf(0)
        private set

    var idsPending by mutableStateOf(preferences.contains("plan_ids"))
        private set

    private var lastAutoAttempt = 0L
    private val idJournal =
        object : PlanIdJournal {
            override fun read() = preferences.getString("plan_ids", null)?.let(::JSONObject)

            override fun save(value: JSONObject) {
                if (!preferences.edit().putString("plan_ids", value.toString()).commit())
                    throw SyncFailure(
                        "Could not save ID recovery information. No write was attempted."
                    )
                idsPending = true
            }

            override fun clear() {
                if (!preferences.edit().remove("plan_ids").commit())
                    throw SyncFailure("Could not clear ID recovery information.")
                idsPending = false
            }
        }

    init {
        refreshRecovery()
        viewModelScope.launch {
            repository.uploads.collect {
                pendingUploads = it.size
                pendingBooks = it.map { item -> item.workbookId }.toSet()
            }
        }
        if (syncStore != null)
            viewModelScope.launch {
                while (isActive) {
                    delay(10_000)
                    val network = app.getSystemService(ConnectivityManager::class.java)
                    val online =
                        network?.activeNetwork?.let {
                            network
                                .getNetworkCapabilities(it)
                                ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                        } == true
                    if (
                        syncEnabled &&
                            syncConfigured &&
                            syncWorkbook in pendingBooks &&
                            online &&
                            !busy &&
                            accountName != null &&
                            System.currentTimeMillis() - lastAutoAttempt >= 60_000
                    )
                        request(CheckAction.SYNC)
                }
            }
    }

    fun enableSync() {
        val id =
            try {
                spreadsheetId(workbook)
            } catch (error: ProbeFailure) {
                status = error.message.orEmpty()
                return
            }
        syncWorkbook = id
        syncEnabled = true
        preferences.edit().putString("sync_workbook", id).putBoolean("sync_enabled", true).apply()
        request(CheckAction.SYNC)
    }

    fun resumeSync() {
        if (syncConfigured) {
            syncEnabled = true
            preferences.edit().putBoolean("sync_enabled", true).apply()
            request(CheckAction.SYNC)
        }
    }

    fun pauseSync() {
        syncEnabled = false
        preferences.edit().putBoolean("sync_enabled", false).apply()
    }

    fun updateWorkbook(value: String) {
        workbook = value
        state["workbook"] = value
        preferences.edit().putString("workbook", value).apply()
    }

    fun selectAccount(name: String) {
        accountName = name
        state["account"] = name
        preferences.edit().putString("account", name).apply()
        status = "Google account selected. Choose a connection check."
    }

    private fun prepare(requestedAction: CheckAction): Boolean {
        val action = requestedAction
        if (busy) return false
        if (action == CheckAction.SYNC && !syncConfigured) {
            status = "Enable sync for this workbook first."
            return false
        }
        if (accountName == null) {
            status = "Choose a Google account first."
            return false
        }
        try {
            if (action != CheckAction.RECOVER) spreadsheetId(workbook)
            if (action == CheckAction.WRITE && (pending != null || recoveryBlocked))
                throw ProbeFailure("Resolve the earlier temporary-tab check first.")
            if (action == CheckAction.RECOVER && pending == null)
                throw ProbeFailure("No temporary tab needs recovery.")
        } catch (error: ProbeFailure) {
            status = error.message.orEmpty()
            return false
        }
        if (action == CheckAction.SYNC) lastAutoAttempt = System.currentTimeMillis()
        this.action = action
        actionWorkbook = workbook
        busy = true
        status = "Requesting Google access…"
        return true
    }

    fun request(requestedAction: CheckAction) {
        if (!prepare(requestedAction)) return
        val requestGeneration = ++generation
        try {
            authorizer.authorize(
                requireNotNull(accountName),
                { result -> if (generation == requestGeneration) receiveAccess(result) },
                {
                    if (generation == requestGeneration)
                        authorisationFailed(
                            "Google access failed. Check the package name, signing SHA-1, test users and Sheets API setup."
                        )
                },
            )
        } catch (_: Exception) {
            authorisationFailed(
                "Google access could not be requested. Check Google Play services and try again."
            )
        }
    }

    fun receiveAccess(result: GoogleAccess) {
        when (result) {
            is GoogleAccess.Consent -> {
                if (action == null) return
                resolutionState.value = handoff.offer(result.intent)
                status = "Waiting for Google consent…"
            }
            is GoogleAccess.Granted -> authorised(result.token)
            GoogleAccess.MissingPermission ->
                authorisationFailed(
                    "Spreadsheet access was not granted. Select the operation again when ready."
                )
        }
    }

    fun launchResolution(ticketId: Long, launcher: ActivityResultLauncher<IntentSenderRequest>) {
        try {
            if (
                handoff.deliver(ticketId) { intent ->
                    launcher.launch(IntentSenderRequest.Builder(intent.intentSender).build())
                }
            ) {
                resolutionState.value = null
            }
        } catch (_: IllegalStateException) {
            // Configuration change unregistered the old launcher. Keep the ticket for the next
            // STARTED Activity.
            status = "Waiting for Google consent…"
        } catch (_: Exception) {
            authorisationFailed("Google consent could not be opened. Try again.")
        }
    }

    override fun onCleared() {
        generation++
        super.onCleared()
    }

    fun authorisationFailed(message: String) {
        if (action == CheckAction.SYNC) {
            syncEnabled = false
            preferences.edit().putBoolean("sync_enabled", false).apply()
        }
        busy = false
        action = null
        handoff.complete()
        resolutionState.value = null
        status = message
    }

    fun authorised(token: String) {
        val requestedAction = action
        action = null
        handoff.complete()
        resolutionState.value = null
        if (requestedAction == null) {
            authorisationFailed(
                "Google access returned without an active check. Select the check again."
            )
            return
        }
        val input = actionWorkbook
        busy = true
        status = "Checking the test workbook…"
        viewModelScope.launch {
            try {
                if (requestedAction == CheckAction.SYNC) {
                    status =
                        withContext(Dispatchers.IO) {
                            requireNotNull(syncStore) { "Sync is unavailable" }
                                .sync(spreadsheetId(input), GoogleSheetsTransport(token))
                        }
                } else if (
                    requestedAction == CheckAction.REFRESH ||
                        requestedAction == CheckAction.ASSIGN_IDS
                ) {
                    val rows =
                        withContext(Dispatchers.IO) {
                            val id = spreadsheetId(input)
                            val rows =
                                if (requestedAction == CheckAction.ASSIGN_IDS)
                                    PlanIds(GoogleSheetsTransport(token), idJournal).assign(id)
                                else
                                    WorkbookContract.bundled()
                                        .load(GoogleSheetsTransport(token), id)
                            repository.replaceCatalogue(id, rows)
                            rows
                        }
                    status =
                        "Workouts saved on this phone: ${rows.size} exercise entries for ${rows.map { it.personId }.distinct().size} people. You can now use Workouts offline."
                } else {
                    val report =
                        withContext(Dispatchers.IO) {
                            val probe = SheetsProbe(GoogleSheetsTransport(token), journal)
                            if (requestedAction == CheckAction.RECOVER) probe.recover()
                            else probe.run(input, requestedAction == CheckAction.WRITE)
                        }
                    showReport(report, requestedAction)
                }
            } catch (error: SyncFailure) {
                status =
                    "${error.message} Queued changes and previously saved history remain on this phone."
            } catch (error: uk.co.pstesting.tracker.data.WorkoutFailure) {
                status = "${error.message} Previously saved sessions remain on this phone."
            } catch (error: ProbeFailure) {
                status =
                    "${error.message} Previously cached workouts and local sessions remain available."
            } catch (_: Exception) {
                status =
                    "Could not finish the operation. Previously saved workouts and sessions remain on this phone. Check recovery before trying another temporary write."
            } finally {
                busy = false
                refreshRecovery()
            }
        }
    }

    private fun showReport(report: CheckReport, action: CheckAction) {
        canClearRecovery = report.cleanup == Cleanup.NOT_OBSERVED
        status =
            buildList {
                    if (report.readPassed)
                        add("Read passed: ${report.workoutRows} exercise entries validated.")
                    if (report.writePassed)
                        add("Write/read passed: numeric weights and both sides matched.")
                    if (report.cleanup == Cleanup.REMOVED)
                        add("Temporary tab removed and deletion confirmed.")
                    if (report.error != null) add(report.error)
                    else if (action == CheckAction.READ) add("No cells were changed.")
                }
                .joinToString("\n\n")
    }

    fun clearRecoveryAfterInspection() {
        if (!canClearRecovery || busy) return
        try {
            journal.clear()
            canClearRecovery = false
            status =
                "Recovery record cleared after your workbook inspection. You can run a new check."
            refreshRecovery()
        } catch (error: ProbeFailure) {
            status = error.message.orEmpty()
        }
    }

    private fun refreshRecovery() {
        try {
            pending = journal.read()
            recoveryBlocked = false
        } catch (error: ProbeFailure) {
            recoveryBlocked = true
            status = error.message.orEmpty()
        }
    }
}
