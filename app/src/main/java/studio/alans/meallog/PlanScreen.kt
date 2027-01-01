package studio.alans.meallog

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Surface
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/** The steps the - and + on the Eating row go through; any other time comes from the clock picker. */
private val EAT_STEPS = listOf(0, 5, 10, 15, 20, 30, 45, 60, 90, 120)

/**
 * "I'm about to have this": text and/or a photo of the plate or menu -> the CamAPS entry from the
 * server's planner. The answer arms its own reminders: the bolus (cancelled by the bolus itself)
 * and any later step (Boost, slow carbs). Each shows with an X. The plan is kept until an hour
 * after its eating time (Alan, 7 Nov: an old meal shouldn't greet him at the next one).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlanScreen(start: PlanStart?, go: (Page) -> Unit = {}) {
    val c = LocalContext.current
    val api = remember { Api(c) }
    val p = remember { Prefs(c) }
    val scope = rememberCoroutineScope()
    var field by remember { mutableStateOf(TextFieldValue(start?.text ?: "")) }
    val text = field.text
    val focus = remember { FocusRequester() }
    var eatIn by remember { mutableStateOf(0) }
    var photo by remember { mutableStateOf<Bitmap?>(null) }
    var plan by remember {
        mutableStateOf(runCatching {
            if (p.planJson.isNotBlank()) Plan.of(JSONObject(p.planJson)).takeIf { fresh(it) } else null
        }.getOrNull())
    }
    // The run itself lives in PlanRun (a foreground service holds it up), so leaving the app, the screen
    // going off or Android rebuilding this page no longer loses it (Alan, 3 Dec 2026).
    val run = PlanRun.state.collectAsState().value
    val busy = run?.busy == true
    val finished = PlanRun.finished.collectAsState().value
    // Voice: the words land after whatever was already typed, live as he talks.
    var voiceBase by remember { mutableStateOf<String?>(null) }
    val voice = rememberVoice { said, partial ->
        val base = voiceBase ?: field.text.trimEnd().also { voiceBase = it }
        val t = listOf(base, said).filter { it.isNotBlank() }.joinToString(" ")
        field = TextFieldValue(t, TextRange(t.length))
        if (!partial) voiceBase = null
    }
    var error by remember { mutableStateOf<String?>(null) }
    Reminders.version.collectAsState().value   // redraw when reminders change

    // Full-size photo through a FileProvider (the preview contract only gives a thumbnail, too small to judge portions).
    val shot = remember {
        val f = java.io.File(c.cacheDir, "photos").apply { mkdirs() }.resolve("plan.jpg")
        androidx.core.content.FileProvider.getUriForFile(c, "${c.packageName}.files", f) to f
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        if (ok) photo = decode(shot.second)
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        if (uri != null) photo = c.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
    }
    LaunchedEffect(start) { if (start?.camera == true) { plan = null; camera.launch(shot.first) } }
    // From the bolus alarm: Run in CamAPS straight away, or his "Did you eat it all?" answer
    LaunchedEffect(start) {
        val pl = plan ?: return@LaunchedEffect
        if (start?.run == true) {
            val cal = java.util.Calendar.getInstance()
            val key = pl.asked.lines().first() + "|" + (pl.session ?: "") + "|" + pl.madeAt
            error = FxRunPlan.open(c, FxRunPlan.build(Camaps.view(pl), cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 +
                cal.get(java.util.Calendar.MINUTE), key, FxRunPlan.laterSupported(c)))
        }
        when (start?.ate) {
            "all" -> BolusCheck.setAte(c, "all")
            "half", "quarter" -> BolusCheck.adopt(c, start.ate)
        }
    }

    fun newMeal() {
        plan = null; p.planJson = ""; p.planSummary = ""; p.planCarbs = -1f
        field = TextFieldValue(""); photo = null; error = null; eatIn = 0
        scope.launch { kotlinx.coroutines.delay(150); runCatching { focus.requestFocus() } }
    }
    // Let an old plan go by itself, but never under his fingers (typing a reply or waiting on one).
    LaunchedEffect(plan) {
        while (plan != null) {
            kotlinx.coroutines.delay(60_000)
            val pl = plan ?: break
            if (!fresh(pl) && !busy && field.text.isBlank() && photo == null) { plan = null; p.planJson = "" }
        }
    }

    // The planner's questions and his own words are one form with one button (Alan, 29 Dec 2026: each button sent
    // only its own half). Ticks are kept while a reply runs or fails, and go when a new plan answers them.
    val form = remember(plan) { plan?.takeIf { it.menu == null }?.let { Camaps.view(it) } }
    var picked by remember(plan?.asked, form?.asks) { mutableStateOf(mapOf<Int, String>()) }

    /** Puts words in the box after anything he has already typed, never over it. */
    fun prefill(t: String) {
        val all = listOf(field.text.trimEnd(), t).filter { it.isNotBlank() }.joinToString("\n")
        field = TextFieldValue(all, TextRange(all.length))
        scope.launch { kotlinx.coroutines.delay(100); runCatching { focus.requestFocus() } }
    }

    fun send(said: String? = null) {
        val t = said?.trim() ?: replyText(form?.asks.orEmpty(), picked, photo != null, text)
        val img = if (said != null) null else photo
        if (t.isEmpty() && img == null) return
        val previous = plan
        error = null
        PlanRun.start(c, t, img?.let(::jpeg), previous, if (previous == null) eatIn
            else previous.takeIf { it.shiftMs != 0L }?.let { ((it.eatAt - System.currentTimeMillis()) / 60_000L).toInt().coerceIn(0, 240) })
    }
    // A run finished (here or while he was away): the saved plan is the answer.
    LaunchedEffect(finished) {
        if (finished == 0) return@LaunchedEffect
        val pl = runCatching { Plan.of(JSONObject(p.planJson)) }.getOrNull()?.takeIf { fresh(it) } ?: return@LaunchedEffect
        if (plan?.madeAt != pl.madeAt) { plan = pl; field = TextFieldValue(""); photo = null }
    }
    // It failed: say why and give him his words back to try again.
    LaunchedEffect(run?.error) {
        val r = run ?: return@LaunchedEffect
        val e = r.error ?: return@LaunchedEffect
        error = e
        // his ticks and photo are still on the form: putting them in the box too would send them twice
        if (field.text.isBlank() && picked.isEmpty() && photo == null && r.text.isNotBlank()) field = TextFieldValue(r.text, TextRange(r.text.length))
        PlanRun.dismissError()
    }

    // He started cooking and is eating later than he said: the plan and its reminders move with him.
    fun shift(ms: Long) {
        val pl = plan ?: return
        Reminders.shift(c, Reminders.open(c).filter { it.setAt >= pl.madeAt - 5000 && it.meal == 0L }.map { it.id }, ms)
        val n = pl.copy(shiftMs = pl.shiftMs + ms)
        plan = n; p.planJson = n.json().toString()
        Reminders.open(c).firstOrNull { it.bolus && it.setAt >= pl.madeAt - 5000 }?.let { runCatching { BolusCheck.arm(c, n, it.at) } }
    }
    /** "I've started eating": the bolus (and the later eat-relative steps) count from this bite, like +10/+20. */
    fun started() {
        val pl = plan ?: return
        val now = System.currentTimeMillis()
        val withAnchor = pl.copy(startedAt = now)
        plan = withAnchor; p.planJson = withAnchor.json().toString()
        shift(PlanTimeline.startedShift(now, pl.eatAt))
    }
    // Stay under 10 coach (10 Dec 2026): an option or Undo replaces the plan with the server's version of it,
    // the old plan's reminders go and the new ones are armed; Keep my plan only records the choice.
    var coachBusy by remember { mutableStateOf(false) }
    var noWalk by remember { mutableStateOf(false) }
    fun coachApply(option: String) {
        val pl = plan ?: return
        coachBusy = true
        scope.launch {
            try {
                val j = api.coachApply(pl.session, option, (pl.shiftMs / 60_000L).toInt())   // keeps his Later move
                val n = Plan.of(j, pl.asked, System.currentTimeMillis()).copy(coachKept = option == "original")
                Reminders.open(c).filter { it.setAt >= pl.madeAt - 5000 && it.meal == 0L }.forEach { Reminders.cancel(c, it.id) }
                armPlan(c, n)
                plan = n; p.planJson = n.json().toString(); p.planAt = n.madeAt; p.planCarbs = (n.carbs ?: -1.0).toFloat()
            } catch (e: Exception) { error = e.message }
            coachBusy = false
        }
    }
    fun coachKeep() {
        val pl = plan ?: return
        val n = pl.copy(coachKept = true)
        plan = n; p.planJson = n.json().toString()
        scope.launch { runCatching { api.coachChoice(pl.session, "original") } }
    }
    fun coachChange() {
        val pl = plan ?: return
        val n = pl.copy(coachKept = false)
        plan = n; p.planJson = n.json().toString()
    }
    fun notEating() {
        val pl = plan ?: return
        Reminders.open(c).filter { it.setAt >= pl.madeAt - 5000 && it.meal == 0L }.forEach { Reminders.cancel(c, it.id) }
        BolusCheck.clear(c, "cancelled")
        newMeal()
    }

    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        CareLinesBar()   // Dexcom G7 and pump site life, two slim lines (9 Dec 2026)
        val pl = plan
        EatingOutBanner(slim = pl != null, summary = pl == null) { go(Page.Out) }
        TestDayBanner(pl, busy, onStart = { send(it) }, go = go)   // test days by state (10 Dec 2026)
        if (pl == null && !busy) AfterLowCard { go(Page.Hypo) }
        if (pl == null) {
            if (!busy) {
                Text(askFor(System.currentTimeMillis() + eatIn * 60_000L), style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp, bottom = 14.dp))
                NutrientStrip()
            }
        } else {
            if (pl.menu != null) MenuPicks(pl, onPick = { send("I'll have: $it") }, onChange = {
                // his own version of a pick: the order in the box, cursor at the end, to edit and Send
                val t = "I'll have: $it, but "
                field = TextFieldValue(t, TextRange(t.length))
                scope.launch { kotlinx.coroutines.delay(100); runCatching { focus.requestFocus() } }
            })
            else PlanResult(pl, onShift = ::shift, onNotEating = ::notEating,
                coach = { cv -> CoachView.of(pl.coach)?.let { v ->
                    CoachBlock(v, pl.coachKept, rough = cv.rough && (cv.asks.isNotEmpty() || cv.need != null), busy = coachBusy,
                        noWalk = noWalk, onUse = ::coachApply, onKeep = ::coachKeep, onChange = ::coachChange,
                        onUndo = { coachApply("original") },
                        onNoWalk = { noWalk = true; scope.launch { runCatching { api.coachChoice(pl.session, "no_walk") } } })
                } },
                onStarted = ::started, focusBolus = start?.bolus != null,
                onFix = { t -> prefill(t.replaceFirstChar { it.uppercase() }) })
            Spacer(Modifier.height(12.dp))
        }

        if (busy) {
            PlanProgress(run!!.asking, run.stages, run.startedAt, photoSent = run.photo || run.stages.firstOrNull() == "Looking at the photo",
                reply = run.reply, serverExpected = run.expected, onCancel = { PlanRun.cancel(c) })
            return@Column
        }
        val asking = form != null && form.hasForm
        if (pl != null && !asking) {
            Text(if (pl.menu != null) "Something else?" else if (courseNumber(pl) != null) "Change this course" else "Change this plan", style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, top = 4.dp, bottom = 6.dp))
        }
        val canSend = text.isNotBlank() || photo != null || picked.isNotEmpty()
        val cs = MaterialTheme.colorScheme
        // One composer card: the planner's questions if it has any, the photo, the words, then photo / mic on the left and Plan it on the right.
        Surface(shape = RoundedCornerShape(24.dp), color = cs.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
            Column {
                if (form != null && asking) {
                    Questions(form, picked, hasPhoto = photo != null, onPick = { picked = it },
                        onPhoto = { camera.launch(shot.first) },
                        onWeight = { what -> prefill("${what.replaceFirstChar { it.uppercase() }}: ") })
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = cs.outlineVariant.copy(alpha = 0.4f))
                }
                photo?.let { b ->
                    Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 12.dp), verticalAlignment = Alignment.Top) {
                        Image(b.asImageBitmap(), "Photo to send", Modifier.weight(1f).heightIn(max = 200.dp).clip(RoundedCornerShape(12.dp)),
                            contentScale = ContentScale.Crop)
                        IconButton(onClick = { photo = null }) { Icon(Icons.Default.Close, "Remove photo") }
                    }
                }
                TextField(field, { field = it; voiceBase = null }, Modifier.fillMaxWidth().focusRequester(focus),
                    minLines = if (pl == null) 2 else 1, maxLines = 6,
                    textStyle = MaterialTheme.typography.bodyLarge,
                    colors = TextFieldDefaults.colors(focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent, disabledContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent),
                    // the keyboard's Enter key is Send (Alan, 11 Nov: no more closing the keyboard to find the button)
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { if (canSend) send() }),
                    placeholder = {
                        Text(when {
                            voice.listening -> "Listening…"
                            pl == null -> "A chicken sandwich and Taytos, or a restaurant"
                            pl.menu != null -> "What you'll have, or what you don't fancy"
                            asking -> "Anything to add or change?"
                            else -> "Answer or change it, like a 30g bag"
                        }, color = cs.onSurfaceVariant.copy(alpha = 0.6f))
                    },
                    trailingIcon = if (text.isNotEmpty() && !voice.listening) {
                        { IconButton(onClick = { field = TextFieldValue(""); voiceBase = null }) { Icon(Icons.Default.Close, "Clear") } }
                    } else null)
                Row(verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(start = 6.dp, end = 8.dp, bottom = 8.dp)) {
                    IconButton(onClick = { camera.launch(shot.first) }) {
                        Icon(painterResource(R.drawable.sc_camera), "Camera", tint = cs.onSurfaceVariant)
                    }
                    IconButton(onClick = { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                        Icon(painterResource(R.drawable.ic_image), "Photo from gallery", tint = cs.onSurfaceVariant)
                    }
                    MicButton(voice)
                    Spacer(Modifier.weight(1f))
                    Button(onClick = { send() }, enabled = canSend, modifier = Modifier.height(44.dp),
                        contentPadding = PaddingValues(start = 18.dp, end = 14.dp)) {
                        Text(if (pl == null) "Plan it" else if (pl.menu != null) "Send" else "Update plan", style = MaterialTheme.typography.titleSmall)
                        Spacer(Modifier.width(6.dp))
                        Icon(Icons.AutoMirrored.Filled.Send, null, Modifier.size(18.dp))
                    }
                }
            }
        }
        (voice.error ?: error)?.let {
            Text(it, color = cs.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp, start = 4.dp))
        }
        if (pl == null) {
            WhenRow(eatIn) { eatIn = it }
            if (text.isBlank() && photo == null) {
                UsualPicks(System.currentTimeMillis() + eatIn * 60_000L) { q ->
                    field = TextFieldValue(q.label, TextRange(q.label.length))
                    scope.launch { kotlinx.coroutines.delay(100); runCatching { focus.requestFocus() } }
                }
                // the other ways in: a night out, a low, and the experiments
                FlowRow(Modifier.padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!EatingOut.active(c) && !EatingOut.planned(c)) FilledTonalButton(onClick = { go(Page.Out) }) { Text("Eating out") }
                    OutlinedButton(onClick = { go(Page.Hypo) }) { Text("Treat a low") }
                    OutlinedButton(onClick = { go(Page.Experiments) }) { Text("Experiments") }
                }
            }
        }
        if (pl != null) {
            PlanDetails(pl)
            NightOutSummary()   // under the plan, so the CamAPS card stays above the fold
            // On a night out the next thing is the next course, planned from the night's page (restaurant mode).
            val nightOut = courseNumber(pl) != null && EatingOut.active(c)
            OutlinedButton(onClick = { if (nightOut) go(Page.Out) else newMeal() },
                modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp).height(52.dp)) {
                Icon(Icons.Default.Add, null, Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (nightOut) "Add the next course" else "Plan a new meal", style = MaterialTheme.typography.titleSmall)
            }
        }
    }
}

