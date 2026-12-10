package studio.alans.meallog

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.json.JSONObject

/** Everything the top of the plan card shows, worked out once so the card itself only draws (and shots can fake it). */
data class CardModel(
    val now: Long, val madeAt: Long, val eatAt: Long, val bolusAt: Long?, val slowAt: Long?, val checks: List<Long>,
    val bolusedAt: Long?, val ringAt: Long?, val started: Boolean, val finishedAt: Long, val verdict: Verdict?,
    val tap: Boolean?, val mmol: Double?, val trend: String?, val timing: String?, val why: String?,
) {
    val afterBite get() = PlanTimeline.afterBite(eatAt, bolusAt)
    val pending get() = bolusedAt == null && bolusAt != null
}

private val ARROWS = mapOf("falling" to "FortyFiveDown", "rising" to "FortyFiveUp", "flat" to "Flat", "steady" to "Flat")

/** The timeline track with the moving "now", the one big next-step line, the bell line and the eating buttons. */
@Composable
fun TimelineBlock(m: CardModel, onStarted: () -> Unit, onFinished: () -> Unit) {
    val ink = LocalContentColor.current
    val marks = PlanTimeline.marks(m.madeAt, m.eatAt, m.bolusAt, m.slowAt, m.checks)
    val nowF = PlanTimeline.fraction(m.now, marks)
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 6.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val w = maxWidth
            Canvas(Modifier.fillMaxWidth().height(18.dp)) {
                val y = size.height / 2
                drawLine(ink.copy(alpha = 0.18f), Offset(0f, y), Offset(size.width, y), 6.dp.toPx(), StrokeCap.Round)
                drawLine(ink.copy(alpha = 0.75f), Offset(0f, y), Offset(size.width * nowF, y), 6.dp.toPx(), StrokeCap.Round)
                marks.forEach { mk ->
                    val x = size.width * PlanTimeline.fraction(mk.at, marks)
                    val big = mk.kind == PlanTimeline.Kind.Bolus || mk.kind == PlanTimeline.Kind.Eat
                    drawCircle(if (mk.at <= m.now) ink else ink.copy(alpha = 0.45f), (if (big) 6.dp else 3.5.dp).toPx(), Offset(x, y))
                }
                // now: a ring around the filled end
                drawCircle(ink, 8.dp.toPx(), Offset(size.width * nowF, y), style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
            }
            // Eat and Bolus named under the track (the rest are dots); a second row if they would touch
            val named = marks.filter { it.kind == PlanTimeline.Kind.Eat || it.kind == PlanTimeline.Kind.Bolus }
            val close = named.size == 2 && kotlin.math.abs(PlanTimeline.fraction(named[0].at, marks) -
                PlanTimeline.fraction(named[1].at, marks)) < 0.28f
            Box(Modifier.fillMaxWidth().padding(top = 20.dp).height(if (close) 34.dp else 18.dp)) {
                named.forEachIndexed { i, mk ->
                    val f = PlanTimeline.fraction(mk.at, marks)
                    val label = (if (mk.kind == PlanTimeline.Kind.Eat) "Eat " else "Bolus ") + Api.hhmm(mk.at)
                    val x = (w * f - 34.dp).coerceIn(0.dp, w - 80.dp)
                    Text(label, style = MaterialTheme.typography.labelMedium, color = ink.copy(alpha = 0.8f), maxLines = 1,
                        modifier = Modifier.offset(x = x, y = if (close && i == 1) 16.dp else 0.dp).widthIn(max = 90.dp))
                }
            }
        }
        val next = PlanTimeline.next(m.now, m.bolusAt, m.bolusedAt)
        if (next != null) Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (next.done) Icon(Icons.Default.Check, null, Modifier.size(28.dp).padding(end = 4.dp), tint = ink)
            Text(next.text, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        }
        if (m.pending) PlanTimeline.reassure(m.ringAt, m.now)?.let {
            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.Top) {
                Icon(painterResource(R.drawable.ic_bell), null, Modifier.padding(top = 2.dp).size(16.dp), tint = ink.copy(alpha = 0.75f))
                Spacer(Modifier.width(6.dp))
                Text(it, style = MaterialTheme.typography.bodyMedium, color = ink.copy(alpha = 0.8f))
            }
        }
        val ahead = m.pending && m.bolusAt != null && m.bolusAt > m.now
        if (ahead && m.afterBite) {
            when {
                !m.started && m.now < m.eatAt + 20 * 60_000L -> FilledTonalButton(onClick = onStarted,
                    modifier = Modifier.padding(top = 8.dp)) { Text("I've started eating") }
                m.finishedAt == 0L -> OutlinedButton(onClick = onFinished, modifier = Modifier.padding(top = 8.dp)) { Text("Finished eating") }
                m.verdict?.verdict != "early" -> Text("Bolus once rising, I'm watching", style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 8.dp))
            }
        }
    }
}

