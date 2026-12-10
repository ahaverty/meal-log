package studio.alans.meallog

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * The plan card's timeline and next-step line (Alan, 9 Dec 2026: he kept opening the page to see how long until
 * the bolus, and "Tap glucose no, falling" was hard to read). Presentation only: every time here comes from the plan
 * and its reminders, nothing is decided. Pure (tests).
 */
object PlanTimeline {
    enum class Kind { Plan, Eat, Bolus, Slow, Check }
    data class Mark(val kind: Kind, val at: Long)

    /** Plan time, eating, the bolus (and slow meal) and the check times, in time order. */
    fun marks(madeAt: Long, eatAt: Long, bolusAt: Long?, slowAt: Long?, checks: List<Long>): List<Mark> =
        (listOf(Mark(Kind.Plan, madeAt), Mark(Kind.Eat, eatAt)) + listOfNotNull(bolusAt?.let { Mark(Kind.Bolus, it) },
            slowAt?.let { Mark(Kind.Slow, it) }) + checks.map { Mark(Kind.Check, it) }).sortedBy { it.at }

    /** Where [at] sits on the track from the first mark to the last, 0..1. */
    fun fraction(at: Long, marks: List<Mark>): Float {
        val a = marks.minOfOrNull { it.at } ?: return 0f
        val b = marks.maxOfOrNull { it.at } ?: return 0f
        if (b <= a) return 1f
        return ((at - a).toFloat() / (b - a)).coerceIn(0f, 1f)
    }

    data class Next(val text: String, val done: Boolean = false, val now: Boolean = false)

    private fun hhmm(ms: Long) = SimpleDateFormat("HH:mm", Locale.US).format(Date(ms))

    fun inWords(min: Long): String = when {
        min < 60 -> "$min min"
        min % 60 == 0L -> "${min / 60} h"
        else -> "${min / 60} h ${min % 60} min"
    }

    /**
     * When the bolus is due. A "now" bolus (in_min 0 or less) arms a 10 min "did you bolus?" check, and that
     * check's time is not the bolus time (10 Dec 2026: an eating-out course said "Bolus in 9 min" for a bolus
     * that was due now). Later boluses follow their reminder, which moves with +10/+20.
     */
    fun bolusAt(bolusInMin: Int?, planned: Long?, reminderAt: Long?): Long? =
        if (bolusInMin != null && bolusInMin <= 0) planned else reminderAt ?: planned

    /** Timing words that only repeat when ("now", "15:21", "at 15:21"): the headline already says it. */
    fun sameAsHeadline(timing: String?): Boolean = timing == null ||
        timing.trim().lowercase().let { it == "now" || it == "bolus now" || Regex("""(at )?\d{1,2}:\d{2}""").matches(it) }

    /** "Bolus in 12 min (20:06)", then "Bolus now", then "Bolused 20:07". Null when the plan has no bolus. */
    fun next(now: Long, bolusAt: Long?, bolusedAt: Long?): Next? = when {
        bolusedAt != null -> Next("Bolused ${hhmm(bolusedAt)}", done = true)
        bolusAt == null -> null
        bolusAt - now >= 60_000L -> Next("Bolus in ${inWords((bolusAt - now + 59_999L) / 60_000L)} (${hhmm(bolusAt)})")
        else -> Next("Bolus now", now = true)
    }

    /** The bell line, only while a bolus reminder is armed: its real time, after any +10/+20. */
    fun reassure(ringAt: Long?, now: Long = 0L): String? = when {
        ringAt == null -> null
        ringAt <= now -> "Your phone keeps ringing every ${Reminders.NAG_MIN} min until CamAPS shows the bolus."
        else -> "Your phone rings at ${hhmm(ringAt)} and every ${Reminders.NAG_MIN} min until CamAPS shows the bolus."
    }

    /** A bolus after the first bite (not a pre-bolus): "I've started eating" re-anchors it. */
    fun afterBite(eatAt: Long, bolusAt: Long?): Boolean = bolusAt != null && bolusAt > eatAt + 60_000L

    /** "I've started eating" at [now]: how far the eating time (and with it the bolus and later steps) moves. */
    fun startedShift(now: Long, eatAt: Long): Long = now - eatAt

