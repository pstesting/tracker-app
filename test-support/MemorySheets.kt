package uk.co.pstesting.tracker.sheets

import java.net.URLDecoder
import org.json.JSONArray
import org.json.JSONObject

/** Synthetic API double: fixed-cell writes, atomic batches, lost responses and delayed requests. */
class MemorySheets : SheetsTransport {
    data class Tab(
        val id: Int,
        val title: String,
        var rows: Int = 1000,
        val columns: Int = 38,
        val cells: MutableList<MutableList<Any?>> = mutableListOf(),
    )

    val tabs = linkedMapOf<Int, Tab>()
    val calls = mutableListOf<Triple<String, String, JSONObject?>>()
    var loseDataResponse = false
    var delayDataWrite = false
    var held: JSONObject? = null
    var beforeDataWrite: (() -> Unit)? = null
    var failReads = false
    private val schema =
        JSONObject(
            requireNotNull(javaClass.getResourceAsStream("/sheets-schema.json"))
                .bufferedReader()
                .readText()
        )

    init {
        listOf("Guide", "WorkoutPlan", "Sessions", "SessionExercises", "Sets").forEachIndexed { i, n
            ->
            tabs[i + 1] = Tab(i + 1, n)
        }
        set("Guide", 3, 1, "1.0")
        val defs = schema.getJSONObject("tables")
        for (n in listOf("WorkoutPlan", "Sessions", "SessionExercises", "Sets")) {
            val h = defs.getJSONObject(n).getJSONArray("headers")
            for (c in 0 until h.length()) set(n, 0, c, h.get(c))
        }
        val headers = tabs[2]!!.cells[0].map { it.toString() }
        for ((r, person) in listOf("Example A", "Example B").withIndex()) for ((c, h) in
            headers.withIndex()) set(
            "WorkoutPlan",
            r + 1,
            c,
            when (h) {
                "Person" -> person
                "Workout" -> "Example workout"
                "Pair" -> "A"
                "Exercise" -> "Example exercise"
                "Starting weight (kg)" -> 10
                "Weight basis" -> "Combined"
                "Equipment" -> "Dumbbell"
                "Repetition mode" -> "Per side"
                "Working sets" -> 3
                "Target reps" -> 12
                "Default increase (kg)" -> 1
                "Progression" -> "3 x 12"
                "Active" -> true
                "Plan ID" -> "plan_$r"
                "Workout ID" -> "example_workout"
                "Exercise ID" -> "example_step"
                else -> ""
            },
        )
    }

    fun set(title: String, r: Int, c: Int, value: Any?) {
        val t = tabs.values.single { it.title == title }
        while (t.cells.size <= r) t.cells.add(mutableListOf())
        while (t.cells[r].size <= c) t.cells[r].add(null)
        t.cells[r][c] = value
    }

    fun rows(title: String): Grid =
        tabs.values.single { it.title == title }.cells.map { it.toList() }

