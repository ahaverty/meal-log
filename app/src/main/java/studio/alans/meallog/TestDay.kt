package studio.alans.meallog

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.json.JSONObject

/** A plan's extras.test_day: this meal is a run of a settings test (Glucose MCP). Pure (tests). */
data class TestDay(val experimentId: Int, val label: String, val rules: String, val dont: List<String>,
                   val date: String?, val counts: Boolean, val whyNot: String?, val canSkip: Boolean) {
    companion object {
        fun of(j: JSONObject?): TestDay? {
            if (j == null || !j.has("experiment_id") || j.isNull("experiment_id")) return null
            fun s(k: String) = j.optString(k).takeIf { it.isNotBlank() && it != "null" }
            return TestDay(j.optInt("experiment_id"), s("label") ?: "Test day", s("rules").orEmpty(),
                j.optJSONArray("dont").strings(), s("date"), j.optBoolean("counts", true), s("why_not"),
                j.optBoolean("can_skip", true))
        }

        /** What the card says after a button worked. */
        fun done(scope: String): String = when (scope) {
            "run" -> "Skipped this meal. It won't count, eat and dose as you normally would."
            "day" -> "Skipped today. No test reminders until tomorrow."
            else -> "Test stopped. No more test reminders."
        }
    }
}

/** The test-day card above the plan: the rules, and Skip this meal / Skip today / Stop the test (behind a confirm). */
@Composable
fun TestDayCard(t: TestDay) {
    val c = LocalContext.current
    val api = remember { Api(c) }
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme
    var busy by remember(t) { mutableStateOf(false) }
    var done by remember(t) { mutableStateOf<String?>(null) }
    var err by remember(t) { mutableStateOf<String?>(null) }
    var confirmStop by remember(t) { mutableStateOf(false) }

    fun act(kind: String) {
        busy = true; err = null
        scope.launch {
            runCatching {
                if (kind == "stop") api.testDayStop(t.experimentId) else api.testDaySkip(kind, t.experimentId, t.date)
            }.onSuccess { done = TestDay.done(kind) }.onFailure { err = "Couldn't reach home: ${it.message}" }
            busy = false
        }
    }

    Surface(shape = RoundedCornerShape(20.dp), color = cs.tertiaryContainer, contentColor = cs.onTertiaryContainer,
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp)) {
            Text(t.label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (t.rules.isNotBlank()) Text(t.rules, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 2.dp))
            if (!t.counts && t.whyNot != null && done == null)
                Text("This one won't count (${t.whyNot}).", style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium, color = cs.error, modifier = Modifier.padding(top = 4.dp))
            done?.let { Text(it, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 6.dp)) }
            err?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = cs.error, modifier = Modifier.padding(top = 4.dp)) }
            if (done == null && t.canSkip) {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { act("run") }, enabled = !busy, modifier = Modifier.weight(1f)) { Text("Skip this meal") }
                    OutlinedButton(onClick = { act("day") }, enabled = !busy, modifier = Modifier.weight(1f)) { Text("Skip today") }
                }
                TextButton(onClick = { confirmStop = true }, enabled = !busy) { Text("Stop the test") }
            }
        }
    }
    if (confirmStop) AlertDialog(onDismissRequest = { confirmStop = false },
        title = { Text("Stop the test?") },
        text = { Text("This ends the whole test, not just today. Runs so far are kept. You can start it again with Claude.") },
        confirmButton = { TextButton(onClick = { confirmStop = false; act("stop") }) { Text("Stop it") } },
        dismissButton = { TextButton(onClick = { confirmStop = false }) { Text("Keep going") } })
}
