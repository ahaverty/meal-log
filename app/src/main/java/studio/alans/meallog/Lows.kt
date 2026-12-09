package studio.alans.meallog

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

/** One step of his typical rebound: minutes after the low, the middle half (p25 to p75) and the median. */
data class Band(val min: Int, val p25: Double, val median: Double, val p75: Double)

/** The rebound guide from GET /app/rebound, ready to draw. Pure (tests). */
data class Rebound(val bands: List<Band>, val today: List<Pair<Int, Double>>, val lowAt: Long?, val nadir: Double?,
                   val line: String?, val warnings: List<String>, val lows: Int, val days: Int, val treatedG: Int?,
                   val peakLow: Double?, val peakHigh: Double?, val above10: Int?, val n: Int?,
                   /** The low's shared tier ("dip", "low", "significant", "severe"), when meal-sync could read it. */
                   val tier: String? = null) {
    /** "dip", "low", "significant low": the word for this low. */
    val word: String get() = tier?.let { LowTier.word(it) } ?: "low"

    val hasLow get() = lowAt != null

    /** The typical band nearest to [min] (within 10 min), for the readout. */
    fun bandAt(min: Int): Band? = bands.minByOrNull { kotlin.math.abs(it.min - min) }?.takeIf { kotlin.math.abs(it.min - min) <= 10 }

    /** Today's reading nearest to [min] (within 5 min). */
    fun todayAt(min: Int): Double? = today.minByOrNull { kotlin.math.abs(it.first - min) }
        ?.takeIf { kotlin.math.abs(it.first - min) <= 5 }?.second

    /** The y range to draw: always 2 to 12, wider if the data goes past it. */
    fun yRange(): Pair<Double, Double> {
        val all = bands.flatMap { listOf(it.p25, it.p75) } + today.map { it.second }
        return kotlin.math.min(2.0, all.minOrNull() ?: 2.0) to kotlin.math.max(12.0, (all.maxOrNull() ?: 12.0) + 0.5)
    }

    companion object {
        fun of(j: JSONObject): Rebound {
            val low = j.optJSONObject("low")
            val typ = j.optJSONObject("typical") ?: JSONObject()
            fun d(o: JSONObject, k: String) = if (o.has(k) && !o.isNull(k)) o.optDouble(k) else null
            return Rebound(
                j.optJSONArray("bands").objects().map { Band(it.optInt("min"), it.optDouble("p25"), it.optDouble("median"), it.optDouble("p75")) }
                    .filter { !it.p25.isNaN() && !it.p75.isNaN() && !it.median.isNaN() },
                j.optJSONArray("today").objects().mapNotNull { p -> p.optDouble("mmol").takeIf { !it.isNaN() }?.let { p.optInt("min") to it } },
                low?.let { Api.parseStamp(it.optString("at")) }, low?.let { d(it, "nadir") },
                j.optString("line").takeIf { it.isNotBlank() && it != "null" }, j.optJSONArray("warnings").strings(),
                j.optInt("lows_used"), j.optInt("days", 60),
                if (j.has("treated_g") && !j.isNull("treated_g")) j.optInt("treated_g") else null,
                d(typ, "peak_p25"), d(typ, "peak_p75"),
                if (typ.has("above10")) typ.optInt("above10") else null, if (typ.has("n")) typ.optInt("n") else null,
                low?.optString("tier")?.takeIf { it in LowTier.TIERS })
        }
    }
}

/** "20 min", "1 h", "1 h 20 min" after the low; "30 min before" for the run-in. */
fun sinceLow(min: Int): String {
    if (min < 0) return "${-min} min before"
    if (min < 60) return "$min min"
    return if (min % 60 == 0) "${min / 60} h" else "${min / 60} h ${min % 60} min"
}

