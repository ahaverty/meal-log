package studio.alans.meallog

import android.content.Context
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * Restaurant mode (S16, Think Like a Pancreas Ch 7/8; Alan's meals out averaged 49% in range against
 * 77% at home). The night lives on the server (meal-sync eating_out.py); the phone keeps the last copy
 * so the Plan page and Drinks know a night is on without asking. Each course is planned as it lands
 * (photo or words) through the normal planner, the server's 3 h check and the leaving steps become
 * tracked reminders, and the next morning's summary shows once.
 */
object EatingOut {
    private const val KEY = "eating_out"
    private const val LAST = "eating_out_last"
    private const val SEEN = "eating_out_last_seen"
    val version = MutableStateFlow(0)

    private fun p(c: Context) = Prefs(c).p

    fun session(c: Context): JSONObject? =
        runCatching { JSONObject(p(c).getString(KEY, "") ?: "") }.getOrNull()?.takeIf { it.optString("id").isNotBlank() }

    /** A night is on: a session that hasn't closed and started less than 16 h ago (the server closes it too).
     *  A night planned ahead is not on: nothing joins it until he gets there. */
    fun active(c: Context, now: Long = System.currentTimeMillis()): Boolean {
        val s = session(c) ?: return false
        if (s.optBoolean("planned")) return false
        val start = Api.parseStamp(s.optString("start")) ?: return false
        return s.optString("closed_at").let { it.isBlank() || it == "null" } && now - start < 16 * 3600_000L
    }

    /** A night planned ahead (10 Dec 2026): menu and draft ideas, nothing recorded. */
    fun planned(c: Context, now: Long = System.currentTimeMillis()): Boolean {
        val s = session(c) ?: return false
        val start = Api.parseStamp(s.optString("start")) ?: return false
        return s.optBoolean("planned") && now - start < 16 * 3600_000L
    }

    /**
     * After a night (or one course) was deleted on the server: its 3 h check and leaving reminders go, and a plan on
     * the Plan page that came from it is cleared with its reminders, so nothing rings for food he never had.
     */
    fun forgetOnPhone(c: Context, nightId: String, planSessions: Set<String>? = null) {
        Reminders.open(c).filter { it.key.startsWith("out-$nightId") && planSessions == null }.forEach { Reminders.cancel(c, it.id) }
        val p = Prefs(c)
        val pl = runCatching { Plan.of(JSONObject(p.planJson)) }.getOrNull() ?: return
        val fromNight = pl.eatingOut?.optString("id") == nightId &&
            (planSessions == null || (pl.session != null && pl.session in planSessions))
        if (!fromNight) return
        Reminders.open(c).filter { it.setAt >= pl.madeAt - 5000 && it.meal == 0L }.forEach { Reminders.cancel(c, it.id) }
        runCatching { BolusCheck.clear(c, "cancelled") }
        p.planJson = ""; p.planSummary = ""; p.planCarbs = -1f
        PlanRun.finished.value++
    }

    fun saveSession(c: Context, s: JSONObject?) {
        p(c).edit().putString(KEY, s?.toString() ?: "").apply()
        version.value++
    }

    /** GET /out's {session, last}: the phone's copy follows. */
    fun saveState(c: Context, j: JSONObject) {
        saveSession(c, j.optJSONObject("session"))
        // a deleted night comes back as "last": null, and its summary must not show on the Plan page
        if (j.has("last")) p(c).edit().putString(LAST, j.optJSONObject("last")?.toString() ?: "").apply()
        version.value++
    }

    /** Last night's summary, until he has seen it on the Plan page (shown for a day). */
    fun unseenSummary(c: Context, now: Long = System.currentTimeMillis()): JSONObject? {
        val l = runCatching { JSONObject(p(c).getString(LAST, "") ?: "") }.getOrNull() ?: return null
        val closed = Api.parseStamp(l.optString("closed_at")) ?: return null
        if (now - closed > 24 * 3600_000L || p(c).getString(SEEN, "") == l.optString("id")) return null
        return l.takeIf { hasResult(it.optString("summary")) }
    }