/** The mic: tap to talk, tap again to stop. A ring swells with his voice while it listens. */
@Composable
private fun MicButton(v: VoiceState) {
    val cs = MaterialTheme.colorScheme
    val ring by animateFloatAsState(if (v.listening) 1f + v.level * 0.35f else 1f, label = "mic")
    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(48.dp)) {
        if (v.listening) Box(Modifier.size(40.dp).graphicsLayer { scaleX = ring; scaleY = ring }
            .clip(CircleShape).background(cs.error.copy(alpha = 0.25f)))
        if (v.listening) FilledIconButton(onClick = { v.toggle() }, Modifier.size(40.dp),
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = cs.error, contentColor = cs.onError)) {
            Icon(painterResource(R.drawable.ic_mic), "Stop listening")
        } else IconButton(onClick = { v.toggle() }) {
            Icon(painterResource(R.drawable.ic_mic), "Speak", tint = cs.onSurfaceVariant)
        }
    }
}

/** "What's for lunch?" by the time he'll be eating. */
private fun askFor(at: Long): String {
    val h = java.util.Calendar.getInstance().apply { timeInMillis = at }.get(java.util.Calendar.HOUR_OF_DAY)
    return when (h) {
        in 5..10 -> "What's for breakfast?"
        in 11..14 -> "What's for lunch?"
        in 17..21 -> "What's for dinner?"
        else -> "What are you eating?"
    }
}

