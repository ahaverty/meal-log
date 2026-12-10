package studio.alans.meallog

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * What the live bolus check says (meal-sync bolus_check.py, rules approved by Alan 9 Dec 2026), cached on the
 * phone so the alarm and the plan card show it at once. [local]: worked out here because the server didn't
 * answer in time.
 */
data class Verdict(
    val rule: Int, val verdict: String, val title: String, val line: String,
    val tap: Boolean? = null, val recheckMin: Int? = null, val actionUrl: String? = null, val actionLabel: String? = null,
    val replan: String? = null, val prepare: List<String> = emptyList(), val options: List<String> = emptyList(),
    val asOf: Long = 0, val mmol: Double? = null, val trend: String? = null, val local: Boolean = false,
) {
    /** Worth a colour of its own on the card: anything but "as planned". */
    val alert: Boolean get() = verdict !in setOf("as_planned", "done")

    fun json(): JSONObject = JSONObject().put("rule", rule).put("verdict", verdict).put("title", title).put("line", line)
        .put("tap", tap).put("recheck_min", recheckMin)
        .put("action", actionUrl?.let { JSONObject().put("url", it).put("label", actionLabel) })
        .put("replan", replan).put("prepare", JSONArray(prepare)).put("options", JSONArray(options))
        .put("as_of_ms", asOf).put("mmol", mmol).put("trend", trend).put("local", local)

    companion object {
        fun of(j: JSONObject, now: Long = System.currentTimeMillis()): Verdict {
            fun s(k: String) = if (j.has(k) && !j.isNull(k)) j.optString(k).trim().ifBlank { null } else null
            val a = j.optJSONObject("action")
            return Verdict(j.optInt("rule"), s("verdict") ?: "as_planned", s("title") ?: "Bolus", s("line").orEmpty(),
                if (j.has("tap") && !j.isNull("tap")) j.optBoolean("tap") else null,
                if (j.has("recheck_min") && !j.isNull("recheck_min")) j.optInt("recheck_min") else null,
                a?.optString("url")?.takeIf { it.startsWith("meallog://") }, a?.optString("label"),
                s("replan"), j.optJSONArray("prepare").strings(), j.optJSONArray("options").strings(),
                j.optLong("as_of_ms", now).takeIf { it > 0 } ?: now,
                if (j.has("mmol") && !j.isNull("mmol")) j.optDouble("mmol") else null, s("trend"), j.optBoolean("local"))
        }
    }
}

/** The same rules as the server, for when it can't be reached in time (cold alarm, no signal). Pure (tests). */
object BolusRules {
    const val STALE_MIN = 15
    const val LATE_MIN = 45
    const val PREPARE_LATE_MIN = 30
    const val WAIT_MIN = 10
    const val TREAT_MIN = 15
    private const val AT_LEAD_MIN = 2

    private fun g(m: Double) = String.format(Locale.US, "%.1f", m)

    /** The last 2 CGM changes both up (3 readings, each higher). Pure. */
    fun risingTwice(recent: List<Double>): Boolean = recent.takeLast(3).let { r -> r.size == 3 && r[0] < r[1] && r[1] < r[2] }

    /** sinceBite: minutes since the first bite of a bolus planned after it (null otherwise); recent: last readings, oldest first. */
    fun decide(mmol: Double?, ageMin: Int?, delta15: Double?, trend: String?, minToBolus: Double, seen: Boolean,
               waits: Int, now: Long, local: Boolean = true, sinceBite: Double? = null, recent: List<Double> = emptyList()): Verdict {
        val v = rule(mmol, ageMin, delta15, trend, minToBolus, seen, waits, sinceBite, recent)
            .copy(asOf = now, mmol = mmol, trend = trend, local = local)
        return v.copy(prepare = prepare(v.verdict, minToBolus))
    }

    fun prepare(verdict: String, minToBolus: Double): List<String> = when {
        verdict == "wait" || verdict == "ask" -> listOf("half", "quarter")
        verdict != "done" && verdict != "late" && minToBolus <= -PREPARE_LATE_MIN -> listOf("late")
        else -> emptyList()
    }