    /** A summary that says how it went, not "not enough CGM to say how it went". Pure (tests). */
    internal fun hasResult(summary: String?): Boolean =
        !summary.isNullOrBlank() && summary != "null" && !summary.contains("not enough CGM", ignoreCase = true)

    fun markSeen(c: Context, id: String) { p(c).edit().putString(SEEN, id).apply(); version.value++ }

    /**
     * The server's checks for the night (the 3 h check) as tracked reminders. The same id replaces the
     * old one when the advice changed (a drink came in); one he already answered is left alone.
     */
    fun armChecks(c: Context, session: JSONObject?, extra: JSONArray? = null) {
        val list = (session?.optJSONArray("checks").objects()) + extra.objects()
        val all = Reminders.all(c)
        list.forEach { ch ->
            val key = ch.optString("id").takeIf { it.isNotBlank() && it != "null" }
            val same = if (key != null) all.filter { it.key == key } else emptyList()
            if (same.any { !it.open }) return@forEach                       // answered already
            if (same.any { it.open && it.text == ch.optString("text") }) return@forEach   // unchanged
            Reminders.addFrom(c, ch, fallbackMin = 180)
        }
    }

    /** The night's courses, newest last. */
    fun courses(s: JSONObject?) = s?.optJSONArray("courses").objects()
    fun drinks(s: JSONObject?) = s?.optJSONArray("drinks").objects()
    fun ideas(s: JSONObject?) = s?.optJSONArray("ahead").objects()

    /** The menu or an idea is still being worked on: the page asks again every few seconds. */
    fun working(s: JSONObject?): Boolean = s != null &&
        (s.optJSONObject("menu")?.optString("state") == "working" || ideas(s).any { it.optString("state") == "working" })
}

/** The Plan page's line while a night is on (or the morning after, with the summary). */
@Composable
fun EatingOutBanner(slim: Boolean = false, summary: Boolean = true, onOpen: () -> Unit) {
    val c = LocalContext.current
    EatingOut.version.collectAsState().value
    val cs = MaterialTheme.colorScheme
    val s = EatingOut.session(c)
    if (EatingOut.active(c) && s != null) {
        val n = EatingOut.courses(s).size
        val d = s.optInt("drink_count")
        Surface(onClick = onOpen, shape = RoundedCornerShape(20.dp), color = cs.secondaryContainer, contentColor = cs.onSecondaryContainer,
            modifier = Modifier.fillMaxWidth().padding(bottom = if (slim) 10.dp else 12.dp)) {
            // With a plan up it is one line over it (10 Dec 2026: a big card, then the plan, read as two things).
            Row(Modifier.padding(start = 16.dp, end = 8.dp, top = if (slim) 2.dp else 10.dp, bottom = if (slim) 2.dp else 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    val facts = listOfNotNull("since ${clock(s.optString("start"))}", "$n course${if (n == 1) "" else "s"}",
                        if (d > 0) "$d drink${if (d == 1) "" else "s"}" else null).joinToString(" · ")
                    Text("Eating out" + (placeOf(s)?.let { " at $it" } ?: ""), style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(facts, style = MaterialTheme.typography.bodySmall)
                }
                TextButton(onClick = onOpen) { Text(if (slim) "The night" else "Open") }
            }
        }
        return
    }
    if (EatingOut.planned(c) && s != null) {
        val menu = s.optJSONObject("menu")?.optString("state")
        Surface(onClick = onOpen, shape = RoundedCornerShape(20.dp), color = cs.surfaceContainer,
            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
            Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Later: " + (placeOf(s) ?: "eating out") + ", around ${clock(s.optString("start"))}",
                        style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                    Text(when (menu) { "working" -> "Looking for the menu…"; "done" -> "Menu picks ready"; else -> "Planned ahead, nothing logged" },
                        style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                }
                TextButton(onClick = onOpen) { Text("Open") }
            }
        }
        return
    }
    if (summary) NightOutSummary()
}

