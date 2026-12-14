package studio.alans.meallog

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * The plan timeline (Alan, 14 Dec 2026: "I'm still feeling very blind with my meal planner ... has it understood
 * things correctly? Has it got the right weight of food? ... show visually when certain foods kick in"). Collapsed by
 * default under the plan card: one lane per food the planner counted (weight, carbs, where the carbs per 100 g came
 * from), the insulin, the glucose forecast band and the readings so far. Everything comes from extras.visual, built
 * by the server in code (meal-sync timeline.py); this file only lays it out. Times are minutes from the first bite.
 */
object MealTimeline {
    data class Lane(val food: Boolean, val name: String, val weightG: Int?, val carbs: Int?, val per100: Double?,
                    val source: String, val gi: Int?, val start: Int?, val peak: Int?, val end: Int?,
                    val rate: List<Double>, val at: Int = 0, val slowCarbs: Int = 0) {
        val drawn get() = start != null && end != null
        /** "156 g sweet potato fries · 42 g" */
        val title: String get() = if (food) listOfNotNull(weightG?.let { "$it g" }, name).joinToString(" ") +
            (carbs?.let { " · $it g" } ?: "")
            else "Bolus ${carbs ?: 0} g" + (if (slowCarbs > 0) " + slow $slowCarbs g" else "")
        /** "27 g per 100 g, label · GI 66" */
        val sub: String get() = if (!food) "" else listOfNotNull(
            per100?.let { "${fmt(it)} g per 100 g" + (if (source != "estimate") ", $source" else "") }
                ?: source.takeIf { it != "estimate" } ?: "estimate",
            gi?.let { "GI $it" }).joinToString(" · ")
    }
    data class Known(val pumpThrough: String?, val activeU: Double?, val activeAt: String?, val activeUsed: Boolean) {
        /** The small note on the insulin lane (14 Dec 2026: "active insulin 0.0" with the pump data 1.5 h behind). */
        val note: String? get() = when {
            activeUsed && activeU != null && activeAt != null -> "on board ${fmt(activeU)} U (CamAPS $activeAt)"
            pumpThrough != null -> "insulin known up to $pumpThrough"
            else -> null
        }
    }
    data class View(val grid0: Int, val step: Int, val eatAtMs: Long?, val lanes: List<Lane>,
                    val fcT: List<Int>, val p15: List<Double>, val p50: List<Double>, val p85: List<Double>,
                    val line: Double, val past: List<Pair<Int, Double>>, val peak: Double?, val why: List<String>,
                    val known: Known) {
        val foods get() = lanes.filter { it.food && it.drawn }
        val counted get() = lanes.filter { it.food && !it.drawn }
        val insulin get() = lanes.firstOrNull { !it.food }
        val hasForecast get() = fcT.size >= 2
    }

    private fun JSONObject.intOrNull(k: String) = if (has(k) && !isNull(k)) optInt(k) else null
    private fun JSONObject.dblOrNull(k: String) = if (has(k) && !isNull(k)) optDouble(k).takeIf { !it.isNaN() } else null
    private fun dbls(a: org.json.JSONArray?) = (0 until (a?.length() ?: 0)).map { a!!.optDouble(it) }
    private fun ints(a: org.json.JSONArray?) = (0 until (a?.length() ?: 0)).map { a!!.optInt(it) }

    fun parseIso(s: String?): Long? = s?.takeIf { it.length >= 16 }?.let {
        runCatching { SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US).parse(it.take(16))?.time }.getOrNull()
    }

    /** extras.visual -> View, or null when there is nothing to draw. Pure (tests). */
    fun of(v: JSONObject?): View? {
        if (v == null) return null
        val lanes = v.optJSONArray("lanes").objects().map { l ->
            val food = l.optString("kind") != "insulin"
            Lane(food, l.optString("name"), l.intOrNull("weight_g"), l.intOrNull("carbs"), l.dblOrNull("per100"),
                l.optString("source", "estimate"), l.intOrNull("gi"), l.intOrNull("start"), l.intOrNull("peak"),
                l.intOrNull("end"), dbls(l.optJSONArray("rate")), l.optInt("at", 0), l.optInt("slow_carbs", 0))
        }.filter { it.name.isNotBlank() }
        val f = v.optJSONObject("forecast")
        val fcT = ints(f?.optJSONArray("t"))
        val p15 = dbls(f?.optJSONArray("p15")); val p50 = dbls(f?.optJSONArray("p50")); val p85 = dbls(f?.optJSONArray("p85"))
        val ok = fcT.size == p15.size && fcT.size == p50.size && fcT.size == p85.size
        val pa = v.optJSONArray("past")
        val past = (0 until (pa?.length() ?: 0)).mapNotNull { i ->
            pa!!.optJSONArray(i)?.let { if (it.length() >= 2) it.optInt(0) to it.optDouble(1) else null }
        }
        val k = v.optJSONObject("insulin_known") ?: JSONObject()
        val g = v.optJSONObject("grid") ?: JSONObject()
        val why = v.optJSONArray("why").let { a -> (0 until (a?.length() ?: 0)).map { a!!.optString(it) }.filter { it.isNotBlank() } }
        val view = View(g.optInt("from", -30), g.optInt("step", 5), parseIso(v.optString("eat_at")), lanes,
            if (ok) fcT else emptyList(), if (ok) p15 else emptyList(), if (ok) p50 else emptyList(), if (ok) p85 else emptyList(),
            f?.optDouble("line", 10.0) ?: 10.0, past, v.dblOrNull("peak"), why,
            Known(k.optString("pump_through").takeIf { it.isNotBlank() && it != "null" }, k.dblOrNull("active_u"),
                k.optString("active_at").takeIf { it.isNotBlank() && it != "null" }, k.optBoolean("active_used")))
        return view.takeIf { it.lanes.isNotEmpty() || it.hasForecast }
    }

    /** What the composer gets when he taps a food: his correction, to finish and send. */
    fun fixText(l: Lane): String = if (l.weightG != null) "${l.name}: actually " else "${l.name}: it's "

    /** p15/p50/p85 at minute [m] (linear between grid points), or null outside the forecast. Pure. */
    fun forecastAt(v: View, m: Int): Triple<Double, Double, Double>? {
        val t = v.fcT
        if (t.size < 2 || m < t.first() || m > t.last()) return null
        val i = t.indexOfLast { it <= m }.coerceIn(0, t.size - 2)
        val f = ((m - t[i]).toDouble() / (t[i + 1] - t[i])).coerceIn(0.0, 1.0)
        fun l(a: List<Double>) = a[i] + (a[i + 1] - a[i]) * f
        return Triple(l(v.p15), l(v.p50), l(v.p85))
    }

    /** The reading nearest minute [m] within 4 min, or null. Pure. */
    fun pastAt(v: View, m: Int, shift: Int): Double? =
        v.past.map { (it.first - shift) to it.second }.minByOrNull { kotlin.math.abs(it.first - m) }
            ?.takeIf { kotlin.math.abs(it.first - m) <= 4 }?.second
}

