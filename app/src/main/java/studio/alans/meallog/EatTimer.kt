package studio.alans.meallog

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.util.Log
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/**
 * Eat timer (Alan, 9 Dec 2026): porridge bolused at 5.7, eat in 10 min, and he was 4.3 before the oats
 * came through. After a pre-bolus (bolus now, eat in N min) one silent ongoing note counts down to the
 * eat time, so the food goes in on time and he never forgets he bolused. Quiet by design:
 * - prep cue at eat time minus the house meal's prep minutes: one buzz (reaches the watch), and the
 *   kitchen Voice PE says it if he is home and in the kitchen (the server decides). Out: nothing.
 * - eat time: the note quietly turns into "Eat now".
 * - before eating, glucose under 6.5 and falling: "Eat now" with one buzz, once.
 * - 5 min late: one buzz. 15 min late: one alert with sound (a bolus with no food is a real low).
 * - a Meal Log plan's bolus (Alan, 10 Dec 2026: porridge eaten as planned, still told "not eaten, take fast
 *   carbs"): he follows his plans, so it counts as eaten at the plan's eat time. No late buzz, no alert;
 *   the silent note says so with Not eating it, and goes 15 min after eat time. One safety check (pre-bolus
 *   from 5.0 allowed, 10 Dec 2026): 15 min after the bolus (5 min past eat time at the earliest), if a fresh
 *   reading is not up since the bolus and is falling or below it, one quiet buzz: eat now or a few grams.
 * - ends on Eating now (Ate at HH:MM past eat time), Not eating it, food logged near eat time, a hypo treatment, glucose up 1.5+ since
 *   the bolus after eat time, or 60 min after the bolus. Everything clears itself. Never insulin units.
 * - one note per bolus (id 4200): the 15 min alert is that note turning loud, not a second note.
 */
data class EatTimer(
    val bolusAt: Long, val eatAt: Long, val meal: String, val carbs: Int, val source: String,
    val prepMin: Int = 0, val prepDone: Boolean = false, val eatShown: Boolean = false,
    val dropDone: Boolean = false, val over5: Boolean = false, val over15: Boolean = false,
    /** The last glucose read (for "+5 min" and the drop check). */
    val gMmol: Double = 0.0, val gFalling: Boolean = false, val gAt: Long = 0,
    /** The first glucose read after the bolus (for "rising well, so he ate"). */
    val g0: Double = 0.0,
    /** A plan's 15 min check has been made (planned timers only). */
    val checked: Boolean = false,
) {
    /** From a Meal Log plan: counted as eaten at its eat time. */
    val planned: Boolean get() = source == "plan"
    val prepAt: Long get() = if (prepMin > 0) eatAt - prepMin * EatClock.MIN else 0L
    val endAt: Long get() = bolusAt + EatClock.END_MS

    fun json(): JSONObject = JSONObject().put("bolus_at", bolusAt).put("eat_at", eatAt).put("meal", meal)
        .put("carbs", carbs).put("source", source).put("prep_min", prepMin).put("prep_done", prepDone)
        .put("eat_shown", eatShown).put("drop_done", dropDone).put("over5", over5).put("over15", over15)
        .put("g_mmol", gMmol).put("g_falling", gFalling).put("g_at", gAt).put("g0", g0).put("checked", checked)

    companion object {
        fun of(j: JSONObject) = EatTimer(j.getLong("bolus_at"), j.getLong("eat_at"), j.optString("meal", "Meal"),
            j.optInt("carbs"), j.optString("source"), j.optInt("prep_min"), j.optBoolean("prep_done"),
            j.optBoolean("eat_shown"), j.optBoolean("drop_done"), j.optBoolean("over5"), j.optBoolean("over15"),
            j.optDouble("g_mmol", 0.0), j.optBoolean("g_falling"), j.optLong("g_at"), j.optDouble("g0", 0.0),
            j.optBoolean("checked"))
    }
}

enum class EatCue { PREP, EAT_NOW, DROP, OVER5, OVER15, CHECK, EATEN, END }

