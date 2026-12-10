package studio.alans.meallog

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * One run of a settings test as the Glucose MCP words it (10 Dec 2026): counted ("Run 1, Thu 10 Dec: 7.2 to 4.3,
 * 2.9 lower after 4 h"), in progress ("... in progress until 12:38") or waiting for pump data. note: a
 * #breakfast-test note of that morning, one line. Pure (tests).
 */
data class RunLine(val n: Int, val time: String, val state: String, val line: String, val note: String?) {
    val counted: Boolean get() = state == "counted"
    val pending: Boolean get() = state == "in_progress" || state == "waiting"

    companion object {
        fun of(j: JSONObject) = RunLine(j.optInt("n"), j.optString("time"), j.optString("state"), j.optString("line"),
            j.optString("note").takeIf { it.isNotBlank() && it != "null" })
        fun list(a: org.json.JSONArray?) = a.objects().map(::of).filter { it.line.isNotBlank() }
    }
}

/** One row of the Experiments list. Pure (tests). */
data class Experiment(val id: Int, val name: String, val change: String, val applies: String, val start: String,
                      val running: Boolean, val meals: Int?, val progress: String, val verdict: String?, val why: List<String>,
                      val status: String = if (running) "running" else "done", val settingsTest: Boolean = false,
                      val runs: List<RunLine> = emptyList(), val notCounted: List<String> = emptyList(),
                      val rules: String = "", val context: String = "", val say: String = "",
                      val learning: Learning? = null) {
    /** "Better", "No clear change yet"... the word to show. */
    val verdictWord: String get() = when (verdict?.lowercase()) {
        null, "", "null", "too early", "not enough meals yet", "no clean tests" ->
            if (running) "Running" else if (status == "queued") "Queued" else if (status == "stopped") "Stopped" else "No verdict"
        else -> verdict.replaceFirstChar { it.uppercase() }.replace("_", " ")
    }
    /** A server learning card (meal timing, stay under 10 coach): no before/after comparison to fetch. */
    val learningKind: Boolean get() = verdict == "learning"
    /** A run is still waiting: the card asks again every few minutes while it's open. */
    val waiting: Boolean get() = running && runs.any { it.pending }

    companion object {
        fun of(j: JSONObject) = Experiment(j.optInt("id"), j.optString("name"), j.optString("change"), j.optString("applies"),
            j.optString("start"), j.optString("status") == "running",
            if (j.has("meals") && !j.isNull("meals")) j.optInt("meals") else null,
            j.optString("progress").takeIf { it != "null" }.orEmpty(),
            j.optString("verdict").takeIf { it.isNotBlank() && it != "null" }, j.optJSONArray("why").strings(),
            j.optString("status").ifBlank { "done" }, j.optString("kind") == "settings_test",
            RunLine.list(j.optJSONArray("runs")), j.optJSONArray("not_counted").strings(),
            j.optString("rules").takeIf { it != "null" }.orEmpty(), j.optString("context").takeIf { it != "null" }.orEmpty(),
            j.optString("say").takeIf { it != "null" }.orEmpty(),
            j.optJSONObject("learning")?.let(Learning::of))
    }
}

/** One recent meal on the Meal timing learning card. suggested is set when the table and the learned timing agree,
 *  else table and learned both are. Pure (tests). */
data class LearningMeal(val day: String, val name: String, val suggested: String?, val table: String?, val learned: String?,
                        val you: String?, val roseMin: Int?, val expectedMin: Int?, val peak: Double?, val low: Double?,
                        val past: Boolean, val closer: String) {
    /** "Suggested 20 min after · you 30 min after" or "Table 20 min after · learned 23 min after · you at the first bite". */
    val timing: String get() = listOfNotNull(
        suggested?.let { "Suggested $it" }, table?.let { "Table $it" }, learned?.let { "learned $it" }, you?.let { "you $it" })
        .joinToString(" · ").replaceFirstChar { it.uppercase() }
    /** "Rose after 38 min (expected ~18) · peak 8.9 · low 5.9". */
    val outcome: String get() = listOfNotNull(
        roseMin?.let { "Rose after $it min" + (expectedMin?.let { e -> " (expected ~$e)" } ?: "") },
        peak?.let { "peak %.1f".format(it) }, low?.let { "low %.1f".format(it) }).joinToString(" · ")

    companion object {
        private fun JSONObject.s(k: String) = optString(k).takeIf { has(k) && !isNull(k) && it.isNotBlank() }
        private fun JSONObject.i(k: String) = if (has(k) && !isNull(k)) optInt(k) else null
        private fun JSONObject.d(k: String) = if (has(k) && !isNull(k)) optDouble(k).takeIf { !it.isNaN() } else null
        fun of(j: JSONObject) = LearningMeal(j.optString("day"), j.optString("name"), j.s("suggested"), j.s("table"),
            j.s("learned"), j.s("you"), j.i("rose_min"), j.i("expected_min"), j.d("peak"), j.d("low"),
            j.optBoolean("past"), j.optString("closer", "same"))
    }
}

data class LearningFood(val name: String, val risesMin: Int, val usualMin: Int, val meals: Int, val sure: String)

/** The Meal timing learning card as the server sends it (absorption.learning, 10 Dec 2026). Pure (tests). */
data class Learning(val headline: String, val status: String, val pastOnly: Boolean, val meals: List<LearningMeal>,
                    val foods: List<LearningFood>, val skipped: List<String>, val used: Int, val skippedN: Int,
                    val updated: String?) {
    /** "Learned from 120 meals, 29 unusual ones skipped · updated 14:09". */
    val footer: String get() = listOfNotNull("Learned from $used meals" + (if (skippedN > 0) ", $skippedN unusual ones skipped" else ""),
        updated?.takeIf { it.length >= 16 }?.let { "updated ${shortDate(it)} ${it.substring(11, 16)}" }).joinToString(" · ")

    companion object {
        fun of(j: JSONObject) = Learning(j.optString("headline"), j.optString("status"), j.optBoolean("past_only"),
            j.optJSONArray("meals").objects().map(LearningMeal::of),
            j.optJSONArray("foods").objects().map { LearningFood(it.optString("name"), it.optInt("rises_min"),
                it.optInt("usual_min"), it.optInt("meals"), it.optString("sure")) },
            j.optJSONArray("skipped").objects().map { o ->
                "${o.optString("day")} ${o.optString("name")}: ${o.optString("why")}" +
                    (o.optString("you_said").takeIf { it.isNotBlank() && it != "null" }?.let { ", you said: $it" } ?: "") },
            j.optInt("used"), j.optInt("skipped_n"), j.optString("updated").takeIf { it.isNotBlank() && it != "null" })
    }
}

/** "2026-12-08" -> "8 Dec". */
fun shortDate(d: String): String = runCatching {
    val p = d.take(10).split("-")
    "${p[2].toInt()} ${listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")[p[1].toInt() - 1]}"
}.getOrDefault(d)