/**
 * The Treat a low page (9 Dec 2026 redesign, Alan: "it just says '4 going low', I don't see any arrows, I don't see
 * any graph"). One look, no CamAPS: the reading big with its arrow, change and age; the last 3 h with what went in
 * and a dashed "if nothing changes" line; one plain verdict from the server's rules; the grams as big buttons (S01,
 * Think Like a Pancreas Ch 9: one tap logs it and sets a 15 min recheck that closes itself if he's rising); the last
 * meal, Boost or Ease-off, Open CamAPS; and the rebound guide (S17). Refreshes every minute and soon after each new
 * reading. Opens from meallog://hypo, every low warning, a low reminder's "Log treatment" or the Plan page.
 * Never insulin units; the treatment itself goes into CamAPS as Hypoglycaemia treatment, as the card says.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HypoScreen() {
    val c = LocalContext.current
    val api = remember { Api(c) }
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme
    var data by remember { mutableStateOf<JSONObject?>(null) }
    var rebound by remember { mutableStateOf<Rebound?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var logged by remember { mutableStateOf<String?>(null) }

    fun apply(s: JSONObject) {
        data = s; err = null
        // rising after a treatment: the recheck has nothing to ask
        val t = s.optJSONObject("treatment")
        if (s.optBoolean("close_recheck") && t != null) Reminders.closeKey(c, "hypo-${t.optString("id")}-recheck", "rising")
    }
    suspend fun load() {
        // the page in one call; an older server without /hypo/view still gives the numbers and buttons
        runCatching { api.hypoView() }.recoverCatching { api.hypo() }.onSuccess(::apply).onFailure { if (data == null) err = it.message }
    }
    LaunchedEffect(Unit) {
        load()
        runCatching { api.rebound() }.onSuccess { rebound = Rebound.of(it) }
        while (true) {   // every minute, and about 20 s after the next reading is due
            val at = Api.parseStamp(data?.optJSONObject("glucose")?.optString("at"))
            val due = at?.let { it + 5 * 60_000L + 20_000L - System.currentTimeMillis() } ?: 60_000L
            delay(due.coerceIn(15_000L, 60_000L))
            load()
            if (rebound?.hasLow == true || data?.optJSONObject("treatment") != null) runCatching { api.rebound() }.onSuccess { rebound = Rebound.of(it) }
        }
    }

    fun take(g: Double) {
        if (busy) return
        busy = true; err = null
        scope.launch {
            runCatching { api.hypoTreat(g) }.onSuccess { r ->
                r.optJSONArray("reminders").objects().forEach { Reminders.addFrom(c, it) }
                logged = r.optString("line").ifBlank { "Logged ${g.toInt()} g." }
                load()
            }.onFailure { err = it.message }
            busy = false
        }
    }

    HypoBody(data, rebound, busy, logged, err, ::take)
}

/** The page itself, from the server's answer (split out so a test can render it with real data). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HypoBody(data: JSONObject?, rebound: Rebound?, busy: Boolean, logged: String?, err: String?, take: (Double) -> Unit) {
    val c = LocalContext.current
    val cs = MaterialTheme.colorScheme
    var other by remember { mutableStateOf(false) }
    var custom by remember { mutableStateOf("") }
    LaunchedEffect(logged) { if (logged != null) { other = false; custom = "" } }
    val v = data?.let { LowView.of(it) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        // 1. the reading
        if (v?.mmol != null) LowHero(v)
        else if (data == null && err == null) {
            Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        }

        // 2. the last 3 h
        if (v != null && v.readings.size >= 2) Surface(shape = RoundedCornerShape(24.dp), color = cs.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) {
            LowChart(v, Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 10.dp))
        }

        // 3. the verdict, in plain words
        val treatment = data?.optJSONObject("treatment")
        val line = v?.verdict ?: data?.optString("line")?.takeIf { it.isNotBlank() && it != "null" } ?: logged
        if (line != null) {
            val act = v?.state in setOf("low", "falling") && v?.takeG != null
            val good = v?.state in setOf("working", "turned_up", "rebound") || data?.optBoolean("close_recheck") == true
            Surface(shape = RoundedCornerShape(24.dp),
                color = when { act -> cs.errorContainer; good -> cs.primaryContainer; else -> cs.surfaceContainerHigh },
                contentColor = when { act -> cs.onErrorContainer; good -> cs.onPrimaryContainer; else -> cs.onSurface },
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) {
                Column(Modifier.padding(18.dp)) {
                    Text(LowTier.annotate(Api.localClocks(line) ?: line), style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold)
                    val took = treatment?.let { t ->
                        val at = Api.parseStamp(t.optString("at"))
                        "Took ${t.optDouble("grams").let { if (it % 1.0 == 0.0) it.toInt().toString() else "%.1f".format(it) }} g" +
                            (at?.let { " at ${Api.hhmm(it)}" } ?: "")
                    }
                    val recheck = v?.recheckAt?.takeIf { it > System.currentTimeMillis() }?.let { "check again at ${Api.hhmm(it)}" }
                    listOfNotNull(took, recheck).joinToString(", ").ifBlank { null }?.let {
                        Text(it.replaceFirstChar { ch -> ch.uppercase() }, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 6.dp))
                    }
                    if (logged != null && logged != line) Text(LowTier.annotate(logged), style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 4.dp))
                }
            }
        }

        // 4. what to do
        val sug = data?.optJSONObject("suggest")
        // the verdict's amount when it says take something; none filled in when it says wait (older server: the suggestion)
    val suggested = if (v?.state != null) v.takeG else sug?.optInt("grams", 0)?.takeIf { it > 0 }
        val options = sug?.optJSONArray("options")?.let { a -> (0 until a.length()).map { a.optInt(it) } }?.filter { it > 0 }
            ?.ifEmpty { null } ?: listOf(4, 8, 12)
        Text("WHAT DID YOU TAKE?", style = MaterialTheme.typography.labelMedium, letterSpacing = 1.2.sp,
            color = cs.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, top = 18.dp, bottom = 8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { o ->
                val mod = Modifier.weight(1f).height(68.dp).semantics { contentDescription = "Took $o grams" }
                val label: @Composable () -> Unit = {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Took", style = MaterialTheme.typography.labelMedium)
                        Text("$o g", style = MaterialTheme.typography.titleLarge, maxLines = 1)
                    }
                }
                if (o == suggested) Button(onClick = { take(o.toDouble()) }, enabled = !busy, modifier = mod,
                    contentPadding = PaddingValues(4.dp)) { label() }
                else OutlinedButton(onClick = { take(o.toDouble()) }, enabled = !busy, modifier = mod,
                    contentPadding = PaddingValues(4.dp)) { label() }
            }
            OutlinedButton(onClick = { other = !other }, enabled = !busy, modifier = Modifier.weight(1f).height(68.dp),
                contentPadding = PaddingValues(4.dp)) {
                Text("Other", style = MaterialTheme.typography.titleSmall)
            }
        }
        if (other) {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                val grams = custom.replace(',', '.').toDoubleOrNull()?.takeIf { it in 1.0..60.0 }
                OutlinedTextField(custom, { custom = it.take(4) }, Modifier.weight(1f), singleLine = true,
                    label = { Text("Grams") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { grams?.let(take) }))
                Spacer(Modifier.width(8.dp))
                Button(onClick = { grams?.let(take) }, enabled = grams != null && !busy) { Text("Log") }
            }
        }
        if (busy) Text("Logging…", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp))
        err?.let { Text(it, color = cs.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp)) }
        sug?.optString("enter")?.takeIf { it.isNotBlank() }?.let {
            Text("In CamAPS: $it. Then wait 15 min before taking more; a recheck is set and closes itself if you're rising.",
                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 10.dp, start = 4.dp))
        }

        // 5. context: the last meal, Boost / Ease-off, CamAPS
        if (v != null) {
            FlowRow(Modifier.fillMaxWidth().padding(top = 14.dp), verticalArrangement = Arrangement.Center,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val bits = listOfNotNull(v.lastMeal?.let { Api.localClocks(it) }, v.mode?.let { Api.localClocks(it) } ?: "No Boost or Ease-off")
                Text(bits.joinToString("  ·  "), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.CenterVertically))
                Camaps.installed(c)?.let { pkg ->
                    TextButton(onClick = { c.startActivity(c.packageManager.getLaunchIntentForPackage(pkg)!!) }) { Text("Open CamAPS") }
                }
            }
        }

        rebound?.takeIf { it.hasLow }?.let { ReboundCard(it, Modifier.padding(top = 16.dp)) }

        // 6. the last 48 h of lows, named by the shared tiers (dip, low, significant low), colour and word together
        if (v != null && v.lows.isNotEmpty()) RecentLows(v.lows, Modifier.padding(top = 16.dp))
    }
}

/** The last lows, newest first: a tier-coloured dot, "Significant low to 2.8", and when and for how long. */
@Composable
fun RecentLows(lows: List<LowEpisode>, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth()) {
        Text("LOWS IN THE LAST 48 HOURS", style = MaterialTheme.typography.labelMedium, letterSpacing = 1.2.sp,
            color = cs.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
        lows.forEach { e ->
            val col = LowTier.color(e.tier)
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Canvas(Modifier.size(10.dp)) { drawCircle(col) }
                Spacer(Modifier.width(10.dp))
                Text(e.label.replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold, color = col, modifier = Modifier.weight(1f))
                Text(RecentLows.whenText(e, System.currentTimeMillis()), style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant)
            }
        }
    }
}