/** The timer's rules, no Android in here (EatClockTest). */
object EatClock {
    const val MIN = 60_000L
    const val END_MS = 60 * MIN
    const val LOW = 6.5
    const val POLL_MS = 5 * MIN
    /** A plan's bolus: the note goes this long after eat time (counted as eaten). */
    const val PLAN_EATEN_MS = 15 * MIN
    /** Up this much since the bolus, after eat time: he ate. */
    const val ATE_RISE = 1.5
    private const val G_FRESH_MS = 12 * MIN
    /** A plan's pre-bolus: check this long after the bolus (and 5 min past eat time at the earliest). */
    const val CHECK_AFTER_MS = 15 * MIN
    /** Up this much since the bolus: food is going in, no check buzz. */
    const val CHECK_RISE = 0.3

    fun checkAt(t: EatTimer) = maxOf(t.bolusAt + CHECK_AFTER_MS, t.eatAt + 5 * MIN)

    /** A plan's 15 min check: a fresh reading not up since the bolus and falling or under it. No reading: no buzz. */
    fun notEatingYet(t: EatTimer, now: Long) = t.gAt > 0 && now - t.gAt <= G_FRESH_MS && t.g0 > 0 &&
        t.gMmol - t.g0 < CHECK_RISE && (t.gFalling || t.gMmol < t.g0)

    /** A timer for a bolus [leadMin] before eating; none when he eats at the first bite (lead 0) or it's already eat time. */
    fun start(bolusAt: Long, leadMin: Int, meal: String, carbs: Int, source: String, prepMin: Int, now: Long): EatTimer? {
        if (leadMin <= 0) return null
        val t = EatTimer(bolusAt, bolusAt + leadMin * MIN, meal, carbs, source, prepMin.coerceAtLeast(0))
        if (t.eatAt <= now) return null
        return t.copy(prepDone = t.prepMin <= 0 || t.prepAt <= now)
    }

    /** The prep minutes came back from the server after the start. A cue already given stays given. */
    fun withPrep(t: EatTimer, prepMin: Int, now: Long): EatTimer {
        if (t.prepDone && t.prepMin > 0) return t
        val n = t.copy(prepMin = prepMin.coerceAtLeast(0))
        return n.copy(prepDone = n.prepMin <= 0 || n.prepAt <= now)
    }

    /** What the clock says now. A step a later one has overtaken (phone asleep) is passed silently. */
    fun tick(t: EatTimer, now: Long): Pair<EatTimer, List<EatCue>> {
        if (now >= t.endAt) return t to listOf(EatCue.END)
        var n = t
        val out = mutableListOf<EatCue>()
        if (n.planned && !n.checked && now >= checkAt(n)) {
            n = n.copy(checked = true)
            if (notEatingYet(n, now)) out += EatCue.CHECK
        }
        if (n.planned && now >= n.eatAt + PLAN_EATEN_MS) return n to out + EatCue.EATEN
        if (!n.prepDone && n.prepMin > 0 && now >= n.prepAt) {
            n = n.copy(prepDone = true)
            if (now < n.eatAt) out += EatCue.PREP
        }
        if (!n.eatShown && now >= n.eatAt) { n = n.copy(eatShown = true); out += EatCue.EAT_NOW }
        if (!n.over5 && now >= n.eatAt + 5 * MIN) {
            n = n.copy(over5 = true)
            if (now < n.eatAt + 15 * MIN && !n.planned) out += EatCue.OVER5
        }
        if (!n.over15 && now >= n.eatAt + 15 * MIN) { n = n.copy(over15 = true); out += EatCue.OVER15 }
        return n to out
    }

    /**
     * Live glucose. Before eat time, under 6.5 and falling: eat now (once); the late alerts count from now.
     * After eat time, up [ATE_RISE]+ on the first read and not falling: he ate, the timer ends quietly.
     */
    fun glucose(t: EatTimer, mmol: Double, falling: Boolean, now: Long): Pair<EatTimer, EatCue?> {
        val n = t.copy(gMmol = mmol, gFalling = falling, gAt = now, g0 = if (t.g0 > 0) t.g0 else mmol)
        if (now >= n.eatAt && !falling && mmol - n.g0 >= ATE_RISE) return n to EatCue.EATEN
        if (n.dropDone || n.eatShown || now >= n.eatAt || !(mmol < LOW && falling)) return n to null
        return n.copy(dropDone = true, eatShown = true, prepDone = true, eatAt = now) to EatCue.DROP
    }