/**
 * S06 Experiments: one change at a time (Think Like a Pancreas Ch 7/10). The Glucose MCP keeps them and
 * compares his meals before and after; this lists them (name, started, meals so far, verdict). Tap one
 * for the before and after. Starting one is done with Claude or the Sunday note, not here.
 */
@Composable
fun ExperimentsScreen() {
    val c = LocalContext.current
    val api = remember { Api(c) }
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf<List<Experiment>?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var open by remember { mutableStateOf<Int?>(null) }
    var detail by remember { mutableStateOf<Map<Int, JSONObject>>(emptyMap()) }
    // on open, on every resume, and every 5 min while a run waits for pump data (it counts once Glooko catches up)
    var resumed by remember { mutableIntStateOf(0) }
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) resumed++ }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    LaunchedEffect(resumed) {
        while (true) {
            runCatching { api.experiments().optJSONArray("experiments").objects().map(Experiment::of) }
                .onSuccess { list = it; err = null }.onFailure { if (list == null) err = it.message }
            if (list?.any { it.waiting } != true) break
            kotlinx.coroutines.delay(5 * 60_000L)
        }
    }
    ExperimentsContent(list, err, open, detail) { x ->
        open = if (open == x.id) null else x.id
        if (open == x.id && x.id !in detail && !x.learningKind && x.learning == null) scope.launch {
            runCatching { api.experiment(x.id) }.onSuccess { detail = detail + (x.id to it) }
        }
    }
}

