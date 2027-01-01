package studio.alans.meallog

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The drinks night, live on the Drinks tab (11 Dec 2026). The same rules as the server's drinks.model()
 * (meal-sync drinks.py, which the Heading home steps use); keep the two in step:
 * - each drink's carbs go in at the first sip, in full until 40 g of alcohol so far, then half; spirits 0 g.
 * - alcohol clears at about 8 g an hour; "clear at" is when none is left.
 * - Ease-off from the first of: 40 g reached, a no-carb drink (under 6 g) past 24 g, or heading home;
 *   until the clear time (at most 12 h after the last drink). 24 g or less: none.
 * Pure (tests in NightModelTest).
 */
object NightModel {
    const val RATE_G_H = 8.0
    const val HALF_FROM_G = 40.0
    const val LIGHT_MAX_G = 24.0
    const val LOW_CARB_G = 6.0
    const val PINT_G = 19.0
    const val UNIT_G = 8.0
    private const val HOUR = 3600_000L

    data class Row(val label: String, val at: Long, val carbs: Double, val enterG: Int, val half: Boolean, val soft: Boolean)

    data class Night(val alcoholG: Double, val onBoardG: Double, val clearAt: Long?, val rows: List<Row>,
                     val easeStart: Long?, val easeEnd: Long?, val halfNow: Boolean, val light: Boolean) {
        val units: Double get() = (alcoholG / UNIT_G * 10).roundToInt() / 10.0
    }

    fun of(had: List<Had>, now: Long): Night {
        var cum = 0.0; var amt = 0.0; var last: Long? = null; var start: Long? = null
        val rows = mutableListOf<Row>()
        for (h in had.sortedBy { it.at }) {
            val d = h.drink
            val carbs = d.carbs * h.count
            if (d.soft) { rows += Row(d.label, h.at, carbs, carbs.roundToInt(), false, true); continue }
            val g = if (d.alcoholG > 0) d.alcoholG * h.count else PINT_G * h.count
            val half = cum >= HALF_FROM_G && carbs >= 1
            rows += Row(d.label, h.at, carbs, if (half) (carbs / 2).roundToInt() else carbs.roundToInt(), half, false)
            last?.let { amt = max(0.0, amt - RATE_G_H * (h.at - it) / HOUR.toDouble()) }
            amt += g; cum += g; last = h.at
            if (start == null && (cum >= HALF_FROM_G || (d.carbs < LOW_CARB_G && cum > LIGHT_MAX_G))) start = h.at
        }
        val l = last ?: return Night(0.0, 0.0, null, rows, null, null, false, true)
        val clear = l + (amt / RATE_G_H * HOUR).toLong()
        val onBoard = max(0.0, amt - RATE_G_H * max(0L, now - l) / HOUR.toDouble())
        val light = cum <= LIGHT_MAX_G
        return Night(cum, onBoard, clear, rows, if (light) null else start, if (light) null else min(clear, l + 12 * HOUR),
            cum >= HALF_FROM_G, light)
    }

    /** What to enter for a drink logged now, given the night so far (before it). */
    fun enterFor(d: Drink, had: List<Had>, now: Long): Int {
        if (d.soft) return d.carbs.roundToInt()
        val before = of(had, now).alcoholG
        return if (before >= HALF_FROM_G && d.carbs >= 1) (d.carbs / 2).roundToInt() else d.carbs.roundToInt()
    }

    /**
     * What to do in CamAPS for the drink just added (11 Dec 2026, "auto help in CamAPS"): the grams for the
     * bolus calculator, and Ease-off when this is the drink that starts it. Empty = nothing to do, CamAPS
     * stays shut. A catch-up tap (several at once) only enters this drink's grams: the earlier ones are drunk.
     */
    fun camapsFor(before: List<Had>, added: Had, now: Long): List<CamapsStep> {
        val out = mutableListOf<CamapsStep>()
        val enter = enterFor(added.drink, before, now)
        val half = !added.drink.soft && enter < added.drink.carbs.roundToInt()
        if (enter >= 1) out += CamapsStep(CamapsStep.Kind.Bolus, "Bolus", "$enter g", null,
            added.drink.label + if (half) " · half its carbs" else "")
        val was = of(before, now)
        val after = of(before + added, now)
        if (was.easeStart == null && after.easeStart != null && after.easeEnd != null)
            out += easeStep(after.easeEnd, now)
        return out
    }