    /** "+5 min" only while glucose is 6.5 or above and not falling (a fresh reading). */
    fun canExtend(t: EatTimer, now: Long) = !t.dropDone && !t.over15 && t.gAt > 0 && now - t.gAt <= G_FRESH_MS &&
        t.gMmol >= LOW && !t.gFalling && maxOf(t.eatAt, now) + 5 * MIN < t.endAt

    fun extend(t: EatTimer, now: Long): EatTimer =
        if (!canExtend(t, now)) t
        else t.copy(eatAt = maxOf(t.eatAt, now) + 5 * MIN, eatShown = false, over5 = false, over15 = false)

    /** Food logged: it ends the timer once eating is near (the sheet log straight after the bolus doesn't count). */
    fun ateBy(t: EatTimer, now: Long) = now >= t.eatAt - maxOf(t.prepMin, 3) * MIN

    fun nextWake(t: EatTimer, now: Long): Long {
        val c = mutableListOf(t.endAt, now + POLL_MS)
        if (!t.prepDone && t.prepMin > 0) c += t.prepAt
        if (!t.eatShown) c += t.eatAt
        if (!t.over5) c += t.eatAt + 5 * MIN
        if (!t.over15) c += t.eatAt + 15 * MIN
        if (t.planned && !t.checked) c += checkAt(t)
        return c.filter { it > now }.minOrNull() ?: (now + MIN)
    }

    /** The prep line, phone and kitchen. */
    fun prepLine(meal: String) =
        if (Regex("porridge|oats", RegexOption.IGNORE_CASE).containsMatchIn(meal)) "Porridge in the microwave now"
        else "$meal: time to start it"

    /** Out of home (the server says so): no prep cue at all. Unknown (no answer): the phone cue still goes. */
    fun prepOnPhone(home: Boolean?) = home != false

    data class View(val title: String, val text: String, val countTo: Long, val countDown: Boolean, val plus5: Boolean)

    fun view(t: EatTimer, now: Long, hhmm: (Long) -> String): View {
        val plus = canExtend(t, now)
        val bol = "Bolused at ${hhmm(t.bolusAt)}"
        return when {
            t.over15 && !t.planned -> View("$bol, not eaten", "Eat or take fast carbs.", t.eatAt, false, plus)
            t.planned && now >= t.eatAt + 5 * MIN -> View("${t.meal}: counted as eaten",
                "$bol, eat at ${hhmm(t.eatAt)}. Ate at another time or not eating it? Tap below.", t.eatAt, false, false)
            t.eatShown -> View("${t.meal}: eat now",
                if (t.dropDone) "Glucose %.1f and falling. $bol.".format(t.gMmol) else "$bol.", t.eatAt, false, plus)
            else -> View("${t.meal}: eat at ${hhmm(t.eatAt)}",
                "$bol." + (if (!t.prepDone && t.prepMin > 0) " Start it at ${hhmm(t.prepAt)}." else ""), t.eatAt, true, plus)
        }
    }
}

/** The timer on the phone: state in prefs, exact alarms, the notes. */
object EatTimers {
    private const val TAG = "EatTimer"
    private const val KEY = "eat_timer"
    const val ACT_TICK = "studio.alans.meallog.EAT_TICK"
    const val ACT_LOOKUP = "studio.alans.meallog.EAT_LOOKUP"
    const val ACT_EATING = "studio.alans.meallog.EAT_EATING"
    const val ACT_PLUS5 = "studio.alans.meallog.EAT_PLUS5"
    const val ACT_NOT_EATING = "studio.alans.meallog.EAT_NOT_EATING"
    private const val CH_ON = "eat_timer"
    private const val CH_BUZZ = "eat_timer_buzz"
    private const val CH_LOUD = "eat_timer_loud"
    private const val ID_ON = 4200
    private const val ID_BUZZ = 4201
    private const val ID_WARN = 4202

    fun current(c: Context): EatTimer? = Prefs(c).p.getString(KEY, null)
        ?.let { runCatching { EatTimer.of(JSONObject(it)) }.getOrNull() }

    private fun save(c: Context, t: EatTimer) = Prefs(c).p.edit().putString(KEY, t.json().toString()).apply()