object RecentLows {
    /** "now", "15:06, 15 min under", "Tue 19:31, 25 min under". Pure (tests). */
    fun whenText(e: LowEpisode, now: Long): String {
        if (e.ongoing) return "now"
        val at = e.lowestAt ?: return ""
        val sameDay = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).let { it.format(java.util.Date(at)) == it.format(java.util.Date(now)) }
        val clock = if (sameDay) Api.hhmm(at) else java.text.SimpleDateFormat("EEE HH:mm", java.util.Locale.UK).format(java.util.Date(at))
        return clock + (e.minutesUnder?.let { ", $it min under" } ?: "")
    }
}

/** S17: after a low, his usual rebound path with today's line on top, where he is and any warning. */
@Composable
fun ReboundCard(r: Rebound, modifier: Modifier = Modifier, compact: Boolean = false, onOpen: (() -> Unit)? = null) {
    val cs = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(24.dp), color = cs.surfaceContainerLow, modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(LowTier.annotate("After the ${r.lowAt?.let { Api.hhmm(it) } ?: ""} ${r.word}" +
                        (r.nadir?.let { " (%.1f)".format(it) } ?: "")),
                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    r.treatedG?.let { Text("Treated with $it g", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant) }
                }
                if (onOpen != null) TextButton(onClick = onOpen) { Text("Open") }
            }
            r.line?.let { Text(LowTier.annotate(it), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 6.dp)) }
            r.warnings.forEach { w ->
                Surface(shape = RoundedCornerShape(12.dp), color = cs.errorContainer, contentColor = cs.onErrorContainer,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    Text("Careful: $w", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(10.dp))
                }
            }
            ReboundChart(r, Modifier.padding(top = 10.dp), height = if (compact) 150 else 220)
            if (!compact) Text(
                "Band: the middle half of your ${r.lows} lows in the last ${r.days} days, line through the middle. " +
                    (if (r.above10 != null && r.n != null) "${r.above10} of ${r.n} went above 10. " else "") +
                    "Don't treat the rebound: no correction or Boost for 3 h after a low.",
                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
        }
    }
}

