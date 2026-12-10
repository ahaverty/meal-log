package studio.alans.meallog

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.json.JSONObject

/** A plan's extras.test_day: this meal is a run of a settings test (Glucose MCP). Pure (tests). */
data class TestDay(val experimentId: Int, val label: String, val rules: String, val dont: List<String>,
                   val date: String?, val counts: Boolean, val whyNot: String?, val canSkip: Boolean,
                   val runsDone: Int = 0, val runsNeeded: Int = 0) {
    /** The run this meal would be (1-based). */
    val run: Int get() = if (runsNeeded > 0) minOf(runsDone + 1, runsNeeded) else runsDone + 1
    /** "breakfast", from "Breakfast test day (run 1 of 3)". */
    val meal: String get() = label.substringBefore(" ").lowercase().ifBlank { "meal" }
    val hours: Int get() = hoursOf(rules)
    val dontLine: String get() = dontOf(rules)

    companion object {
        fun of(j: JSONObject?): TestDay? {
            if (j == null || !j.has("experiment_id") || j.isNull("experiment_id")) return null
            fun s(k: String) = j.optString(k).takeIf { it.isNotBlank() && it != "null" }
            val runs = j.optJSONObject("runs")
            return TestDay(j.optInt("experiment_id"), s("label") ?: "Test day", s("rules").orEmpty(),
                j.optJSONArray("dont").strings(), s("date"), j.optBoolean("counts", true), s("why_not"),
                j.optBoolean("can_skip", true), runs?.optInt("done") ?: 0, runs?.optInt("needed") ?: 0)
        }

        /** "For 4 h after: ..." in the rules, else 4. */
        fun hoursOf(rules: String): Int = Regex("""For (\d+) h after""").find(rules)?.groupValues?.get(1)?.toIntOrNull() ?: 4

        /** "no snacks, walks, alcohol, Boost or Ease-off" from the rules' "For 4 h after: ..." part. */
        fun dontOf(rules: String): String =
            Regex("""For \d+ h after: ([^.]+)""").find(rules)?.groupValues?.get(1)?.trim() ?: "keep to the test rules"

        /** The rules before the "For 4 h after" part: what to eat and how to start. */
        fun doOf(rules: String): String = rules.substringBefore(" For ").trim().replace("entered as a normal meal", "as a normal meal")

        /** What the card says after a menu item worked. */
        fun done(scope: String): String = when (scope) {
            "run" -> "Skipped this meal. It won't count, eat and dose as you normally would."
            "void" -> "Run voided. It won't count. The test carries on another day."
            "day" -> "Skipped today. No test reminders until tomorrow."
            "note" -> "Noted. It goes on the graph with this run."
            else -> "Test stopped. No more test reminders."
        }

        /** "3h 32m left", "45m left", "1m left". */
        fun left(ms: Long): String {
            val m = ((ms + 59_999) / 60_000).coerceAtLeast(1)
            return (if (m >= 60) "${m / 60}h ${m % 60}m" else "${m}m") + " left"
        }

        fun runningTitle(run: Int) = "Test run $run in progress"
        fun untilLine(dont: String, clock: String) = "${dont.replaceFirstChar { it.uppercase() }} until $clock."
        fun doneLine(run: Int) = "Test run $run done, nothing more to do."
    }
}

/** A test run that started (its bolus went in): kept on the phone so the status outlives the plan. Pure (tests). */
data class TestRun(val experimentId: Int, val run: Int, val meal: String, val label: String, val dont: String,
                   val date: String?, val startAt: Long, val endAt: Long, val dismissed: Boolean = false) {
    fun running(now: Long) = now < endAt
    /** Shown from the bolus until the evening of that day (16 h), unless he closed the done line. */
    fun shown(now: Long) = !dismissed && now >= startAt && now < startAt + 16 * 3600_000L
    fun progress(now: Long): Float = ((now - startAt).toFloat() / (endAt - startAt).coerceAtLeast(1)).coerceIn(0f, 1f)
    fun json(): JSONObject = JSONObject().put("experiment_id", experimentId).put("run", run).put("meal", meal)
        .put("label", label).put("dont", dont).put("date", date).put("start_at", startAt).put("end_at", endAt)
        .put("dismissed", dismissed)

    companion object {
        fun of(s: String?): TestRun? = runCatching {
            val j = JSONObject(s!!)
            TestRun(j.getInt("experiment_id"), j.optInt("run", 1), j.optString("meal", "meal"), j.optString("label"),
                j.optString("dont"), j.optString("date").takeIf { it.isNotBlank() && it != "null" },
                j.getLong("start_at"), j.getLong("end_at"), j.optBoolean("dismissed"))
        }.getOrNull()

        fun start(t: TestDay, bolusAt: Long) = TestRun(t.experimentId, t.run, t.meal, t.label, t.dontLine, t.date,
            bolusAt, bolusAt + t.hours * 3600_000L)

        /** The plan's bolus, if FX Watcher saw one go in for it (same match as the plan card's "Bolused"). */
        fun planBolus(planMadeAt: Long, planCarbs: Double?, bolusAt: Long, bolusCarbs: Double): Long? =
            bolusAt.takeIf { planCarbs != null && it >= planMadeAt - 5 * 60_000L &&
                kotlin.math.abs(bolusCarbs - planCarbs) <= kotlin.math.max(5.0, planCarbs * 0.2) }
    }
}

