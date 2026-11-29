package uk.co.pstesting.tracker.sheets

import java.net.URLEncoder
import org.json.JSONArray
import org.json.JSONObject
import uk.co.pstesting.tracker.workout.WorkoutAssignment
import uk.co.pstesting.tracker.workout.personId

interface PlanIdJournal {
    fun read(): JSONObject?

    fun save(value: JSONObject)

    fun clear()
}

/** Only blank IDs are assigned. Context fingerprints fence retries if rows/headings were moved. */
class PlanIds(private val transport: SheetsTransport, private val journal: PlanIdJournal) {
    private fun read(book: String) =
        gridPublic(
            transport
                .request(
                    "GET",
                    "$book/values/${URLEncoder.encode("'WorkoutPlan'","UTF-8")}?valueRenderOption=UNFORMATTED_VALUE",
                )
                .optJSONArray("values") ?: JSONArray()
        )

    private val identity =
        listOf(
            "Person",
            "Workout",
            "Exercise",
            "Weight basis",
            "Equipment",
            "Equipment count",
            "Repetition mode",
            "Plan ID",
            "Workout ID",
            "Exercise ID",
        )

    private fun fingerprint(rows: Grid): String {
        val headers = rows.first().map { it.toString() }
        require(headers.containsAll(identity))
        return JSONArray(
                listOf(headers) +
                    rows.drop(1).map { row ->
                        identity.map { row.getOrNull(headers.indexOf(it))?.toString().orEmpty() }
                    }
            )
            .toString()
    }