    /**
     * A meal bolus (FX Watcher). The plan made in Meal Log says how long to wait; without one, the server
     * says whether a pre-bolus nudge (HA breakfast, dinner) led to it. Either way the server adds the prep minutes.
     */
    fun onBolus(c: Context, at: Long, carbs: Double) {
        val now = System.currentTimeMillis()
        if (current(c)?.bolusAt == at || now - at > 20 * EatClock.MIN) return
        val p = Prefs(c)
        val plan = runCatching { Plan.of(JSONObject(p.planJson)) }.getOrNull().takeIf { p.planJson.isNotBlank() }
        var meal = ""
        if (plan != null) {
            val b = plan.bolusInMin ?: 0
            val due = plan.at(b)
            val lead = (plan.eatInMin ?: 0) - b   // bolus now, eat in 10 = 10; "at the first bite" = 0, no timer
            if ((plan.eatInMin ?: 0) > 0 && at >= p.planAt - 5 * EatClock.MIN && kotlin.math.abs(at - due) <= 45 * EatClock.MIN) {
                meal = plan.summary
                EatClock.start(at, lead, short(plan.summary), carbs.toInt(), "plan", 0, now)?.let { begin(c, it) }
            }
        }
        // the server: prep minutes for this meal, or the nudge behind a bolus with no plan
        runCatching {
            c.sendBroadcast(Intent(ACT_LOOKUP).setClass(c, EatTimerReceiver::class.java)
                .putExtra("at", at).putExtra("carbs", carbs).putExtra("meal", meal))
        }
    }

    private fun short(s: String): String {
        val t = s.split(Regex("[,.(;]")).first().trim().ifBlank { "Meal" }
        return (if (t.length > 32) t.take(31).trimEnd() + "…" else t).replaceFirstChar { it.uppercase() }
    }

    private fun begin(c: Context, t: EatTimer) {
        Log.i(TAG, "start ${t.source}: ${t.meal}, eat at ${Api.hhmm(t.eatAt)}, prep ${t.prepMin}")
        c.getSystemService(NotificationManager::class.java).apply { cancel(ID_BUZZ); cancel(ID_WARN) }
        save(c, t)
        post(c, t)
        schedule(c, EatClock.nextWake(t, System.currentTimeMillis()))
    }

    /** The server's answer to the lookup (in the receiver, off the main thread). */
    suspend fun lookup(c: Context, at: Long, carbs: Double, meal: String) {
        val j = runCatching { Api(c).eatTimer(at, meal) }.onFailure { Log.w(TAG, "lookup", it) }.getOrNull() ?: return
        val now = System.currentTimeMillis()
        val prep = j.optInt("prep_min", 0)
        val house = j.optString("meal").takeIf { it.isNotBlank() && it != "null" }
        val t = current(c)
        if (t != null && t.bolusAt == at) {
            var n = EatClock.withPrep(t, prep, now)
            if (house != null && t.source == "plan") n = n.copy(meal = short(house))
            save(c, n); post(c, n); schedule(c, EatClock.nextWake(n, now))
            return
        }
        val nudge = j.optJSONObject("nudge") ?: return
        val eat = Api.parseStamp(nudge.optString("eat_at")) ?: return
        val lead = ((eat - at) / EatClock.MIN).toInt()
        EatClock.start(at, lead, short(house ?: nudge.optString("meal", "Meal")), carbs.toInt(),
            nudge.optString("source", "nudge"), prep, now)?.let { begin(c, it) }
    }

    /** An alarm: read glucose, move the clock on, say what's due. */
    suspend fun tick(c: Context) {
        var t = current(c) ?: return
        val now = System.currentTimeMillis()
        val cues = mutableListOf<EatCue>()
        if (now < t.endAt) {
            val g = withTimeoutOrNull(20_000L) { runCatching { Api(c).glucose() }.getOrNull() }?.takeIf { it.ageMin <= 15 }
            if (g != null) EatClock.glucose(t, g.mmol, g.falling, now).let { (n, cue) -> t = n; cue?.let(cues::add) }
        }
        EatClock.tick(t, now).let { (n, more) -> t = n; cues += more }
        if (EatCue.END in cues) return end(c, "60 min after the bolus")
        if (EatCue.EATEN in cues) return end(c, if (t.planned && now >= t.eatAt + EatClock.PLAN_EATEN_MS) "plan eat time passed, counted as eaten" else "glucose rising, ate")
        save(c, t)
        for (cue in cues) when (cue) {
            EatCue.PREP -> {
                val line = EatClock.prepLine(t.meal)
                val r = runCatching { Api(c).eatCue(line, "prep") }.getOrNull()
                val home = r?.let { if (it.isNull("home")) null else it.optBoolean("home") }
                if (EatClock.prepOnPhone(home)) buzz(c, line, "Eat at ${Api.hhmm(t.eatAt)}.")
            }
            EatCue.DROP -> {
                buzz(c, "${t.meal}: eat now", "Glucose %.1f and falling.".format(t.gMmol))
                runCatching { Api(c).eatCue("Eat now, glucose is dropping", "drop") }
            }
            EatCue.OVER5 -> buzz(c, "${t.meal}: time to eat", "5 min past ${Api.hhmm(t.eatAt)}. Bolused at ${Api.hhmm(t.bolusAt)}.")
            EatCue.CHECK -> buzz(c, "${t.meal}: eat now", "Bolused at ${Api.hhmm(t.bolusAt)}, glucose %.1f and not rising yet. Eat now, or have a few grams to cover it.".format(t.gMmol))
            EatCue.OVER15, EatCue.EAT_NOW, EatCue.EATEN, EatCue.END -> Unit   // the note says it (15 min late: loudly)
        }
        post(c, t, alert = EatCue.OVER15 in cues)
        schedule(c, EatClock.nextWake(t, now))
    }