/** Today's test before any plan, from GET /test-day: the run waiting for its meal. Pure (tests). */
data class TestToday(val experimentId: Int, val meal: String, val run: Int, val needed: Int, val what: String,
                     val rules: String, val date: String?) {
    val title: String get() = "${meal.replaceFirstChar { it.uppercase() }} test today" + if (needed > 0) ", run $run of $needed" else ""

    companion object {
        /** The 'on' test whose meal hasn't happened yet and whose eating window is still open. */
        fun of(j: JSONObject?, now: Long): TestToday? {
            for (t in j?.optJSONArray("tests").objects()) {
                if (t.optString("status") != "on" || t.optString("kind", "carb_ratio") != "carb_ratio") continue
                if (!t.isNull("meal_at") && t.optString("meal_at").isNotBlank()) continue
                val w = t.optJSONObject("window") ?: continue
                val to = Api.parseStamp(w.optString("meal_to").takeIf { it.isNotBlank() } ?: w.optString("end")) ?: continue
                val from = Api.parseStamp(w.optString("start")) ?: 0L
                if (now >= to || now < from) continue
                val r = t.optJSONObject("rules")
                val runs = t.optJSONObject("runs")
                val done = runs?.optInt("done") ?: 0
                val needed = runs?.optInt("needed") ?: 0
                return TestToday(t.optInt("experiment_id"), t.optString("meal", "meal"),
                    if (needed > 0) minOf(done + 1, needed) else done + 1, needed,
                    r?.optString("what").orEmpty(), r?.optString("short").orEmpty(),
                    t.optString("date").takeIf { it.isNotBlank() })
            }
            return null
        }
    }
}

/** Today's run of a test from GET /test-day's today_run: counted with its numbers, in progress or waiting for pump
 *  data. Null when nothing of that day has come in. Pure (tests). */
fun todayRun(j: JSONObject?, experimentId: Int, date: String?): RunLine? {
    for (t in j?.optJSONArray("tests").objects()) {
        if (t.optInt("experiment_id") != experimentId || (date != null && t.optString("date") != date)) continue
        return t.optJSONObject("today_run")?.let(RunLine::of)?.takeIf { it.line.isNotBlank() }
    }
    return null
}

/** The morning rise test today (10 Dec 2026), from GET /test-day: before getting up "Up at?", then the 3 h. Pure (tests). */
data class MorningToday(val experimentId: Int, val run: Int, val needed: Int, val rules: String, val date: String?,
                        val upAt: Long?, val endAt: Long, val done: Boolean) {
    val title: String get() = "Morning rise test today" + if (needed > 0) ", run $run of $needed" else ""
    fun running(now: Long) = upAt != null && now < endAt
    fun progress(now: Long): Float = upAt?.let { ((now - it).toFloat() / (endAt - it).coerceAtLeast(1)).coerceIn(0f, 1f) } ?: 0f

    companion object {
        fun of(j: JSONObject?, now: Long): MorningToday? {
            for (t in j?.optJSONArray("tests").objects()) {
                if (t.optString("kind") != "morning_rise") continue
                val st = t.optString("status")
                if (st != "on" && st != "done_for_today") continue
                val w = t.optJSONObject("window") ?: continue
                val from = Api.parseStamp(w.optString("start")) ?: continue
                val end = Api.parseStamp(w.optString("end")) ?: continue
                if (now < from) continue
                val runs = t.optJSONObject("runs")
                val done = runs?.optInt("done") ?: 0
                val needed = runs?.optInt("needed") ?: 0
                return MorningToday(t.optInt("experiment_id"), if (needed > 0) minOf(done + 1, needed) else done + 1, needed,
                    t.optJSONObject("rules")?.optString("short").orEmpty(), t.optString("date").takeIf { it.isNotBlank() },
                    t.optString("up_at").takeIf { it.isNotBlank() && it != "null" }?.let { Api.parseStamp(it) }, end,
                    st == "done_for_today" || now >= end)
            }
            return null
        }
    }
}