/** 20 min / 1 h / 1 h 30 min */
private fun mins(m: Int): String = when {
    m < 60 -> "$m min"
    m % 60 == 0 -> "${m / 60} h"
    else -> "${m / 60} h ${m % 60} min"
}

/** A clock time picked for today (or tomorrow, if that time is long gone). */
private fun clockToday(hour: Int, minute: Int, now: Long = System.currentTimeMillis()): Long {
    val cal = java.util.Calendar.getInstance().apply {
        timeInMillis = now; set(java.util.Calendar.HOUR_OF_DAY, hour); set(java.util.Calendar.MINUTE, minute)
        set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
    }
    if (cal.timeInMillis < now - 6 * 3600_000L) cal.add(java.util.Calendar.DAY_OF_YEAR, 1)
    return cal.timeInMillis
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TimeDialog(initial: Long, title: String, onPick: (Long) -> Unit, onDismiss: () -> Unit) {
    val cal = remember { java.util.Calendar.getInstance().apply { timeInMillis = initial } }
    val st = rememberTimePickerState(cal.get(java.util.Calendar.HOUR_OF_DAY), cal.get(java.util.Calendar.MINUTE), is24Hour = true)
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { TimePicker(st) } },
        confirmButton = { TextButton(onClick = { onPick(clockToday(st.hour, st.minute)) }) { Text("Set") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

/** When he'll start eating: one line, - and + to nudge, tap it for a clock. Replaces the row of chips. */
@Composable
private fun WhenRow(eatIn: Int, onChange: (Int) -> Unit) {
    val cs = MaterialTheme.colorScheme
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(20_000); now = System.currentTimeMillis() } }
    var picking by remember { mutableStateOf(false) }
    Surface(onClick = { picking = true }, shape = RoundedCornerShape(20.dp), color = cs.surfaceContainer,
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_schedule), null, Modifier.size(22.dp), tint = cs.primary)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text("Eating", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(if (eatIn == 0) "Now" else "In ${mins(eatIn)}", style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold)
                    if (eatIn > 0) Text("  ${Api.hhmm(now + eatIn * 60_000L)}", style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurfaceVariant)
                }
            }
            FilledTonalIconButton(onClick = { onChange(EAT_STEPS.lastOrNull { it < eatIn } ?: 0) }, enabled = eatIn > 0) {
                Icon(painterResource(R.drawable.ic_minus), "Sooner")
            }
            Spacer(Modifier.width(4.dp))
            FilledTonalIconButton(onClick = { onChange(EAT_STEPS.firstOrNull { it > eatIn } ?: (eatIn + 30).coerceAtMost(240)) },
                enabled = eatIn < 240) {
                Icon(Icons.Default.Add, "Later")
            }
        }
    }
    if (picking) TimeDialog(now + eatIn * 60_000L, "Start eating at", onPick = { t ->
        onChange(((t - System.currentTimeMillis() + 30_000L) / 60_000L).toInt().coerceIn(0, 240)); picking = false
    }, onDismiss = { picking = false })
}

