package studio.alans.meallog

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject

/** One chart marker: what went in at [at] ("meal" 30 g, "hypo" 15 g, "carbs", "correction"). Never insulin units. */
data class LowMark(val at: Long, val kind: String, val label: String)

/**
 * GET /app/hypo/view, ready to draw (9 Dec 2026: "I don't see any arrows, I don't see any graph"). Pure (tests).
 * Times are moments (ms); the server's Irish stamps are parsed with [Api.parseStamp].
 */
data class LowView(
    val mmol: Double?, val at: Long?, val ageMin: Int?, val arrow: String?, val delta5: Double?, val delta15: Double?,
    val readings: List<Pair<Long, Double>>, val forecast: List<Pair<Long, Double>>, val marks: List<LowMark>,
    val verdict: String?, val state: String?, val takeG: Int?, val lastMeal: String?, val mode: String?,
    val from: Long, val to: Long, val recheckAt: Long?,
    /** The shared glance status (the watch's word and colour) and the last 48 h of lows with their tier. */
    val glance: Glance? = null, val lows: List<LowEpisode> = emptyList(),
) {
    /** The word beside the number: the shared glance label, else the band word. */
    fun word(): String? = glance?.label ?: mmol?.let { BAND_WORDS[band(it)] }

    /** The colour band for the number: the glance key, else the reading's band. */
    fun bandIndex(): Int? = glance?.band ?: mmol?.let { band(it) }

    val stale get() = (ageMin ?: 99) > STALE_MIN

    /** The CGM arrow, or one read off the last 15 min when the CGM sent none (Dexcom's rate bands). */
    fun arrowOrDerived(): String? = arrow?.takeIf { it in ANGLES } ?: glance?.arrow?.takeIf { it in ANGLES } ?: delta15?.let { d ->
        val perMin = d / 15.0
        when {
            perMin >= 0.167 -> "DoubleUp"; perMin >= 0.111 -> "SingleUp"; perMin >= 0.056 -> "FortyFiveUp"
            perMin <= -0.167 -> "DoubleDown"; perMin <= -0.111 -> "SingleDown"; perMin <= -0.056 -> "FortyFiveDown"
            else -> "Flat"
        }
    }

    /** The reading nearest [t] (within 4 min), else the forecast point nearest it (within 4 min). */
    fun nearest(t: Long): Pair<Long, Double>? {
        val win = 4 * 60_000L
        readings.minByOrNull { kotlin.math.abs(it.first - t) }?.takeIf { kotlin.math.abs(it.first - t) <= win }?.let { return it }
        return forecast.drop(1).minByOrNull { kotlin.math.abs(it.first - t) }?.takeIf { kotlin.math.abs(it.first - t) <= win }
    }

    fun isForecast(p: Pair<Long, Double>) = readings.none { it.first == p.first } && forecast.any { it == p }

    /** The y range: 2 to 12 always, higher if the data goes there (never past what a CGM reads). */
    fun yRange(): Pair<Double, Double> {
        val hi = (readings.map { it.second } + forecast.map { it.second }).maxOrNull() ?: 0.0
        return 2.0 to kotlin.math.min(22.5, kotlin.math.max(12.0, kotlin.math.ceil(hi + 0.5)))
    }

    companion object {
        const val STALE_MIN = 10
        /** Rotation in degrees from pointing right. */
        val ANGLES = mapOf("DoubleUp" to -90f, "SingleUp" to -90f, "FortyFiveUp" to -45f, "Flat" to 0f,
            "FortyFiveDown" to 45f, "SingleDown" to 90f, "DoubleDown" to 90f)

        private fun pairs(j: JSONObject, k: String): List<Pair<Long, Double>> {
            val a = j.optJSONArray(k) ?: return emptyList()
            return (0 until a.length()).mapNotNull { i ->
                val p = a.optJSONArray(i) ?: return@mapNotNull null
                val t = Api.parseStamp(p.optString(0)) ?: return@mapNotNull null
                p.optDouble(1).takeIf { !it.isNaN() }?.let { t to it }
            }
        }

        private fun JSONObject.s(k: String) = if (has(k) && !isNull(k)) optString(k).trim().ifBlank { null } else null
        private fun JSONObject.d(k: String) = if (has(k) && !isNull(k)) optDouble(k).takeIf { !it.isNaN() } else null

        fun of(j: JSONObject, now: Long = System.currentTimeMillis()): LowView {
            val g = j.optJSONObject("glucose") ?: JSONObject()
            val v = j.optJSONObject("verdict") ?: JSONObject()
            val ctx = j.optJSONObject("context") ?: JSONObject()
            val to = Api.parseStamp(j.s("to")) ?: now
            return LowView(
                g.d("mmol"), Api.parseStamp(g.s("at")), if (g.has("age_min")) g.optInt("age_min") else null,
                g.s("arrow"), g.d("delta5"), g.d("delta15"),
                pairs(j, "readings"), pairs(j, "forecast"),
                j.optJSONArray("markers").objects().mapNotNull { m ->
                    Api.parseStamp(m.optString("at"))?.let { LowMark(it, m.optString("kind"), m.optString("label")) } },
                v.s("line") ?: j.s("line"), v.s("state"), if (v.has("take_g") && !v.isNull("take_g")) v.optInt("take_g") else null,
                ctx.s("last_meal"), ctx.s("mode"),
                Api.parseStamp(j.s("from")) ?: (to - 3 * 3_600_000L), to, Api.parseStamp(j.s("recheck_at")),
                Glance.of(j.optJSONObject("glance")), j.optJSONArray("lows").objects().mapNotNull { LowEpisode.of(it) })
        }

        /** "-0.4 in 5 min" (a real minus sign, one decimal). */
        fun deltaText(d: Double?): String? = d?.let {
            val r = Math.round(it * 10) / 10.0
            (if (r > 0) "+" else if (r < 0) "−" else "±") + "%.1f".format(kotlin.math.abs(r)) + " in 5 min"
        }

        /** "just now", "2 min ago", "1 h 5 min ago". */
        fun ageText(min: Int?): String = when {
            min == null -> ""
            min < 1 -> "just now"
            min < 60 -> "$min min ago"
            else -> "${min / 60} h ${min % 60} min ago"
        }

        /** 0 under 3.9, 1 at 3.9-5, 2 at 5-10, 3 at 10-13.9, 4 over 13.9. */
        fun band(mmol: Double): Int = when {
            mmol < 3.9 -> 0; mmol < 5.0 -> 1; mmol <= 10.0 -> 2; mmol <= 13.9 -> 3; else -> 4
        }

        val BAND_WORDS = listOf("Low", "Low side", "In range", "High", "Very high")
    }
}