/** Prefs key for the open/closed state (remembered across plans). */
private const val OPEN_KEY = "timeline_open"

/**
 * The collapsed Timeline section. [biteMs] is when the first bite is (the plan's eat time after any move, or when he
 * tapped "I've started eating"); [bolusGap] the plan's bolus minutes after it (a coach option can move it);
 * [onFix] puts a correction in the composer.
 */
@Composable
fun TimelineCard(v: MealTimeline.View, biteMs: Long, bolusGap: Int?, onFix: (String) -> Unit) {
    val c = LocalContext.current
    val prefs = remember { Prefs(c) }
    var open by remember { mutableStateOf(prefs.p.getBoolean(OPEN_KEY, false)) }
    val cs = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(20.dp), color = cs.surfaceContainerLow, border = BorderStroke(1.dp, cs.outlineVariant),
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp).animateContentSize()) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = if (open) 14.dp else 10.dp)) {
            Row(Modifier.fillMaxWidth().clickable { open = !open; prefs.p.edit().putBoolean(OPEN_KEY, open).apply() }
                .padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Timeline", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text("  food, insulin, glucose", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                    modifier = Modifier.weight(1f))
                Icon(if (open) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    if (open) "Hide the timeline" else "Show the timeline", tint = cs.onSurfaceVariant)
            }
            if (open) TimelineBody(v, biteMs, bolusGap, onFix)
        }
    }
}