/** His usual meals around that time, from the phone's cache (no wait). Tapping one fills the box to edit or send. */
@Composable
private fun UsualPicks(at: Long, onPick: (QuickPick) -> Unit) {
    val c = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val v = QuickPicks.version.collectAsState().value
    val picks = remember(at / 600_000L, v) { QuickPicks.near(c, at) }
    if (picks.isEmpty()) return
    Text("YOUR USUAL AROUND ${Api.hhmm(at - at % 1_800_000L)}", style = MaterialTheme.typography.labelMedium,
        letterSpacing = 1.2.sp, color = cs.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, top = 22.dp, bottom = 8.dp))
    Surface(shape = RoundedCornerShape(20.dp), color = cs.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column {
            picks.forEachIndexed { i, q ->
                if (i > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = cs.outlineVariant.copy(alpha = 0.4f))
                Row(Modifier.fillMaxWidth().clickable { onPick(q) }.padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(q.label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("About ${q.carbs} g carbs" + if (q.times > 1) "  ·  had it ${q.times} times" else "",
                            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    }
                    Icon(painterResource(R.drawable.ic_north_west), "Use this", Modifier.size(18.dp), tint = cs.onSurfaceVariant)
                }
            }
        }
    }
}

/**
 * When the planned meal starts, with a way out when cooking runs long (Alan, 13 Nov: he tapped
 * Eating now, started cooking, and the reminders went off at the stove). +10 / +20 or a clock moves
 * the plan and every reminder it set; "Not eating after all" drops them.
 * Since 16 Nov it is the header line of the CamAPS card (the time belongs with what to type), so it
 * draws in the card's colours with no surface of its own.
 */
@Composable
private fun MealTime(pl: Plan, onShift: (Long) -> Unit, onNotEating: () -> Unit) {
    val ink = LocalContentColor.current
    var picking by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val later = ButtonDefaults.textButtonColors(contentColor = ink)
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(R.drawable.ic_schedule), null, Modifier.size(20.dp), tint = ink.copy(alpha = 0.8f))
        Spacer(Modifier.width(8.dp))
        Text("Eating ", style = MaterialTheme.typography.bodyLarge, color = ink.copy(alpha = 0.8f))
        Text(Api.hhmm(pl.eatAt), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        if (pl.shiftMs != 0L) Text("  moved", style = MaterialTheme.typography.bodySmall, color = ink.copy(alpha = 0.7f))
        Spacer(Modifier.weight(1f))
        TextButton(onClick = { onShift(10 * 60_000L) }, colors = later, contentPadding = PaddingValues(horizontal = 10.dp),
            modifier = Modifier.semantics { contentDescription = "Eating 10 min later" }) { Text("+10", fontWeight = FontWeight.SemiBold) }
        TextButton(onClick = { onShift(20 * 60_000L) }, colors = later, contentPadding = PaddingValues(horizontal = 10.dp),
            modifier = Modifier.semantics { contentDescription = "Eating 20 min later" }) { Text("+20", fontWeight = FontWeight.SemiBold) }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "More", tint = ink) }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem(text = { Text("Pick a time") }, onClick = { menu = false; picking = true })
                DropdownMenuItem(text = { Text("Not eating after all") }, onClick = { menu = false; onNotEating() })
            }
        }
    }
    if (picking) TimeDialog(pl.eatAt, "Start eating at", onPick = { t ->
        picking = false; onShift(t - pl.eatAt)
    }, onDismiss = { picking = false })
}

/** Every stage the planner reports, in its usual order, for the checklist while he waits. */
private val STAGE_ORDER = listOf("Looking at the photo", "Reading your meal", "Finding the menu", "Reading the menu",
    "Checking your glucose", "Checking insulin on board", "Reading your pump settings", "Reading recent notes",
    "Checking how similar meals went", "Checking your food likes", "Reading notes", "Saving a note", "Putting it together")

/**
 * While the planner works: what it's doing now (live from the server), what it has done, a bar
 * that fills over the usual time (the server's figure from his recent plans of this kind, ~2 min once it
 * looks for a menu) and a clock. Cancel just stops waiting.
 */
@Composable
private fun PlanProgress(asking: String, stages: List<String>, startedAt: Long, photoSent: Boolean, reply: Boolean,
                         serverExpected: Int = 0, onCancel: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(startedAt) { while (true) { now = System.currentTimeMillis(); kotlinx.coroutines.delay(250) } }
    val secs = ((now - startedAt) / 1000).coerceAtLeast(0)
    val menu = stages.any { it.contains("menu") }
    val expected = PlanRun.expectedSecs(menu, photoSent, reply, serverExpected)
    // eases towards the end and never gets there until the answer does
    val frac = (1f - kotlin.math.exp(-(now - startedAt) / 1000f / expected * 1.6f)).coerceIn(0.03f, 0.95f)
    val bar by animateFloatAsState(frac, label = "plan")
    val current = stages.lastOrNull() ?: if (photoSent) "Looking at the photo" else "Reading your meal"
    val done = stages.distinct().filter { it != current }
        .sortedBy { STAGE_ORDER.indexOf(it).let { i -> if (i < 0) 99 else i } }

    Card(Modifier.fillMaxWidth().padding(top = 8.dp), shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerHigh)) {
        Column(Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (reply) "Updating the plan" else "Planning", style = MaterialTheme.typography.labelLarge,
                    color = cs.primary, modifier = Modifier.weight(1f))
                Text("%d:%02d".format(secs / 60, secs % 60), style = MaterialTheme.typography.labelLarge,
                    color = cs.onSurfaceVariant)
            }
            Text(asking.lines().filter { it.isNotBlank() }.joinToString("  ·  "), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
            LinearProgressIndicator(progress = { bar }, modifier = Modifier.fillMaxWidth().padding(top = 14.dp).height(6.dp)
                .clip(RoundedCornerShape(3.dp)))
            Column(Modifier.padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                (done + current).forEach { st ->
                    val active = st == current
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                            if (active) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            else Icon(Icons.Default.Check, null, Modifier.size(18.dp), tint = cs.primary)
                        }
                        Spacer(Modifier.width(10.dp))
                        Text(st, style = MaterialTheme.typography.bodyMedium,
                            color = if (active) cs.onSurface else cs.onSurfaceVariant,
                            fontWeight = if (active) FontWeight.Medium else FontWeight.Normal)
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 10.dp)) {
                Text(if (secs < expected) "Usually about ${if (menu) "2 min" else "${expected.toInt()} s"}"
                    else "Taking a bit longer than usual",
                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.weight(1f))
                TextButton(onClick = onCancel) { Text("Cancel") }
            }
        }
    }
}