/** The walks page's glucose band colours, validated (dataviz validate_palette.js) in light and dark, 9 Dec 2026. */
object BandColors {
    private val light = listOf(Color(0xFFD0312D), Color(0xFFC48A00), Color(0xFF00866A), Color(0xFFD96A00), Color(0xFF9446D8))
    private val dark = listOf(Color(0xFFE8506E), Color(0xFFC29000), Color(0xFF1FA47F), Color(0xFFE47426), Color(0xFFA378F0))

    @Composable
    fun all(): List<Color> = if (isSystemInDarkTheme()) dark else light

    @Composable
    fun of(mmol: Double): Color = all()[LowView.band(mmol)]
}

/** The CGM arrow, drawn (one head, or two for the double arrows). */
@Composable
fun TrendArrow(arrow: String?, color: Color, modifier: Modifier = Modifier) {
    val angle = LowView.ANGLES[arrow] ?: return
    val double = arrow == "DoubleUp" || arrow == "DoubleDown"
    Canvas(modifier.semantics { contentDescription = "Trend $arrow" }) {
        fun one(dx: Float) = rotate(angle, pivot = center) {
            val w = 3.5.dp.toPx()
            val cy = center.y
            val l = size.width * 0.14f + dx
            val r = size.width * 0.86f + dx
            drawLine(color, Offset(l, cy), Offset(r - w, cy), w, StrokeCap.Round)
            val head = Path().apply {
                moveTo(r, cy); lineTo(r - size.width * 0.32f, cy - size.height * 0.26f)
                lineTo(r - size.width * 0.32f, cy + size.height * 0.26f); close()
            }
            drawPath(head, color)
        }
        if (double) {   // side by side across the direction of travel
            val off = size.width * 0.16f
            translateAcross(angle, off) { one(0f) }
            translateAcross(angle, -off) { one(0f) }
        } else one(0f)
    }
}