    /** Priority 7, 5, 6, 3, 4, 2, 2b, 1 (as meal-sync bolus_check.py). */
    private fun rule(mmol: Double?, ageMin: Int?, delta15: Double?, trend: String?, minToBolus: Double, seen: Boolean,
                     waits: Int, sinceBite: Double?, recent: List<Double>): Verdict {
        if (seen) return Verdict(0, "done", "Bolused", "CamAPS shows the bolus.")
        if (mmol == null || ageMin == null || ageMin >= STALE_MIN) return Verdict(7, "no_cgm", "No recent reading", "Check CamAPS before bolusing.")
        val at = minToBolus <= AT_LEAD_MIN
        val rising = trend == "rising"
        if (at && mmol < 4.5) return Verdict(5, "treat", "Don't bolus yet", "${g(mmol)}: treat 8 g first, bolus once you're rising.",
            recheckMin = TREAT_MIN, actionUrl = "meallog://hypo", actionLabel = "Treat a low")
        if (minToBolus <= -LATE_MIN) return Verdict(6, "late", "Bolus is late, new plan",
            "No bolus seen 45 min on, so the first numbers are out of date.", replan = "late")
        if (at && mmol > 10.0) return Verdict(3, "bolus_add", "Bolus now, add glucose",
            "${g(mmol)}: tap glucose so the calculator adds a correction.", tap = true)
        if (at && mmol < (if (trend == "falling") 5.5 else 5.0) && !rising) {   // 5.0 flat: a pre-bolus is fine (10 Dec 2026)
            return if (waits < 2) Verdict(4, "wait", "Wait 10 min", "${g(mmol)} and not rising yet: the food goes in first.", recheckMin = WAIT_MIN)
            else Verdict(4, "ask", "Did you eat it all?", "Still ${g(mmol)} and not rising after ${WAIT_MIN * waits} min.",
                options = listOf("All", "About half", "Less"))
        }
        if (!at && mmol > 9.0 && delta15 != null && delta15 / 15.0 >= 0.2) return Verdict(2, "early", "Bolus now",
            "${g(mmol)} and rising fast: don't wait for the planned time.")
        // 2b (Alan, 9 Dec 2026): after the first bite the wait ends once glucose rises twice in a row
        if (!at && sinceBite != null && sinceBite >= 10.0 && mmol >= 5.5 && risingTwice(recent))
            return Verdict(2, "early", "Bolus now", "You're rising, the food is in.")
        val what = if (trend != null) "${g(mmol)} $trend" else g(mmol)
        return Verdict(1, "as_planned", "Bolus as planned", if (at) "$what: go ahead as planned." else "$what: on track for the planned time.")
    }

    /** He said he ate it all: waiting and asking are over, bolus as planned. Pure. */
    fun afterAte(v: Verdict, ate: String?): Verdict =
        if (ate == "all" && (v.verdict == "wait" || v.verdict == "ask"))
            v.copy(rule = 1, verdict = "as_planned", title = "Bolus as planned", line = "You ate it all: go ahead as planned.",
                recheckMin = null, options = emptyList(), prepare = emptyList())
        else v

    /**
     * When the next background check runs: every 5 min (about each new CGM reading) from an hour before the bolus,
     * 2 min before it, then 30 min after (start the late re-plan) and 45 min after (switch to it). From the bolus
     * time on, the reminder's own rings carry it. Null when there is nothing left to check. Pure.
     */
    fun nextCheckAt(now: Long, bolusAt: Long): Long? {
        val m = 60_000L
        val times = (60 downTo 5 step 5).map { bolusAt - it * m } + listOf(bolusAt - 2 * m, bolusAt + 30 * m, bolusAt + 45 * m)
        return times.filter { it > now + 5_000L }.minOrNull()
    }
}

/**
 * The bolus check on the phone: state in prefs (the plan, its bolus time after any move, waits, the cached verdict,
 * the latest glucose, the drafts' server job ids), checks on exact alarms restored at boot, and the re-plans asked for
 * ahead. Nothing timed lives in memory, so a killed app, a reboot or an update loses nothing.
 */