/** Which course of the night this plan is (the server's copy of the night includes it), or null for a meal. */
internal fun courseNumber(pl: Plan): Int? = pl.eatingOut?.let { EatingOut.courses(it).size }?.takeIf { it > 0 }

/** A plan holds until an hour after he planned to start eating. */
private fun fresh(pl: Plan): Boolean =
    System.currentTimeMillis() < pl.eatAt + 60 * 60_000L

/** Arms the plan's reminders: the bolus (or a 10 min "did you bolus?" check when it's now) and later steps. */
internal fun armPlan(c: android.content.Context, pl: Plan) {
    val what = listOfNotNull(pl.summary.takeIf { it.isNotBlank() }, pl.carbs?.let { "${it.toInt()} g" }).joinToString(", ")
    val b = pl.bolusInMin
    if (b != null) {
        val r = if (b > 0) Reminders.add(c, b, what, bolus = true)
            else Reminders.add(c, 10, "$what (did you bolus?)", bolus = true)
        runCatching { BolusCheck.arm(c, pl, r.at) }   // the live check's background looks, ahead of the ring
    }
    pl.steps.forEach { Reminders.add(c, it.inMin, it.text, bolus = false, cond = it.cond ?: GlucoseCheck.parse(it.text),
        key = it.key, closeIf = it.closeIf, action = it.action?.toString().orEmpty()) }
    // A rough guess pushes for more (Alan, 16 Nov 2026): a quiet nudge a few minutes before he eats if he
    // hasn't answered. Answering replaces the plan, which cancels this with the plan's other reminders.
    val cv = Camaps.view(pl)
    if (cv.rough && (cv.asks.isNotEmpty() || cv.need != null)) {
        val inMin = ((pl.eatInMin ?: 0) - 2).coerceIn(3, 10)
        Reminders.add(c, inMin, "Rough guess so far" + (cv.range?.let { " ($it)" } ?: "") +
            ". A couple of taps on the Plan page would firm it up.", bolus = false, cond = null)
    }
}

/** True for an answer that means a photo ("Add a photo", or "Sending a photo" from an older server): it opens the camera. */
internal fun isPhotoOption(o: String) = o.contains("photo", ignoreCase = true)

/**
 * Everything on the form as one message: a line for each question he ticked, then his own words. A photo answers the
 * question that asked for one, unless he ticked something else there. Pure (tests).
 */
internal fun replyText(asks: List<Ask>, picked: Map<Int, String>, hasPhoto: Boolean, typed: String): String =
    (asks.mapIndexedNotNull { i, a ->
        picked[i]?.let { "${a.q} $it" } ?: if (hasPhoto && a.options.any(::isPhotoOption)) "${a.q} Photo attached" else null
    } + typed.trim()).filter { it.isNotBlank() }.joinToString("\n")

/** The planner's questions as tappable answers, at the top of the composer card. Taps only tick: the card's one
 *  button sends them with whatever he typed and any photo. A photo answer opens the camera. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Questions(cv: CamapsView, picked: Map<Int, String>, hasPhoto: Boolean, onPick: (Map<Int, String>) -> Unit,
                      onPhoto: () -> Unit, onWeight: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 12.dp)) {
        if (cv.rough) {
            Text("Rough guess" + (cv.range?.let { ": $it" } ?: ""), style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold)
            Text("The plan works as it is. A tap or two firms it up.", style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant)
        } else {
            Text("To firm it up", style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant)
        }
        if (cv.asks.isEmpty()) cv.question?.let {
            Text(it, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 2.dp))
        }
        cv.asks.forEachIndexed { i, a ->
            Text(a.q, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(top = if (i == 0 && !cv.rough) 2.dp else 10.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                a.options.forEach { o ->
                    if (isPhotoOption(o)) FilterChip(selected = hasPhoto && picked[i] == null,
                        label = { Text(if (hasPhoto) "Photo added" else "Add a photo") },
                        onClick = { onPick(picked - i); if (!hasPhoto) onPhoto() }, modifier = Modifier.heightIn(min = 40.dp))
                    else FilterChip(selected = picked[i] == o, label = { Text(o) },
                        onClick = { onPick(if (picked[i] == o) picked - i else picked + (i to o)) },
                        modifier = Modifier.heightIn(min = 40.dp))
                }
            }
        }
        cv.need?.let { need ->
            if (!need.startsWith("photo", true)) OutlinedButton(onClick = { onWeight(need) }, modifier = Modifier.padding(top = 10.dp)) {
                Text("Give the ${need.removePrefix("weight of ").let { "weight of $it" }}", maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
            else if (!hasPhoto && cv.asks.none { it.options.any(::isPhotoOption) })
                OutlinedButton(onClick = onPhoto, modifier = Modifier.padding(top = 10.dp)) {
                    Icon(painterResource(R.drawable.sc_camera), null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Add a photo")
                }
        }
    }
}

/**
 * A plan with nothing to do (11 Dec 2026: two neat whiskeys showed an eating time and "Open CamAPS with this
 * plan" with nothing in it). One calm card; the why stays under Details.
 */
@Composable
private fun NothingToDo(cv: CamapsView) {
    val cs = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(24.dp), color = cs.secondaryContainer, contentColor = cs.onSecondaryContainer,
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 18.dp)) {
            Text("Nothing to do", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            Text("No bolus, nothing to set in CamAPS, no checks. Your CGM alarms cover the rest.",
                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp))
            cv.glucose?.let {
                Text("Glucose $it", style = MaterialTheme.typography.bodySmall,
                    color = cs.onSecondaryContainer.copy(alpha = 0.7f), modifier = Modifier.padding(top = 8.dp))
            }
        }
    }
}

