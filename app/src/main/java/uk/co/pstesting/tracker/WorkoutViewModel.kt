package uk.co.pstesting.tracker

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import uk.co.pstesting.tracker.data.CatalogueWithPlans
import uk.co.pstesting.tracker.data.PersonEntity
import uk.co.pstesting.tracker.data.SessionEntity
import uk.co.pstesting.tracker.data.WorkoutFailure

data class WorkoutHome(
    val catalogue: CatalogueWithPlans? = null,
    val people: List<PersonEntity> = emptyList(),
    val sessions: List<SessionEntity> = emptyList(),
    val selectedPersonId: String? = null,
    val loading: Boolean = true,
)

class WorkoutViewModel(app: Application, private val savedState: SavedStateHandle) : AndroidViewModel(app) {
    private val repository = (app as TrackerApplication).workouts
    val home = combine(repository.catalogue, repository.people, repository.sessions, repository.settings) { catalogue, people, sessions, settings ->
        WorkoutHome(catalogue, people, sessions, settings?.selectedPersonId ?: people.firstOrNull()?.personId, false)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), WorkoutHome())

    val selectedSessionId = MutableStateFlow(savedState.get<String>("sessionId"))
    @OptIn(ExperimentalCoroutinesApi::class)
    val selectedSession = selectedSessionId.flatMapLatest { id -> if (id == null) flowOf(null) else repository.session(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    private val drafts = mutableStateMapOf<String, String>()
    fun notesFor(id: String, stored: String): String = drafts[id] ?: savedState.get<String>("notes:$id") ?: stored
    fun changeNotes(id: String, value: String) {
        drafts[id] = value
        savedState["notes:$id"] = value
    }
    private fun clearDraft(id: String) {
        drafts.remove(id)
        savedState.remove<String>("notes:$id")
    }
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf("")
        private set

    fun selectPerson(id: String) = perform { repository.selectPerson(id) }
    fun openSession(id: String?) {
        selectedSessionId.value = id
        savedState["sessionId"] = id
        message = ""
    }
    fun startSession(personId: String, workoutId: String) = perform {
        openSession(repository.startSession(personId, workoutId))
        message = "Session saved on this phone."
    }
    fun saveAndClose(id: String, notes: String) = perform {
        repository.saveNotes(id, notes)
        clearDraft(id)
        openSession(null)
        message = "Session saved. Resume it whenever you are ready."
    }
    fun finishSession(id: String, notes: String) = perform {
        repository.finishSession(id, notes)
        clearDraft(id)
        openSession(null)
        message = "Session finished and saved on this phone."
    }
    private fun perform(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            try { block() }
            catch (error: WorkoutFailure) { message = error.message.orEmpty() }
            catch (_: Exception) { message = "Could not save the change. Your previously saved sessions remain on this phone. Please try again." }
            finally { busy = false }
        }
    }
}