private fun hhmm(ms: Long) = SimpleDateFormat("HH:mm", Locale.US).format(java.util.Date(ms))

@Composable
private fun TimelineBody(v: MealTimeline.View, biteMs: Long, bolusGap: Int?, onFix: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val food = cs.tertiary
    val ins = cs.primary
    val ink = cs.onSurfaceVariant
    val nowMin = ((System.currentTimeMillis() - biteMs) / 60_000L).toInt()
    // the readings were taken against the plan's eat time; a moved meal moves them relative to the bite
    val pastShift = v.eatAtMs?.let { ((biteMs - it) / 60_000L).toInt() } ?: 0
    val insShift = (bolusGap ?: v.insulin?.at ?: 0) - (v.insulin?.at ?: 0)
    val xMin = min(-30, nowMin - 45).coerceAtLeast(-120)
    val xMax = 240
    var touch by remember(v) { mutableStateOf<Int?>(null) }
    val scale = Scale(xMin, xMax)

    // readout: what the finger is on
    val at = touch
    val readout = at?.let { m ->
        val bits = mutableListOf(hhmm(biteMs + m * 60_000L))
        MealTimeline.pastAt(v, m, pastShift)?.let { bits += "%.1f".format(it) }
            ?: MealTimeline.forecastAt(v, m)?.let { (lo, mid, hi) -> bits += "likely %.1f (%.1f to %.1f)".format(mid, lo, hi) }
        v.foods.filter { m in it.start!!..it.end!! }.takeIf { it.isNotEmpty() }?.let { fs -> bits += fs.joinToString(", ") { it.name } + " going in" }
        v.insulin?.takeIf { m in (it.start!! + insShift)..(it.end!! + insShift) }?.let { bits += "insulin working" }
        bits.joinToString("  ·  ")
    }
    Text(readout ?: "Touch to read a time", style = MaterialTheme.typography.bodySmall,
        color = if (readout != null) cs.onSurface else ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(top = 4.dp, bottom = 2.dp))

    Column(Modifier.fillMaxWidth()
        .pointerInput(v) { detectTapGestures(onPress = { o -> touch = scale.minAt(o.x, size.width.toFloat(), density); tryAwaitRelease(); touch = null }) }
        .pointerInput(v) { detectDragGestures(onDragEnd = { touch = null }, onDragCancel = { touch = null }) { ch, _ -> touch = scale.minAt(ch.position.x, size.width.toFloat(), density) } }) {
        v.foods.forEach { l ->
            LaneRow(l, food, scale, 0, nowMin, touch, note = null, onClick = { onFix(MealTimeline.fixText(l)) })
        }
        v.insulin?.let { l -> LaneRow(l, ins, scale, insShift, nowMin, touch, note = v.known.note, onClick = null) }
        if (v.hasForecast || v.past.isNotEmpty()) ForecastChart(v, scale, biteMs, nowMin, pastShift, touch)
    }
    if (v.counted.isNotEmpty()) {
        Text("Also counted: " + v.counted.joinToString(", ") { it.name + (it.carbs?.let { g -> " $g g" } ?: "") },
            style = MaterialTheme.typography.bodySmall, color = ink, modifier = Modifier.padding(top = 6.dp)
                .clickable { onFix(v.counted.first().name + ": it's ") })
    }
    if (v.why.isNotEmpty()) {
        Spacer(Modifier.height(8.dp))
        Text("Why the bolus is then", style = MaterialTheme.typography.labelMedium, color = ink)
        v.why.forEach { w ->
            Row(Modifier.padding(top = 2.dp)) {
                Text("•", style = MaterialTheme.typography.bodySmall, color = ink, modifier = Modifier.width(12.dp))
                Text(w, style = MaterialTheme.typography.bodySmall, color = cs.onSurface)
            }
        }
    }
}

/** Minutes -> x for every row (shared so the rows line up). */
private class Scale(val xMin: Int, val xMax: Int) {
    fun left(density: Float) = 6f * density
    fun x(m: Int, width: Float, density: Float): Float {
        val l = left(density)
        return l + (m - xMin).toFloat() / (xMax - xMin) * (width - l - 4f * density)
    }
    fun minAt(px: Float, width: Float, density: Float): Int {
        val l = left(density)
        val f = ((px - l) / (width - l - 4f * density)).coerceIn(0f, 1f)
        return (xMin + f * (xMax - xMin)).toInt()
    }
}