@Composable
private fun Chip(text: String, bg: Color, fg: Color, modifier: Modifier = Modifier, lead: @Composable (() -> Unit)? = null) {
    Row(modifier.background(bg, RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically) {
        lead?.let { it(); Spacer(Modifier.width(5.dp)) }
        Text(text, style = MaterialTheme.typography.labelLarge, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** On a glucose colour, black or white text, whichever reads. */
private fun on(c: Color) = if (c.luminance() > 0.4f) Color.Black else Color.White

/**
 * The bolus step's dense subline as chips: when (clock), glucose now (band colour, arrow), tap glucose (tap for why),
 * the live check's verdict with its reason, its "Did you eat it all?" answers, and a collapsible Why.
 * Glucose now is the shared glance (9 Dec 2026: the watch's word and colour, "7.2 Falling, may go low"), read every
 * minute while the card is up; the plan's own reading and trend only when there is no fresh glance.
 * Past lows named in the lines (dip, low, significant low) carry their tier colour.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BolusChips(m: CardModel, onAte: (String) -> Unit) {
    val ink = LocalContentColor.current
    var tapOpen by remember { mutableStateOf(false) }
    var whyOpen by remember { mutableStateOf(false) }
    val c = LocalContext.current
    var live by remember { mutableStateOf<Pair<Long, Glance>?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            runCatching { Api(c).glance() }.getOrNull()?.let { j -> Glance.of(j)?.let { live = System.currentTimeMillis() to it } }
            kotlinx.coroutines.delay(60_000L)
        }
    }
    val glance = live?.takeIf { System.currentTimeMillis() - it.first < 10 * 60_000L && it.second.value != null }?.second
    val v = m.verdict?.takeIf { m.pending }
    val tap = if (v?.tap == true) true else m.tap
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 10.dp).animateContentSize()) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            m.timing?.takeIf { !PlanTimeline.sameAsHeadline(it) }?.let { t ->
                Chip(t, ink.copy(alpha = 0.10f), ink, lead = { Icon(painterResource(R.drawable.ic_schedule), null, Modifier.size(16.dp), tint = ink) })
            }
            if (glance != null) {
                val band = BandColors.all()[glance.band ?: LowView.band(glance.value!!)]
                Chip(String.format(java.util.Locale.US, "%.1f", glance.value) + " " + glance.label, band, on(band), lead = {
                    (glance.arrow?.takeIf { it in LowView.ANGLES } ?: ARROWS[glance.trend])?.let { a ->
                        TrendArrow(a, on(band), Modifier.size(16.dp)) }
                })
            } else (v?.mmol ?: m.mmol)?.let { g ->
                val band = BandColors.of(g)
                val trend = v?.trend ?: m.trend
                Chip(String.format(java.util.Locale.US, "%.1f", g) + (trend?.let { " $it" } ?: ""), band, on(band), lead = {
                    ARROWS[trend]?.let { a -> TrendArrow(a, on(band), Modifier.size(16.dp)) }
                })
            }
            tap?.let { t ->
                Chip(PlanTimeline.tapLabel(t), if (t) ink.copy(alpha = 0.85f) else ink.copy(alpha = 0.10f),
                    if (t) MaterialTheme.colorScheme.primaryContainer else ink,
                    Modifier.clickable { tapOpen = !tapOpen })
            }
        }
        if (tapOpen && tap != null) Text(PlanTimeline.tapWhy(tap), style = MaterialTheme.typography.bodyMedium,
            color = ink.copy(alpha = 0.85f), modifier = Modifier.padding(top = 6.dp))
        if (v != null && v.verdict != "done") VerdictLine(v, onAte)
        m.why?.let { why ->
            Text(if (whyOpen) LowTier.annotate("Why? $why") else AnnotatedString("Why?"), style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (whyOpen) FontWeight.Normal else FontWeight.SemiBold, color = ink.copy(alpha = 0.85f),
                modifier = Modifier.padding(top = 8.dp).clickable { whyOpen = !whyOpen })
        }
    }
}

/** The live check on the card: its verdict as a chip in the glucose colours, the reason and when it was checked. */
@Composable
private fun VerdictLine(v: Verdict, onAte: (String) -> Unit) {
    val ink = LocalContentColor.current
    val bg = when {
        v.verdict == "treat" || v.verdict == "no_cgm" || v.verdict == "late" -> BandColors.of(3.5)
        v.mmol != null -> BandColors.of(v.mmol)
        else -> ink.copy(alpha = 0.15f)
    }
    Column(Modifier.padding(top = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Chip(v.title, bg, on(bg))
            Spacer(Modifier.width(8.dp))
            Text("as of ${Api.hhmm(v.asOf)}", style = MaterialTheme.typography.labelMedium, color = ink.copy(alpha = 0.65f))
        }
        if (v.line.isNotBlank()) Text(LowTier.annotate(v.line), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
        if (v.verdict == "ask") Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = { onAte("all") }) { Text("All") }
            OutlinedButton(onClick = { onAte("half") }) { Text("About half") }
            OutlinedButton(onClick = { onAte("quarter") }) { Text("Less") }
        }
        val c = LocalContext.current
        v.actionUrl?.let { url ->
            OutlinedButton(onClick = {
                runCatching { c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url), c, MainActivity::class.java)) }
            }, modifier = Modifier.padding(top = 6.dp)) { Text(v.actionLabel ?: "Open") }
        }
    }
}