    fun answer(c: Context, action: String?) {
        val t = current(c) ?: return clearNotes(c)
        when (action) {
            ACT_EATING -> end(c, "eating")
            ACT_PLUS5 -> {
                val now = System.currentTimeMillis()
                val n = EatClock.extend(t, now)
                save(c, n); post(c, n); schedule(c, EatClock.nextWake(n, now))
                c.getSystemService(NotificationManager::class.java).cancel(ID_BUZZ)
            }
            ACT_NOT_EATING -> {
                end(c, "not eating")
                warn(c, t)
            }
        }
    }

    /** Food logged in Meal Log: done if it's eating time (the log right after the bolus doesn't count). */
    fun foodLogged(c: Context) {
        val t = current(c) ?: return
        if (EatClock.ateBy(t, System.currentTimeMillis())) end(c, "food logged")
    }

    /** A hypo treatment (Meal Log or CamAPS): carbs went in, the timer has done its job. */
    fun treated(c: Context) { if (current(c) != null) end(c, "hypo treated") }

    fun end(c: Context, why: String) {
        Log.i(TAG, "end: $why")
        Prefs(c).p.edit().remove(KEY).apply()
        c.getSystemService(AlarmManager::class.java).cancel(pi(c, ACT_TICK, 1))
        clearNotes(c)
    }

    private fun clearNotes(c: Context) {
        c.getSystemService(NotificationManager::class.java).apply { cancel(ID_ON); cancel(ID_BUZZ) }
    }

    /** Boot or app update: carry on (or clear an old one). A buzz from before is not posted twice. */
    fun restore(c: Context) {
        val t = current(c) ?: return
        c.getSystemService(NotificationManager::class.java).cancel(ID_BUZZ)
        if (System.currentTimeMillis() >= t.endAt) end(c, "expired") else schedule(c, System.currentTimeMillis() + 2000)
    }