/**
 * The plan, calm (Alan, 16 Nov 2026: "it's still overwhelming often"). One accent block: the CamAPS
 * card, with the eating time as its header, the bolus grams as the biggest thing on the page, the
 * other steps as quiet rows and Open CamAPS inside it. Questions sit right under it, at the top of
 * the composer card. Reminders and the breakdown are behind Details further down ([PlanDetails]).
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun PlanResult(pl: Plan, onShift: (Long) -> Unit, onNotEating: () -> Unit, onStarted: () -> Unit = {},
                       focusBolus: Boolean = false, coach: @Composable (CamapsView) -> Unit = {},
                       onFix: (String) -> Unit = {}) {
    val c = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val cv = remember(pl) { Camaps.view(pl) }
    var msg by remember { mutableStateOf<String?>(null) }
    // The bolus FX Watcher saw delivered, kept live: the card says so once it matches this plan.
    val bolusPrefs = remember { Prefs(c) }
    var lastBolus by remember { mutableStateOf(Triple(bolusPrefs.lastBolusAt, bolusPrefs.lastBolusUnits, bolusPrefs.lastBolusCarbs)) }
    DisposableEffect(Unit) {
        val l = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            lastBolus = Triple(bolusPrefs.lastBolusAt, bolusPrefs.lastBolusUnits, bolusPrefs.lastBolusCarbs)
        }
        bolusPrefs.p.registerOnSharedPreferenceChangeListener(l)
        onDispose { bolusPrefs.p.unregisterOnSharedPreferenceChangeListener(l) }
    }
    val plannedCarbs = pl.carbs
    val delivered = plannedCarbs != null && lastBolus.first >= pl.madeAt - 5 * 60_000L &&
        kotlin.math.abs(lastBolus.third - plannedCarbs) <= kotlin.math.max(5.0, plannedCarbs * 0.2)
    // FX Watcher's carb widget offers this plan's bolus carbs (if its "Carbs for CamAPS" is on).
    LaunchedEffect(pl) { Camaps.sharePlanWithFxWatcher(c, pl) }

    // A course on a night out says which (10 Dec 2026: it read as a meal of its own under the eating-out card).
    courseNumber(pl)?.let { n ->
        Text("Course $n", style = MaterialTheme.typography.labelLarge, color = cs.primary, modifier = Modifier.padding(bottom = 2.dp))
    }
    Text(pl.asked.lines().first(), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
        maxLines = 2, overflow = TextOverflow.Ellipsis)
    // Glucose is not repeated here: the card's chip shows it live (10 Dec 2026: "10.3 falling" here, "10.1 High" there).
    val facts = listOfNotNull(cv.mealType?.let { "$it meal" }, "planned ${Api.hhmm(pl.madeAt)}", Api.irishNote(pl.madeAt))
    Text(facts.joinToString("  ·  "), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
        modifier = Modifier.padding(top = 2.dp))
    if (cv.nothing) { NothingToDo(cv); return }
    coach(cv)   // stay under 10 coach: one verdict, the best option, Keep my plan (10 Dec 2026)

    val eat = Api.hhmm(pl.eatAt)
    Surface(shape = RoundedCornerShape(24.dp), color = cs.primaryContainer, contentColor = cs.onPrimaryContainer,
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Column(Modifier.padding(bottom = 16.dp)) {
            // the timeline and the next step, live (Alan, 9 Dec 2026: he kept opening the page to see how long)
            var now by remember { mutableStateOf(System.currentTimeMillis()) }
            LaunchedEffect(pl) { while (true) { now = System.currentTimeMillis(); kotlinx.coroutines.delay(30_000) } }
            Reminders.version.collectAsState().value
            val m = cardModel(c, pl, cv, now, lastBolus.first.takeIf { delivered })
            val scope = rememberCoroutineScope()
            TimelineBlock(m, onStarted = onStarted, onFinished = { scope.launch { BolusCheck.finished(c) } })
            HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = cs.onPrimaryContainer.copy(alpha = 0.14f))
            MealTime(pl, onShift, onNotEating)
            val bring = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
            LaunchedEffect(focusBolus) { if (focusBolus) { kotlinx.coroutines.delay(400); bring.bringIntoView() } }
            cv.steps.forEachIndexed { i, st ->
                HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = cs.onPrimaryContainer.copy(alpha = 0.14f))
                if (st.kind == CamapsStep.Kind.Bolus) {
                    Column(Modifier.bringIntoViewRequester(bring)) {
                        val t = stepTitle(st, i, cv.steps.size)
                        if (i == 0) BolusHero(st.copy(label = t), eat, showTime = m.bolusAt == null) else StepRow(st.copy(label = t, sub = null), eat)
                        BolusChips(m) { ate -> if (ate == "all") BolusCheck.setAte(c, "all") else BolusCheck.adopt(c, ate) }
                    }
                } else StepRow(st.copy(label = stepTitle(st, i, cv.steps.size)), eat)
            }
            val planKey = pl.asked.lines().first() + "|" + (pl.session ?: "") + "|" + pl.madeAt
            fun nowMin(): Int { val cal = java.util.Calendar.getInstance(); return cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE) }
            val laterOk = remember { FxRunPlan.laterSupported(c) }
            val fx = remember(pl, cv) { FxRunPlan.build(cv, nowMin(), planKey, laterOk) }
            if (delivered) {
                Text("Bolus delivered at " + Api.hhmm(lastBolus.first),
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp))
                Text("That is this plan done. Nothing more to run.", style = MaterialTheme.typography.bodySmall,
                    color = cs.onPrimaryContainer.copy(alpha = 0.7f),
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 2.dp))
            } else if (fx.hasSteps) {
                // built again at the tap, so "Boost starts now" is judged by the time it is tapped
                // the live check said add glucose (rule 3): the run taps glucose in the calculator too
                Button(onClick = { msg = FxRunPlan.open(c, FxRunPlan.build(cv, nowMin(), planKey, laterOk).let { r ->
                    if (BolusCheck.cached(c)?.tap == true && BolusCheck.forPlan(c, pl) != null) r.copy(correction = r.hasMeal) else r }) },
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 4.dp).height(56.dp)) {
                    Text(if (fx.onlyMeal) "Fill CamAPS bolus calculator" else if (fx.hasMeal) "Run in CamAPS, end at the bolus calculator" else "Run in CamAPS", style = MaterialTheme.typography.titleSmall)
                }
                fx.later?.let {
                    Text("$it is planned in CamAPS for you, it starts by itself",
                        style = MaterialTheme.typography.bodySmall, color = cs.onPrimaryContainer.copy(alpha = 0.7f),
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp))
                }
                if (fx.notIncluded.isNotEmpty()) {
                    Text("Not included, do these yourself: " + fx.notIncluded.joinToString(", "),
                        style = MaterialTheme.typography.bodySmall, color = cs.onPrimaryContainer.copy(alpha = 0.7f),
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp))
                }
            }
            if (delivered) {
                // nothing more to offer for this plan
            } else if (fx.hasSteps) {
                OutlinedButton(onClick = { msg = Camaps.openWithOverlay(c, pl) },
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp).height(48.dp)) {
                    Text("Open CamAPS with this plan", style = MaterialTheme.typography.titleSmall)
                }
            } else {
                Button(onClick = { msg = Camaps.openWithOverlay(c, pl) },
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 4.dp).height(56.dp)) {
                    Text("Open CamAPS with this plan", style = MaterialTheme.typography.titleSmall)
                }
            }
        }
    }
    msg?.let {
        Text(it, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center,
            color = cs.error, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
    }
    // what it understood and when each thing kicks in, collapsed until he opens it (14 Dec 2026)
    remember(pl.visual) { MealTimeline.of(pl.visual) }?.let { tv ->
        val gap = if (pl.bolusInMin != null && pl.eatInMin != null) pl.bolusInMin - pl.eatInMin else null
        TimelineCard(tv, if (pl.startedAt > 0) pl.startedAt else pl.eatAt, gap, onFix)
    }
}

/** A menu answer: the planner's top three picks for him, best first. Tapping one plans it. */
@Composable
private fun MenuPicks(pl: Plan, onPick: (String) -> Unit, onChange: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val m = pl.menu ?: return
    val picks = m.optJSONArray("picks") ?: return
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(m.optString("place").ifBlank { "Your picks" }, style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold, maxLines = 2, modifier = Modifier.weight(1f))
        PlannedAt(pl)
    }
    (0 until picks.length()).forEach { i ->
        val k = picks.getJSONObject(i)
        val order = k.optString("order").ifBlank { k.optString("name") }
        // Calmer picks (16 Nov): plain cards, the best one first, no numbered circles.
        Card(modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
            colors = CardDefaults.cardColors(containerColor = if (i == 0) cs.surfaceContainerHigh else cs.surfaceContainer)) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(k.optString("name").replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold)
                    if (order != k.optString("name")) Text(order, style = MaterialTheme.typography.bodyMedium)
                    val facts = listOfNotNull(
                        if (k.has("carbs") && !k.isNull("carbs")) "~${k.optInt("carbs")} g carbs" else null,
                        k.optString("meal_type").takeIf { it.isNotBlank() }?.let { "$it meal" })
                    if (facts.isNotEmpty()) Text(facts.joinToString("  ·  "), style = MaterialTheme.typography.titleSmall,
                        color = cs.onSurfaceVariant)
                    k.optString("why").takeIf { it.isNotBlank() }?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                        Button(onClick = { onPick(order) }) { Text("Have this") }
                        OutlinedButton(onClick = { onChange(order) }) { Text("Change it") }
                    }
                }
            }
        }
    }
    m.optString("source").takeIf { it.startsWith("http") }?.let {
        Text("Menu: " + android.net.Uri.parse(it).host.orEmpty(), style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
    }
}