private fun DrawScope.translateAcross(angle: Float, by: Float, block: DrawScope.() -> Unit) {
    val rad = Math.toRadians(angle + 90.0)
    drawContext.transform.translate((kotlin.math.cos(rad) * by).toFloat(), (kotlin.math.sin(rad) * by).toFloat())
    block()
    drawContext.transform.translate(-(kotlin.math.cos(rad) * by).toFloat(), -(kotlin.math.sin(rad) * by).toFloat())
}

/**
 * Hero: the number coloured by the shared glance key (with its word beside it, "Low in ~20 min", never colour alone;
 * the band and band word when there is no glance), the arrow, the 5 min change, its age.
 */
@Composable
fun LowHero(v: LowView) {
    val cs = MaterialTheme.colorScheme
    val mmol = v.mmol ?: return
    val col = BandColors.all()[v.bandIndex() ?: LowView.band(mmol)]
    val word = v.word() ?: LowView.BAND_WORDS[LowView.band(mmol)]
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text("%.1f".format(mmol), fontSize = 64.sp, fontWeight = FontWeight.Medium, color = if (v.stale) cs.onSurfaceVariant else col,
            modifier = Modifier.semantics { contentDescription = "Glucose %.1f, %s".format(mmol, word) })
        Spacer(Modifier.width(6.dp))
        if (!v.stale) TrendArrow(v.arrowOrDerived(), col, Modifier.size(52.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(word, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                color = cs.onSurface)
            LowView.deltaText(v.delta5)?.let { Text(it, style = MaterialTheme.typography.bodyLarge, color = cs.onSurface) }
            Text(LowView.ageText(v.ageMin), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
        }
    }
    if (v.stale) Surface(shape = RoundedCornerShape(12.dp), color = cs.errorContainer, contentColor = cs.onErrorContainer,
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
        Text("No new reading for ${v.ageMin} min. Check the sensor, or a finger prick.",
            style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(10.dp))
    }
}

/**
 * The last 3 h and 30 min ahead. Dots coloured by band on a faint line, the target band 3.9-10 as a light wash and a
 * red-tinted zone under 3.9, what went in as marks on the time axis ("30 g"), and a dashed straight line ahead
 * labelled "if nothing changes". Touch or drag reads the exact value and time.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LowChart(v: LowView, modifier: Modifier = Modifier, height: Int = 230) {
    val cs = MaterialTheme.colorScheme
    val bands = BandColors.all()
    val surface = cs.surfaceContainerLow
    val ink = cs.onSurfaceVariant
    val grid = cs.outlineVariant
    val measurer = rememberTextMeasurer()
    val label = TextStyle(fontSize = 11.sp, color = ink)
    val markLabel = TextStyle(fontSize = 11.sp, color = cs.onSurface, fontWeight = FontWeight.SemiBold)
    var touch by remember(v) { mutableStateOf<Long?>(null) }
    val xMin = v.from
    val xMax = v.to + 30 * 60_000L
    val (yLo, yHi) = v.yRange()
    val markColor = mapOf("meal" to cs.primary, "carbs" to cs.primary, "hypo" to bands[0], "correction" to cs.tertiary)

    val readout = touch?.let { t ->
        val p = v.nearest(t)
        val mk = v.marks.filter { kotlin.math.abs(it.at - t) <= 6 * 60_000L }.minByOrNull { kotlin.math.abs(it.at - t) }
        listOfNotNull(
            p?.let { (if (v.isForecast(it)) "About %.1f at %s if nothing changes" else "%.1f at %s").format(it.second, Api.hhmm(it.first)) },
            mk?.let { m -> markName(m) + " at " + Api.hhmm(m.at) }).joinToString("  ·  ").ifBlank { null }
    }
    Column(modifier) {
        Text(readout ?: "Last 3 hours. Touch the chart for a value.", style = MaterialTheme.typography.bodySmall,
            color = if (readout != null) cs.onSurface else ink, fontWeight = if (readout != null) FontWeight.SemiBold else null)
        Canvas(Modifier.fillMaxWidth().height(height.dp).padding(top = 6.dp)
            .semantics { contentDescription = "Glucose for the last 3 hours" + (v.verdict?.let { ". $it" } ?: "") }
            .pointerInput(v) {
                val left = 30.dp.toPx()
                fun tAt(x: Float) = xMin + (((x - left) / (size.width - left)).coerceIn(0f, 1f) * (xMax - xMin)).toLong()
                detectTapGestures(onPress = { o -> touch = tAt(o.x); tryAwaitRelease(); touch = null })
            }
            .pointerInput(v) {
                val left = 30.dp.toPx()
                fun tAt(x: Float) = xMin + (((x - left) / (size.width - left)).coerceIn(0f, 1f) * (xMax - xMin)).toLong()
                detectDragGestures(onDragEnd = { touch = null }, onDragCancel = { touch = null }) { ch, _ -> touch = tAt(ch.position.x) }
            }) {
            val left = 30.dp.toPx()
            val markBand = 34.dp.toPx()          // the time axis lane: marks and their grams
            val bottom = size.height - 18.dp.toPx() - markBand
            val w = size.width - left
            fun x(t: Long) = left + (t - xMin).toFloat() / (xMax - xMin) * w
            fun y(m: Double) = (bottom - (m.coerceIn(yLo, yHi) - yLo) / (yHi - yLo) * bottom).toFloat()

            // zones: under 3.9 red-tinted, 3.9-10 the target wash
            drawRect(bands[0].copy(alpha = 0.10f), Offset(left, y(3.9)), androidx.compose.ui.geometry.Size(w, bottom - y(3.9)))
            drawRect(bands[2].copy(alpha = 0.08f), Offset(left, y(10.0)), androidx.compose.ui.geometry.Size(w, y(3.9) - y(10.0)))
            // hairline guides, solid
            listOf(3.9, 10.0).forEach { m ->
                drawLine(grid, Offset(left, y(m)), Offset(size.width, y(m)), 1.dp.toPx())
                val t = measurer.measure(if (m == 10.0) "10" else "3.9", label)
                drawText(t, topLeft = Offset(left - t.size.width - 5.dp.toPx(), y(m) - t.size.height / 2))
            }
            drawLine(grid, Offset(left, bottom), Offset(size.width, bottom), 1.dp.toPx())
            // hour ticks along the bottom, and "now"
            val hour = 3_600_000L
            val cal = java.util.Calendar.getInstance().apply { timeInMillis = xMin; set(java.util.Calendar.MINUTE, 0)
                set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0); add(java.util.Calendar.HOUR_OF_DAY, 1) }
            var tick = cal.timeInMillis
            val axisY = size.height - 16.dp.toPx()
            while (tick <= xMax) {
                if (kotlin.math.abs(tick - v.to) > 20 * 60_000L) {
                    val t = measurer.measure(Api.hhmm(tick), label)
                    drawLine(grid, Offset(x(tick), bottom), Offset(x(tick), bottom + 3.dp.toPx()), 1.dp.toPx())
                    drawText(t, topLeft = Offset((x(tick) - t.size.width / 2).coerceIn(left, size.width - t.size.width), axisY))
                }
                tick += hour
            }
            drawLine(ink.copy(alpha = 0.5f), Offset(x(v.to), 0f), Offset(x(v.to), bottom), 1.dp.toPx())
            measurer.measure("now", label).let { t ->
                drawText(t, topLeft = Offset((x(v.to) - t.size.width / 2).coerceIn(left, size.width - t.size.width), axisY))
            }

            // forecast: dashed, from the last reading, "if nothing changes"
            if (v.forecast.size >= 2) {
                val dash = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))
                val p = Path().apply { moveTo(x(v.forecast.first().first), y(v.forecast.first().second))
                    v.forecast.drop(1).forEach { lineTo(x(it.first), y(it.second)) } }
                drawPath(p, ink, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, pathEffect = dash))
                // the label sits in the free corner: above the start when it falls, below it when it rises
                val start = v.forecast.first()
                val falling = v.forecast.last().second < start.second
                val t = measurer.measure("if nothing\nchanges", label)
                val ty = (if (falling) y(start.second) - t.size.height - 8.dp.toPx() else y(start.second) + 8.dp.toPx())
                    .coerceIn(0f, bottom - t.size.height)
                drawText(t, topLeft = Offset(size.width - t.size.width, ty))
            }

            // readings: a faint line through them, dots coloured by band with a surface ring
            if (v.readings.size >= 2) {
                val p = Path().apply { moveTo(x(v.readings.first().first), y(v.readings.first().second))
                    v.readings.drop(1).forEach { lineTo(x(it.first), y(it.second)) } }
                drawPath(p, ink.copy(alpha = 0.35f), style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            v.readings.forEachIndexed { i, (t, m) ->
                val last = i == v.readings.lastIndex
                val r = if (last) 6.dp.toPx() else 3.dp.toPx()
                drawCircle(surface, r + (if (last) 2.dp.toPx() else 1.dp.toPx()), Offset(x(t), y(m)))
                drawCircle(bands[LowView.band(m)], r, Offset(x(t), y(m)))
            }

            // what went in, on the time axis: a shape per kind (never colour alone) and its grams above
            val laneY = bottom + 12.dp.toPx()
            var lastRight = -1f
            v.marks.filter { it.at in xMin..v.to }.forEach { m ->
                val cx = x(m.at)
                val col = markColor[m.kind] ?: ink
                drawLine(col.copy(alpha = 0.45f), Offset(cx, 0f), Offset(cx, bottom), 1.dp.toPx())
                drawMark(m.kind, col, surface, Offset(cx, laneY))
                val t = measurer.measure(m.label, markLabel)
                val tx = (cx - t.size.width / 2).coerceIn(left, size.width - t.size.width)
                if (tx > lastRight) {   // two marks close together: the second keeps its shape, its grams go to touch
                    drawText(t, topLeft = Offset(tx, laneY + 7.dp.toPx()))
                    lastRight = tx + t.size.width + 4.dp.toPx()
                }
            }

            // the touched moment
            touch?.let { t ->
                drawLine(cs.onSurface, Offset(x(t), 0f), Offset(x(t), bottom), 1.dp.toPx())
                v.nearest(t)?.let { p -> drawCircle(cs.onSurface, 5.dp.toPx(), Offset(x(p.first), y(p.second)), style = Stroke(2.dp.toPx())) }
            }
        }
        // legend: shapes and the dashed line, in text ink
        FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)) {
            val kinds = v.marks.map { it.kind }.distinct()
            kinds.forEach { k ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Canvas(Modifier.size(12.dp)) { drawMark(k, markColor[k] ?: ink, surface, center) }
                    Text(" " + markName(LowMark(0, k, "")).trim(), style = MaterialTheme.typography.labelMedium, color = ink)
                }
            }
            if (v.forecast.size >= 2) Row(verticalAlignment = Alignment.CenterVertically) {
                Canvas(Modifier.size(16.dp, 8.dp)) {
                    drawLine(ink, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 2.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())))
                }
                Text(" if nothing changes", style = MaterialTheme.typography.labelMedium, color = ink)
            }
        }
    }
}

private fun markName(m: LowMark): String = when (m.kind) {
    "meal" -> "Meal bolus ${m.label}"
    "hypo" -> "Hypo treatment ${m.label}"
    "carbs" -> "Carbs ${m.label}"
    "correction" -> "Correction"
    else -> m.label
}

/** meal = filled circle, carbs = open circle, hypo = triangle, correction = diamond. */
private fun DrawScope.drawMark(kind: String, col: Color, surface: Color, c: Offset) {
    val r = 5.dp.toPx()
    when (kind) {
        "meal" -> { drawCircle(surface, r + 2.dp.toPx(), c); drawCircle(col, r, c) }
        "carbs" -> { drawCircle(surface, r + 2.dp.toPx(), c); drawCircle(col, r - 1.dp.toPx(), c, style = Stroke(2.dp.toPx())) }
        "hypo" -> drawPath(Path().apply { moveTo(c.x, c.y - r - 1.dp.toPx()); lineTo(c.x + r + 1.dp.toPx(), c.y + r)
            lineTo(c.x - r - 1.dp.toPx(), c.y + r); close() }, col)
        else -> drawPath(Path().apply { moveTo(c.x, c.y - r); lineTo(c.x + r, c.y); lineTo(c.x, c.y + r); lineTo(c.x - r, c.y); close() }, col)
    }
}