/** Two slim battery-style lines: Dexcom G7 and the pump site. Tap opens the Health app's page for it. */
@Composable
fun CareLinesView(lines: List<CareLines.Line>, onTap: (String) -> Unit = {}) {
    if (lines.isEmpty()) return
    val cs = MaterialTheme.colorScheme
    val dark = cs.surface.luminance() < 0.5f
    val amber = if (dark) Color(0xFFE0A030) else Color(0xFFB87800)
    Column(Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        lines.forEach { l ->
            val col = when (l.level) { CareLines.Level.Ok -> cs.onSurfaceVariant; CareLines.Level.Soon -> amber; CareLines.Level.Bad -> cs.error }
            Row(Modifier.fillMaxWidth().clickable { onTap(l.kind) }, verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(if (l.kind == "sensor") R.drawable.ic_sensor else R.drawable.ic_site), null,
                    Modifier.size(12.dp), tint = col)
                Spacer(Modifier.width(6.dp))
                // battery: full when fresh, empties to the right as time runs out
                Box(Modifier.weight(1f).height(4.dp).background(cs.onSurfaceVariant.copy(alpha = 0.15f), RoundedCornerShape(2.dp))) {
                    Box(Modifier.fillMaxWidth(l.fill.coerceIn(0f, 1f)).height(4.dp).background(col, RoundedCornerShape(2.dp)))
                }
                Spacer(Modifier.width(8.dp))
                Text(l.label, style = MaterialTheme.typography.labelSmall, color = col, maxLines = 1)
            }
        }
    }
}

