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
                      val rules: String = "", val context: String = "", val say: String = "") {
    /** "Better", "No clear change yet"... the word to show. */
    val verdictWord: String get() = when (verdict?.lowercase()) {
        null, "", "null", "too early", "not enough meals yet", "no clean tests" ->
            if (running) "Running" else if (status == "queued") "Queued" else if (status == "stopped") "Stopped" else "No verdict"
        else -> verdict.replaceFirstChar { it.uppercase() }.replace("_", " ")
    }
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
            j.optString("say").takeIf { it != "null" }.orEmpty())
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
    val cs = MaterialTheme.colorScheme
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
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Change one thing, then see if it helped. Meals before and after are compared after 10 meals or 2 weeks.",
            style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
        err?.let { Text(it, color = cs.error, style = MaterialTheme.typography.bodySmall) }
        val xs = list
        if (xs == null && err == null) Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        if (xs != null && xs.isEmpty()) Text("No experiments yet. Ask Claude to start one, or tap Start on the Sunday note.",
            style = MaterialTheme.typography.bodyLarge)
        xs?.forEach { x ->
            Surface(onClick = {
                open = if (open == x.id) null else x.id
                if (open == x.id && x.id !in detail) scope.launch {
                    runCatching { api.experiment(x.id) }.onSuccess { detail = detail + (x.id to it) }
                }
            }, shape = RoundedCornerShape(20.dp), color = cs.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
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
                    if (x.settingsTest) TestRuns(x)
                    if (open == x.id && x.settingsTest) {
                        if (x.change.isNotBlank()) Text(x.change, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
                        Text("A lean is a pattern to discuss with your diabetes team, not a change to make.",
                            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
                    } else if (open == x.id) {
                        if (x.change.isNotBlank()) Text(x.change, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
                        val d = detail[x.id]
                        if (d == null) Text("Loading the comparison…", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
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
private fun TestRuns(x: Experiment) {
    val cs = MaterialTheme.colorScheme
    if (x.say.isNotBlank()) Text(x.say, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp))
    if (x.status == "queued" && x.rules.isNotBlank())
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