object BolusCheck {
    private const val TAG = "BolusCheck"
    private const val KEY = "bolus_check"
    const val ACTION_CHECK = "studio.alans.meallog.BOLUS_CHECK"
    private const val SERVER_MS = 2500L

    /** The texts the drafts are planned from, as a reply to the plan. */
    fun draftText(kind: String, firstBite: Long): String = when (kind) {
        "half" -> "I only ate about half of it."
        "quarter" -> "I only ate about a quarter of it."
        else -> "I haven't bolused yet for this, first bite was at ${Api.hhmm(firstBite)}."
    }

    fun planKey(pl: Plan): String = pl.session ?: "m${pl.madeAt}"

    /** The bolus alarm opens the plan at its bolus step; opening it silences the ring (not done). */
    fun planUrl(id: Int): String = "meallog://plan?bolus=$id"

    /**
     * The alarm's own buttons, first one the main one: the "Did you eat it all?" answers, Treat a low, else Run in
     * CamAPS (ending on the bolus calculator) when FX Watcher can run it, else Open plan. Pure (tests).
     */
    fun actionsFor(id: Int, v: Verdict?, canRun: Boolean): List<Pair<String, String>> = when {
        v?.verdict == "ask" -> listOf("All" to "${planUrl(id)}&ate=all", "About half" to "${planUrl(id)}&ate=half",
            "Less" to "${planUrl(id)}&ate=quarter")
        v?.actionUrl != null -> listOf((v.actionLabel ?: "Open") to v.actionUrl)
        canRun -> listOf("Run in CamAPS" to "${planUrl(id)}&run=1")
        else -> listOf("Open plan" to planUrl(id))
    }

    fun alarmActions(c: Context, id: Int, v: Verdict?): List<Pair<String, String>> =
        actionsFor(id, v, canRun(c))

    /** FX Watcher is there and this plan has steps it can run. */
    fun canRun(c: Context): Boolean = runCatching {
        val pl = Plan.of(JSONObject(Prefs(c).planJson))
        c.packageManager.getLaunchIntentForPackage("studio.alans.fxwatcher") != null &&
            FxRunPlan.build(Camaps.view(pl), 0, "").hasSteps
    }.getOrDefault(false)

    fun state(c: Context): JSONObject? = Prefs(c).p.getString(KEY, null)?.let { runCatching { JSONObject(it) }.getOrNull() }
    private fun save(c: Context, j: JSONObject?) {
        Prefs(c).p.edit().apply { if (j == null) remove(KEY) else putString(KEY, j.toString()) }.apply()
        Reminders.version.value++
    }

    /** A plan's bolus reminder is armed (or moved): checks start counting towards [bolusAt]. */
    fun arm(c: Context, pl: Plan, bolusAt: Long) {
        val old = state(c)
        val same = old?.optLong("made_at") == pl.madeAt
        val j = (if (same) old!! else JSONObject().put("made_at", pl.madeAt).put("armed_at", System.currentTimeMillis()))
            .put("plan", planKey(pl)).put("bolus_at", bolusAt)
            // a bolus after the first bite: rule 2b counts from that bite (his tap, else the planned eating time)
            .put("bite_at", if (bolusAt > pl.eatAt + 60_000L) (if (pl.startedAt > 0) pl.startedAt else pl.eatAt) else 0L)
        if (same && old!!.optLong("bolus_at") != bolusAt) j.remove("verdict")   // moved: the old verdict was for the old time
        save(c, j)
        schedule(c)
        report(c, "armed")
    }

    /** Bolus seen, plan dropped or replaced: no more checks. */
    fun clear(c: Context, why: String) {
        if (state(c) == null) return
        report(c, why)
        unschedule(c)
        save(c, null)
    }

    fun forPlan(c: Context, pl: Plan): JSONObject? = state(c)?.takeIf { it.optLong("made_at") == pl.madeAt }

    fun cached(c: Context): Verdict? = state(c)?.optJSONObject("verdict")?.let { Verdict.of(it) }
        ?.let { BolusRules.afterAte(it, state(c)?.optString("ate")) }