    private fun schedule(c: Context, at: Long) {
        val am = c.getSystemService(AlarmManager::class.java)
        runCatching { am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi(c, ACT_TICK, 1)) }
            .onFailure { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi(c, ACT_TICK, 1)) }
    }

    private fun pi(c: Context, action: String, code: Int): PendingIntent = PendingIntent.getBroadcast(c, 4200 + code,
        Intent(action).setClass(c, EatTimerReceiver::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    /** Taps open Meal Log (the plan page; the treat page from the "not eating it" note). */
    private fun open(c: Context, page: String): PendingIntent = PendingIntent.getActivity(c, ("eat-" + page).hashCode(),
        Intent(Intent.ACTION_VIEW, Uri.parse("meallog://$page"), c, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    /**
     * The one ongoing note for this bolus: silent with the live countdown, then the time it was posted (a
     * chronometer past eat time counted up, "15:37", and looked like a clock). 15 min late with no plan
     * ([alert]): the same note turns loud once, never a second note.
     */
    private fun post(c: Context, t: EatTimer, alert: Boolean = false) {
        val nm = nm(c)
        val now = System.currentTimeMillis()
        val v = EatClock.view(t, now) { Api.hhmm(it) }
        val late = t.over15 && !t.planned
        if (alert) nm.apply { cancel(ID_BUZZ); cancel(ID_ON) }   // an update never sounds (only alert once)
        val b = NotificationCompat.Builder(c, if (late) CH_LOUD else CH_ON)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(v.title).setContentText(v.text)
            .setOngoing(true).setOnlyAlertOnce(!alert).setSilent(!late)
            .setPriority(if (late) NotificationCompat.PRIORITY_MAX else NotificationCompat.PRIORITY_LOW)
            .setCategory(if (late) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_STOPWATCH)
            .setContentIntent(open(c, "plan"))
        if (v.countDown) b.setWhen(v.countTo).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
        else b.setWhen(now).setShowWhen(true)
        b.setTimeoutAfter(((if (t.planned) t.eatAt + EatClock.PLAN_EATEN_MS else t.endAt) - now).coerceAtLeast(60_000L))
        // past eat time he has often eaten already (Alan, 10 Dec 2026: "Eating now" was wrong 20 min on):
        // one tap for the eat time, or the Log page for the bolus at another time (logging it ends the timer)
        if (now >= t.eatAt) b.addAction(0, "Ate at ${Api.hhmm(t.eatAt)}", pi(c, ACT_EATING, 2))
            .addAction(0, "Other time", open(c, "log"))
        else {
            b.addAction(0, "Eating now", pi(c, ACT_EATING, 2))
            if (v.plus5) b.addAction(0, "+5 min", pi(c, ACT_PLUS5, 3))
        }
        b.addAction(0, "Not eating it", pi(c, ACT_NOT_EATING, 4))
        nm.notify(ID_ON, b.build())
    }

    /** One vibration, no sound: a normal alerting note, so Garmin passes it to the watch. */
    private fun buzz(c: Context, title: String, text: String) {
        nm(c).notify(ID_BUZZ, NotificationCompat.Builder(c, CH_BUZZ)
            .setSmallIcon(R.drawable.ic_stat).setContentTitle(title).setContentText(text)
            .setContentIntent(open(c, "plan")).setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH).setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setTimeoutAfter(15 * EatClock.MIN)
            .build())
    }

    /** "Not eating it": the bolus is in, so say so plainly. Clears itself after the hour. */
    private fun warn(c: Context, t: EatTimer) {
        val text = "The bolus is in for ${t.carbs} g. Eat it or have fast carbs."
        nm(c).notify(ID_WARN, NotificationCompat.Builder(c, CH_ON)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Not eating it? Bolus is in")
            .setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open(c, "hypo")).setAutoCancel(true).setSilent(true)
            .setTimeoutAfter((t.endAt - System.currentTimeMillis()).coerceAtLeast(30 * EatClock.MIN))
            .build())
    }

    private fun nm(c: Context): NotificationManager = c.getSystemService(NotificationManager::class.java).also { nm ->
        if (nm.getNotificationChannel(CH_ON) == null) nm.createNotificationChannel(
            NotificationChannel(CH_ON, "Eat timer", NotificationManager.IMPORTANCE_LOW).apply {
                setSound(null, null); enableVibration(false); setShowBadge(false)
                description = "The countdown to eating after a pre-bolus. Silent."
            })
        if (nm.getNotificationChannel(CH_BUZZ) == null) nm.createNotificationChannel(
            NotificationChannel(CH_BUZZ, "Eat timer: buzz", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null); enableVibration(true)
                description = "Prep now, eat now (glucose dropping), 5 min late. One vibration, no sound; reaches the watch."
            })
        if (nm.getNotificationChannel(CH_LOUD) == null) nm.createNotificationChannel(
            NotificationChannel(CH_LOUD, "Eat timer: not eaten", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM), AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                enableVibration(true); setBypassDnd(true)
                description = "15 min past eat time with no food: once, with sound."
            })
    }
}

class EatTimerReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        when (i.action) {
            EatTimers.ACT_TICK, EatTimers.ACT_LOOKUP -> {
                val pending = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        if (i.action == EatTimers.ACT_TICK) EatTimers.tick(c)
                        else EatTimers.lookup(c, i.getLongExtra("at", 0), i.getDoubleExtra("carbs", 0.0), i.getStringExtra("meal").orEmpty())
                    } catch (e: Exception) {
                        Log.w("EatTimer", "receiver", e)
                    } finally {
                        pending.finish()
                    }
                }
            }
            else -> EatTimers.answer(c, i.action)
        }
    }
}
