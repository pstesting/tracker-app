package uk.co.pstesting.tracker.sheets

import kotlin.test.*
import org.json.JSONArray
import org.json.JSONObject

class JournalSyncTest {
    private val book = "example_workbook"
    private val layout = JournalLayout("00000000-0000-0000-0000-000000000001", 101, 102, 103)

    private fun operation(): JournalOperation {
        val rows =
            JSONObject()
                .put(
                    "Sessions",
                    JSONArray(
                        listOf(
                            listOf(
                                "session",
                                "example_a",
                                "workout",
                                "Example",
                                "2026-11-29T12:00:00Z",
                                "2026-11-29T12:01:00Z",
                                "2026-11-29",
                                "Completed",
                                layout.writer,
                                3,
                                "=literal",
                                "op",
                            )
                        )
                    ),
                )
                .put(
                    "SessionExercises",
                    JSONArray(
                        listOf(
                            listOf(
                                "exercise",
                                "session",
                                "example",
                                "Example",
                                1,
                                1,
                                "A",
                                "Completed",
                                "Combined",
                                "Dumbbell",
                                null,
                                "Together",
                                3,
                                12,
                                1,
                                10,
                                null,
                                "Reason",
                                "Notes",
                                1,
                            )
                        )
                    ),
                )
                .put(
                    "Sets",
                    JSONArray(
                        listOf(
                            listOf(
                                "set",
                                "exercise",
                                1,
                                "Together",
                                0,
                                0,
                                "Working",
                                "Completed",
                                "2026-11-29T12:00:01Z",
                                1,
                                "Note",
                            )
                        )
                    ),
                )
        return JournalOperation(
            book,
            layout,
            1,
            1,
            1,
            JSONObject()
                .put("protocol", 1)
                .put("operationId", "op")
                .put("sessionId", "session")
                .put("writer", layout.writer)
                .put("revision", 3)
                .put("deleted", false)
                .put("rows", rows)
                .toString(),
        )
    }

    @Test
    fun `fixed range retries preserve typed zeroes and literal strings`() {
        val remote = MemorySheets()
        val sync = JournalSync(remote)
        sync.ensure(book, layout)
        val op = operation()
        sync.publish(op)
        sync.publish(op)
        val docs = sync.read(book)
        assertEquals(1, docs.size)
        assertTrue(equivalentDocument(op.document, docs.single().raw))
        assertEquals(0, remote.rows("ET4T_${layout.writer}")[1][4])
        assertEquals("=literal", remote.rows("ET4S_${layout.writer}")[1][10])
        assertEquals(2, remote.rows("ET4S_${layout.writer}").size)
    }

    @Test
    fun `lost response and delayed duplicate cannot append a second operation`() {
        val remote = MemorySheets()
        val sync = JournalSync(remote)
        sync.ensure(book, layout)
        remote.delayDataWrite = true
        assertFailsWith<ProbeFailure> { sync.publish(operation()) }
        val held = requireNotNull(remote.held)
        sync.publish(operation())
        remote.apply(held)
        assertEquals(1, sync.read(book).size)
    }

    @Test
    fun `unmanaged review data is never replaced by setup`() {
        val remote = MemorySheets()
        remote.set("Sessions", 10, 0, "Existing record")
        assertFailsWith<SyncFailure> { JournalSync(remote).ensure(book, layout) }
        assertEquals("Existing record", remote.rows("Sessions")[10][0])
    }

    @Test
    fun `ownership and checksum conflicts stop reads and overwrite attempts`() {
        val remote = MemorySheets()
        val sync = JournalSync(remote)
        sync.ensure(book, layout)
        sync.publish(operation())
        remote.set("ET4S_${layout.writer}", 1, 13, "invalid")
        assertFailsWith<SyncFailure> { sync.read(book) }
        assertFailsWith<SyncFailure> { sync.publish(operation()) }
        assertEquals("invalid", remote.rows("ET4S_${layout.writer}")[1][13])
    }

    @Test
    fun `JSON key order is not a record conflict`() {
        assertTrue(
            equivalentDocument("{\"x\":1,\"y\":[null,\"a\"]}", "{\"y\":[null,\"a\"],\"x\":1.0}")
        )
        assertFalse(equivalentDocument("{\"x\":1}", "{\"x\":2}"))
    }