/**
 * How the last night out went, once, until he closes it. With a plan up it sits under the plan (UX review 10 Dec 2026:
 * it pushed the CamAPS card below the fold), and a night with no result ("not enough CGM") doesn't show at all.
 */
@Composable
fun NightOutSummary() {
    val c = LocalContext.current
    EatingOut.version.collectAsState().value
    val cs = MaterialTheme.colorScheme
    val last = EatingOut.unseenSummary(c) ?: return
    Surface(shape = RoundedCornerShape(20.dp), color = cs.surfaceContainer, modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("How the night out went", style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant)
                Text(last.optString("summary"), style = MaterialTheme.typography.bodyMedium)
            }
            IconButton(onClick = { EatingOut.markSeen(c, last.optString("id")) }) { Icon(Icons.Default.Close, "Got it") }
        }
    }
}

private fun placeOf(s: JSONObject) = s.optString("place").takeIf { it.isNotBlank() && it != "null" }

/** A server "yyyy-MM-dd HH:mm" (Irish) as a phone clock time. */
private fun clock(stamp: String?) = Api.parseStamp(stamp)?.let { Api.hhmm(it) } ?: ""

/**
 * The night out: sit down (or plan it ahead), the menu picks found in the background, each course as it
 * lands (planned like any meal, in restaurant mode), drinks on the Drinks tab join it, the 3 h check,
 * leaving (walk home or a lift), closing, and taking any of it back (10 Dec 2026).
 * [planCourse] hands a course to the planner and shows the Plan page; [toDrinks] opens Drinks.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EatingOutScreen(planCourse: () -> Unit, toDrinks: () -> Unit) {
    val c = LocalContext.current
    val api = remember { Api(c) }
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme
    val ver = EatingOut.version.collectAsState().value
    var err by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var place by remember { mutableStateOf("") }
    var course by remember { mutableStateOf("") }
    var idea by remember { mutableStateOf("") }
    var photo by remember { mutableStateOf<Bitmap?>(null) }
    var leaving by remember { mutableStateOf<JSONObject?>(null) }
    var walkMin by remember { mutableStateOf(30) }
    var last by remember { mutableStateOf<JSONObject?>(null) }
    var pickTime by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<Confirm?>(null) }

    val shot = remember {
        val f = java.io.File(c.cacheDir, "photos").apply { mkdirs() }.resolve("course.jpg")
        androidx.core.content.FileProvider.getUriForFile(c, "${c.packageName}.files", f) to f
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> if (ok) photo = decode(shot.second) }

    fun take(j: JSONObject) {
        EatingOut.saveState(c, j); last = j.optJSONObject("last")
        EatingOut.armChecks(c, j.optJSONObject("session"))
    }
    fun run(f: suspend () -> Unit) {
        if (busy) return
        busy = true; err = null
        scope.launch { runCatching { f() }.onFailure { err = it.message }; busy = false }
    }
    LaunchedEffect(Unit) { runCatching { api.out() }.onSuccess(::take).onFailure { err = it.message } }
    // the menu and the ideas are worked out on the server: ask again every few seconds until they are back
    val raw = EatingOut.session(c)
    LaunchedEffect(EatingOut.working(raw), ver) {
        while (EatingOut.working(EatingOut.session(c))) {
            kotlinx.coroutines.delay(4000)
            runCatching { api.out() }.onSuccess { EatingOut.saveState(c, it); last = it.optJSONObject("last") }
        }
    }

    val s = raw?.takeIf { EatingOut.active(c) }
    val ahead = raw?.takeIf { EatingOut.planned(c) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        if (s == null && ahead == null) {
            Text("Eating out", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 12.dp))
            Text("Say where and the menu is looked for straight away, with the easiest starters, mains and desserts for you. " +
                "Bolus each course as it comes. Planning ahead logs nothing until you get there.",
                style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            OutlinedTextField(place, { place = it.take(80) }, Modifier.fillMaxWidth().padding(top = 14.dp), singleLine = true,
                label = { Text("Where, like The Flame, Coolock") })
            Button(onClick = { run { take(api.outStart(place.trim())) } },
                enabled = !busy, modifier = Modifier.fillMaxWidth().padding(top = 12.dp).height(56.dp)) {
                Text("We're here now", style = MaterialTheme.typography.titleSmall)
            }
            OutlinedButton(onClick = { pickTime = true }, enabled = !busy && place.isNotBlank(),
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).height(52.dp)) {
                Text("Planning ahead, we're going later", style = MaterialTheme.typography.titleSmall)
            }
            last?.takeIf { it.optString("summary").isNotBlank() }?.let { l ->
                Row(Modifier.padding(start = 4.dp, top = 22.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("LAST TIME", style = MaterialTheme.typography.labelMedium, letterSpacing = 1.2.sp, color = cs.onSurfaceVariant,
                        modifier = Modifier.weight(1f))
                    TextButton(onClick = { confirm = Confirm.Night(l) }) { Text("Delete this night", color = cs.error) }
                }
                Text(l.optString("summary"), style = MaterialTheme.typography.bodyMedium)
            }
            err?.let { Text(it, color = cs.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp)) }
            if (pickTime) TimeDialog(System.currentTimeMillis() + 3 * 3600_000L, "Eating there at about", onPick = { t ->
                pickTime = false; run { take(api.outPlanAhead(place.trim(), t)) }
            }, onDismiss = { pickTime = false })
            confirm?.let { ConfirmDelete(it, onDismiss = { confirm = null }) { cf -> confirm = null; run { take(doDelete(c, api, cf)) } } }
            return@Column
        }

        if (ahead != null) {
            // Planned ahead: the menu, dishes tried as drafts, and "We're here" when he arrives
            Text("Later: " + (placeOf(ahead) ?: "eating out"), style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
            Text("Around ${clock(ahead.optString("start"))}. Nothing is logged until you get there.",
                style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
            MenuCard(ahead.optJSONObject("menu"), busy, onRetry = { run { take(api.outMenu()) } },
                onPick = { idea = it }, pickLabel = "Try it")
            Surface(shape = RoundedCornerShape(24.dp), color = cs.surfaceContainerHigh, modifier = Modifier.fillMaxWidth().padding(top = 14.dp)) {
                Column(Modifier.padding(12.dp)) {
                    Text("Try a dish ahead", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
                    OutlinedTextField(idea, { idea = it.take(300) }, Modifier.fillMaxWidth(), maxLines = 3,
                        placeholder = { Text("Like the chicken burger with a side salad") })
                    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("A draft: no notes, no reminders.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                            modifier = Modifier.weight(1f).padding(start = 4.dp))
                        Button(onClick = { val t = idea.trim(); idea = ""; run { take(api.outAhead(t)) } },
                            enabled = idea.isNotBlank() && !busy) { Text("Work it out") }
                    }
                }
            }
            Ideas(EatingOut.ideas(ahead), onUse = null, onDrop = { id -> run { take(api.outAheadDelete(id)) } })
            Button(onClick = { run { take(api.outStart(null)) } }, enabled = !busy,
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp).height(56.dp)) {
                Text("We're here", style = MaterialTheme.typography.titleSmall)
            }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                TextButton(onClick = { pickTime = true }, enabled = !busy) { Text("Change the time") }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { run { take(api.outDelete(ahead.optString("id"))) } }, enabled = !busy) {
                    Text("Not going after all", color = cs.error)
                }
            }
            err?.let { Text(it, color = cs.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp)) }
            if (pickTime) TimeDialog(Api.parseStamp(ahead.optString("start")) ?: System.currentTimeMillis(), "Eating there at about",
                onPick = { t -> pickTime = false; run { take(api.outPlanAhead(placeOf(ahead), t)) } }, onDismiss = { pickTime = false })
            return@Column
        }
        val night = s!!
        val sid = night.optString("id")

        // The night so far
        Text("Eating out" + (placeOf(night)?.let { " at $it" } ?: ""), style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
        Text("Sat down at ${clock(night.optString("start"))}", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)

        val courses = EatingOut.courses(night)
        val drinks = EatingOut.drinks(night)
        // The menu: open until the first course, then one line to open again
        MenuCard(night.optJSONObject("menu"), busy, startOpen = courses.isEmpty(), onRetry = { run { take(api.outMenu()) } },
            onPick = { course = it }, pickLabel = "Have this")
        // what he worked out ahead, one tap into the box (planned again for real: glucose now counts)
        val ready = EatingOut.ideas(night).filter { it.optString("state") == "done" }
        if (ready.isNotEmpty()) Ideas(ready, onUse = { course = it }, onDrop = { id -> run { take(api.outAheadDelete(id)) } })

        // Add a course: words or a photo, planned like any meal
        Surface(shape = RoundedCornerShape(24.dp), color = cs.surfaceContainerHigh, modifier = Modifier.fillMaxWidth().padding(top = 14.dp)) {
            Column(Modifier.padding(12.dp)) {
                photo?.let { b ->
                    Row(verticalAlignment = Alignment.Top) {
                        Image(b.asImageBitmap(), null, Modifier.weight(1f).heightIn(max = 160.dp).clip(RoundedCornerShape(12.dp)),
                            contentScale = ContentScale.Crop)
                        IconButton(onClick = { photo = null }) { Icon(Icons.Default.Close, "Remove photo") }
                    }
                }
                OutlinedTextField(course, { course = it.take(300) }, Modifier.fillMaxWidth(), maxLines = 4,
                    placeholder = { Text("What just landed, like garlic bread to share") })
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { camera.launch(shot.first) }) { Icon(painterResource(R.drawable.sc_camera), "Photo of the course", tint = cs.onSurfaceVariant) }
                    Spacer(Modifier.weight(1f))
                    Button(onClick = {
                        PlanRun.start(c, course.trim(), photo?.let(::jpeg), null, 0, course = true)
                        course = ""; photo = null
                        planCourse()
                    }, enabled = course.isNotBlank() || photo != null) { Text("Plan this course") }
                }
            }
        }

        // Courses and drinks so far, each with an X to take it back
        if (courses.isNotEmpty() || drinks.isNotEmpty()) {
            Text("SO FAR", style = MaterialTheme.typography.labelMedium, letterSpacing = 1.2.sp, color = cs.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp, top = 20.dp, bottom = 6.dp))
            Surface(shape = RoundedCornerShape(20.dp), color = cs.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                Column {
                    val rows = courses.map { it to true } + drinks.map { it to false }
                    rows.sortedBy { it.first.optString("at") }.forEachIndexed { i, (r, isCourse) ->
                        if (i > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = cs.outlineVariant.copy(alpha = 0.4f))
                        Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(clock(r.optString("at")), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant,
                                modifier = Modifier.width(52.dp))
                            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                                if (isCourse) {
                                    Text(r.optString("summary").takeIf { it.isNotBlank() && it != "null" } ?: r.optString("text"),
                                        style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    val enter = listOfNotNull(num(r, "carbs")?.let { "Bolus $it g" }, num(r, "slow_carbs")?.takeIf { it != "0" }?.let { "slow meal $it g" })
                                    if (enter.isNotEmpty()) Text(enter.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                                } else {
                                    val n = r.optInt("count", 1)
                                    Text((if (n > 1) "$n × " else "") + (r.optString("label").takeIf { it.isNotBlank() && it != "null" } ?: "Drink"),
                                        style = MaterialTheme.typography.bodyLarge)
                                    Text(if (r.optString("kind") == "soft") "soft drink" else "alcohol", style = MaterialTheme.typography.bodySmall,
                                        color = cs.onSurfaceVariant)
                                }
                            }
                            IconButton(onClick = { confirm = if (isCourse) Confirm.Course(sid, r) else Confirm.Drink(sid, r) }, enabled = !busy) {
                                Icon(Icons.Default.Close, if (isCourse) "Remove this course" else "Remove this drink",
                                    Modifier.size(20.dp), tint = cs.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
        OutlinedButton(onClick = toDrinks, modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) {
            Icon(painterResource(R.drawable.sc_drink), null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Log a drink")
        }

        // The 3 h check
        val check = night.optJSONArray("checks").objects().firstOrNull()
        val checkText = check?.optString("text") ?: night.optString("check_now").takeIf { it.isNotBlank() && it != "null" }
        if (checkText != null) {
            Surface(shape = RoundedCornerShape(20.dp), color = cs.surfaceContainerLow, modifier = Modifier.fillMaxWidth().padding(top = 14.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text(check?.let { ch -> Api.parseStamp(ch.optString("at"))?.let { "3 h check at ${Api.hhmm(it)}" } } ?: "3 h check",
                        style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant)
                    Text(checkText.removePrefix("3 h check").trimStart(',', ' ', ':').replaceFirstChar { it.uppercase() },
                        style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 2.dp))
                    Text("Only rings if glucose agrees.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                }
            }
        }

        // Leaving
        Text("LEAVING", style = MaterialTheme.typography.labelMedium, letterSpacing = 1.2.sp, color = cs.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp, top = 22.dp, bottom = 6.dp))
        val leftAlready = night.optString("left_at").let { a -> a.isNotBlank() && a != "null" }
        if (!leftAlready && leaving == null) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(15, 30, 45, 60).forEach { m -> FilterChip(walkMin == m, { walkMin = m }, label = { Text("$m min walk") }) }
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = { run { val j = api.outLeaving(true, walkMin); leaving = j
                    EatingOut.saveSession(c, j.optJSONObject("session")); EatingOut.armChecks(c, j.optJSONObject("session"), j.optJSONArray("checks")) } },
                    enabled = !busy, modifier = Modifier.weight(1f)) { Text("Walking home") }
                OutlinedButton(onClick = { run { val j = api.outLeaving(false, 30); leaving = j
                    EatingOut.saveSession(c, j.optJSONObject("session")); EatingOut.armChecks(c, j.optJSONObject("session"), j.optJSONArray("checks")) } },
                    enabled = !busy, modifier = Modifier.weight(1f)) { Text("Getting a lift") }
            }
        } else {
            Text("Left at ${clock(night.optString("left_at"))}" + if (night.optBoolean("walking")) ", walking" else "",
                style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
        }
        leaving?.optJSONArray("steps").objects().takeIf { it.isNotEmpty() }?.let { steps ->
            Surface(shape = RoundedCornerShape(20.dp), color = cs.primaryContainer, contentColor = cs.onPrimaryContainer,
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("In CamAPS", style = MaterialTheme.typography.labelLarge)
                    steps.forEach { st ->
                        Column {
                            Text(st.optString("do"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(Api.localClocks(st.optString("text")) ?: "", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }

        if (busy) Text("Working…", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
        err?.let { Text(it, color = cs.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp)) }

        Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { run { val j = api.outClose(); EatingOut.saveState(c, j); last = j.optJSONObject("last"); leaving = null } },
                enabled = !busy) { Text("End the night") }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { confirm = Confirm.Night(night) }, enabled = !busy) { Text("Delete this night", color = cs.error) }
        }
        Text("It ends by itself at 10:00 tomorrow, with how the night went. Delete takes it all back, as if it never happened.",
            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(start = 12.dp, end = 12.dp))
        confirm?.let { ConfirmDelete(it, onDismiss = { confirm = null }) { cf -> confirm = null; run { take(doDelete(c, api, cf)) } } }
    }
}

/** What a delete would take back, for the dialog. */
sealed class Confirm {
    data class Night(val s: JSONObject) : Confirm()
    data class Course(val night: String, val r: JSONObject) : Confirm()
    data class Drink(val night: String, val r: JSONObject) : Confirm()
}

