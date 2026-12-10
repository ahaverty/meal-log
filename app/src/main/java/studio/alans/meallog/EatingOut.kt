package studio.alans.meallog

import android.content.Context
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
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

    /** A night is on: a session that hasn't closed and started less than 16 h ago (the server closes it too). */
    fun active(c: Context, now: Long = System.currentTimeMillis()): Boolean {
        val s = session(c) ?: return false
        val start = Api.parseStamp(s.optString("start")) ?: return false
        return s.optString("closed_at").let { it.isBlank() || it == "null" } && now - start < 16 * 3600_000L
    }

    fun saveSession(c: Context, s: JSONObject?) {
        p(c).edit().putString(KEY, s?.toString() ?: "").apply()
        version.value++
    }

    /** GET /out's {session, last}: the phone's copy follows. */
    fun saveState(c: Context, j: JSONObject) {
        saveSession(c, j.optJSONObject("session"))
        j.optJSONObject("last")?.let { p(c).edit().putString(LAST, it.toString()).apply() }
        version.value++
    }

    /** Last night's summary, until he has seen it on the Plan page (shown for a day). */
    fun unseenSummary(c: Context, now: Long = System.currentTimeMillis()): JSONObject? {
        val l = runCatching { JSONObject(p(c).getString(LAST, "") ?: "") }.getOrNull() ?: return null
        val closed = Api.parseStamp(l.optString("closed_at")) ?: return null
        if (now - closed > 24 * 3600_000L || p(c).getString(SEEN, "") == l.optString("id")) return null
        return l.takeIf { it.optString("summary").isNotBlank() }
    }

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
}

/** The Plan page's line while a night is on (or the morning after, with the summary). */
@Composable
fun EatingOutBanner(slim: Boolean = false, onOpen: () -> Unit) {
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
 * The night out: sit down, add each course as it lands (planned like any meal, in restaurant mode),
 * drinks on the Drinks tab join it, the 3 h check, leaving (walk home or a lift) and closing.
 * [planCourse] hands a course to the planner and shows the Plan page; [toDrinks] opens Drinks.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EatingOutScreen(planCourse: () -> Unit, toDrinks: () -> Unit) {
    val c = LocalContext.current
    val api = remember { Api(c) }
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme
    EatingOut.version.collectAsState().value
    var err by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var place by remember { mutableStateOf("") }
    var course by remember { mutableStateOf("") }
    var photo by remember { mutableStateOf<Bitmap?>(null) }
    var leaving by remember { mutableStateOf<JSONObject?>(null) }
    var walkMin by remember { mutableStateOf(30) }
    var last by remember { mutableStateOf<JSONObject?>(null) }

    val shot = remember {
        val f = java.io.File(c.cacheDir, "photos").apply { mkdirs() }.resolve("course.jpg")
        androidx.core.content.FileProvider.getUriForFile(c, "${c.packageName}.files", f) to f
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> if (ok) photo = decode(shot.second) }

    fun run(f: suspend () -> Unit) {
        if (busy) return
        busy = true; err = null
        scope.launch { runCatching { f() }.onFailure { err = it.message }; busy = false }
    }
    LaunchedEffect(Unit) {
        runCatching { api.out() }.onSuccess { j ->
            EatingOut.saveState(c, j); last = j.optJSONObject("last")
            EatingOut.armChecks(c, j.optJSONObject("session"))
        }.onFailure { err = it.message }
    }

    val s = EatingOut.session(c)?.takeIf { EatingOut.active(c) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        if (s == null) {
            Text("Sat down somewhere?", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 12.dp))
            Text("Bolus each course as it comes, with the fatty part as a slow meal. A 3 h check follows, and leaving sets up the walk home.",
                style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            OutlinedTextField(place, { place = it.take(80) }, Modifier.fillMaxWidth().padding(top = 14.dp), singleLine = true,
                label = { Text("Where (optional)") })
            Button(onClick = { run { val j = api.outStart(place.trim()); EatingOut.saveSession(c, j.optJSONObject("session"))
                EatingOut.armChecks(c, j.optJSONObject("session")) } },
                enabled = !busy, modifier = Modifier.fillMaxWidth().padding(top = 12.dp).height(56.dp)) {
                Text("Start eating out", style = MaterialTheme.typography.titleSmall)
            }
            last?.optString("summary")?.takeIf { it.isNotBlank() }?.let {
                Text("LAST TIME", style = MaterialTheme.typography.labelMedium, letterSpacing = 1.2.sp, color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp, top = 22.dp, bottom = 6.dp))
                Text(it, style = MaterialTheme.typography.bodyMedium)
            }
            err?.let { Text(it, color = cs.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp)) }
            return@Column
        }

        // The night so far
        Text("Eating out" + (placeOf(s)?.let { " at $it" } ?: ""), style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
        Text("Sat down at ${clock(s.optString("start"))}", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)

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

        // Courses and drinks so far
        val courses = EatingOut.courses(s)
        val drinks = EatingOut.drinks(s)
        if (courses.isNotEmpty() || drinks.isNotEmpty()) {
            Text("SO FAR", style = MaterialTheme.typography.labelMedium, letterSpacing = 1.2.sp, color = cs.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp, top = 20.dp, bottom = 6.dp))
            Surface(shape = RoundedCornerShape(20.dp), color = cs.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                Column {
                    val rows = courses.map { it to true } + drinks.map { it to false }
                    rows.sortedBy { it.first.optString("at") }.forEachIndexed { i, (r, isCourse) ->
                        if (i > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = cs.outlineVariant.copy(alpha = 0.4f))
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                            Text(clock(r.optString("at")), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant,
                                modifier = Modifier.width(52.dp))
                            Column(Modifier.weight(1f)) {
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
                        }
                    }
                }
            }
        }
        OutlinedButton(onClick = toDrinks, modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) {
            Icon(painterResource(R.drawable.sc_drink), null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Log a drink")
        }

        // The 3 h check
        val check = s.optJSONArray("checks").objects().firstOrNull()
        val checkText = check?.optString("text") ?: s.optString("check_now").takeIf { it.isNotBlank() && it != "null" }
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
        val leftAlready = s.optString("left_at").let { a -> a.isNotBlank() && a != "null" }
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
            Text("Left at ${clock(s.optString("left_at"))}" + if (s.optBoolean("walking")) ", walking" else "",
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

        TextButton(onClick = { run { val j = api.outClose(); EatingOut.saveState(c, j); last = j.optJSONObject("last"); leaving = null } },
            enabled = !busy, modifier = Modifier.padding(top = 16.dp)) { Text("End the night") }
        Text("It ends by itself at 10:00 tomorrow, with how the night went.", style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant, modifier = Modifier.padding(start = 12.dp))
    }
}

/** "45" or "12.5" from a JSON number, null when missing. */
private fun num(j: JSONObject, k: String): String? {
    if (!j.has(k) || j.isNull(k)) return null
    val d = j.optDouble(k); if (d.isNaN()) return null
    return if (d % 1.0 == 0.0) d.toInt().toString() else "%.1f".format(d)
}