/** When the plan was made, quietly, where the New meal link used to be. */
@Composable
private fun PlannedAt(pl: Plan) {
    Text(Api.hhmm(pl.madeAt), style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 8.dp))
}

/** The bolus, the one number that matters most: grams big, when in words beside it. */
@Composable
internal fun BolusHero(st: CamapsStep, eat: String, showTime: Boolean = true) {
    val ink = LocalContentColor.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(st.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                color = ink.copy(alpha = 0.8f), modifier = Modifier.weight(1f))
            // only when it isn't the eating time already shown above
            st.time?.takeIf { showTime && it != eat }?.let {
                Text("at $it", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            }
        }
        Row(Modifier.padding(top = 2.dp)) {
            Text(st.value, style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.Bold,
                modifier = Modifier.alignByBaseline())
        }
    }
}

/** "not Meal or snack" (from [Camaps]) is pulled out of a slow step's words to show as its own badge. */
private const val NOT_MEAL = "not Meal or snack"

/**
 * One CamAPS step as a quiet row: the menu words on the left, the thing to type on the right. A slow
 * meal keeps its "Not Meal or snack" badge (11 and 13 Nov: picking Meal or snack led to lows). A
 * glucose check carries its "If ...: then" line in bold words instead of a coloured box.
 */
@Composable
internal fun StepRow(st: CamapsStep, eat: String) {
    val ink = LocalContentColor.current
    val parts = st.sub?.split(" · ").orEmpty()
    val slow = parts.any { it.equals(NOT_MEAL, true) }
    val words = parts.filterNot { it.equals(NOT_MEAL, true) }.toMutableList()
    if (st.kind == CamapsStep.Kind.AddMeal) st.time?.takeIf { it != eat }?.let { words.add(0, "at $it") }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f)) {
            Text(st.label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
            if (slow) {
                Text("Not Meal or snack", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(top = 4.dp).border(1.5.dp, ink, RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 2.dp))
            }
            if (words.isNotEmpty()) {
                Text(words.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = ink.copy(alpha = 0.78f),
                    modifier = Modifier.padding(top = 2.dp))
            }
            if (st.ifText != null || st.thenText != null) {
                Text(buildAnnotatedString {
                    st.ifText?.let {
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                            append("If " + it.replaceFirstChar { ch -> ch.lowercase() } + if (st.thenText != null) ": " else "")
                        }
                    }
                    st.thenText?.let { append(it) }
                }, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 2.dp))
            }
        }
        val value = st.value.takeIf { it.isNotBlank() && it != "–" }
        if (value != null) {
            Spacer(Modifier.width(12.dp))
            Text(value, fontWeight = FontWeight.Bold, style = when (st.kind) {
                CamapsStep.Kind.Bolus, CamapsStep.Kind.AddMeal -> MaterialTheme.typography.headlineSmall
                CamapsStep.Kind.Other -> MaterialTheme.typography.titleMedium
                else -> MaterialTheme.typography.titleLarge
            })
        }
    }
}

/**
 * Everything secondary behind one row: this plan's reminders and the planner's reasoning
 * (classification, breakdown, ratio note). Closed, it still says when the next reminder is, and
 * turns red when one is ringing or was missed.
 */