/** The lines from the cached /app/care answer (refreshed on open and every 30 min while the page is up). */
@Composable
fun CareLinesBar() {
    val c = LocalContext.current
    val p = remember { Prefs(c) }
    var json by remember { mutableStateOf(p.p.getString("care_json", null)) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var resumed by remember { mutableIntStateOf(0) }
    // back to the app (10 Dec 2026: a site change made in the Health app showed only half an hour later): ask again
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(owner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) resumed++ }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    LaunchedEffect(resumed) {   // on open, on every resume and every 5 min (the server caches the site 2 min)
        while (true) {
            now = System.currentTimeMillis()
            runCatching { Api(c).care() }.getOrNull()?.let { j ->
                p.p.edit().putString("care_json", j.toString()).putLong("care_at", now).apply()
                json = j.toString()
            }
            kotlinx.coroutines.delay(5 * 60_000L)
        }
    }
    val lines = remember(json, now / 60_000L) { careLines(json, now) }
    CareLinesView(lines) { kind ->
        runCatching { c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://health.alans.studio/care#$kind"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}

/** The /app/care answer as lines (none for what is unknown). */
fun careLines(json: String?, now: Long): List<CareLines.Line> {
    val j = runCatching { JSONObject(json ?: return emptyList()) }.getOrNull() ?: return emptyList()
    fun t(o: JSONObject?, k: String) = Api.parseStamp(o?.optString(k)) ?: 0L
    val s = j.optJSONObject("sensor"); val site = j.optJSONObject("site")
    return listOfNotNull(
        s?.let { CareLines.sensor(t(it, "start"), t(it, "end"), t(it, "grace_end"), now) },
        site?.let { CareLines.site(t(it, "start"), t(it, "end"), now, t(it, "change_at"),
            it.optString("next").takeIf { n -> n.isNotBlank() && n != "null" }) },
    )
}

/** The card's model from the plan, its reminders, the last bolus and the cached check. */
fun cardModel(c: android.content.Context, pl: Plan, cv: CamapsView, now: Long, bolusedAt: Long?): CardModel {
    val r = Reminders.open(c).firstOrNull { it.bolus && it.setAt >= pl.madeAt - 5000 }
    val bolusAt = PlanTimeline.bolusAt(pl.bolusInMin, pl.bolusInMin?.let(pl::at), r?.at)
    val bolus = cv.steps.firstOrNull { it.kind == CamapsStep.Kind.Bolus }
    val slow = cv.steps.firstOrNull { it.kind == CamapsStep.Kind.AddMeal && it.label.endsWith("Slowly absorbed meal") }
    val gt = pl.camaps?.optJSONObject("glucose_tap")
    val mmol = gt?.takeIf { it.has("mmol") && !it.isNull("mmol") }?.optDouble("mmol")
        ?: Regex("""(\d{1,2}\.\d)""").find(cv.glucose ?: "")?.value?.toDoubleOrNull()
    val trend = gt?.optString("trend")?.takeIf { it.isNotBlank() && it != "null" }
        ?: listOf("falling", "rising", "flat").firstOrNull { (cv.glucose ?: "").contains(it, true) }
    val checked = BolusCheck.forPlan(c, pl)
    return CardModel(now, pl.madeAt, pl.eatAt, bolusAt, PlanTimeline.clockNear(slow?.time, pl.eatAt),
        pl.steps.map { pl.at(it.inMin) }, bolusedAt, r?.at, pl.startedAt > 0, checked?.optLong("finished_at") ?: 0L,
        checked?.let { BolusCheck.cached(c) }, cv.tap ?: PlanTimeline.tapFrom(bolus?.sub), mmol, trend,
        PlanTimeline.timing(bolus?.sub), pl.bolusWhy.ifBlank { null } ?: PlanTimeline.tapSegment(bolus?.sub))
}
