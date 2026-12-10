package studio.alans.meallog

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.json.JSONObject

/**
 * Stay under 10 coach (Alan, 10 Dec 2026), Gary Scheiner style: one short why, then the options.
 * The server forecasts the lunch or dinner peak and, when under 10 looks unlikely, up to 3 simulated options.
 * Calm by design (UX review, 10 Dec 2026): neutral colours (the CamAPS card stays the one accent), one verdict
 * line, the best option and Keep my plan up front, the reason, the range and the other options behind
 * "Why? Other ways". Once he keeps his plan or picks an option it is one line.
 */
data class CoachOption(val id: String, val label: String, val how: String, val peak: Double, val chance: Int,
                       val kinds: List<String>, val risk: Boolean, val check: String) {
    val walk get() = "walk" in kinds
}

data class CoachView(val peak: Double, val lo: Double, val hi: Double, val chance: Int, val rough: Boolean,
                     val why: String, val show: Boolean, val options: List<CoachOption>, val chosen: String?,
                     val committedLabel: String?, val committedChance: Int?, val committedPeak: Double?,
                     val kept: Boolean = false, val eatingOut: Boolean = false) {
    companion object {
        fun of(j: JSONObject?): CoachView? {
            val f = j?.optJSONObject("forecast") ?: return null
            val opts = j.optJSONArray("options").objects().map { o ->
                CoachOption(o.optString("id"), o.optString("label"), o.optString("how"), o.optDouble("peak"),
                    o.optInt("chance"), o.optJSONArray("kinds").strings(), o.optBoolean("risk"),
                    o.optString("check").takeIf { it != "null" }.orEmpty())
            }
            val com = j.optJSONObject("committed")
            return CoachView(f.optDouble("peak"), f.optDouble("lo"), f.optDouble("hi"), f.optInt("chance"),
                j.optBoolean("rough"), j.optString("why").takeIf { it != "null" }.orEmpty(), j.optBoolean("show"), opts,
                j.optString("chosen").takeIf { it.isNotBlank() && it != "null" },
                com?.optString("label"), com?.optInt("chance"), com?.optDouble("peak"), j.optBoolean("kept"),
                j.optBoolean("eating_out"))
        }
    }
}

/** 60 -> "6 in 10". Pure (tests). */
internal fun in10(chance: Int): String = "${(chance / 10.0).let { Math.round(it).toInt() }.coerceIn(0, 10)} in 10"

/** 9.7 -> "10", 8.0 -> "8". Pure (tests). */
internal fun roundPeak(x: Double): String = Math.round(x).toString()

/** The one verdict line. Pure (tests). */
internal fun coachHeadline(v: CoachView, rough: Boolean): String =
    if (!v.show) "Should stay under 10, likely about ${roundPeak(v.peak)}" + (if (rough) " (rough guess)" else "")
    else "Likely about ${roundPeak(v.peak)}. ${in10(v.chance)} times under 10" + (if (rough) " (rough guess)" else "")

/** The coach as one line, once decided or when there is nothing to choose. Pure (tests). */
internal fun coachLine(v: CoachView, kept: Boolean, rough: Boolean): String = when {
    v.chosen != null -> "Using: ${v.committedLabel ?: "an option"}. " + (v.committedChance?.let { "${in10(it)} times under 10." } ?: "")
    kept -> "Keeping it. Likely about ${roundPeak(v.peak)}."
    v.eatingOut && v.show -> coachHeadline(v, rough) + ". Enjoy it, the 3 h check follows."
    else -> coachHeadline(v, rough) + "."
}

/**
 * The coach above the CamAPS card. [rough]: the plan is still a rough guess (questions open).
 * onUse(id): apply an option; onKeep: Keep my plan; onChange: reopen after keeping; onUndo: back to the plan before an
 * option; onNoWalk: he can't walk now (hides walk options).
 */
@Composable
fun CoachBlock(v: CoachView, kept: Boolean, rough: Boolean, busy: Boolean, noWalk: Boolean,
               onUse: (String) -> Unit, onKeep: () -> Unit, onChange: () -> Unit, onUndo: () -> Unit, onNoWalk: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val isRough = rough || v.rough
    // decided: one slim line
    val kept = kept || v.kept
    val opts = v.options.filter { !(noWalk && it.walk) }
    // No options (a course out, or nothing would help): nothing to choose, so no Keep my plan (10 Dec 2026).
    if (v.chosen != null || kept || !v.show || opts.isEmpty()) {
        val line = coachLine(v, kept, isRough)
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(line, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, modifier = Modifier.weight(1f))
            if (v.chosen != null) TextButton(onClick = onUndo, enabled = !busy) { Text("Undo") }
            else if (kept && v.options.isNotEmpty()) TextButton(onClick = onChange) { Text("Change") }
        }
        return
    }
    var open by remember(v) { mutableStateOf(false) }
    Surface(shape = RoundedCornerShape(20.dp), color = cs.surfaceContainerLow, border = BorderStroke(1.dp, cs.outlineVariant),
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 8.dp)) {
            Text(coachHeadline(v, isRough), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(end = 8.dp))
            opts.firstOrNull()?.let { OptionRow(it, busy, onUse, if (it.walk) onNoWalk else null) }
            if (open) {
                if (v.why.isNotBlank()) Text(v.why, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp, end = 8.dp))
                Text("Likely peak ${roundPeak(v.lo)} to ${roundPeak(v.hi)} as planned.", style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp, end = 8.dp))
                opts.drop(1).forEach { OptionRow(it, busy, onUse, if (it.walk) onNoWalk else null) }
                opts.forEach { o ->
                    Text("${o.label}: ${o.how}" + (if (o.risk) " Makes a low likelier later." else ""),
                        style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp, end = 8.dp))
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.padding(top = 8.dp)) {
                OutlinedButton(onClick = onKeep, enabled = !busy, modifier = Modifier.heightIn(min = 44.dp)) { Text("Keep my plan") }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { open = !open }, modifier = Modifier.heightIn(min = 44.dp)) {
                    Text(if (open) "Less" else if (opts.size > 1) "Why? Other ways (${opts.size - 1})" else "Why?")
                }
            }
        }
    }
}

@Composable
private fun OptionRow(o: CoachOption, busy: Boolean, onUse: (String) -> Unit, onCantWalk: (() -> Unit)?) {
    val cs = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(14.dp), color = cs.surface, border = BorderStroke(1.dp, cs.outlineVariant),
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp, end = 8.dp)
            .semantics(mergeDescendants = true) { contentDescription = "Option: ${o.label}. ${in10(o.chance)} times under 10. Double tap to use." }
            .clickable(enabled = !busy, role = Role.Button) { onUse(o.id) }) {
        Row(Modifier.heightIn(min = 56.dp).padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                Text(o.label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text("${in10(o.chance)} times under 10, likely about ${roundPeak(o.peak)}", style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant)
            }
            if (onCantWalk != null) IconButton(onClick = onCantWalk) {
                Icon(Icons.Default.Close, "Can't walk now", Modifier.size(20.dp), tint = cs.onSurfaceVariant)
            }
            TextButton(onClick = { onUse(o.id) }, enabled = !busy) { Text("Use") }
            Spacer(Modifier.width(2.dp))
        }
    }
}
