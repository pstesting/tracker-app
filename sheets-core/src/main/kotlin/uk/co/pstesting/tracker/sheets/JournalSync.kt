package uk.co.pstesting.tracker.sheets

import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Base64
import org.json.JSONArray
import org.json.JSONObject

typealias Grid = List<List<Any?>>

class SyncFailure(message: String) : Exception(message)

data class JournalLayout(val writer: String, val sessions: Int, val exercises: Int, val sets: Int)

data class JournalOperation(
    val workbook: String,
    val layout: JournalLayout,
    val sessionRow: Int,
    val exerciseRow: Int,
    val setRow: Int,
    val document: String,
) {
    fun json(): String =
        JSONObject()
            .put("workbook", workbook)
            .put("writer", layout.writer)
            .put("s", layout.sessions)
            .put("e", layout.exercises)
            .put("t", layout.sets)
            .put("sr", sessionRow)
            .put("er", exerciseRow)
            .put("tr", setRow)
            .put("document", document)
            .toString()

    companion object {
        fun parse(value: String) =
            JSONObject(value).let {
                JournalOperation(
                    it.getString("workbook"),
                    JournalLayout(
                        it.getString("writer"),
                        it.getInt("s"),
                        it.getInt("e"),
                        it.getInt("t"),
                    ),
                    it.getInt("sr"),
                    it.getInt("er"),
                    it.getInt("tr"),
                    it.getString("document"),
                )
            }
    }
}

data class SharedDocument(val raw: String) {
    val json = JSONObject(raw)
    val sessionId: String = json.getString("sessionId")
    val revision: Int = json.getInt("revision")
    val writer: String = json.getString("writer")
    val deleted: Boolean = json.getBoolean("deleted")
}