    fun assign(book: String): List<WorkoutAssignment> {
        val current = read(book)
        if (current.isEmpty()) throw SyncFailure("WorkoutPlan is empty.")
        val headers = current.first().map { it.toString() }
        require(headers.distinct().size == headers.size && headers.containsAll(identity))
        fun cell(row: List<Any?>, name: String) =
            row.getOrNull(headers.indexOf(name))?.toString().orEmpty().trim()
        fun normalized(value: String) = value.trim().lowercase().replace(Regex("\\s+"), " ")
        fun workoutKey(row: List<Any?>) =
            personId(cell(row, "Person")) + "|" + normalized(cell(row, "Workout"))
        fun exerciseKey(row: List<Any?>) =
            listOf("Exercise", "Weight basis", "Equipment", "Equipment count", "Repetition mode")
                .joinToString("|") { normalized(cell(row, it)) }
        val rows = current.drop(1).filter { row -> row.any { it != null && it != "" } }
        fun known(header: String, key: (List<Any?>) -> String) =
            rows
                .filter { cell(it, header).isNotEmpty() }
                .groupBy(key)
                .mapValues { (_, group) ->
                    val ids = group.map { cell(it, header) }.distinct()
                    if (ids.size != 1) "" else ids.single()
                }
        val workouts = known("Workout ID", ::workoutKey)
        val exercises = known("Exercise ID", ::exerciseKey)
        val pending = journal.read()
        if (pending != null && pending.getString("workbook") != book)
            throw SyncFailure("Resolve the pending ID assignment in its original workbook first.")
        val after =
            current.mapIndexed { index, row ->
                if (index == 0 || row.all { it == null || it == "" }) row
                else {
                    val copy = MutableList<Any?>(headers.size) { row.getOrNull(it) }
                    fun fill(name: String, value: String) {
                        val col = headers.indexOf(name)
                        if (cell(copy, name).isEmpty()) copy[col] = value
                    }
                    if (cell(copy, "Workout ID").isEmpty() && workouts[workoutKey(row)] == "")
                        throw SyncFailure("Workout identity is ambiguous; assign it explicitly.")
                    if (cell(copy, "Exercise ID").isEmpty() && exercises[exerciseKey(row)] == "")
                        throw SyncFailure("Exercise identity is ambiguous; assign it explicitly.")
                    fill(
                        "Workout ID",
                        workouts[workoutKey(row)]
                            ?: "w_" + sha256(workoutKey(row).toByteArray()).take(24),
                    )
                    fill(
                        "Exercise ID",
                        exercises[exerciseKey(row)]
                            ?: "e_" + sha256(exerciseKey(row).toByteArray()).take(24),
                    )
                    fill(
                        "Plan ID",
                        "p_" +
                            sha256(
                                    (personId(cell(row, "Person")) +
                                            "|" +
                                            cell(copy, "Workout ID") +
                                            "|" +
                                            cell(copy, "Exercise ID"))
                                        .toByteArray()
                                )
                                .take(24),
                    )
                    copy
                }
            }
        val contract = WorkbookContract.bundled()
        fun load(grid: Grid) =
            contract.load(
                object : SheetsTransport {
                    override fun request(
                        method: String,
                        path: String,
                        body: JSONObject?,
                    ): JSONObject =
                        if (
                            method == "GET" &&
                                java.net.URLDecoder.decode(
                                    path.substringAfter("/values/").substringBefore('?'),
                                    "UTF-8",
                                ) == "'WorkoutPlan'"
                        )
                            JSONObject().put("values", JSONArray(grid))
                        else transport.request(method, path, body)
                },
                book,
            )
        load(
            after
        ) // reject invalid numeric settings, duplicate assignments or inconsistent IDs before any
          // write
        if (pending != null && fingerprint(current) == pending.getString("after")) {
            journal.clear()
            return load(current)
        }
        if (pending != null && fingerprint(current) != pending.getString("before"))
            throw SyncFailure(
                "WorkoutPlan moved or changed during ID assignment. Keep it unchanged and inspect the pending assignment before retrying."
            )
        val changes = mutableListOf<JSONObject>()
        current.indices.drop(1).forEach { r ->
            listOf("Plan ID", "Workout ID", "Exercise ID").forEach { name ->
                val c = headers.indexOf(name)
                if (current[r].getOrNull(c) != after[r].getOrNull(c))
                    changes +=
                        JSONObject()
                            .put(
                                "updateCells",
                                JSONObject()
                                    .put(
                                        "start",
                                        JSONObject()
                                            .put("sheetId", 0)
                                            .put("rowIndex", r)
                                            .put("columnIndex", c),
                                    )
                                    .put(
                                        "rows",
                                        JSONArray()
                                            .put(
                                                JSONObject()
                                                    .put(
                                                        "values",
                                                        JSONArray()
                                                            .put(
                                                                JSONObject()
                                                                    .put(
                                                                        "userEnteredValue",
                                                                        JSONObject()
                                                                            .put(
                                                                                "stringValue",
                                                                                after[r][c],
                                                                            ),
                                                                    )
                                                            ),
                                                    )
                                            ),
                                    )
                                    .put("fields", "userEnteredValue"),
                            )
            }
        }
        if (changes.isNotEmpty()) {
            val sheets =
                transport
                    .request("GET", "$book?fields=sheets(properties(sheetId,title))")
                    .getJSONArray("sheets")
            val sheet =
                (0 until sheets.length())
                    .map { sheets.getJSONObject(it).getJSONObject("properties") }
                    .single { it.getString("title") == "WorkoutPlan" }
                    .getInt("sheetId")
            changes.forEach {
                it.getJSONObject("updateCells").getJSONObject("start").put("sheetId", sheet)
            }
            journal.save(
                JSONObject()
                    .put("workbook", book)
                    .put("before", fingerprint(current))
                    .put("after", fingerprint(after))
            )
            transport.request(
                "POST",
                "$book:batchUpdate",
                JSONObject().put("requests", JSONArray(changes)),
            )
        }
        val verified = read(book)
        if (fingerprint(verified) != fingerprint(after))
            throw SyncFailure(
                "ID assignment is not yet verified. Keep WorkoutPlan unchanged and retry verification."
            )
        journal.clear()
        return load(verified)
    }
}