    fun waits(c: Context): Int = state(c)?.optInt("waits") ?: 0
    fun bumpWait(c: Context) { state(c)?.let { save(c, it.put("waits", it.optInt("waits") + 1)) } }
    fun setAte(c: Context, ate: String) { state(c)?.let { save(c, it.put("ate", ate)) } }

    private fun seen(c: Context, j: JSONObject): Boolean = Prefs(c).lastBolusAt >= j.optLong("armed_at") - 60_000L

    /** Worked out here from the last glucose the phone has (none, or older than 15 min: "No recent reading"). */
    fun local(c: Context, now: Long = System.currentTimeMillis()): Verdict? {
        val j = state(c) ?: return null
        val g = j.optJSONObject("g")
        val at = g?.optLong("at") ?: 0L
        val age = if (at > 0) ((now - at) / 60_000L).toInt() else null
        val v = BolusRules.decide(g?.optDouble("mmol")?.takeIf { at > 0 }, age,
            g?.takeIf { it.has("delta15") && !it.isNull("delta15") }?.optDouble("delta15"),
            g?.optString("trend")?.takeIf { it.isNotBlank() }, (j.optLong("bolus_at") - now) / 60_000.0, seen(c, j),
            j.optInt("waits"), now, sinceBite = j.optLong("bite_at").takeIf { it > 0 }?.let { (now - it) / 60_000.0 },
            recent = g?.optJSONArray("recent")?.let { a -> (0 until a.length()).map { a.optDouble(it) } }.orEmpty())
        return BolusRules.afterAte(v, j.optString("ate"))
    }

    /** Asks the server (at most [ms]); falls back to [local]. Saves the verdict and starts any re-plans it asks for. */
    suspend fun refresh(c: Context, ms: Long = SERVER_MS): Verdict? {
        val j = state(c) ?: return null
        val now = System.currentTimeMillis()
        val v = runCatching {
            withTimeoutOrNull(ms + 500) { Api(c).bolusCheck(j.optLong("bolus_at"), seen(c, j), j.optInt("waits"), j.optString("plan"),
                j.optLong("bite_at").takeIf { it > 0 }, ms) }
        }.onFailure { Log.w(TAG, "server check", it) }.getOrNull()?.let { r ->
            // the reading behind it, for the next offline verdict
            Api.parseStamp(r.optString("glucose_at"))?.let { gAt ->
                if (r.has("mmol") && !r.isNull("mmol")) j.put("g", JSONObject().put("mmol", r.optDouble("mmol")).put("at", gAt)
                    .put("delta15", r.opt("delta15")).put("trend", r.optString("trend"))
                    .put("recent", org.json.JSONArray().apply { r.optJSONArray("recent").let { a ->
                        (0 until (a?.length() ?: 0)).forEach { i -> a!!.optJSONArray(i)?.optDouble(1)?.let(::put) } } }))
            }
            Verdict.of(r, now).copy(asOf = now)
        } ?: local(c, now) ?: return null
        val cur = state(c) ?: return null
        if (cur.optLong("made_at") != j.optLong("made_at")) return null   // a new plan came in meanwhile
        j.put("verdict", v.json())
        save(c, j)
        runCatching { prepare(c, v) }.onFailure { Log.w(TAG, "prepare", it) }
        return BolusRules.afterAte(v, j.optString("ate"))
    }

    /** Starts the re-plans the verdict asks for, once each: a server job id is kept, never asked for twice. */
    suspend fun prepare(c: Context, v: Verdict) {
        val want = v.prepare + listOfNotNull(v.replan)
        if (want.isEmpty()) return
        val pl = currentPlan(c) ?: return
        for (kind in want.distinct()) {
            val j = state(c) ?: return
            val drafts = j.optJSONObject("drafts") ?: JSONObject()
            if (drafts.has(kind)) continue
            val job = Api(c).draftPlan(draftText(kind, firstBite(pl)), pl.session, if (kind == "late") 0 else null)
            save(c, j.put("drafts", drafts.put(kind, job)))
            Log.i(TAG, "draft $kind started: $job")
        }
    }

    private fun firstBite(pl: Plan) = if (pl.startedAt > 0) pl.startedAt else pl.eatAt