/**
 * The chart: x = minutes since the low (the 30 min before it too), y = mmol/L on one axis.
 * Usual = a light band (middle half) with a thin median line; today = a 2px line in a second hue on
 * top, a dot where he is now and a thin dashed "you're here" line. 3.9 and 10 are faint guides.
 * Touch or drag to read a minute off it. Colours come from the app's light/dark theme.
 */
@Composable
fun ReboundChart(r: Rebound, modifier: Modifier = Modifier, height: Int = 220) {
    val cs = MaterialTheme.colorScheme
    val usual = cs.primary
    val today = cs.tertiary
    val guide = cs.outlineVariant
    val ink = cs.onSurfaceVariant
    val measurer = rememberTextMeasurer()
    val label = TextStyle(fontSize = 11.sp, color = ink)
    var touch by remember(r) { mutableStateOf<Int?>(null) }
    val xMin = -30
    val xMax = kotlin.math.max(240, r.today.maxOfOrNull { it.first } ?: 0)
    val (yLo, yHi) = r.yRange()
    val nowMin = r.today.lastOrNull()?.first

    // the readout: what the finger is on, else where he is now
    val at = touch ?: nowMin
    val readout = at?.let { m ->
        val b = r.bandAt(m)
        listOfNotNull(sinceLow(m), r.todayAt(m)?.let { "today %.1f".format(it) },
            b?.let { "usually %.1f (%.1f to %.1f)".format(it.median, it.p25, it.p75) }).joinToString("  ·  ")
    }
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {   // legend: two series, never colour alone
            Canvas(Modifier.size(14.dp, 10.dp)) {
                drawRect(usual.copy(alpha = 0.22f))
                drawLine(usual.copy(alpha = 0.8f), Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 2.dp.toPx())
            }
            Text(" Usually", style = MaterialTheme.typography.labelMedium, color = ink)
            Spacer(Modifier.width(14.dp))
            Canvas(Modifier.size(14.dp, 8.dp)) { drawLine(today, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 2.dp.toPx(), StrokeCap.Round) }
            Text(" Today", style = MaterialTheme.typography.labelMedium, color = ink)
        }
        readout?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = cs.onSurface, modifier = Modifier.padding(top = 4.dp)) }
        Canvas(Modifier.fillMaxWidth().height(height.dp).padding(top = 6.dp)
            .semantics { contentDescription = r.line ?: "Rebound after a low" }
            .pointerInput(r) {
                fun minAt(x: Float): Int {
                    val left = 28.dp.toPx()
                    val f = ((x - left) / (size.width - left)).coerceIn(0f, 1f)
                    return (xMin + f * (xMax - xMin)).toInt()
                }
                detectTapGestures(onPress = { o -> touch = minAt(o.x); tryAwaitRelease(); touch = null })
            }
            .pointerInput(r) {
                fun minAt(x: Float): Int {
                    val left = 28.dp.toPx()
                    val f = ((x - left) / (size.width - left)).coerceIn(0f, 1f)
                    return (xMin + f * (xMax - xMin)).toInt()
                }
                detectDragGestures(onDragEnd = { touch = null }, onDragCancel = { touch = null }) { ch, _ -> touch = minAt(ch.position.x) }
            }) {
            val left = 28.dp.toPx()
            val bottom = size.height - 18.dp.toPx()
            val w = size.width - left
            fun x(m: Int) = left + (m - xMin).toFloat() / (xMax - xMin) * w
            fun y(v: Double) = (bottom - (v - yLo) / (yHi - yLo) * bottom).toFloat()

            // faint guides: 3.9 and 10, labelled on the left; hour ticks along the bottom
            val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
            listOf(3.9, 10.0).forEach { v ->
                drawLine(guide, Offset(left, y(v)), Offset(size.width, y(v)), 1.dp.toPx(), pathEffect = dash)
                val t = measurer.measure(if (v == 10.0) "10" else "3.9", label)
                drawText(t, topLeft = Offset(left - t.size.width - 4.dp.toPx(), y(v) - t.size.height / 2))
            }
            drawLine(guide, Offset(left, bottom), Offset(size.width, bottom), 1.dp.toPx())
            for (m in 0..xMax step 60) {
                val t = measurer.measure(if (m == 0) "low" else "${m / 60} h", label)
                drawLine(guide, Offset(x(m), bottom), Offset(x(m), bottom + 3.dp.toPx()), 1.dp.toPx())
                drawText(t, topLeft = Offset((x(m) - t.size.width / 2).coerceIn(left - 6.dp.toPx(), size.width - t.size.width), bottom + 4.dp.toPx()))
            }

            // usual: band (middle half) as a light fill, median as a thin line
            val bands = r.bands.filter { it.min in xMin..xMax }
            if (bands.size >= 2) {
                val band = Path().apply {
                    moveTo(x(bands.first().min), y(bands.first().p75))
                    bands.drop(1).forEach { lineTo(x(it.min), y(it.p75)) }
                    bands.reversed().forEach { lineTo(x(it.min), y(it.p25)) }
                    close()
                }
                drawPath(band, usual.copy(alpha = 0.18f))
                val med = Path().apply { moveTo(x(bands.first().min), y(bands.first().median)); bands.drop(1).forEach { lineTo(x(it.min), y(it.median)) } }
                drawPath(med, usual.copy(alpha = 0.75f), style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }

            // you're here
            if (nowMin != null && nowMin in xMin..xMax) {
                drawLine(ink.copy(alpha = 0.6f), Offset(x(nowMin), 0f), Offset(x(nowMin), bottom), 1.dp.toPx(), pathEffect = dash)
                val t = measurer.measure("you're here", label)
                val tx = (x(nowMin) + 4.dp.toPx()).let { if (it + t.size.width > size.width) x(nowMin) - t.size.width - 4.dp.toPx() else it }
                drawText(t, topLeft = Offset(tx, 0f))
            }

            // today on top
            if (r.today.size >= 2) {
                val p = Path().apply { moveTo(x(r.today.first().first), y(r.today.first().second)); r.today.drop(1).forEach { lineTo(x(it.first), y(it.second)) } }
                drawPath(p, today, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                val last = r.today.last()
                drawCircle(cs.surfaceContainerLow, 6.dp.toPx(), Offset(x(last.first), y(last.second)))   // 2px surface ring
                drawCircle(today, 4.dp.toPx(), Offset(x(last.first), y(last.second)))
            }

            // the touched minute
            touch?.let { m -> drawLine(ink, Offset(x(m), 0f), Offset(x(m), bottom), 1.dp.toPx()) }
        }
    }
}

/** On the Plan page: a low in the last few hours shows the guide in short, tap for the full screen. */
@Composable
fun AfterLowCard(onOpen: () -> Unit) {
    val c = LocalContext.current
    var r by remember { mutableStateOf<Rebound?>(null) }
    LaunchedEffect(Unit) { r = runCatching { Rebound.of(Api(c).rebound()) }.getOrNull() }
    r?.takeIf { it.hasLow }?.let { ReboundCard(it, Modifier.padding(bottom = 12.dp), compact = true, onOpen = onOpen) }
}