/** The dialog's words for a delete: (title, body). */
internal fun confirmText(cf: Confirm): Pair<String, String> = when (cf) {
    is Confirm.Night -> nightConfirm(EatingOut.courses(cf.s).size, EatingOut.drinks(cf.s).sumOf { it.optInt("count", 1) })
    is Confirm.Course -> "Remove this course?" to "Removes it from the night, with its plan and its plan note. " +
        "If you bolused for it, that stays in CamAPS."
    is Confirm.Drink -> "Remove this drink?" to "Removes it from the night and from your food diary."
}

/** "Delete this night?" and what goes with it. Pure (tests). */
internal fun nightConfirm(courses: Int, drinks: Int): Pair<String, String> {
    val parts = listOfNotNull(
        if (courses > 0) "$courses course${if (courses == 1) "" else "s"}, with ${if (courses == 1) "its plan" else "their plans"} " +
            "and the plan notes on your glucose graph" else null,
        if (drinks > 0) "$drinks drink${if (drinks == 1) "" else "s"} from your food diary" else null)
    return "Delete this night?" to ("Removes the night" + (if (parts.isEmpty()) "" else ", " + parts.joinToString(" and ")) +
        ". Your pump and CGM data stay as they are. This can't be undone.")
}

@Composable
private fun ConfirmDelete(cf: Confirm, onDismiss: () -> Unit, onYes: (Confirm) -> Unit) {
    val (title, body) = confirmText(cf)
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) }, text = { Text(body) },
        confirmButton = { TextButton(onClick = { onYes(cf) }) { Text(if (cf is Confirm.Night) "Delete" else "Remove", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Keep") } })
}

/** Runs a delete on the server, then tidies the phone (reminders, a plan from it). Returns the new /out state. */
private suspend fun doDelete(c: Context, api: Api, cf: Confirm): JSONObject = when (cf) {
    is Confirm.Night -> api.outDelete(cf.s.optString("id")).also { EatingOut.forgetOnPhone(c, cf.s.optString("id")) }
    is Confirm.Course -> api.outCourseDelete(cf.night, cf.r.optString("at")).also {
        EatingOut.forgetOnPhone(c, cf.night, setOf(cf.r.optString("session")))
    }
    is Confirm.Drink -> api.outDrinkDelete(cf.night, cf.r.optString("at"))
}

/**
 * The menu picks found in the background: looking (it can take a minute or two), not found (try again), or the
 * starters, mains and desserts easiest for him. Typical dishes (no menu online) say so. A tap puts the dish's
 * order in the box. Closed after the first course: one line to open again.
 */
@Composable
private fun MenuCard(m: JSONObject?, busy: Boolean, startOpen: Boolean = true, onRetry: () -> Unit, onPick: (String) -> Unit,
                     pickLabel: String) {
    val cs = MaterialTheme.colorScheme
    m ?: return
    var open by remember(m.optString("state"), startOpen) { mutableStateOf(startOpen) }
    Surface(shape = RoundedCornerShape(20.dp), color = cs.surfaceContainer, modifier = Modifier.fillMaxWidth().padding(top = 14.dp)) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 10.dp)) {
            when (m.optString("state")) {
                "working" -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text("Looking for the menu" + (m.optString("place").takeIf { it.isNotBlank() }?.let { " at $it" } ?: ""),
                            style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text("Usually a minute or two. You can leave this page.", style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant)
                    }
                }
                "failed" -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Couldn't look up the menu.", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = onRetry, enabled = !busy) { Text("Try again") }
                }
                else -> {
                    val found = m.optBoolean("found")
                    Row(Modifier.fillMaxWidth().clickable { open = !open }, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(if (found) "Menu picks" else "Typical dishes, not the real menu", style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold)
                            Text(listOfNotNull(m.optString("kind").takeIf { it.isNotBlank() && it != "null" },
                                m.optString("note").takeIf { open && it.isNotBlank() && it != "null" }).joinToString(". "),
                                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                        }
                        Icon(if (open) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                            if (open) "Hide the menu picks" else "Show the menu picks", tint = cs.onSurfaceVariant)
                    }
                    if (open) {
                        m.optJSONArray("sections").objects().forEach { sec ->
                            Text(sec.optString("name").uppercase(), style = MaterialTheme.typography.labelMedium, letterSpacing = 1.2.sp,
                                color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp, bottom = 2.dp))
                            sec.optJSONArray("picks").objects().forEach { pk ->
                                val order = pk.optString("order").ifBlank { pk.optString("name") }
                                Row(Modifier.fillMaxWidth().clickable { onPick(order) }.padding(vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(pk.optString("name"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                                        if (order != pk.optString("name")) Text(order, style = MaterialTheme.typography.bodySmall)
                                        Text(listOfNotNull(num(pk, "carbs")?.let { "~$it g" },
                                            pk.optString("meal_type").takeIf { it.isNotBlank() && it != "null" },
                                            pk.optString("why").takeIf { it.isNotBlank() && it != "null" }).joinToString(" · "),
                                            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                                    }
                                    TextButton(onClick = { onPick(order) }) { Text(pickLabel) }
                                }
                            }
                        }
                        m.optString("avoid").takeIf { it.isNotBlank() && it != "null" }?.let {
                            Text("Harder to manage: $it", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                                modifier = Modifier.padding(top = 8.dp, end = 8.dp))
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val src = m.optString("source").takeIf { it.startsWith("http") }
                            Text(src?.let { "Menu: " + android.net.Uri.parse(it).host.orEmpty() } ?: "",
                                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.weight(1f))
                            TextButton(onClick = onRetry, enabled = !busy) { Text("Look again") }
                        }
                    }
                }
            }
        }
    }
}