    fun currentPlan(c: Context): Plan? = runCatching { Plan.of(JSONObject(Prefs(c).planJson)) }.getOrNull()
        ?.takeIf { it.madeAt == state(c)?.optLong("made_at") }

    /**
     * He picked a smaller portion, or the bolus is 45 min late: the ready draft replaces the plan and its reminders
     * (the Plan page shows it at once; still working, the usual bubble shows it coming). No draft: plan it now.
     */
    fun adopt(c: Context, kind: String) {
        val pl = currentPlan(c) ?: runCatching { Plan.of(JSONObject(Prefs(c).planJson)) }.getOrNull() ?: return
        val job = state(c)?.optJSONObject("drafts")?.optString(kind)?.takeIf { it.isNotBlank() }
        val text = draftText(kind, firstBite(pl))
        state(c)?.let { save(c, it.put("adopted", kind)) }
        if (job != null) PlanRun.adopt(c, job, text, pl) else PlanRun.start(c, text, null, pl, if (kind == "late") 0 else null)
    }

    /**
     * "Finished eating" on the plan card (rule 2b): check now; rising already, the bolus reminder comes forward to a
     * minute from now. Not yet, the card says it is watching and the 5 min checks ring as soon as he rises.
     */
    suspend fun finished(c: Context): Verdict? {
        val now = System.currentTimeMillis()
        state(c)?.let { save(c, it.put("finished_at", now)) }
        val v = refresh(c)
        if (v?.verdict == "early") Reminders.open(c).firstOrNull { it.bolus && it.at > now + 60_000L }
            ?.let { Reminders.moveTo(c, it.id, now + 60_000L) }
        schedule(c)
        return v
    }

    fun finishedAt(c: Context): Long = state(c)?.optLong("finished_at") ?: 0L

    /** The background check (an exact alarm): refresh, act on "bolus now" before time and the 45 min switch. */
    suspend fun onAlarm(c: Context) {
        val j = state(c) ?: return
        if (seen(c, j)) { clear(c, "done"); return }
        val v = refresh(c) ?: return
        val r = Reminders.open(c).firstOrNull { it.bolus }
        val now = System.currentTimeMillis()
        when {
            v.verdict == "early" && r != null && r.at > now -> Reminders.ringNow(c, r.id, v)
            v.verdict == "late" && state(c)?.has("adopted") != true -> {
                adopt(c, "late")
                PlanService.notifyDone(c, "Bolus is late, new plan", "No bolus seen 45 min on. Tap for the new plan.")
            }
        }
        schedule(c)
    }

    fun schedule(c: Context) {
        val j = state(c) ?: return unschedule(c)
        val at = BolusRules.nextCheckAt(System.currentTimeMillis(), j.optLong("bolus_at")) ?: return unschedule(c)
        val am = c.getSystemService(AlarmManager::class.java)
        runCatching {
            if (am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi(c))
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi(c))
        }.onFailure { Log.w(TAG, "schedule", it) }
    }

    private fun unschedule(c: Context) = c.getSystemService(AlarmManager::class.java).cancel(pi(c))

    fun restore(c: Context) {
        val j = state(c) ?: return
        if (seen(c, j) || System.currentTimeMillis() - j.optLong("bolus_at") > 3 * 3600_000L) { save(c, null); return }
        schedule(c)
    }

    private fun pi(c: Context): PendingIntent = PendingIntent.getBroadcast(c, 6100,
        Intent(c, BolusCheckReceiver::class.java).setAction(ACTION_CHECK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)


    /** The server's backstop: the app has this bolus in hand (best effort; a lost report only means one extra note). */
    fun report(c: Context, what: String) {
        val j = state(c) ?: return
        val app = c.applicationContext
        val plan = j.optString("plan"); val at = j.optLong("bolus_at")
        CoroutineScope(Dispatchers.IO).launch { runCatching { Api(app).bolusState(plan, at, what) } }
    }
}

class BolusCheckReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (i.action == BolusCheck.ACTION_CHECK) BolusCheck.onAlarm(c)
            } catch (e: Exception) {
                Log.w("BolusCheck", "alarm failed", e)
                runCatching { BolusCheck.schedule(c) }
            } finally {
                pending.finish()
            }
        }
    }
}