    @Test
    fun `formula normalisation does not make an owned review look unmanaged`() {
        val remote = MemorySheets()
        val sync = JournalSync(remote)
        sync.ensure(book, layout)
        for (table in listOf("Sessions", "SessionExercises", "Sets")) {
            val formula =
                remote
                    .rows(table)[1][0]
                    .toString()
                    .replace("'_TrackerDevices'!", "_TrackerDevices!")
                    .replace("LET(", "let( ")
            remote.set(table, 1, 0, formula)
        }
        sync.ensure(book, layout)
        assertTrue(remote.rows("Sessions")[1][0].toString().contains("let( "))
    }

    @Test
    fun `a fractional manifest count cannot truncate into a valid payload`() {
        val remote = MemorySheets()
        val sync = JournalSync(remote)
        sync.ensure(book, layout)
        sync.publish(operation())
        remote.set("ET4S_${layout.writer}", 1, 12, 1.5)
        assertFailsWith<SyncFailure> { sync.read(book) }
    }
}

private class MemoryIds : PlanIdJournal {
    var pending: JSONObject? = null
    var failSave = false

    override fun read() = pending

    override fun save(value: JSONObject) {
        if (failSave) throw SyncFailure("Disk unavailable")
        pending = JSONObject(value.toString())
    }

    override fun clear() {
        pending = null
    }
}

class PlanIdsTest {
    private val book = "example_workbook"

    private fun blank(remote: MemorySheets) {
        val headers = remote.rows("WorkoutPlan")[0].map { it.toString() }
        for (r in 1..2) for (h in listOf("Plan ID", "Workout ID", "Exercise ID")) remote.set(
            "WorkoutPlan",
            r,
            headers.indexOf(h),
            "",
        )
    }

    @Test
    fun `only missing IDs are filled and a repeat creates no new identities`() {
        val remote = MemorySheets()
        blank(remote)
        val state = MemoryIds()
        val rows = PlanIds(remote, state).assign(book)
        assertEquals(2, rows.size)
        assertEquals(2, rows.map { it.planId }.distinct().size)
        assertEquals(rows, PlanIds(remote, state).assign(book))
        assertNull(state.pending)
        assertEquals(10.0, rows.first().startingWeightKg)
    }

    @Test
    fun `existing IDs are preserved without a write`() {
        val remote = MemorySheets()
        val rows = PlanIds(remote, MemoryIds()).assign(book)
        assertEquals("plan_0", rows.first().planId)
        assertTrue(remote.calls.none { it.first == "POST" })
    }

    @Test
    fun `invalid definitions and failed durable storage prevent ID writes`() {
        val remote = MemorySheets()
        blank(remote)
        val headers = remote.rows("WorkoutPlan")[0].map { it.toString() }
        remote.set("WorkoutPlan", 1, headers.indexOf("Working sets"), 0)
        assertFailsWith<ProbeFailure> { PlanIds(remote, MemoryIds()).assign(book) }
        assertTrue(remote.calls.none { it.first == "POST" })
        remote.set("WorkoutPlan", 1, headers.indexOf("Working sets"), 3)
        assertFailsWith<SyncFailure> {
            PlanIds(remote, MemoryIds().apply { failSave = true }).assign(book)
        }
        assertTrue(remote.calls.none { it.first == "POST" })
    }

    @Test
    fun `lost assignment response reconciles the existing deterministic IDs`() {
        val remote = MemorySheets()
        blank(remote)
        val state = MemoryIds()
        var lose = true
        val proxy =
            object : SheetsTransport {
                override fun request(method: String, path: String, body: JSONObject?): JSONObject {
                    val result = remote.request(method, path, body)
                    if (method == "POST" && lose) {
                        lose = false
                        throw ProbeFailure("Lost response")
                    }
                    return result
                }
            }
        assertFailsWith<ProbeFailure> { PlanIds(proxy, state).assign(book) }
        assertNotNull(state.pending)
        val rows = PlanIds(proxy, state).assign(book)
        assertEquals(2, rows.size)
        assertNull(state.pending)
        assertEquals(1, remote.calls.count { it.first == "POST" })
    }

    @Test
    fun `moved pending rows are not overwritten on retry`() {
        val remote = MemorySheets()
        blank(remote)
        val state = MemoryIds()
        val proxy =
            object : SheetsTransport {
                override fun request(method: String, path: String, body: JSONObject?): JSONObject {
                    if (method == "POST") throw ProbeFailure("Not delivered")
                    return remote.request(method, path, body)
                }
            }
        assertFailsWith<ProbeFailure> { PlanIds(proxy, state).assign(book) }
        remote.set("WorkoutPlan", 1, 0, "Changed person")
        assertFailsWith<SyncFailure> { PlanIds(remote, state).assign(book) }
        assertTrue(remote.calls.none { it.first == "POST" })
        assertNotNull(state.pending)
    }
}
