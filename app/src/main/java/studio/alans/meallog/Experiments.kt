package studio.alans.meallog

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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

/** One row of the Experiments list. Pure (tests). */
data class Experiment(val id: Int, val name: String, val change: String, val applies: String, val start: String,
                      val running: Boolean, val meals: Int?, val progress: String, val verdict: String?, val why: List<String>) {
    /** "Better", "No clear change yet"... the word to show. */
    val verdictWord: String get() = when (verdict?.lowercase()) {
        null, "", "null", "too early", "not enough meals yet" -> if (running) "Running" else "No verdict"
        else -> verdict.replaceFirstChar { it.uppercase() }
    }

    companion object {
        fun of(j: JSONObject) = Experiment(j.optInt("id"), j.optString("name"), j.optString("change"), j.optString("applies"),
            j.optString("start"), j.optString("status") == "running",
            if (j.has("meals") && !j.isNull("meals")) j.optInt("meals") else null,
            j.optString("progress").takeIf { it != "null" }.orEmpty(),
            j.optString("verdict").takeIf { it.isNotBlank() && it != "null" }, j.optJSONArray("why").strings())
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
    LaunchedEffect(Unit) {
        runCatching { api.experiments().optJSONArray("experiments").objects().map(Experiment::of) }
            .onSuccess { list = it }.onFailure { err = it.message }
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
                    x.why.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp)) }
                    if (open == x.id) {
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