/** Dishes worked out ahead (drafts): carbs and how he'd enter them. [onUse] at the table puts one in the course box. */
@Composable
private fun Ideas(list: List<JSONObject>, onUse: ((String) -> Unit)?, onDrop: (String) -> Unit) {
    if (list.isEmpty()) return
    val cs = MaterialTheme.colorScheme
    Text(if (onUse != null) "WORKED OUT AHEAD" else "TRIED AHEAD", style = MaterialTheme.typography.labelMedium, letterSpacing = 1.2.sp,
        color = cs.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, top = 18.dp, bottom = 6.dp))
    Surface(shape = RoundedCornerShape(20.dp), color = cs.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column {
            list.forEachIndexed { i, a ->
                if (i > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = cs.outlineVariant.copy(alpha = 0.4f))
                val base = Modifier.fillMaxWidth()
                Row((if (onUse != null) base.clickable { onUse(a.optString("text")) } else base)
                    .padding(start = 16.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                        Text(a.optString("summary").takeIf { it.isNotBlank() && it != "null" } ?: a.optString("text"),
                            style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(when (a.optString("state")) {
                            "working" -> "Working it out…"
                            "failed" -> "Couldn't work it out: " + a.optString("error")
                            else -> ideaLine(a)
                        }, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    }
                    if (a.optString("state") == "working") CircularProgressIndicator(Modifier.padding(12.dp).size(18.dp), strokeWidth = 2.dp)
                    else if (onUse != null) TextButton(onClick = { onUse(a.optString("text")) }) { Text("Having this") }
                    IconButton(onClick = { onDrop(a.optString("id")) }) {
                        Icon(Icons.Default.Close, "Drop this idea", Modifier.size(20.dp), tint = cs.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

/** "About 45 g (35 to 55) · Normal · Bolus 40 g · Slowly absorbed meal 20 g". Pure (tests). */
internal fun ideaLine(a: JSONObject): String {
    val r = a.optJSONArray("range")
    val range = if (r != null && r.length() == 2) " (${r.optInt(0)} to ${r.optInt(1)})" else ""
    return listOfNotNull(num(a, "carbs")?.let { "About $it g$range" },
        a.optString("meal_type").takeIf { it.isNotBlank() && it != "null" },
        a.optString("entry").takeIf { it.isNotBlank() && it != "null" }).joinToString(" · ").ifBlank { "Worked out" }
}

/** "45" or "12.5" from a JSON number, null when missing. */
internal fun num(j: JSONObject, k: String): String? {
    if (!j.has(k) || j.isNull(k)) return null
    val d = j.optDouble(k); if (d.isNaN()) return null
    return if (d % 1.0 == 0.0) d.toInt().toString() else "%.1f".format(d)
}