    /** Ease-off from now to [end], at most 6 h (the most FX Watcher will set); "until HH:MM" so FX Watcher runs it. */
    fun easeStep(end: Long, now: Long): CamapsStep =
        CamapsStep(CamapsStep.Kind.Mode, "Ease-off", "until ${Api.hhmm(minOf(end, now + EASE_MAX_MS))}", null,
            if (end > now + EASE_MAX_MS) "6 h for now, the rest at Heading home" else null)

    const val EASE_MAX_MS = 6 * 3600_000L

    /**
     * Into CamAPS for him, the way meals go (11 Dec 2026, "we do this for meals already"): FX Watcher's
     * "Run in CamAPS?" screen, one tap on Run, then it sets Ease-off and types the grams, stopping on the bolus
     * calculator for Next and Deliver. No FX Watcher: CamAPS opens with the numbers on top instead.
     */
    fun run(c: android.content.Context, title: String, steps: List<CamapsStep>, key: String) {
        if (steps.isEmpty()) return
        val cal = java.util.Calendar.getInstance()
        val r = FxRunPlan.build(CamapsView(null, null, steps, null),
            cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE), key, FxRunPlan.laterSupported(c))
        if (r.hasSteps && FxRunPlan.open(c, r) == null) return
        Camaps.openSteps(c, title, steps)
    }

    /** The Drinks tab in a pub: a few words, no sentences. First = the big line. */
    fun short(n: Night, now: Long): List<String> {
        val out = mutableListOf<String>()
        n.rows.lastOrNull()?.let { r -> out += if (r.enterG <= 0) "${r.label}: nothing to enter" else "${r.label}: ${r.enterG} g" + if (r.half) " (half)" else "" }
        when {
            n.alcoholG <= 0 -> {}
            n.light -> out += "No Ease-off needed"
            n.easeStart != null && n.easeEnd != null -> out += "Ease-off till ${Api.hhmm(n.easeEnd)}"
            else -> out += "Ease-off at 3rd pint or 1st whiskey"
        }
        if (n.halfNow) out += "Beer: half carbs now"
        if (n.alcoholG > 0 && n.clearAt != null && n.clearAt > now) out += "${n.units} units · clear ${Api.hhmm(n.clearAt)}"
        return out
    }

    /** The card's lines, most important first. */
    fun lines(n: Night, now: Long): List<String> {
        val out = mutableListOf<String>()
        n.rows.lastOrNull()?.let { r ->
            out += when {
                r.enterG <= 0 -> "${r.label}: nothing to enter in CamAPS."
                r.half -> "${r.label}: enter ${r.enterG} g in the bolus calculator, half its carbs (the alcohol is holding you down now)."
                else -> "${r.label}: enter ${r.enterG} g in the bolus calculator at the first sip."
            }
        }
        val hm = { t: Long -> Api.hhmm(t) }
        when {
            n.alcoholG <= 0 -> {}
            n.light -> out += "Light so far: no Ease-off needed."
            n.easeStart != null && n.easeEnd != null ->
                out += "Ease-off on from ${hm(n.easeStart)} until about ${hm(n.easeEnd)}, when the alcohol should be cleared."
            else -> out += "Ease-off starts at about 40 g of alcohol (your 3rd pint) or your first whiskey, whichever comes first."
        }
        if (n.halfNow && n.rows.lastOrNull()?.half != true) out += "From here, beer goes in at half its carbs. Whiskey is 0 g."
        if (n.alcoholG > 0 && n.clearAt != null && n.clearAt > now)
            out += "About ${n.units} units tonight, about ${n.onBoardG.roundToInt()} g still in you, clear about ${hm(n.clearAt)}."
        return out
    }
}