/**
 * The test-day banner at the top of the Plan page (10 Dec 2026). Alan: the old lilac card "gives me no options
 * to say I am doing the test right now, but feels like it needs a button pressed every time I see it".
 * So it follows the test: before the meal a calm card with Start test meal; planned, a line saying the 4 h
 * starts with the bolus; once the plan's bolus goes in it starts by itself and reads as status (time left, a
 * thin bar, the rules until when); after the 4 h one quiet done line he can close. Skip / Stop / a note live in
 * the overflow menu. Outlined and uncoloured so the plan card stays the one accent.
 */
@Composable
fun TestDayBanner(pl: Plan?, busy: Boolean, onStart: (String) -> Unit, go: (Page) -> Unit) {
    val c = LocalContext.current
    val api = remember { Api(c) }
    val prefs = remember { Prefs(c) }
    val scope = rememberCoroutineScope()
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(30_000); now = System.currentTimeMillis() } }
    var saved by remember { mutableStateOf(TestRun.of(prefs.testRun)) }
    var lastBolus by remember { mutableStateOf(prefs.lastBolusAt to prefs.lastBolusCarbs.toDouble()) }
    DisposableEffect(Unit) {
        val l = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            lastBolus = prefs.lastBolusAt to prefs.lastBolusCarbs.toDouble()
        }
        prefs.p.registerOnSharedPreferenceChangeListener(l)
        onDispose { prefs.p.unregisterOnSharedPreferenceChangeListener(l) }
    }
    fun save(r: TestRun?) { saved = r; prefs.testRun = r?.json()?.toString().orEmpty() }

    val td = pl?.let { TestDay.of(it.testDay) }
    // The plan's bolus went in: the run has started (no button needed).
    LaunchedEffect(td, lastBolus) {
        val t = td ?: return@LaunchedEffect
        val p0 = pl ?: return@LaunchedEffect
        if (!t.counts) return@LaunchedEffect
        val at = TestRun.planBolus(p0.madeAt, p0.carbs, lastBolus.first, lastBolus.second) ?: return@LaunchedEffect
        val s = saved
        if (s == null || s.experimentId != t.experimentId || s.startAt != at) save(TestRun.start(t, at))
    }
    // Today's tests (on open, every resume and every 5 min): a test waiting for this meal, the morning rise test,
    // and how today's run landed (counted, or waiting for pump data) once its window is over.
    var day by remember { mutableStateOf<JSONObject?>(null) }
    var resumed by remember { mutableIntStateOf(0) }
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) resumed++ }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    LaunchedEffect(resumed) {
        while (true) {
            runCatching { api.testDayToday() }.onSuccess { day = it; now = System.currentTimeMillis() }
            kotlinx.coroutines.delay(5 * 60_000L)
        }
    }
    var today by remember { mutableStateOf<TestToday?>(null) }
    LaunchedEffect(day, pl == null) { today = if (pl == null) TestToday.of(day, System.currentTimeMillis()) else null }
    val morning = MorningToday.of(day, now)
    var closedDone by remember { mutableStateOf(prefs.p.getString("test_done_closed", "").orEmpty()) }
    fun closeDone(key: String) { closedDone = key; prefs.p.edit().putString("test_done_closed", key).apply() }

    var msg by remember { mutableStateOf<String?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    var confirmStop by remember { mutableStateOf<Int?>(null) }
    var noting by remember { mutableStateOf<Triple<Int, String, String>?>(null) }   // experiment, label, meal

    fun act(kind: String, exp: Int, date: String?) {
        working = true; err = null
        scope.launch {
            runCatching {
                when (kind) {
                    "stop" -> api.testDayStop(exp)
                    "up" -> api.testDayUp(exp, date)
                    "void" -> api.testDaySkip("run", exp, date)
                    else -> api.testDaySkip(kind, exp, date)
                }
            }.onSuccess {
                if (kind == "up") {
                    runCatching { api.testDayToday() }.onSuccess { day = it; now = System.currentTimeMillis() }
                    working = false
                    return@launch
                }
                msg = TestDay.done(kind)
                if (kind != "day" || saved?.running(System.currentTimeMillis()) != true) save(null)
                today = null
            }.onFailure { err = "Couldn't reach home: ${it.message}" }
            working = false
        }
    }

    val run = saved?.takeIf { it.shown(now) && (td == null || it.experimentId == td.experimentId) }
    // A plan for another meal is up: a finished run's result line waits until it has gone (10 Dec 2026: "Run 1 ... 2.9
    // lower" sat between the eating-out card and a course plan). A running run, or one for this meal, still shows.
    val otherPlan = pl != null && td == null
    when {
        msg != null -> Banner(compact = true) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(msg!!, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                IconButton(onClick = { msg = null }) { Icon(Icons.Default.Close, "Close") }
            }
        }
        run != null && run.running(now) -> Banner {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(TestDay.runningTitle(run.run), style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text(TestDay.left(run.endAt - now), style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary)
                Menu(working, listOf(
                    "Note something about this run" to { noting = Triple(run.experimentId, "${run.label} run ${run.run}", run.meal) },
                    "Something went wrong, void this run" to { act("void", run.experimentId, run.date) },
                    "" to {},
                    "Stop the test…" to { confirmStop = run.experimentId }))
            }
            LinearProgressIndicator(progress = { run.progress(now) }, modifier = Modifier.fillMaxWidth()
                .padding(end = 12.dp, top = 2.dp).height(4.dp).clip(RoundedCornerShape(2.dp))
                .semantics { contentDescription = "${(run.progress(now) * 100).toInt()} percent of the test window gone" },
                drawStopIndicator = {})
            Text(TestDay.untilLine(run.dont, Api.hhmm(run.endAt)), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp, end = 12.dp))
        }
        run != null && !run.running(now) && otherPlan -> {}
        run != null -> Banner(compact = true) {
            // how the run landed, from home: counted with its numbers, or waiting for pump data (it counts later)
            val tr = todayRun(day, run.experimentId, run.date)
            Row(verticalAlignment = Alignment.CenterVertically) {
                RunMark(tr?.counted ?: true)
                Text(tr?.line ?: TestDay.doneLine(run.run), style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(start = 10.dp, top = 6.dp, bottom = 6.dp).weight(1f))
                TextButton(onClick = { go(Page.Experiments) }) { Text("See the test") }
                IconButton(onClick = { save(run.copy(dismissed = true)) }) { Icon(Icons.Default.Close, "Close") }
            }
        }
        morning != null && !morning.done && "${morning.experimentId}:${morning.date}" != closedDone -> Banner {
            val m = morning
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (m.running(now)) Text("Morning rise run ${m.run} in progress", style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                else {
                    Dot()
                    Text(m.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(start = 10.dp).weight(1f))
                }
                if (m.running(now)) Text(TestDay.left(m.endAt - now), style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary)
                Menu(working, listOf(
                    "Note something about this morning" to { noting = Triple(m.experimentId, "Morning rise run ${m.run}", "morning") },
                    "Skip this morning" to { act("run", m.experimentId, m.date) },
                    "" to {},
                    "Stop the test…" to { confirmStop = m.experimentId }))
            }
            if (m.running(now)) {
                LinearProgressIndicator(progress = { m.progress(now) }, modifier = Modifier.fillMaxWidth()
                    .padding(end = 12.dp, top = 2.dp).height(4.dp).clip(RoundedCornerShape(2.dp))
                    .semantics { contentDescription = "${(m.progress(now) * 100).toInt()} percent of the test window gone" },
                    drawStopIndicator = {})
                Text("Up at ${Api.hhmm(m.upAt!!)}. " + TestDay.untilLine(TestDay.dontOf(m.rules), Api.hhmm(m.endAt)),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp, end = 12.dp))
            } else {
                Text(TestDay.doOf(m.rules), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp, end = 12.dp))
                Text("Then for ${TestDay.hoursOf(m.rules)} h: ${TestDay.dontOf(m.rules)}.", style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 12.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp, end = 12.dp)) {
                    Text("Up at?", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    FilledTonalButton(onClick = { act("up", m.experimentId, m.date) }, enabled = !working) { Text("Just now") }
                }
            }
        }
        morning != null && morning.done && !otherPlan && "${morning.experimentId}:${morning.date}" != closedDone &&
            todayRun(day, morning.experimentId, morning.date) != null -> Banner(compact = true) {
            val tr = todayRun(day, morning.experimentId, morning.date)!!
            Row(verticalAlignment = Alignment.CenterVertically) {
                RunMark(tr.counted)
                Text(tr.line, style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(start = 10.dp, top = 6.dp, bottom = 6.dp).weight(1f))
                TextButton(onClick = { go(Page.Experiments) }) { Text("See the test") }
                IconButton(onClick = { closeDone("${morning.experimentId}:${morning.date}") }) { Icon(Icons.Default.Close, "Close") }
            }
        }
        td != null -> Banner {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Dot()
                Text(td.label.replace(" day (run ", ", run ").removeSuffix(")"), style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 10.dp).weight(1f))
                Menu(working, listOfNotNull(
                    "Note something about this run" to { noting = Triple(td.experimentId, "${td.label.substringBefore(" day")} run ${td.run}", td.meal) },
                    ("Skip this meal" to { act("run", td.experimentId, td.date) }).takeIf { td.canSkip },
                    ("Skip today" to { act("day", td.experimentId, td.date) }).takeIf { td.canSkip },
                    "" to {},
                    "Stop the test…" to { confirmStop = td.experimentId }))
            }
            Text(if (td.counts) "The ${td.hours} h starts with the bolus. Bolus once, as planned."
                 else "This one won't count (${td.whyNot ?: "it doesn't fit the test"}). Eat and dose as you normally would.",
                style = MaterialTheme.typography.bodyMedium,
                color = if (td.counts) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 2.dp, end = 12.dp))
            if (!td.counts && td.canSkip) TextButton(onClick = { act("run", td.experimentId, td.date) }, enabled = !working) { Text("Skip this meal") }
        }
        pl == null && !busy && today != null -> {
            val t = today!!
            Banner {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Dot()
                    Text(t.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(start = 10.dp).weight(1f))
                    Menu(working, listOf(
                        "Skip this meal" to { act("run", t.experimentId, t.date) },
                        "Skip today" to { act("day", t.experimentId, t.date) },
                        "" to {},
                        "Stop the test…" to { confirmStop = t.experimentId }))
                }
                Text(TestDay.doOf(t.rules), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp, end = 12.dp))
                Text("Then for ${TestDay.hoursOf(t.rules)} h: ${TestDay.dontOf(t.rules)}.", style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 12.dp))
                FilledTonalButton(onClick = { onStart(t.what.ifBlank { t.meal }) }, enabled = !working,
                    modifier = Modifier.padding(top = 10.dp)) { Text("Start test meal") }
            }
        }
    }
    err?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
        modifier = Modifier.padding(top = 4.dp, start = 4.dp)) }

    confirmStop?.let { exp ->
        AlertDialog(onDismissRequest = { confirmStop = null },
            title = { Text("Stop the test?") },
            text = { Text("This ends the whole test, not just today. Runs so far are kept. You can start it again with Claude.") },
            confirmButton = { TextButton(onClick = { confirmStop = null; act("stop", exp, null) }) { Text("Stop it") } },
            dismissButton = { TextButton(onClick = { confirmStop = null }) { Text("Keep going") } })
    }
    noting?.let { (_, label, meal) ->
        var words by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { noting = null },
            title = { Text("Note about this run") },
            text = {
                Column {
                    Text("Goes on the graph as a #$meal-test note, now.", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedTextField(words, { words = it }, Modifier.fillMaxWidth().padding(top = 8.dp), minLines = 2,
                        placeholder = { Text("Shower with the pump off, site change") })
                }
            },
            confirmButton = {
                TextButton(enabled = words.isNotBlank(), onClick = {
                    noting = null; working = true; err = null
                    scope.launch {
                        runCatching { api.testDayNote(words.trim(), label, meal) }
                            .onSuccess { msg = TestDay.done("note") }.onFailure { err = "Couldn't reach home: ${it.message}" }
                        working = false
                    }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { noting = null }) { Text("Cancel") } })
    }
}

/** Outlined, no fill of its own (like the plan's quiet cards), so the plan card stays the accent. */
@Composable
private fun Banner(compact: Boolean = false, content: @Composable () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(16.dp), color = cs.surfaceContainerLow, border = BorderStroke(1.dp, cs.outlineVariant),
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) {
        Column(Modifier.padding(start = 14.dp, end = 2.dp, top = if (compact) 2.dp else 6.dp, bottom = if (compact) 2.dp else 12.dp)) { content() }
    }
}

@Composable
private fun Dot() {
    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary, modifier = Modifier.size(8.dp)) {}
}

/** The overflow menu; an empty label is a divider. */
@Composable
private fun Menu(working: Boolean, items: List<Pair<String, () -> Unit>>) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, enabled = !working) {
            Icon(Icons.Default.MoreVert, "Test options", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        DropdownMenu(open, { open = false }) {
            items.forEach { (label, go) ->
                if (label.isEmpty()) HorizontalDivider(Modifier.padding(vertical = 4.dp))
                else DropdownMenuItem(text = { Text(label) }, onClick = { open = false; go() })
            }
        }
    }
}