private fun DrawScope.cursor(scale: Scale, touch: Int?, nowMin: Int, ink: Color) {
    val dash = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx()))
    if (nowMin in scale.xMin..scale.xMax) {
        val x = scale.x(nowMin, size.width, density)
        drawLine(ink.copy(alpha = 0.5f), Offset(x, 0f), Offset(x, size.height), 1.dp.toPx(), pathEffect = dash)
    }
    val x0 = scale.x(0, size.width, density)
    drawLine(ink.copy(alpha = 0.35f), Offset(x0, 0f), Offset(x0, size.height), 1.dp.toPx())
    touch?.let { val x = scale.x(it, size.width, density); drawLine(ink, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx()) }
}

@Composable
private fun LaneRow(l: MealTimeline.Lane, color: Color, scale: Scale, shift: Int, nowMin: Int, touch: Int?, note: String?,
                    onClick: (() -> Unit)?) {
    val cs = MaterialTheme.colorScheme
    val ink = cs.onSurfaceVariant
    Column(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(top = 6.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(l.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            val sub = listOfNotNull(l.sub.ifBlank { null }, note).joinToString(" · ")
            if (sub.isNotBlank()) Text("  $sub", style = MaterialTheme.typography.labelSmall, color = ink, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
        }
        Canvas(Modifier.fillMaxWidth().height(16.dp).padding(top = 3.dp)
            .semantics { contentDescription = "${l.title}: from ${l.start} to ${l.end} min after the first bite, strongest at ${l.peak}" }) {
            cursor(scale, touch, nowMin, ink)
            val s = (l.start ?: return@Canvas) + shift
            val e = (l.end ?: return@Canvas) + shift
            val h = size.height
            val x0 = scale.x(s.coerceAtLeast(scale.xMin), size.width, density)
            val x1 = scale.x(e.coerceAtMost(scale.xMax), size.width, density)
            // soft bar, its strength following the rate; a darker mark at the peak
            drawRoundRect(color.copy(alpha = 0.22f), Offset(x0, h * 0.2f), Size(max(x1 - x0, 2f), h * 0.6f), CornerRadius(h * 0.3f))
            if (l.rate.isNotEmpty()) {
                val path = Path()
                var started = false
                l.rate.forEachIndexed { i, r ->
                    val m = -30 + i * 5 + shift
                    if (m < s || m > e) return@forEachIndexed
                    val x = scale.x(m, size.width, density)
                    val y = h * 0.8f - (h * 0.6f * r.toFloat())
                    if (!started) { path.moveTo(x, h * 0.8f); started = true }
                    path.lineTo(x, y)
                }
                if (started) { path.lineTo(x1, h * 0.8f); path.close(); drawPath(path, color.copy(alpha = 0.35f)) }
            }
            l.peak?.let { p ->
                val x = scale.x(p + shift, size.width, density)
                drawCircle(color, radius = h * 0.32f, center = Offset(x, h * 0.5f))
            }
        }
    }
}

@Composable
private fun ForecastChart(v: MealTimeline.View, scale: Scale, biteMs: Long, nowMin: Int, pastShift: Int, touch: Int?) {
    val cs = MaterialTheme.colorScheme
    val band = cs.secondary
    val ink = cs.onSurfaceVariant
    val measurer = rememberTextMeasurer()
    val label = TextStyle(fontSize = 10.sp, color = ink)
    val vals = v.p85 + v.p15 + v.past.map { it.second }
    val yLo = min(3.5, (vals.minOrNull() ?: 4.0) - 0.3)
    val yHi = max(11.0, (vals.maxOrNull() ?: 10.0) + 0.3)
    Canvas(Modifier.fillMaxWidth().height(150.dp).padding(top = 10.dp)
        .semantics { contentDescription = "Glucose forecast" + (v.peak?.let { ", likely peak about $it" } ?: "") }) {
        val bottom = size.height - 16.dp.toPx()
        fun y(g: Double) = (bottom - (g - yLo) / (yHi - yLo) * bottom).toFloat()
        fun x(m: Int) = scale.x(m, size.width, density)
        val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
        // 10 (and 3.9) dashed, labelled at the right
        listOf(v.line, 3.9).forEach { g ->
            drawLine(cs.outlineVariant, Offset(x(scale.xMin), y(g)), Offset(size.width, y(g)), 1.dp.toPx(), pathEffect = dash)
            val t = measurer.measure(if (g == 3.9) "3.9" else fmt(g), label)
            drawText(t, topLeft = Offset(size.width - t.size.width, y(g) - t.size.height - 1.dp.toPx()))
        }
        // clock times along the bottom, every 30 min on the half hour
        drawLine(cs.outlineVariant, Offset(x(scale.xMin), bottom), Offset(size.width, bottom), 1.dp.toPx())
        val cal = java.util.Calendar.getInstance().apply { timeInMillis = biteMs + scale.xMin * 60_000L }
        val firstHalf = (30 - cal.get(java.util.Calendar.MINUTE) % 30) % 30
        var m = scale.xMin + firstHalf
        while (m <= scale.xMax) {
            val t = measurer.measure(hhmm(biteMs + m * 60_000L), label)
            val tx = (x(m) - t.size.width / 2).coerceIn(0f, size.width - t.size.width)
            drawLine(cs.outlineVariant, Offset(x(m), bottom), Offset(x(m), bottom + 3.dp.toPx()), 1.dp.toPx())
            if (m + 30 <= scale.xMax || x(m) + t.size.width / 2 < size.width) drawText(t, topLeft = Offset(tx, bottom + 3.dp.toPx()))
            m += 60
        }
        // the band (15 to 85 in 100) and the likely line
        if (v.hasForecast) {
            val pts = v.fcT.indices.filter { v.fcT[it] in scale.xMin..scale.xMax && v.fcT[it] >= nowMin - 5 }
            if (pts.size >= 2) {
                val area = Path().apply {
                    moveTo(x(v.fcT[pts.first()]), y(v.p85[pts.first()]))
                    pts.drop(1).forEach { lineTo(x(v.fcT[it]), y(v.p85[it])) }
                    pts.reversed().forEach { lineTo(x(v.fcT[it]), y(v.p15[it])) }
                    close()
                }
                drawPath(area, band.copy(alpha = 0.18f))
                val mid = Path().apply { moveTo(x(v.fcT[pts.first()]), y(v.p50[pts.first()])); pts.drop(1).forEach { lineTo(x(v.fcT[it]), y(v.p50[it])) } }
                drawPath(mid, band.copy(alpha = 0.8f), style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 3.dp.toPx()))))
            }
        }
        // the readings so far, solid
        val past = v.past.map { (it.first - pastShift) to it.second }.filter { it.first in scale.xMin..scale.xMax }
        if (past.size >= 2) {
            val p = Path().apply { moveTo(x(past.first().first), y(past.first().second)); past.drop(1).forEach { lineTo(x(it.first), y(it.second)) } }
            drawPath(p, cs.onSurface, style = Stroke(2.5f.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawCircle(cs.onSurface, 3.5f.dp.toPx(), Offset(x(past.last().first), y(past.last().second)))
        }
        // first bite and now
        val x0 = x(0)
        drawLine(ink.copy(alpha = 0.35f), Offset(x0, 0f), Offset(x0, bottom), 1.dp.toPx())
        val bt = measurer.measure("first bite", label)
        drawText(bt, topLeft = Offset((x0 + 3.dp.toPx()).coerceAtMost(size.width - bt.size.width), 0f))
        if (nowMin in scale.xMin..scale.xMax && kotlin.math.abs(nowMin) > 3) {
            val xn = x(nowMin)
            drawLine(ink.copy(alpha = 0.6f), Offset(xn, 0f), Offset(xn, bottom), 1.dp.toPx(), pathEffect = dash)
            val t = measurer.measure("now", label)
            drawText(t, topLeft = Offset((xn - t.size.width - 3.dp.toPx()).coerceAtLeast(0f), 0f))
        }
        touch?.let { drawLine(ink, Offset(x(it), 0f), Offset(x(it), bottom), 1.dp.toPx()) }
    }
}