private fun enc(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

private fun sheet(value: String) = "'${value.replace("'", "''")}'"

fun gridPublic(array: JSONArray): Grid =
    (0 until array.length()).map { r ->
        array.getJSONArray(r).let { row ->
            (0 until row.length()).map { row.opt(it).takeUnless { v -> v == JSONObject.NULL } }
        }
    }

private fun blank(value: Any?) = value == null || value == ""

fun sameGrid(a: Grid, b: Grid): Boolean =
    (0 until maxOf(a.size, b.size)).all { r ->
        val x = a.getOrElse(r) { emptyList() }
        val y = b.getOrElse(r) { emptyList() }
        (0 until maxOf(x.size, y.size)).all { c ->
            val u = x.getOrNull(c)
            val v = y.getOrNull(c)
            if (blank(u) && blank(v)) true
            else if (u is Number && v is Number) u.toDouble() == v.toDouble() else u == v
        }
    }

fun sha256(value: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(value).joinToString("") { "%02x".format(it) }

/**
 * Each device exclusively owns its journal. Immutable, durably allocated ranges make retries
 * idempotent.
 */
class JournalSync(private val transport: SheetsTransport) {
    private val schema =
        JSONObject(
            requireNotNull(javaClass.getResourceAsStream("/sheets-schema.json"))
                .bufferedReader()
                .use { it.readText() }
        )
    private val tables = listOf("Sessions", "SessionExercises", "Sets")
    private val registry = "_TrackerDevices"
    private val prefixes = listOf("ET4S_", "ET4E_", "ET4T_")

    fun headers(table: String): List<String> =
        schema.getJSONObject("tables").getJSONObject(table).getJSONArray("headers").let { a ->
            (0 until a.length()).map(a::getString)
        }

    private fun rawHeaders(index: Int): List<String> =
        headers(tables[index]) +
            if (index == 0)
                listOf("Payload parts", "Payload SHA-256") + (1..24).map { "Payload $it" }
            else emptyList()

    private fun name(writer: String, index: Int) = prefixes[index] + writer

    private fun values(id: String, range: String, formula: Boolean = false): Grid =
        gridPublic(
            transport
                .request(
                    "GET",
                    "$id/values/${enc(range)}?valueRenderOption=${if(formula) "FORMULA" else "UNFORMATTED_VALUE"}",
                )
                .optJSONArray("values") ?: JSONArray()
        )

    private fun metadata(id: String): List<JSONObject> =
        transport
            .request(
                "GET",
                "$id?fields=${enc("sheets(properties(sheetId,title,gridProperties(rowCount,columnCount)))")}",
            )
            .getJSONArray("sheets")
            .let { a ->
                (0 until a.length()).map { a.getJSONObject(it).getJSONObject("properties") }
            }

    private fun cell(value: Any?): JSONObject =
        JSONObject().apply {
            if (!blank(value))
                put(
                    "userEnteredValue",
                    JSONObject()
                        .put(
                            if (value is Number) "numberValue"
                            else if (value is Boolean) "boolValue" else "stringValue",
                            value,
                        ),
                )
        }

    private fun update(id: Int, row: Int, rows: Grid) =
        JSONObject()
            .put(
                "updateCells",
                JSONObject()
                    .put(
                        "start",
                        JSONObject().put("sheetId", id).put("rowIndex", row).put("columnIndex", 0),
                    )
                    .put(
                        "rows",
                        JSONArray(
                            rows.map { JSONObject().put("values", JSONArray(it.map(::cell))) }
                        ),
                    )
                    .put("fields", "userEnteredValue"),
            )

    private fun post(id: String, requests: List<JSONObject>) {
        if (requests.isNotEmpty())
            transport.request(
                "POST",
                "$id:batchUpdate",
                JSONObject().put("requests", JSONArray(requests)),
            )
    }

    private fun create(id: Int, title: String, hidden: Boolean, columns: Int) =
        JSONObject()
            .put(
                "addSheet",
                JSONObject()
                    .put(
                        "properties",
                        JSONObject()
                            .put("sheetId", id)
                            .put("title", title)
                            .put("hidden", hidden)
                            .put(
                                "gridProperties",
                                JSONObject().put("rowCount", 1000).put("columnCount", columns),
                            ),
                    ),
            )

    private fun formula(index: Int): String {
        val width = headers(tables[index]).size
        val last = ('A'.code + width - 1).toChar()
        val seed = "MAKEARRAY(1,$width,LAMBDA(r,c,\"\"))"
        val gather =
            "REDUCE($seed,UNIQUE(FILTER('$registry'!A2:A,'$registry'!A2:A<>\"\")),LAMBDA(a,d,VSTACK(a,INDIRECT(\"'${prefixes[index]}\"&d&\"'!A2:$last\"))))"
        val data = "FILTER(allrows,CHOOSECOLS(allrows,1)<>\"\")"
        val result =
            if (index == 0) {
                "LET(latest,REDUCE($seed,UNIQUE(CHOOSECOLS(data,1)),LAMBDA(a,k,VSTACK(a,CHOOSEROWS(SORT(FILTER(data,CHOOSECOLS(data,1)=k),10,FALSE),1)))),FILTER(latest,(CHOOSECOLS(latest,1)<>\"\")*(CHOOSECOLS(latest,8)<>\"Discarded\")))"
            } else
                "FILTER(data,MAP(CHOOSECOLS(data,2),LAMBDA(k,COUNTIF('${if(index == 1) "Sessions" else "SessionExercises"}'!A2:A,k)>0)))"
        return "=IFNA(LET(allrows,$gather,data,$data,$result),\"\")"
    }

    private fun normalizedFormula(value: Any?): String {
        if (value !is String) return ""
        var quoted = false
        val text = buildString {
            value.forEach { c ->
                if (c == '"') {
                    quoted = !quoted
                    append(c)
                } else if (quoted) append(c) else if (!c.isWhitespace()) append(c.uppercaseChar())
            }
        }
        return text.replace(Regex("'([A-Z0-9_]+)'!"), "$1!")
    }

    fun ensure(id: String, layout: JournalLayout) {
        require(Regex("[a-fA-F0-9-]{36}").matches(layout.writer)) { "Invalid writer identity." }
        val version = values(id, "'Guide'!B4").firstOrNull()?.firstOrNull()?.toString()
        if (version != "1.0")
            throw SyncFailure("Use the version 1.0 tracker workbook before enabling sync.")
        // Creation may race another device's first setup. Re-read once; never overwrite a foreign
        // sheet.
        repeat(2) { attempt ->
            val meta = metadata(id)
            val requests = mutableListOf<JSONObject>()
            val used = meta.map { it.getInt("sheetId") }.toMutableSet()
            fun freeId(): Int {
                var n: Int
                do {
                    n = (1..Int.MAX_VALUE).random()
                } while (n in used)
                used.add(n)
                return n
            }
            val reg = meta.find { it.getString("title") == registry }
            val regId =
                reg?.getInt("sheetId")
                    ?: freeId().also {
                        requests += create(it, registry, true, 1)
                        requests += update(it, 0, listOf(listOf("ET4 writer device ID")))
                    }
            if (
                reg != null &&
                    !sameGrid(
                        values(id, "${sheet(registry)}!1:1"),
                        listOf(listOf("ET4 writer device ID")),
                    )
            )
                throw SyncFailure("The sync registry has been changed. No history was overwritten.")
            tables.forEachIndexed { index, table ->
                val tab =
                    meta.find { it.getString("title") == table }
                        ?: throw SyncFailure("Missing $table tab.")
                val oldHeaders =
                    values(id, "${sheet(table)}!1:1").firstOrNull().orEmpty().map {
                        it?.toString().orEmpty()
                    }
                if (!oldHeaders.containsAll(headers(table)))
                    throw SyncFailure("$table has missing headings.")
                val rowCount = tab.getJSONObject("gridProperties").getInt("rowCount")
                val body =
                    if (rowCount > 1) values(id, "${sheet(table)}!2:$rowCount", true)
                    else emptyList()
                if (
                    normalizedFormula(body.firstOrNull()?.firstOrNull()) ==
                        normalizedFormula(formula(index))
                ) {
                    if (oldHeaders != headers(table))
                        throw SyncFailure("Restore the app-managed $table headings before syncing.")
                } else {
                    if (body.any { row -> row.any { !blank(it) } })
                        throw SyncFailure(
                            "$table already contains unmanaged history. Sync setup will not overwrite it."
                        )
                    if (rowCount < 2)
                        requests +=
                            JSONObject()
                                .put(
                                    "appendDimension",
                                    JSONObject()
                                        .put("sheetId", tab.getInt("sheetId"))
                                        .put("dimension", "ROWS")
                                        .put("length", 999),
                                )
                    requests += update(tab.getInt("sheetId"), 0, listOf(headers(table)))
                    requests +=
                        JSONObject()
                            .put(
                                "updateCells",
                                JSONObject()
                                    .put(
                                        "start",
                                        JSONObject()
                                            .put("sheetId", tab.getInt("sheetId"))
                                            .put("rowIndex", 1)
                                            .put("columnIndex", 0),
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
                                                                                "formulaValue",
                                                                                formula(index),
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
            listOf(layout.sessions, layout.exercises, layout.sets).forEachIndexed { index, sheetId
                ->
                val title = name(layout.writer, index)
                val tab = meta.find { it.getString("title") == title }
                if (tab == null) {
                    if (sheetId in used)
                        throw SyncFailure("Writer sheet identity collision. Local data is kept.")
                    used.add(sheetId)
                    requests += create(sheetId, title, true, 38)
                    requests += update(sheetId, 0, listOf(rawHeaders(index)))
                } else if (
                    tab.getInt("sheetId") != sheetId ||
                        !sameGrid(values(id, "${sheet(title)}!1:1"), listOf(rawHeaders(index)))
                )
                    throw SyncFailure(
                        "Writer journal ownership or headings do not match. Nothing was overwritten."
                    )
            }
            try {
                post(id, requests)
            } catch (e: Exception) {
                if (attempt == 1) throw e
                return@repeat
            }
            val registered =
                values(id, "${sheet(registry)}!A2:A").mapNotNull { it.firstOrNull()?.toString() }
            if (layout.writer !in registered)
                transport.request(
                    "POST",
                    "$id:batchUpdate",
                    JSONObject()
                        .put(
                            "requests",
                            JSONArray()
                                .put(
                                    JSONObject()
                                        .put(
                                            "appendCells",
                                            JSONObject()
                                                .put("sheetId", regId)
                                                .put(
                                                    "rows",
                                                    JSONArray()
                                                        .put(
                                                            JSONObject()
                                                                .put(
                                                                    "values",
                                                                    JSONArray()
                                                                        .put(cell(layout.writer)),
                                                                )
                                                        ),
                                                )
                                                .put("fields", "userEnteredValue"),
                                        )
                                ),
                        ),
                )
            return
        }
    }

    fun publish(operation: JournalOperation) {
        val doc = JSONObject(operation.document)
        val id = operation.workbook
        val layout = operation.layout
        val rows = doc.getJSONObject("rows")
        val bytes = operation.document.toByteArray(Charsets.UTF_8)
        if (bytes.size > 512_000)
            throw SyncFailure(
                "This session exceeds the current sync payload limit. It remains saved locally."
            )
        val chunks = Base64.getEncoder().encodeToString(bytes).chunked(30_000)
        val sessionGrid =
            listOf(
                gridPublic(rows.getJSONArray("Sessions")).single() +
                    listOf(chunks.size, sha256(bytes)) +
                    chunks
            )
        val grids =
            listOf(
                sessionGrid,
                gridPublic(rows.getJSONArray("SessionExercises")),
                gridPublic(rows.getJSONArray("Sets")),
            )
        val starts = listOf(operation.sessionRow, operation.exerciseRow, operation.setRow)
        val ids = listOf(layout.sessions, layout.exercises, layout.sets)
        var meta = metadata(id)
        val grow = mutableListOf<JSONObject>()
        grids.forEachIndexed { i, data ->
            if (data.isNotEmpty()) {
                val tab =
                    meta.singleOrNull {
                        it.getInt("sheetId") == ids[i] &&
                            it.getString("title") == name(layout.writer, i)
                    } ?: throw SyncFailure("Writer journal is missing.")
                val count = tab.getJSONObject("gridProperties").getInt("rowCount")
                val needed = starts[i] + data.size
                if (needed > count)
                    grow +=
                        JSONObject()
                            .put(
                                "appendDimension",
                                JSONObject()
                                    .put("sheetId", ids[i])
                                    .put("dimension", "ROWS")
                                    .put("length", needed - count + 500),
                            )
            }
        }
        post(
            id,
            grow,
        ) // A lost capacity response can only add unused rows, never overwrite a newer operation.
        var already = true
        grids.forEachIndexed { i, data ->
            if (data.isNotEmpty()) {
                val back =
                    values(
                        id,
                        "${sheet(name(layout.writer,i))}!A${starts[i]+1}:AL${starts[i]+data.size}",
                    )
                if (!sameGrid(back, data)) {
                    val different =
                        back.withIndex().any { (r, row) ->
                            row.withIndex().any { (c, v) ->
                                !blank(v) &&
                                    !sameGrid(
                                        listOf(listOf(v)),
                                        listOf(listOf(data.getOrNull(r)?.getOrNull(c))),
                                    )
                            }
                        }
                    if (different)
                        throw SyncFailure(
                            "An allocated upload location contains different data. Local results are kept; check device ownership."
                        )
                    already = false
                }
            }
        }
        if (!already)
            post(
                id,
                grids.indices
                    .filter { grids[it].isNotEmpty() }
                    .map { update(ids[it], starts[it], grids[it]) },
            )
        grids.forEachIndexed { i, data ->
            if (
                data.isNotEmpty() &&
                    !sameGrid(
                        values(
                            id,
                            "${sheet(name(layout.writer,i))}!A${starts[i]+1}:AL${starts[i]+data.size}",
                        ),
                        data,
                    )
            )
                throw SyncFailure("Upload is not yet verified. It stays queued for reconciliation.")
        }
    }

    fun read(id: String): List<SharedDocument> {
        val writers =
            values(id, "${sheet(registry)}!A2:A")
                .mapNotNull { it.firstOrNull()?.toString()?.takeIf(String::isNotBlank) }
                .distinct()
        if (writers.any { !Regex("[a-fA-F0-9-]{36}").matches(it) })
            throw SyncFailure("The device registry contains an invalid identity.")
        val documents = mutableListOf<SharedDocument>()
        val meta = metadata(id)
        val totals = IntArray(3)
        writers.forEach { writer ->
            val grids =
                (0..2).map { i ->
                    if (meta.none { it.getString("title") == name(writer, i) })
                        throw SyncFailure("A registered writer journal is missing.")
                    if (
                        !sameGrid(values(id, "${sheet(name(writer,i))}!1:1"), listOf(rawHeaders(i)))
                    )
                        throw SyncFailure("A shared journal has invalid headings.")
                    values(id, "${sheet(name(writer,i))}!A2:AL")
                }
            grids.forEachIndexed { i, g -> totals[i] += g.count { row -> row.any { !blank(it) } } }
            val children =
                (1..2).map { i ->
                    grids[i]
                        .filter { row -> row.any { !blank(it) } }
                        .groupBy { it.firstOrNull()?.toString() }
                }
            grids[0]
                .filter { row -> row.any { !blank(it) } }
                .forEach { row ->
                    val partCount =
                        (row.getOrNull(12) as? Number)?.toDouble()
                            ?: throw SyncFailure("A session manifest is incomplete.")
                    if (!partCount.isFinite() || partCount % 1.0 != 0.0 || partCount !in 1.0..24.0)
                        throw SyncFailure("A session manifest has an invalid payload size.")
                    val count = partCount.toInt()
                    val bytes =
                        try {
                            Base64.getDecoder()
                                .decode(
                                    (0 until count).joinToString("") {
                                        row.getOrNull(14 + it)?.toString() ?: ""
                                    }
                                )
                        } catch (_: Exception) {
                            throw SyncFailure("A shared payload is unreadable.")
                        }
                    if (bytes.size > 512_000)
                        throw SyncFailure("A shared payload exceeds the supported size.")
                    if (sha256(bytes) != row.getOrNull(13))
                        throw SyncFailure(
                            "A shared payload failed verification. No local history was replaced."
                        )
                    val document = SharedDocument(bytes.toString(Charsets.UTF_8))
                    val json = document.json
                    if (
                        json.getInt("protocol") != 1 ||
                            document.writer != writer ||
                            document.revision < 1 ||
                            json.getString("operationId").isBlank()
                    )
                        throw SyncFailure("A shared session has inconsistent ownership or version.")
                    val rows = json.getJSONObject("rows")
                    if (!sameGrid(listOf(row.take(12)), gridPublic(rows.getJSONArray("Sessions"))))
                        throw SyncFailure("Session cells differ from their immutable payload.")
                    (1..2).forEach { i ->
                        gridPublic(rows.getJSONArray(tables[i])).forEach { expected ->
                            val found = children[i - 1][expected.first().toString()].orEmpty()
                            if (found.size != 1 || !sameGrid(found, listOf(expected)))
                                throw SyncFailure(
                                    "A shared session's exercise/set records are incomplete or conflicting."
                                )
                        }
                    }
                    documents += document
                }
        }
        val grow =
            tables.mapIndexedNotNull { i, title ->
                val tab = meta.single { it.getString("title") == title }
                val count = tab.getJSONObject("gridProperties").getInt("rowCount")
                if (totals[i] + 1 > count)
                    JSONObject()
                        .put(
                            "appendDimension",
                            JSONObject()
                                .put("sheetId", tab.getInt("sheetId"))
                                .put("dimension", "ROWS")
                                .put("length", totals[i] + 501 - count),
                        )
                else null
            }
        post(id, grow)
        return documents
            .groupBy { it.sessionId }
            .map { (_, revisions) ->
                if (revisions.map { it.writer }.distinct().size != 1)
                    throw SyncFailure("Two devices claim the same session. History was not merged.")
                val latest = revisions.maxOf { it.revision }
                val candidates = revisions.filter { it.revision == latest }
                if (candidates.map { sha256(it.raw.toByteArray()) }.distinct().size != 1)
                    throw SyncFailure("Conflicting revisions need review. History was not merged.")
                candidates.first()
            }
    }
}

/** JSONObject key order and numeric spelling are not record identity. */
fun equivalentDocument(a: String, b: String): Boolean {
    fun equal(x: Any?, y: Any?): Boolean =
        when {
            x == JSONObject.NULL || x == null -> y == JSONObject.NULL || y == null
            x is JSONObject && y is JSONObject ->
                x.keys().asSequence().toSet() == y.keys().asSequence().toSet() &&
                    x.keys().asSequence().all { equal(x.get(it), y.get(it)) }
            x is JSONArray && y is JSONArray ->
                x.length() == y.length() && (0 until x.length()).all { equal(x.get(it), y.get(it)) }
            x is Number && y is Number -> x.toDouble() == y.toDouble()
            else -> x == y
        }
    return equal(JSONObject(a), JSONObject(b))
}