/** The Experiments list itself, no fetching (screenshot tests render it with saved data). */
@Composable
internal fun ExperimentsContent(list: List<Experiment>?, err: String?, open: Int?, detail: Map<Int, JSONObject>,
                                toggle: (Experiment) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Change one thing, then see if it helped. Meals before and after are compared after 10 meals or 2 weeks.",
            style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
        err?.let { Text(it, color = cs.error, style = MaterialTheme.typography.bodySmall) }
        val xs = list
        if (xs == null && err == null) Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        if (xs != null && xs.isEmpty()) Text("No experiments yet. Ask Claude to start one, or tap Start on the Sunday note.",
            style = MaterialTheme.typography.bodyLarge)
        xs?.forEach { x ->
            val l = x.learning
            if (l != null) {
                LearningCard(x.name, l, open == x.id) { toggle(x) }
                return@forEach
            }
            Surface(onClick = { toggle(x) }, shape = RoundedCornerShape(20.dp), color = cs.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(x.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Surface(shape = RoundedCornerShape(12.dp), color = when (x.verdict?.lowercase()) {
                            "better" -> cs.primaryContainer; "worse" -> cs.errorContainer; else -> cs.surfaceContainerHighest }) {
                            Text(x.verdictWord, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
                        }
                    }
                    Text(listOfNotNull("Started ${shortDate(x.start)}", x.meals?.let { "$it meal${if (it == 1) "" else "s"} since" },
                        x.applies.ifBlank { null }).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
                    if (x.progress.isNotBlank()) Text(x.progress, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    if (x.context.isNotBlank()) Text(x.context, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    x.why.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp)) }
                    if (x.settingsTest) TestRuns(x, open == x.id)
                    if (x.learningKind && x.change.isNotBlank() && open != x.id) MoreLine("Show details")
                    if (open == x.id && x.settingsTest) {
                        if (x.change.isNotBlank() && x.status != "queued") Text(x.change, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
                        Text("A pattern here is something to raise with your diabetes team, not a change to make.",
                            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
                    } else if (open == x.id) {
                        if (x.change.isNotBlank()) Text(x.change, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
                        val d = detail[x.id]
                        if (x.learningKind) Unit
                        else if (d == null) Text("Loading the comparison…", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                            modifier = Modifier.padding(top = 6.dp))
                        else {
                            fun line(label: String, o: JSONObject?) = o?.let {
                                "$label: ${it.optInt("meals")} meals" +
                                    listOfNotNull(it.optDouble("peak_mmol").takeIf { v -> !v.isNaN() }?.let { v -> "peak %.1f".format(v) },
                                        it.optDouble("tir_pct").takeIf { v -> !v.isNaN() }?.let { v -> "${v.toInt()}% in range" },
                                        "${it.optInt("lows")} low${if (it.optInt("lows") == 1) "" else "s"}").joinToString(", ", prefix = ", ")
                            }
                            listOfNotNull(line("Before", d.optJSONObject("before")), line("Since", d.optJSONObject("after"))).forEach {
                                Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp))
                            }
                            d.optString("note").takeIf { it.isNotBlank() }?.let {
                                Text(it, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A settings test's runs: counted with their numbers (and the morning's note), in progress or waiting for pump
 *  data, then the last few that didn't count. A queued test shows its rules instead. */
@Composable
private fun TestRuns(x: Experiment, open: Boolean) {
    val cs = MaterialTheme.colorScheme
    if (x.say.isNotBlank()) Text(x.say, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp))
    if (x.status == "queued" && x.rules.isNotBlank() && !open) MoreLine("Show the steps")
    if (x.status == "queued" && x.rules.isNotBlank() && open)
        Text(x.rules, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
    x.runs.forEach { r ->
        Row(Modifier.padding(top = 10.dp)) {
            RunMark(r.counted)
            Column(Modifier.padding(start = 10.dp)) {
                Text(r.line, style = MaterialTheme.typography.bodyMedium, color = if (r.counted) cs.onSurface else cs.onSurfaceVariant)
                r.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant) }
            }
        }
    }
    if (x.running && x.notCounted.isNotEmpty()) {
        Text("Not counted", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp))
        x.notCounted.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant) }
    }
}

/** A tick for a counted run, a thin open ring for one still to come in (calm, no colour). Shared with the banner. */
@Composable
fun RunMark(counted: Boolean) {
    val cs = MaterialTheme.colorScheme
    Box(Modifier.padding(top = 2.dp).size(16.dp), contentAlignment = Alignment.Center) {
        if (counted) Icon(Icons.Default.Check, "Counted", Modifier.size(16.dp), tint = cs.primary)
        else Box(Modifier.size(11.dp).border(1.5.dp, cs.onSurfaceVariant, CircleShape))
    }
}

/** "Show details ⌄": the closed card's hint that it opens. */
@Composable
private fun MoreLine(text: String) {
    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        Icon(Icons.Default.KeyboardArrowDown, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
    }
}

/**
 * The Meal timing learning card (Experiments review, 10 Dec 2026). Closed: the one answer (is the learned timing
 * doing better than the table?) and what it does when unsure. Open: recent meals as two short lines each, what it
 * has learned per food, the meals it skipped, and where the numbers come from.
 */
@Composable
private fun LearningCard(name: String, l: Learning, open: Boolean, toggle: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val ty = MaterialTheme.typography
    Surface(onClick = toggle, shape = RoundedCornerShape(20.dp), color = cs.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name, style = ty.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Surface(shape = RoundedCornerShape(12.dp), color = cs.surfaceContainerHighest) {
                    Text("Learning", style = ty.labelLarge, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
                }
            }
            Text(l.headline, style = ty.bodyMedium, modifier = Modifier.padding(top = 8.dp))
            Text(l.status, style = ty.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            if (!open) {
                if (l.meals.isNotEmpty() || l.foods.isNotEmpty()) MoreLine("Recent meals and foods")
                return@Column
            }
            if (l.meals.isNotEmpty()) {
                Section("Recent meals", if (l.pastOnly) "Checked afterwards against your CGM" else null)
                l.meals.forEach { m ->
                    Column(Modifier.padding(top = 10.dp)) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(m.name, style = ty.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 1,
                                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Text(m.day, style = ty.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(start = 8.dp))
                        }
                        Text(m.timing, style = ty.bodySmall)
                        // a word, not a colour: red read as an alarm (UX review 10 Dec 2026)
                        Text(m.outcome + (if (m.expectedMin != null) " · late" else "") + (if ((m.low ?: 9.0) < 4.0) " · went low" else ""),
                            style = ty.bodySmall, color = cs.onSurfaceVariant)
                    }
                }
            }
            if (l.foods.isNotEmpty()) {
                Section("By food", "When your glucose starts to rise after the first bite")
                l.foods.forEach { f ->
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(f.name, style = ty.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${f.meals} meal${if (f.meals == 1) "" else "s"} · ${f.sure}", style = ty.bodySmall, color = cs.onSurfaceVariant)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("${f.risesMin} min", style = ty.bodyMedium, fontWeight = FontWeight.Medium)
                            Text("usual ${f.usualMin}", style = ty.bodySmall, color = cs.onSurfaceVariant)
                        }
                    }
                }
            }
            if (l.skipped.isNotEmpty()) {
                Section("Skipped as unusual", null)
                l.skipped.forEach { Text(it, style = ty.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp)) }
            }
            Text(l.footer, style = ty.labelSmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 14.dp))
        }
    }
}

@Composable
private fun Section(title: String, sub: String?) {
    Column(Modifier.padding(top = 18.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        sub?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}
