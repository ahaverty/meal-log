package studio.alans.meallog

/**
 * How long each Meal Log notification lives (Alan, 9 Dec 2026: "I seem to have to swipe them a lot"). Every note
 * clears itself when what it is about happens (bolus seen, meal logged, plan opened or replaced) and otherwise ends
 * at the time here. An urgent one still unanswered (a bolus not seen, a glucose check that is still true) is never
 * cleared early: it keeps nagging as before. The table is in README.md. Pure (tests).
 */
object NotifLife {
    private const val MIN = 60_000L
    enum class Kind { Bolus, Check, Step, MealLog, Missed, PlanReady, Logged, Sheet }

    /** How long after its time each kind lasts; null = until it is answered (it nags, then turns into Missed). */
    fun life(k: Kind): Long? = when (k) {
        Kind.Bolus -> null
        Kind.Check -> 30 * MIN
        Kind.Step -> 45 * MIN
        Kind.MealLog -> 120 * MIN
        Kind.Missed -> 120 * MIN
        Kind.PlanReady -> 60 * MIN
        Kind.Logged -> 60 * MIN
        Kind.Sheet -> 120 * MIN
    }

    fun kind(r: Reminder): Kind = when {
        r.bolus -> Kind.Bolus
        r.check != null || r.closeIf.isNotBlank() -> Kind.Check   // a glucose check, or a low recheck that ends once rising
        r.meal != 0L -> Kind.MealLog
        else -> Kind.Step
    }

    /** Past its end: close it (and take its note away) instead of ringing or leaving it up. */
    fun expired(k: Kind, at: Long, now: Long): Boolean = life(k)?.let { now >= at + it } ?: false

    /** What is left of its life from [now], for setTimeoutAfter (at least a minute so it still shows). */
    fun left(k: Kind, at: Long, now: Long): Long? = life(k)?.let { (at + it - now).coerceAtLeast(MIN) }

    /** After a reboot or update: a closed reminder's note stays only if it is a missed note still in its 2 h. */
    fun keepAfterRestore(state: String, closedAt: Long, now: Long): Boolean =
        state == Reminder.MISSED && now - closedAt < life(Kind.Missed)!!
}