    override fun request(method: String, path: String, body: JSONObject?): JSONObject {
        calls.add(Triple(method, path, body?.let { JSONObject(it.toString()) }))
        if (method == "GET") {
            if (failReads) throw ProbeFailure("Synthetic read interruption")
            if (!path.contains("/values/"))
                return JSONObject()
                    .put(
                        "sheets",
                        JSONArray(
                            tabs.values.map {
                                JSONObject()
                                    .put(
                                        "properties",
                                        JSONObject()
                                            .put("sheetId", it.id)
                                            .put("title", it.title)
                                            .put(
                                                "gridProperties",
                                                JSONObject()
                                                    .put("rowCount", it.rows)
                                                    .put("columnCount", it.columns),
                                            ),
                                    )
                            }
                        ),
                    )
            val range =
                URLDecoder.decode(path.substringAfter("/values/").substringBefore('?'), "UTF-8")
            val title = range.substringBefore('!').trim('\'')
            val tab =
                tabs.values.singleOrNull { it.title == title }
                    ?: throw ProbeFailure("Missing synthetic tab")
            val span = range.substringAfter('!', "")
            val bounds = span.split(':')
            fun row(s: String, default: Int) =
                Regex("[0-9]+").find(s)?.value?.toInt()?.minus(1) ?: default
            fun col(s: String, default: Int): Int {
                val letters = Regex("[A-Z]+").find(s)?.value ?: return default
                return letters.fold(0) { a, c -> a * 26 + c.code - 'A'.code + 1 } - 1
            }
            val from = if (span.isEmpty()) 0 else row(bounds[0], 0)
            val to =
                if (span.isEmpty()) tab.cells.lastIndex
                else if (bounds.size == 1) row(bounds[0], tab.cells.lastIndex)
                else row(bounds[1], tab.cells.lastIndex)
            val left = if (span.isEmpty()) 0 else col(bounds[0], 0)
            val right =
                if (span.isEmpty()) 37
                else if (bounds.size == 1) col(bounds[0], 37) else col(bounds[1], 37)
            val result =
                (from..minOf(to, tab.cells.lastIndex))
                    .map { r ->
                        (left..right)
                            .map { c -> tab.cells.getOrNull(r)?.getOrNull(c) }
                            .dropLastWhile { it == null || it == "" }
                    }
                    .dropLastWhile { it.isEmpty() }
            return JSONObject().put("values", JSONArray(result))
        }
        val requests = requireNotNull(body).getJSONArray("requests")
        val data =
            (0 until requests.length()).any { i ->
                requests
                    .getJSONObject(i)
                    .optJSONObject("updateCells")
                    ?.getJSONObject("start")
                    ?.let {
                        it.getInt("rowIndex") > 0 &&
                            tabs[it.getInt("sheetId")]?.title?.startsWith("ET4S_") == true
                    } == true
            }
        if (data) {
            beforeDataWrite?.also {
                beforeDataWrite = null
                it()
            }
            if (delayDataWrite) {
                delayDataWrite = false
                held = JSONObject(body.toString())
                throw ProbeFailure("Synthetic request still in flight")
            }
        }
        apply(body)
        if (data && loseDataResponse) {
            loseDataResponse = false
            throw ProbeFailure("Synthetic response lost after commit")
        }
        return JSONObject()
    }

    fun apply(body: JSONObject) {
        val backup =
            tabs.mapValues { (_, t) ->
                t.copy(cells = t.cells.map { it.toMutableList() }.toMutableList())
            }
        try {
            val a = body.getJSONArray("requests")
            for (i in 0 until a.length()) {
                val q = a.getJSONObject(i)
                when {
                    q.has("addSheet") ->
                        q.getJSONObject("addSheet").getJSONObject("properties").let { p ->
                            val id = p.getInt("sheetId")
                            val name = p.getString("title")
                            require(id !in tabs && tabs.values.none { it.title == name })
                            val g = p.getJSONObject("gridProperties")
                            tabs[id] = Tab(id, name, g.getInt("rowCount"), g.getInt("columnCount"))
                        }
                    q.has("appendDimension") ->
                        q.getJSONObject("appendDimension").let {
                            tabs[it.getInt("sheetId")]!!.rows += it.getInt("length")
                        }
                    q.has("updateCells") || q.has("appendCells") -> {
                        val append = q.has("appendCells")
                        val v = q.getJSONObject(if (append) "appendCells" else "updateCells")
                        val start = v.optJSONObject("start")
                        val tab =
                            tabs[if (append) v.getInt("sheetId") else start!!.getInt("sheetId")]!!
                        val r0 = if (append) tab.cells.size else start!!.getInt("rowIndex")
                        val c0 = if (append) 0 else start!!.getInt("columnIndex")
                        val rows = v.getJSONArray("rows")
                        for (r in 0 until rows.length()) {
                            val values = rows.getJSONObject(r).getJSONArray("values")
                            for (c in 0 until values.length()) {
                                val value =
                                    values.getJSONObject(c).optJSONObject("userEnteredValue")
                                set(
                                    tab.title,
                                    r0 + r,
                                    c0 + c,
                                    value?.let {
                                        it.opt("numberValue").takeUnless { n ->
                                            n == null || n == JSONObject.NULL
                                        }
                                            ?: it.opt("boolValue").takeUnless { b ->
                                                b == null || b == JSONObject.NULL
                                            }
                                            ?: it.opt("stringValue").takeUnless { s ->
                                                s == null || s == JSONObject.NULL
                                            }
                                            ?: it.opt("formulaValue").takeUnless { f ->
                                                f == null || f == JSONObject.NULL
                                            }
                                    },
                                )
                            }
                        }
                    }
                    else -> error("Unsupported synthetic request")
                }
            }
        } catch (e: Exception) {
            tabs.clear()
            tabs.putAll(backup)
            throw e
        }
    }
}
