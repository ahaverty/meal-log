package studio.alans.meallog

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

data class Food(val foodId: String, val name: String, val quantity: Double, val unit: String, val carbs: Double) {
    fun json(): JSONObject = JSONObject().put("food_id", foodId).put("name", name)
        .put("quantity", quantity).put("unit", unit).put("carbs", carbs)

    companion object {
        fun of(j: JSONObject) = Food(j.getString("food_id"), j.getString("name"), j.optDouble("quantity", 1.0),
            j.optString("unit", "serving"), j.optDouble("carbs", 0.0))
    }
}

data class Guess(val id: String, val label: String, val carbs: Int, val times: Int, val items: List<Food>)
data class Logged(val time: String, val name: String, val carbs: Double)
data class Guesses(val mealType: String, val guesses: List<Guess>, val today: List<Logged>)
/** A later step of a plan. key / closeIf / action are the server's newer reminder fields (8 Dec 2026). */
data class Step(val inMin: Int, val text: String, val cond: GlucoseCheck? = null, val key: String = "",
                val closeIf: String = "", val action: JSONObject? = null) {
    fun json(): JSONObject = JSONObject().put("in_min", inMin).put("text", text).put("if_glucose", cond?.json())
        .put("id", key.ifBlank { null }).put("close_if", closeIf.ifBlank { null }).put("action", action)

    companion object {
        fun of(j: JSONObject) = Step(j.optInt("in_min"), j.optString("text"),
            j.optJSONObject("if_glucose")?.let { g -> GlucoseCheck.of(g.toString()) },
            j.optString("id").takeIf { it != "null" }.orEmpty(), j.optString("close_if").takeIf { it == "rising" }.orEmpty(),
            j.optJSONObject("action"))
    }
}

/** A meal plan from the server. madeAt = when it came back; minutes in it count from then. */
data class Plan(val asked: String, val text: String, val session: String?, val eatInMin: Int?, val bolusInMin: Int?,
                val bolusWhen: String, val carbs: Double?, val slowCarbs: Double?, val steps: List<Step>,
                val summary: String, val madeAt: Long, val camaps: JSONObject? = null,
                val menu: JSONObject? = null,
                /** He moved the meal (cooking took longer): every time in the plan moves by this much. */
                val shiftMs: Long = 0,
                /** A course planned in restaurant mode: the night so far (session), with its checks. */
                val eatingOut: JSONObject? = null,
                /** This meal is a settings test run: extras.test_day {experiment_id, label, rules, counts, ...}. */
                val testDay: JSONObject? = null,
                /** One plain line on why the bolus is when it is (extras.bolus_why, 9 Dec 2026); "" from older servers. */
                val bolusWhy: String = "",
                /** He tapped "I've started eating" (ms): the bolus counts from this bite, not the planned one. */
                val startedAt: Long = 0,
                /** Stay under 10 coach (extras.coach, 10 Dec 2026): forecast, options, chosen/committed. */
                val coach: JSONObject? = null,
                /** He tapped Keep my plan: the coach shrinks to one line. */
                val coachKept: Boolean = false,
                /** The plan timeline (extras.visual, 14 Dec 2026): food and insulin lanes, forecast, why. */
                val visual: JSONObject? = null) {
    /** When [min] minutes into the plan falls, after any move. */
    fun at(min: Int): Long = madeAt + shiftMs + min * 60_000L
    /** When he planned to start eating. */
    val eatAt: Long get() = at((eatInMin ?: 0).coerceAtLeast(0))

    fun json(): JSONObject = JSONObject().put("asked", asked).put("text", text).put("session", session)
        .put("made_at", madeAt).put("shift_ms", shiftMs).put("extras", JSONObject().put("eat_in_min", eatInMin).put("bolus_in_min", bolusInMin)
            .put("bolus_when", bolusWhen).put("carbs", carbs).put("slow_carbs", slowCarbs).put("summary", summary)
            .put("reminders", JSONArray().apply { steps.forEach { put(it.json()) } })
            .put("camaps", camaps).put("menu", menu).put("test_day", testDay)
            .put("bolus_why", bolusWhy.ifBlank { null }).put("coach", coach).put("visual", visual))
        .put("eating_out", eatingOut).put("started_at", startedAt).put("coach_kept", coachKept)

    companion object {
        fun of(j: JSONObject, asked: String = j.optString("asked"), madeAt: Long = j.optLong("made_at", System.currentTimeMillis())): Plan {
            val x = j.optJSONObject("extras") ?: JSONObject()
            fun int(k: String) = if (x.has(k) && !x.isNull(k)) x.optInt(k) else null
            fun dbl(k: String) = if (x.has(k) && !x.isNull(k)) x.optDouble(k) else null
            return Plan(asked, j.optString("text"), j.optString("session").ifBlank { null }, int("eat_in_min"),
                int("bolus_in_min"), x.optString("bolus_when"), dbl("carbs"), dbl("slow_carbs"),
                x.optJSONArray("reminders").objects().map(Step::of)
                    .filter { it.inMin > 0 && it.text.isNotBlank() },
                x.optString("summary"), madeAt, x.optJSONObject("camaps"),
                x.optJSONObject("menu")?.takeIf { (it.optJSONArray("picks")?.length() ?: 0) > 0 },
                j.optLong("shift_ms", 0),
                j.optJSONObject("eating_out"),
                x.optJSONObject("test_day")?.takeIf { it.length() > 0 },
                x.optString("bolus_why").takeIf { it != "null" }.orEmpty().trim(),
                j.optLong("started_at", 0),
                x.optJSONObject("coach")?.takeIf { it.has("forecast") },
                j.optBoolean("coach_kept"),
                x.optJSONObject("visual"))
        }
    }
}
data class LogResult(val logged: List<String>, val entryIds: List<String>, val problems: List<String>)