@Composable
private fun PlanDetails(pl: Plan) {
    val c = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val blocks = (Api.localClocks(pl.text, pl.madeAt) ?: "").replace("**", "").split(Regex("\\n\\s*\\n")).map { it.trim() }.filter { it.isNotEmpty() }
        // Never show the planner's raw JSON line, even if the server couldn't read it (12 Nov).
        .filterNot { it.startsWith("{") && it.endsWith("}") }
    val structured = (pl.camaps?.optJSONArray("steps")?.length() ?: 0) > 0
    // With steps from the planner the "CamAPS entry" block is already shown above as steps.
    val rest = if (structured) blocks.filterNot { it.startsWith("CamAPS", ignoreCase = true) } else blocks
    val mine = Reminders.all(c).filter { it.setAt >= pl.madeAt - 5000 && it.meal == 0L }
    if (rest.isEmpty() && mine.isEmpty()) return
    // An old plan without steps has only the breakdown to show, so it starts open.
    var open by remember(pl) { mutableStateOf(!structured && pl.menu == null) }
    val now = System.currentTimeMillis()
    val live = mine.filter { it.open }.sortedBy { it.at }
    val urgent = when {
        live.any { it.at <= now } -> "A reminder is ringing"
        mine.any { it.state == Reminder.MISSED } -> "A reminder was missed"
        else -> null
    }
    val summary = listOfNotNull(
        urgent ?: when {
            live.isNotEmpty() -> "${live.size} reminder${if (live.size > 1) "s" else ""}, next ${Api.hhmm(live.first().at)}"
            mine.isNotEmpty() -> "Reminders done"
            else -> null
        },
        if (rest.isNotEmpty()) "breakdown and why" else null,
    ).joinToString("  ·  ").replaceFirstChar { it.uppercase() }

    Surface(shape = RoundedCornerShape(20.dp), color = cs.surfaceContainer, modifier = Modifier.fillMaxWidth().padding(top = 16.dp)) {
        Column {
            Row(Modifier.fillMaxWidth().clickable { open = !open }.heightIn(min = 56.dp)
                .padding(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Details", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(summary, style = MaterialTheme.typography.bodySmall,
                        color = if (urgent != null) cs.error else cs.onSurfaceVariant)
                }
                Icon(if (open) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    if (open) "Hide details" else "Show details", tint = cs.onSurfaceVariant)
            }
            if (open) Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp)) {
                mine.forEach { r -> ReminderRow(r, now, quiet = true) }
                if (mine.isNotEmpty() && rest.isNotEmpty()) {
                    HorizontalDivider(Modifier.padding(vertical = 8.dp), color = cs.outlineVariant)
                }
                rest.forEach { b ->
                    Text(b, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp, start = 4.dp, end = 4.dp))
                }
            }
        }
    }
}

/** A reminder. [quiet] draws open ones without a colour fill (inside the plan's Details); missed stays red. */
@Composable
fun ReminderRow(r: Reminder, now: Long = System.currentTimeMillis(), quiet: Boolean = false) {
    val c = LocalContext.current
    val closed = !r.open
    val cs = MaterialTheme.colorScheme
    val ink = when {
        closed -> cs.onSurfaceVariant
        quiet -> cs.onSurface
        else -> cs.onSecondaryContainer
    }
    Card(Modifier.fillMaxWidth().padding(vertical = 3.dp),
        colors = CardDefaults.cardColors(containerColor = when {
            r.state == Reminder.MISSED -> cs.errorContainer
            closed -> cs.surfaceContainer
            quiet -> cs.surfaceContainerHigh
            else -> cs.secondaryContainer
        })) {
        Row(Modifier.padding(start = 16.dp, top = 6.dp, bottom = 6.dp, end = if (closed) 16.dp else 0.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(Api.hhmm(r.at), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.width(60.dp), color = ink)
            Column(Modifier.weight(1f)) {
                Text(Reminders.title(r), style = MaterialTheme.typography.bodyLarge, maxLines = 2,
                    overflow = TextOverflow.Ellipsis, color = ink)
                Text(status(r, now), style = MaterialTheme.typography.bodySmall,
                    color = if (r.state == Reminder.MISSED) MaterialTheme.colorScheme.onErrorContainer
                        else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (!closed) {
                TextButton(onClick = { Reminders.close(c, r.id, Reminder.DONE) }) { Text("Done") }
                IconButton(onClick = { Reminders.close(c, r.id, Reminder.SKIPPED) }) { Icon(Icons.Default.Close, "Skip") }
            }
        }
    }
}

/** One line under a reminder: what it waits for, or how it ended. */
fun status(r: Reminder, now: Long = System.currentTimeMillis()): String = when (r.state) {
    Reminder.DONE -> "Done" + (r.note.takeIf { it.isNotBlank() }?.let { ", $it" } ?: " ${Api.hhmm(r.closedAt)}")
    Reminder.SKIPPED -> if (r.note.startsWith("not needed")) "Didn't ring: ${r.note.removePrefix("not needed, ")}"
        else "Skipped" + (r.note.takeIf { it.isNotBlank() }?.let { ", $it" } ?: "")
    Reminder.MISSED -> "Missed" + (r.note.takeIf { it.isNotBlank() }?.let { ", $it" } ?: "")
    else -> when {
        r.at <= now -> "Ringing every ${Reminders.NAG_MIN} min until you tap Done"
        r.bolus -> "Cancels itself when you bolus"
        r.meal != 0L -> "Closes itself when the food is logged"
        r.check != null -> "Only rings if glucose is ${r.check!!.say()}"
        else -> "In ${left(r.at - now)}"
    }
}

/** 3 h 05 min / 12 min / 45 s */
fun left(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return when {
        s >= 3600 -> "%d h %02d min".format(s / 3600, (s % 3600) / 60)
        s >= 60 -> "${(s + 59) / 60} min"
        else -> "$s s"
    }
}

/** How the Plan page was opened: a shortcut or link may bring text or ask for the camera. */
data class PlanStart(val text: String?, val camera: Boolean,
                     /** Opened from this bolus reminder's alarm: scroll to the bolus step. */
                     val bolus: Int? = null,
                     /** "Run in CamAPS" on the alarm: start FX Watcher's run straight away. */
                     val run: Boolean = false,
                     /** "Did you eat it all?" answered on the alarm: all | half | quarter. */
                     val ate: String? = null)

/** Decodes a camera photo at most ~2000 px on the long side, upright. */
internal fun decode(f: java.io.File): Bitmap? {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(f.path, o)
    var sample = 1
    while (maxOf(o.outWidth, o.outHeight) / sample > 2400) sample *= 2
    val b = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
    val rot = when (androidx.exifinterface.media.ExifInterface(f.path).getAttributeInt(
        androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION, 1)) {
        6 -> 90f; 3 -> 180f; 8 -> 270f; else -> 0f
    }
    if (rot == 0f) return b
    val m = android.graphics.Matrix().apply { postRotate(rot) }
    return Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
}

/** A JPEG small enough to send (long side 1600 px). */
internal fun jpeg(b: Bitmap): ByteArray {
    val scale = minOf(1f, 1600f / maxOf(b.width, b.height))
    val s = if (scale < 1f) Bitmap.createScaledBitmap(b, (b.width * scale).toInt(), (b.height * scale).toInt(), true) else b
    return ByteArrayOutputStream().also { s.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
}