    /** A step's "HH:MM" as the time nearest [ref] (a plan made at 23:50 for 00:10 is tomorrow). */
    fun clockNear(hhmm: String?, ref: Long): Long? {
        val m = Regex("""^(\d{1,2}):(\d{2})$""").find(hhmm?.trim() ?: return null) ?: return null
        val cal = Calendar.getInstance().apply {
            timeInMillis = ref
            set(Calendar.HOUR_OF_DAY, m.groupValues[1].toInt()); set(Calendar.MINUTE, m.groupValues[2].toInt())
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        val t = cal.timeInMillis
        val day = 24 * 3600_000L
        return listOf(t - day, t, t + day).minByOrNull { kotlin.math.abs(it - ref) }
    }

    /** The tap chip's words and its one-line explanation. */
    fun tapLabel(tap: Boolean) = if (tap) "Add glucose" else "Don't add glucose"
    fun tapWhy(tap: Boolean) = if (tap) "Tap glucose in the calculator, so it adds a correction on top of the carbs."
        else "The calculator doses only for the carbs, no correction on top."

    /** The bolus step's timing words without the tap part ("30 min after first bite · Tap glucose no, falling"). */
    fun timing(sub: String?): String? = sub?.split(" · ")?.map { it.trim() }
        ?.filterNot { it.startsWith("tap glucose", ignoreCase = true) }?.joinToString(" · ")?.ifBlank { null }

    /** The old tap words ("Tap glucose no, falling"), the Why line's fallback when the server sends no bolus_why. */
    fun tapSegment(sub: String?): String? = sub?.split(" · ")?.map { it.trim() }
        ?.firstOrNull { it.startsWith("tap glucose", true) && it.contains(",") }

    /** The tap decision as the step says it, when the server's own flag is missing. */
    fun tapFrom(sub: String?): Boolean? {
        val m = Regex("""tap glucose:?\s*(yes|no)""", RegexOption.IGNORE_CASE).find(sub ?: return null) ?: return null
        return m.groupValues[1].equals("yes", true)
    }
}

/**
 * The two slim lines at the top of the Plan page: Dexcom G7 and pump site life, read like a battery (full = fresh,
 * empties as time runs out). Pure (tests).
 */
object CareLines {
    enum class Level { Ok, Soon, Bad }
    data class Line(val kind: String, val label: String, val fill: Float, val level: Level)

    private const val H = 3600_000L
    const val SENSOR_SOON_H = 24
    const val SITE_SOON_H = 12

    /** "3d 4h", "5h", "40m". */
    fun span(ms: Long): String {
        val m = (ms.coerceAtLeast(0) + 59_999L) / 60_000L
        val d = m / (24 * 60); val h = (m % (24 * 60)) / 60
        return when {
            d > 0 -> if (h > 0) "${d}d ${h}h" else "${d}d"
            h > 0 -> "${h}h"
            else -> "${m}m"
        }
    }

    /** "change 09:00" today, "change Fri" another day. */
    fun changeWhen(at: Long, now: Long): String {
        val a = Calendar.getInstance().apply { timeInMillis = at }
        val n = Calendar.getInstance().apply { timeInMillis = now }
        val same = a.get(Calendar.YEAR) == n.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == n.get(Calendar.DAY_OF_YEAR)
        return "change " + SimpleDateFormat(if (same) "HH:mm" else "EEE", Locale.UK).format(Date(at))
    }

    /** G7: 10 days to [end], then 12 h grace to [graceEnd]. Null when unknown or long gone. */
    fun sensor(start: Long, end: Long, graceEnd: Long, now: Long): Line? {
        if (start <= 0 || end <= start || now < start || now >= graceEnd) return null
        if (now < end) {
            val left = end - now
            return Line("sensor", "Sensor: ${span(left)} left, ${changeWhen(end, now)}", left.toFloat() / (end - start),
                if (left <= SENSOR_SOON_H * H) Level.Soon else Level.Ok)
        }
        return Line("sensor", "Sensor: grace, ${span(graceEnd - now)} left", (graceEnd - now).toFloat() / (graceEnd - start), Level.Bad)
    }

    /**
     * The site from its last change to the planner's due time, "change" at the Health app's planned time [changeAt]
     * when known (else the due time), and the next spot in the rotation ("next C4"). Past due: "change now"; a day
     * past, the data is stale.
     */
    fun site(start: Long, end: Long, now: Long, changeAt: Long = 0L, next: String? = null): Line? {
        if (start <= 0 || end <= start || now < start || now - end > 24 * H) return null
        val nextPart = next?.takeIf { it.isNotBlank() }?.let { ", next $it" } ?: ""
        if (now >= end) return Line("site", "Site: change now$nextPart", 0f, Level.Bad)
        val left = end - now
        val at = changeAt.takeIf { it in (now + 1)..end } ?: end
        return Line("site", "Site: ${span(left)} left, ${changeWhen(at, now)}$nextPart", left.toFloat() / (end - start),
            if (left <= SITE_SOON_H * H) Level.Soon else Level.Ok)
    }
}
