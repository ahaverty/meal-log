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
data class Step(val inMin: Int, val text: String, val cond: GlucoseCheck? = null)

/** A meal plan from the server. madeAt = when it came back; minutes in it count from then. */
data class Plan(val asked: String, val text: String, val session: String?, val eatInMin: Int?, val bolusInMin: Int?,
                val bolusWhen: String, val carbs: Double?, val slowCarbs: Double?, val steps: List<Step>,
                val summary: String, val madeAt: Long, val camaps: JSONObject? = null,
                val menu: JSONObject? = null,
                /** He moved the meal (cooking took longer): every time in the plan moves by this much. */
                val shiftMs: Long = 0) {
    /** When [min] minutes into the plan falls, after any move. */
    fun at(min: Int): Long = madeAt + shiftMs + min * 60_000L
    /** When he planned to start eating. */
    val eatAt: Long get() = at((eatInMin ?: 0).coerceAtLeast(0))

    fun json(): JSONObject = JSONObject().put("asked", asked).put("text", text).put("session", session)
        .put("made_at", madeAt).put("shift_ms", shiftMs).put("extras", JSONObject().put("eat_in_min", eatInMin).put("bolus_in_min", bolusInMin)
            .put("bolus_when", bolusWhen).put("carbs", carbs).put("slow_carbs", slowCarbs).put("summary", summary)
            .put("reminders", JSONArray().apply { steps.forEach { put(JSONObject().put("in_min", it.inMin).put("text", it.text)
                .put("if_glucose", it.cond?.json())) } })
            .put("camaps", camaps).put("menu", menu))

    companion object {
        fun of(j: JSONObject, asked: String = j.optString("asked"), madeAt: Long = j.optLong("made_at", System.currentTimeMillis())): Plan {
            val x = j.optJSONObject("extras") ?: JSONObject()
            fun int(k: String) = if (x.has(k) && !x.isNull(k)) x.optInt(k) else null
            fun dbl(k: String) = if (x.has(k) && !x.isNull(k)) x.optDouble(k) else null
            return Plan(asked, j.optString("text"), j.optString("session").ifBlank { null }, int("eat_in_min"),
                int("bolus_in_min"), x.optString("bolus_when"), dbl("carbs"), dbl("slow_carbs"),
                x.optJSONArray("reminders").objects().map { Step(it.optInt("in_min"), it.optString("text"),
                    it.optJSONObject("if_glucose")?.let { g -> GlucoseCheck.of(g.toString()) }) }
                    .filter { it.inMin > 0 && it.text.isNotBlank() },
                x.optString("summary"), madeAt, x.optJSONObject("camaps"),
                x.optJSONObject("menu")?.takeIf { (it.optJSONArray("picks")?.length() ?: 0) > 0 },
                j.optLong("shift_ms", 0))
        }
    }
}
data class LogResult(val logged: List<String>, val entryIds: List<String>, val problems: List<String>)

/** Your meal server (see the README for the API), optionally behind Cloudflare Access. */
class Api(c: Context) {
    private val prefs = Prefs(c)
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
        return LogResult(j.optJSONArray("logged").strings(), j.optJSONArray("entry_ids").strings(),
            j.optJSONArray("problems").strings())
    }

    suspend fun text(text: String, at: Long) {
        call(post("/text", JSONObject().put("text", text).put("at", stamp(at))))
    }

    suspend fun undo(ids: List<String>) {
        call(post("/undo", JSONObject().put("entry_ids", JSONArray(ids))))
    }

    /** Starts a meal plan (text and/or a JPEG); session continues an earlier one. Returns the job id. */
    suspend fun plan(text: String, jpeg: ByteArray?, session: String?, eatInMin: Int?): String {
        // the phone's zone, so the planner knows when he is abroad (it still plans in Irish time)
        val j = JSONObject().put("text", text).put("tz", java.util.TimeZone.getDefault().id)
        if (eatInMin != null) j.put("eat_in_min", eatInMin)
        if (jpeg != null) j.put("image_b64", android.util.Base64.encodeToString(jpeg, android.util.Base64.NO_WRAP))
        if (session != null) j.put("session", session)
        return call(post("/plan", j)).getString("job")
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

    /** Latest CGM reading (Nightscout via the server), for reminders that only matter if glucose agrees. */
    suspend fun glucose(): Glucose {
        val j = call(req("/glucose").build())
        if (!j.has("mmol")) throw RuntimeException(j.optString("error", "no glucose"))
        return Glucose(j.getDouble("mmol"), j.optInt("age_min", 99), j.optDouble("delta15", 0.0))
    }

    /** Drinks mode: his usual drinks (one serving each) + soft ones, and what's logged tonight. */
    suspend fun drinks(): JSONObject = call(req("/drinks").build())

    /** Logs [quantity] of one drink at [at] (instant, no Claude). Returns the new diary entry ids for Undo. */
    suspend fun drink(d: Drink, quantity: Int, at: Long): List<String> {
        val j = JSONObject().put("quantity", quantity).put("at", stamp(at))
        if (d.foodId != null) j.put("food_id", d.foodId).put("unit", d.unit) else j.put("key", d.key)
        return call(post("/drink", j)).optJSONArray("entry_ids").strings()
    }

    /** Heading home after drinks: steps (Ease-off, snack, no Boost), overnight checks, past nights. */
    suspend fun home(): JSONObject = call(req("/home").build())

    /** The last 24 h of carbs, protein, fat and sat fat against his nutrition-system goals. */
    suspend fun nutrients(): JSONObject = call(req("/nutrients").build())

    suspend fun skip(at: Long) {
        call(post("/skip", JSONObject().put("at", stamp(at))))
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