/** Your meal server (see the README for the API), optionally behind Cloudflare Access. */
class Api(c: Context) {
    private val prefs = Prefs(c)
    private val prefsContext = c.applicationContext
    private val http = OkHttpClient.Builder().connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS).build()

    fun configured() = prefs.url.isNotBlank() && prefs.token.isNotBlank()

    private fun req(path: String, query: Map<String, String> = emptyMap()): Request.Builder {
        val u = (prefs.url + path).toHttpUrl().newBuilder()
        query.forEach { (k, v) -> u.addQueryParameter(k, v) }
        val b = Request.Builder().url(u.build()).header("Authorization", "Bearer ${prefs.token}")
            // the server keeps Home Assistant's "Alan time zone" in step with the phone (abroad)
            .header("X-Phone-TZ", java.util.TimeZone.getDefault().id)
        if (prefs.cfId.isNotBlank()) {
            b.header("CF-Access-Client-Id", prefs.cfId).header("CF-Access-Client-Secret", prefs.cfSecret)
        }
        return b
    }

    /** Phone signal blips (no DNS, no route) fail before anything is sent, so they are safe to retry
     *  a few times; if they persist the error says what happened in plain words. */
    private suspend fun call(r: Request): JSONObject {
        var wait = 1000L
        repeat(3) {
            try {
                return once(r)
            } catch (e: UnknownHostException) {
            } catch (e: ConnectException) {
            } catch (e: SocketTimeoutException) {
                // Only a timeout while connecting is safe to repeat (nothing was sent yet).
                if (!connectPhase(e)) throw RuntimeException("The nutrition server took too long to answer. Try again.")
            }
            kotlinx.coroutines.delay(wait)
            wait *= 2
        }
        return try {
            once(r)
        } catch (e: UnknownHostException) {
            throw RuntimeException("No internet right now (the phone couldn't look up the nutrition server). Check signal or Wi-Fi and try again.")
        } catch (e: ConnectException) {
            throw RuntimeException("Couldn't reach the nutrition server. Check signal or Wi-Fi and try again.")
        } catch (e: SocketTimeoutException) {
            throw RuntimeException(if (connectPhase(e)) "Weak signal: couldn't connect to the nutrition server after a few tries. Try again when you have better signal or Wi-Fi."
                else "The nutrition server took too long to answer. Try again.")
        } catch (e: IOException) {
            throw RuntimeException("Network problem: ${e.message ?: e.javaClass.simpleName}. Try again.")
        }
    }

    private fun connectPhase(e: SocketTimeoutException): Boolean =
        (e.message ?: "").let { it.startsWith("failed to connect", true) || it.contains("connect timed out", true) }

    private suspend fun once(r: Request): JSONObject = withContext(Dispatchers.IO) {
        http.newCall(r).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw RuntimeException("Server said ${resp.code}" +
                    (runCatching { JSONObject(body).optString("error") }.getOrNull()?.let { ": $it" } ?: ""))
            if (!body.trimStart().startsWith("{")) throw RuntimeException("Not signed in to the nutrition system")
            JSONObject(body)
        }
    }

    private fun post(path: String, j: JSONObject) =
        req(path).post(j.toString().toRequestBody("application/json".toMediaType())).build()

    suspend fun guesses(at: Long, carbs: Double?): Guesses {
        val q = mutableMapOf("at" to stamp(at))
        if (carbs != null) q["carbs"] = carbs.toString()
        val j = call(req("/suggest", q).build())
        val gs = j.optJSONArray("suggestions").objects().map { s ->
            Guess(s.getString("id"), s.getString("label"), s.optInt("carbs"), s.optInt("times"),
                s.getJSONArray("items").objects().map(Food::of))
        }
        val today = j.optJSONArray("today").objects().map {
            Logged(localClocks(it.optString("time")) ?: "", it.optString("name"), it.optDouble("carbs", 0.0))
        }
        return Guesses(j.optString("meal_type"), gs, today)
    }

    /** His usual meals for every two-hour slot of today in one call: {"slots": {"8": [{label, carbs, times}]}}. */
    suspend fun picks(): JSONObject = call(req("/picks").build())

    suspend fun foods(q: String, at: Long): List<Food> =
        call(req("/foods", mapOf("q" to q, "at" to stamp(at))).build()).optJSONArray("foods").objects().map(Food::of)

    suspend fun log(items: List<Food>, at: Long): LogResult {
        val j = call(post("/log", JSONObject().put("at", stamp(at))
            .put("items", JSONArray().apply { items.forEach { put(it.json()) } })))
        EatTimers.foodLogged(prefsContext)
        return LogResult(j.optJSONArray("logged").strings(), j.optJSONArray("entry_ids").strings(),
            j.optJSONArray("problems").strings())
    }

    suspend fun text(text: String, at: Long) {
        call(post("/text", JSONObject().put("text", text).put("at", stamp(at))))
        EatTimers.foodLogged(prefsContext)
    }

    suspend fun undo(ids: List<String>) {
        call(post("/undo", JSONObject().put("entry_ids", JSONArray(ids))))
    }

    /** Starts a meal plan (text and/or a JPEG); session continues an earlier one. Returns the job id. */
    /** mode "under10" asks "can I have this and stay under 10?"; course = a course in restaurant mode
     *  (the server records it on the night's session). */
    suspend fun plan(text: String, jpeg: ByteArray?, session: String?, eatInMin: Int?, mode: String? = null,
                     course: Boolean = false, insulinRefresh: Boolean = false): String {
        // the phone's zone, so the planner knows when he is abroad (it still plans in Irish time)
        val j = JSONObject().put("text", text).put("tz", java.util.TimeZone.getDefault().id)
        if (eatInMin != null) j.put("eat_in_min", eatInMin)
        if (jpeg != null) j.put("image_b64", android.util.Base64.encodeToString(jpeg, android.util.Base64.NO_WRAP))
        if (session != null) j.put("session", session)
        if (mode != null) j.put("mode", mode)
        if (insulinRefresh) j.put("insulin_refresh", true)   // FX Watcher is reading CamAPS: wait for it (14 Dec 2026)
        return call(post(if (course) "/out/course" else "/plan", j)).getString("job")
    }

    /** Waits for a plan job (it runs Claude, 20-60 s), passing on what it's doing as it goes. */
    suspend fun planResult(job: String, asked: String, onStage: (List<String>) -> Unit = {}): Plan {
        while (true) {
            val j = call(req("/plan/$job").build())
            j.optJSONArray("stages")?.strings()?.let(onStage)
            when (j.optString("state")) {
                "done" -> return Plan.of(j, asked, System.currentTimeMillis())
                "failed" -> throw RuntimeException(j.optString("error", "The planner failed"))
                "unknown" -> throw RuntimeException("The server restarted, try again")
            }
            kotlinx.coroutines.delay(1500)
        }
    }

    /** One look at a plan job: {state: working|done|failed|unknown, stages, ...}. */
    suspend fun planStatus(job: String): JSONObject = call(req("/plan/$job").build())

    /** Stay under 10 coach: "original" (Keep my plan), an option id, or "no_walk". */
    suspend fun coachChoice(session: String?, choice: String): JSONObject =
        call(post("/coach/choice", JSONObject().put("session", session).put("choice", choice)))

    /** The plan with that option applied by the server in code: {text, extras, session}. */
    suspend fun coachApply(session: String?, option: String, shiftMin: Int = 0): JSONObject =
        call(post("/coach/apply", JSONObject().put("session", session).put("option", option).put("shift_min", shiftMin)))

    /** Latest CGM reading (Nightscout via the server), for reminders that only matter if glucose agrees. */
    suspend fun glucose(): Glucose {
        val j = call(req("/glucose").build())
        if (!j.has("mmol")) throw RuntimeException(j.optString("error", "no glucose"))
        return Glucose(j.getDouble("mmol"), j.optInt("age_min", 99), j.optDouble("delta15", 0.0),
            j.optString("trend").takeIf { it in setOf("falling", "rising", "flat") })
    }

    /** Eat timer: the prep minutes for this meal, and the pre-bolus nudge behind a bolus with no plan. */
    suspend fun eatTimer(at: Long, meal: String): JSONObject =
        call(req("/eat-timer", mapOf("at" to stamp(at), "meal" to meal)).build())

    /** Eat timer: is he home, and the kitchen line if he's in the kitchen. {home, motion, spoke, why} */
    suspend fun eatCue(text: String, kind: String): JSONObject =
        call(post("/eat-timer/cue", JSONObject().put("text", text).put("kind", kind)))

    /** Drinks mode: his usual drinks (one serving each) + soft ones, and what's logged tonight. */
    suspend fun drinks(): JSONObject = call(req("/drinks").build())

    /** Logs [quantity] of one drink at [at] (instant, no Claude). Returns the new diary entry ids for Undo. */
    suspend fun drink(d: Drink, quantity: Int, at: Long): List<String> {
        val j = JSONObject().put("quantity", quantity).put("at", stamp(at))
        if (d.foodId != null) j.put("food_id", d.foodId).put("unit", d.unit) else j.put("key", d.key)
        // eating out: the drink joins the night's session too (the 3 h check and summary count it)
        if (EatingOut.active(prefsContext)) {
            val r = runCatching { call(post("/out/drink", j.put("label", d.label))) }
            r.getOrNull()?.let { res -> res.optJSONObject("session")?.let { EatingOut.saveSession(prefsContext, it) }; return res.optJSONArray("entry_ids").strings() }
            if (r.exceptionOrNull()?.message?.contains("not eating out") == true) EatingOut.saveSession(prefsContext, null)
            else throw r.exceptionOrNull()!!
        }
        return call(post("/drink", j)).optJSONArray("entry_ids").strings()
    }

    // ── Think Like a Pancreas additions (8 Dec 2026, server README) ──

    /** S01: glucose, the last treatment, the status line and suggested grams {grams, options, why, enter}. */
    suspend fun hypo(): JSONObject = call(req("/hypo").build())

    /** S01: he took [grams] for a low. Returns {id, at, grams, note, reminders[recheck], line}. */
    suspend fun hypoTreat(grams: Double, at: Long = System.currentTimeMillis()): JSONObject =
        call(post("/hypo", JSONObject().put("grams", grams).put("at", stamp(at)))).also { EatTimers.treated(prefsContext) }

    /** The Treat a low page in one call: [hypo] plus 3 h of readings, markers, forecast, verdict and context. */
    suspend fun hypoView(): JSONObject = call(req("/hypo/view").build())

    /** S01: the same as [hypo] without the suggestion; line "It's working, don't eat more yet." while rising. */
    suspend fun hypoStatus(): JSONObject = call(req("/hypo/status").build())

    /** S17: his typical rebound after a low and today's line. Without [at], the latest low in 6 h. */
    suspend fun rebound(at: Long? = null): JSONObject =
        call(req("/rebound", if (at != null) mapOf("at" to stamp(at)) else emptyMap()).build())

    /** S16 restaurant mode: {session|null, last}. */
    suspend fun out(): JSONObject = call(req("/out").build())
    suspend fun outStart(place: String?): JSONObject =
        call(post("/out/start", JSONObject().apply { if (!place.isNullOrBlank()) put("place", place) }))
    /** A night out later (10 Dec 2026): the menu is looked for now, nothing is recorded until he gets there. */
    suspend fun outPlanAhead(place: String?, at: Long): JSONObject =
        call(post("/out/start", JSONObject().put("ahead", true).put("at", stamp(at)).apply { if (!place.isNullOrBlank()) put("place", place) }))
    /** Look for the menu again (optionally at a corrected place). */
    suspend fun outMenu(place: String? = null): JSONObject =
        call(post("/out/menu", JSONObject().apply { if (!place.isNullOrBlank()) put("place", place) }))
    /** A dish tried ahead: a draft plan in the background, nothing logged. */
    suspend fun outAhead(text: String): JSONObject = call(post("/out/ahead", JSONObject().put("text", text)))
    suspend fun outAheadDelete(id: String): JSONObject = call(post("/out/ahead/delete", JSONObject().put("id", id)))
    /** The whole night as if it never happened (course plans, their notes, the drinks' diary entries). */
    suspend fun outDelete(id: String): JSONObject = call(post("/out/delete", JSONObject().put("id", id)))
    suspend fun outCourseDelete(id: String, at: String): JSONObject =
        call(post("/out/course/delete", JSONObject().put("id", id).put("at", at)))
    suspend fun outDrinkDelete(id: String, at: String): JSONObject =
        call(post("/out/drink/delete", JSONObject().put("id", id).put("at", at)))
    suspend fun outLeaving(walking: Boolean, walkMin: Int): JSONObject =
        call(post("/out/leaving", JSONObject().put("walking", walking).put("walk_min", walkMin)))
    suspend fun outClose(): JSONObject = call(post("/out/close", JSONObject()))

    /** S06: his experiments (running first): {experiments:[{id, name, start, meals, progress, verdict, why}]}. */
    suspend fun experiments(): JSONObject = call(req("/experiments").build())
    /** S06: one experiment's before/after comparison. */
    suspend fun experiment(id: Int): JSONObject = call(req("/experiments/$id").build())

    /** Heading home after drinks: steps (Ease-off, snack, no Boost), overnight checks, past nights. */
    suspend fun home(): JSONObject = call(req("/home").build())

    /** The last 24 h of carbs, protein, fat and sat fat against his nutrition-system goals. */
    suspend fun nutrients(): JSONObject = call(req("/nutrients").build())

    /** Test days: skip this meal's run ("run") or the whole day ("day"), or stop the test (after his confirm). */
    suspend fun testDaySkip(scope: String, experimentId: Int, date: String?): JSONObject =
        call(post("/test-day/skip", JSONObject().put("scope", scope).put("experiment_id", experimentId).put("date", date)))
    /** Today's tests (the Glucose MCP's /api/test-day, proxied): the Plan page's "Start test meal" card. */
    suspend fun testDayToday(): JSONObject = call(req("/test-day").build())
    /** "Note something about this run": a Nightscout note tagged #<meal>-test. */
    suspend fun testDayNote(text: String, label: String, meal: String): JSONObject =
        call(post("/test-day/note", JSONObject().put("text", text).put("label", label).put("meal", meal)))
    /** Morning rise test: "Up at?" answered with Just now. */
    suspend fun testDayUp(experimentId: Int, date: String?): JSONObject =
        call(post("/test-day/up", JSONObject().put("experiment_id", experimentId).put("date", date)))
    suspend fun testDayStop(experimentId: Int): JSONObject =
        call(post("/test-day/stop", JSONObject().put("experiment_id", experimentId).put("confirm", true)))

    suspend fun skip(at: Long) {
        call(post("/skip", JSONObject().put("at", stamp(at))))
    }

    /** The live bolus check (meal-sync bolus_check.py): one try, never longer than [ms], so an alarm never waits on it. */
    suspend fun bolusCheck(bolusAt: Long, seen: Boolean, waits: Int, plan: String, biteAt: Long?, ms: Long): JSONObject =
        withContext(Dispatchers.IO) {
            val q = http.newBuilder().callTimeout(ms, TimeUnit.MILLISECONDS).build()
            val args = mutableMapOf("bolus_at" to stamp(bolusAt), "seen" to if (seen) "1" else "0", "waits" to "$waits", "plan" to plan)
            if (biteAt != null) args["bite_at"] = stamp(biteAt)
            q.newCall(req("/bolus-check", args).build()).execute().use { r ->
                val body = r.body?.string().orEmpty()
                if (!r.isSuccessful || !body.trimStart().startsWith("{")) throw RuntimeException("bolus check ${r.code}")
                JSONObject(body)
            }
        }

    /** Tells the server's backstop the app has this bolus in hand (armed / ack / wait / done / cancelled). */
    suspend fun bolusState(plan: String, bolusAt: Long?, state: String) {
        call(post("/bolus-state", JSONObject().put("plan", plan).put("state", state).put("bolus_at", bolusAt?.let(::stamp))))
    }

    /** A re-plan made ahead in case it is needed: the server keeps it as a draft until [adoptPlan]. */
    suspend fun draftPlan(text: String, session: String?, eatInMin: Int?): String {
        val j = JSONObject().put("text", text).put("tz", java.util.TimeZone.getDefault().id).put("draft", true)
        if (session != null) j.put("session", session)
        if (eatInMin != null) j.put("eat_in_min", eatInMin)
        return call(post("/plan", j)).getString("job")
    }

    /** Dexcom G7 and pump site life for the Plan page's two slim lines (meal-sync care_lines.py). */
    suspend fun care(): JSONObject = call(req("/care").build())

    /** The shared glance status (the watch's word and colour) and the shared low tiers, from meal-sync. */
    suspend fun glance(): JSONObject = call(req("/glance").build())
    suspend fun lows(hours: Int = 48): JSONObject = call(req("/lows?hours=$hours").build())

    suspend fun adoptPlan(job: String) {
        call(post("/plan/$job/adopt", JSONObject()))
    }

    companion object {
        /** The server (nutrition system, Nightscout, pump data) keeps Irish time, wherever the phone is. */
        val HOME_TZ: java.util.TimeZone = java.util.TimeZone.getTimeZone("Europe/Dublin")
        /** A time for the server: Irish time (3 Dec 2026: Riga stamps landed 2 h late in the diary). */
        fun stamp(ms: Long): String = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).apply { timeZone = HOME_TZ }.format(Date(ms))
        /** A server "yyyy-MM-dd HH:mm" (Irish time) back to a moment. */
        fun parseStamp(s: String?): Long? = runCatching {
            SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).apply { timeZone = HOME_TZ }.parse(s!!)!!.time }.getOrNull()
        /** A clock time to show him: phone time, so it matches the phone's own clock abroad. */
        fun hhmm(ms: Long): String = SimpleDateFormat("HH:mm", Locale.US).format(Date(ms))
        /** The same moment in Irish time. */
        fun hhmmIrish(ms: Long): String = SimpleDateFormat("HH:mm", Locale.US).apply { timeZone = HOME_TZ }.format(Date(ms))
        /** Phone time minus Irish time at [ms] (0 at home, +2 h in Riga in winter). */
        fun awayMs(ms: Long = System.currentTimeMillis()): Long =
            (java.util.TimeZone.getDefault().getOffset(ms) - HOME_TZ.getOffset(ms)).toLong()
        /** Irish "HH:MM" times the server wrote (two-digit hours only, so a 1:10 ratio is left alone) to phone time. */
        fun localClocks(s: String?, ms: Long = System.currentTimeMillis()): String? {
            val d = awayMs(ms); if (s == null || d == 0L) return s
            return s.replace(Regex("""(?<!\d)([01]\d|2[0-3]):([0-5]\d)(?!\d)""")) { m ->
                val mins = ((m.groupValues[1].toInt() * 60 + m.groupValues[2].toInt() + d / 60_000L) % 1440 + 1440) % 1440
                "%02d:%02d".format(mins / 60, mins % 60)
            }
        }
        /** "phone time, Ireland 22:31" when abroad, else null. */
        fun irishNote(ms: Long): String? = if (awayMs(ms) == 0L) null else "phone time (Irish ${hhmmIrish(ms)})"
    }
}

internal fun JSONArray?.objects(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).map { getJSONObject(it) }

internal fun JSONArray?.strings(): List<String> =
    if (this == null) emptyList() else (0 until length()).map { getString(it) }
