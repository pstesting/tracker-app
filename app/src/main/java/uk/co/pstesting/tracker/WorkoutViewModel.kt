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
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.math.BigDecimal
import uk.co.pstesting.tracker.data.SessionExerciseEntity
import uk.co.pstesting.tracker.data.SetResultEntity
import uk.co.pstesting.tracker.data.WorkoutRepository
import uk.co.pstesting.tracker.workout.*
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
    val writerDeviceId: String? = null,
)

data class SetDraft(val weight: String, val reps: String, val notes: String)

class WorkoutViewModel internal constructor(app: Application, private val savedState: SavedStateHandle,
    private val repository: WorkoutRepository) : AndroidViewModel(app) {
    constructor(app: Application, savedState: SavedStateHandle) : this(app, savedState, (app as TrackerApplication).workouts)
    var pendingSaves by mutableStateOf(0)
        private set
    private val operations = Mutex()
    private val setDrafts = mutableStateMapOf<String, SetDraft>()
    private val terminalExercises = mutableSetOf<String>()
    private val terminalSessions = mutableSetOf<String>()
    private val discardedSessions = mutableSetOf<String>()
    private val weightEdits = mutableStateMapOf<String, String>()
    private val autoCompleteSlots = mutableSetOf<String>()
    private val unsavedWeights = mutableSetOf<String>()

    fun workingWeight(exercise: SessionExerciseEntity, rows: List<SetResultEntity>): String {
        if (exercise.plan.weightBasis == "Bodyweight") return "0"
        weightEdits[exercise.sessionExerciseId]?.let { return it }
        val weights = rows.filter { it.setType == WORKING }.map { it.weightKg }.distinct()
        if (weights.isEmpty()) return kgText(exercise.suggestedWeightKg ?: exercise.plan.startingWeightKg)
        return weights.singleOrNull()?.let(::kgText).orEmpty()
    }

    fun changeWeight(id: String, value: String, bodyweight: Boolean) {
        if (busy || id in terminalExercises) return
        weightEdits[id] = value
        unsavedWeights.add(id)
        setDrafts.keys.filter { it.startsWith("set:$id:") }.forEach { key ->
            setDrafts[key] = setDrafts.getValue(key).copy(weight = value)
        }
        val kg = try { parseSetInput(value, "", "", false, bodyweight).weightKg }
            catch (e: IllegalArgumentException) { message = e.message.orEmpty(); return }
        message = ""
        pendingSaves++
        viewModelScope.launch {
            try { operations.withLock {
                if (id !in terminalExercises) repository.setWorkingWeight(id, kg)
                if (weightEdits[id] == value) unsavedWeights.remove(id)
            } }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { message = "Weight could not be saved. Try again." }
            finally { pendingSaves-- }
        }
    }

    // The retained ViewModel keeps live form text across rotation/participant switches.
    // After process death, reload durable results rather than replaying an older saved bundle.
    var selectedExerciseId by mutableStateOf(savedState.get<String>("exerciseId"))
        private set
    fun openExercise(id: String?) {
        selectedExerciseId = id; savedState["exerciseId"] = id
        savedState.get<String>("sessionId")?.let { savedState["exercise:$it"] = id }
        message = ""
    }
    private fun setKey(exerciseId: String, number: Int, side: String) = "set:$exerciseId:$number:$side"
    fun setDraft(exerciseId: String, number: Int, side: String, result: SetResultEntity?, startingWeight: Double): SetDraft =
        setDrafts[setKey(exerciseId, number, side)] ?: SetDraft(
            result?.weightKg?.let { BigDecimal.valueOf(it).stripTrailingZeros().toPlainString() }
                ?: if (result == null) BigDecimal.valueOf(startingWeight).stripTrailingZeros().toPlainString() else "",
            result?.reps?.toString().orEmpty(), result?.notes.orEmpty())

    /** Inline rep entry completes a slot as soon as both values are present. */
    fun changeSet(exerciseId: String, number: Int, side: String, draft: SetDraft, bodyweight: Boolean, autoComplete: Boolean = false) {
        if (exerciseId in terminalExercises) return
        val key = setKey(exerciseId, number, side)
        if (autoComplete) autoCompleteSlots.add(key) else autoCompleteSlots.remove(key)
        setDrafts[key] = draft
        val input = try { parseSetInput(draft.weight, draft.reps, draft.notes, false, bodyweight) }
            catch (error: IllegalArgumentException) { message = error.message.orEmpty(); return }
        message = ""
        pendingSaves++
        viewModelScope.launch {
            try { operations.withLock { if (exerciseId !in terminalExercises) repository.saveSet(exerciseId, number, side, input, autoComplete && input.weightKg != null && input.reps != null) } }
            catch (error: CancellationException) { throw error }
            catch (_: Exception) { message = "Could not save these edits. Keep this screen open and try Save set again." }
            finally { pendingSaves-- }
        }
    }
    fun saveSet(exerciseId: String, number: Int, side: String, draft: SetDraft, bodyweight: Boolean) = perform {
        repository.saveSet(exerciseId, number, side, parseSetInput(draft.weight, draft.reps, draft.notes, true, bodyweight), true)
        val key = setKey(exerciseId, number, side)
        setDrafts.remove(key)
        autoCompleteSlots.remove(key)
        message = "Set saved on this phone."
    }
    fun setSkipped(id: String, skipped: Boolean) = perform {
        repository.setSkipped(id, skipped)
        if (skipped) {
            weightEdits.remove(id)
            unsavedWeights.remove(id)
        }
        if (skipped) setDrafts.keys.filter { it.startsWith("set:$id:") }.toList().forEach { key ->
            setDrafts.remove(key)
            autoCompleteSlots.remove(key)
        }
    }
    fun setNextIncrease(id: String, value: String) = perform {
        repository.setNextIncrease(id, parseIncrease(value))
        message = "Next increase saved for future sessions on this phone. This session's suggestion is unchanged."
    }
    fun resetNextIncrease(id: String) = perform {
        repository.resetNextIncrease(id)
        message = "Future sessions will use the workout plan's default increase. This session's suggestion is unchanged."
    }
    fun saveExerciseNotes(id: String, notes: String) = perform { repository.saveExerciseNotes(id, notes); message = "Exercise notes saved." }
    private suspend fun flushDrafts(sessionId: String) {
        val details = repository.sessionDetails(sessionId) ?: return
        for (exercise in details.exercises) {
            val id = exercise.sessionExerciseId
            if (id in unsavedWeights) {
                val kg = parseSetInput(weightEdits.getValue(id), "", "", false, exercise.plan.weightBasis == "Bodyweight").weightKg
                repository.setWorkingWeight(id, kg)
                unsavedWeights.remove(id)
            }
            setDrafts.filterKeys { it.startsWith("set:${exercise.sessionExerciseId}:") }.forEach { (key, draft) ->
                val parts = key.split(':')
                val input = try { parseSetInput(draft.weight, draft.reps, draft.notes, false, exercise.plan.weightBasis == "Bodyweight") }
                    catch (error: IllegalArgumentException) { throw IllegalArgumentException("${exercise.plan.exerciseName}, set ${parts[2]} ${parts[3]}: ${error.message}") }
                repository.saveSet(exercise.sessionExerciseId, parts[2].toInt(), parts[3], input, key in autoCompleteSlots && input.weightKg != null && input.reps != null)
            }
        }
    }
    val home = combine(repository.catalogue, repository.people, repository.sessions, repository.settings) { catalogue, people, sessions, settings ->
        WorkoutHome(catalogue, people, sessions, settings?.selectedPersonId ?: people.firstOrNull()?.personId, false, settings?.writerDeviceId)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), WorkoutHome())

    val selectedSessionId = MutableStateFlow(savedState.get<String>("sessionId"))
    @OptIn(ExperimentalCoroutinesApi::class)
    val selectedSession = selectedSessionId.flatMapLatest { id -> if (id == null) flowOf(null) else repository.session(id).onEach { details ->
        if (details == null && selectedSessionId.value == id) {
            terminalSessions.add(id)
            discardedSessions.add(id)
            clearDraft(id)
            savedState.remove<String>("exercise:$id")
            openSession(null)
            message = "That session is no longer on this phone."
        }
    } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    private val drafts = mutableStateMapOf<String, String>()
    fun notesFor(id: String, stored: String): String = drafts[id] ?: savedState.get<String>("notes:$id") ?: stored
    fun changeNotes(id: String, value: String) {
        if (id in terminalSessions) return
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

    fun clearMessage(displayed: String) {
        if (message == displayed) message = ""
    }

    fun selectPerson(id: String) = perform { repository.selectPerson(id) }
    fun openSession(id: String?) {
        if (id in discardedSessions) { message = "That session has been discarded."; return }
        selectedSessionId.value = id
        savedState["sessionId"] = id
        openExercise(savedState.get<String>("exercise:$id"))
        message = ""
    }
    fun startSession(personId: String, workoutId: String) = perform {
        openSession(repository.startSession(personId, workoutId))
        message = "Session saved on this phone."
    }
    fun startTogether(firstPerson: String, firstWorkout: String, secondPerson: String, secondWorkout: String) = perform {
        val ids = repository.startTogether(firstPerson, firstWorkout, secondPerson, secondWorkout)
        openSession(ids.first())
        message = "Both sessions saved on this phone. Switch participant to record each person's sets."
    }
    fun saveAndClose(id: String, notes: String) = perform {
        flushDrafts(id)
        repository.saveNotes(id, notes)
        clearDraft(id)
        openSession(null)
        message = "Session saved. Resume it whenever you are ready."
    }
    fun finishSession(id: String, notes: String) = perform {
        flushDrafts(id)
        repository.finishSession(id, notes)
        forgetSession(id, repository.sessionDetails(id)?.exercises.orEmpty().map { it.sessionExerciseId }, discarded = false)
        message = "Session finished and saved on this phone."
    }
    fun finishTogether(ids: List<String>) = perform {
        val sessions = ids.map { repository.sessionDetails(it) ?: throw WorkoutFailure("Workout no longer available.") }
        sessions.forEach { details ->
            try { flushDrafts(details.session.sessionId) }
            catch (invalid: IllegalArgumentException) {
                openSession(details.session.sessionId)
                throw IllegalArgumentException("${details.session.personName} · ${invalid.message}")
            }
        }
        repository.finishTogether(sessions.associate { it.session.sessionId to notesFor(it.session.sessionId, it.session.notes) })
        sessions.forEach { detail -> forgetSession(detail.session.sessionId, detail.exercises.map { it.sessionExerciseId }, false) }
        message = "Both workouts finished and saved to history."
    }
    fun observeSession(id: String) = repository.session(id)

    fun cancelSession(id: String, notes: String) = perform {
        val details = repository.sessionDetails(id)
        // Valid edits queued before this operation finish first. Invalid form text is not flushed.
        repository.cancelSession(id, notes)
        forgetSession(id, details?.exercises.orEmpty().map { it.sessionExerciseId }, discarded = false)
        message = "Workout cancelled. Saved results are kept for review and excluded from future weight suggestions."
    }
    fun discardSession(id: String) = perform {
        val details = repository.sessionDetails(id)
        val sharedDeletion=repository.discardSession(id)
        forgetSession(id, details?.exercises.orEmpty().map { it.sessionExerciseId }, discarded = true)
        message = if(sharedDeletion)"Session discarded here. Shared deletion is queued for sync." else "Session discarded from this phone."
    }
    private fun forgetSession(id: String, exercises: List<String>, discarded: Boolean) {
        terminalSessions.add(id)
        terminalExercises.addAll(exercises)
        if (discarded) discardedSessions.add(id)
        setDrafts.keys.filter { key -> exercises.any { key.startsWith("set:$it:") } }.toList().forEach { setDrafts.remove(it) }
        exercises.forEach(weightEdits::remove)
        unsavedWeights.removeAll(exercises.toSet())
        autoCompleteSlots.removeAll { key -> exercises.any { key.startsWith("set:$it:") } }
        clearDraft(id)
        savedState.remove<String>("exercise:$id")
        if (selectedSessionId.value == id) openSession(null)
    }

    private fun perform(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            try { operations.withLock { block() } }
            catch (error: CancellationException) { throw error }
            catch (error: IllegalArgumentException) { message = error.message.orEmpty() }
            catch (error: WorkoutFailure) { message = error.message.orEmpty() }
            catch (_: Exception) { message = "Could not save the change. Your previously saved sessions remain on this phone. Please try again." }
            finally { busy = false }
        }
    }
}
