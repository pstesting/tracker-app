package uk.co.pstesting.tracker.workout

/**
 * Retained by the ViewModel. No Activity or launcher is stored here.
 * A resolution remains pending until a currently started Activity launches it.
 */
class ResolutionHandoff<T> {
    data class Ticket<T>(val id: Long, val value: T)
    private var nextId = 0L
    var pending: Ticket<T>? = null
        private set
    var inFlight = false
        private set

    @Synchronized fun offer(value: T): Ticket<T> {
        check(pending == null && !inFlight)
        return Ticket(++nextId, value).also { pending = it }
    }

    /** Invoke on the main thread while the receiving Activity is STARTED. */
    @Synchronized fun deliver(id: Long, launch: (T) -> Unit): Boolean {
        val ticket = pending?.takeIf { it.id == id } ?: return false
        // Only consume after launch succeeds; an unregistered launcher must not lose consent.
        launch(ticket.value)
        pending = null
        inFlight = true
        return true
    }

    @Synchronized fun complete() {
        pending = null
        inFlight = false
    }
}
