package studio.alans.meallog

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.exp

/**
 * A meal plan being worked out, kept OUTSIDE the Plan screen (Alan, 3 Dec 2026: switching apps or the
 * screen going off lost the plan and he had to start again, then sit watching it for a minute).
 *
 * The run lives in the app process with a foreground service holding it up (and a short wake lock so
 * polling keeps going with the screen off). The server's job id is saved, so even if Android kills
 * the app the next open picks the same job up again. When it finishes the plan is saved and armed
 * here, so the screen just shows it. Finished while he's elsewhere: the app pops back up (screen on,
 * "Display over other apps" allowed) and a heads-up notification says it's ready. While he's in
 * another app with the screen on, a small bubble shows the clock.
 */
object PlanRun {
    /** What a plan usually takes: the server's figure from his own recent plans when it sent one (10 Dec 2026:
     *  the fixed 35 s was well under the real ~50 s), else the old guesses. A menu search always takes longer. */
    fun expectedSecs(menu: Boolean, photo: Boolean, reply: Boolean, server: Int): Float = when {
        menu -> 110f
        server > 0 -> server.toFloat()
        photo -> 55f
        reply -> 25f
        else -> 30f
    }

    private const val TAG = "PlanRun"
    private const val PREFS = "plan_run"

    data class State(val asking: String, val asked: String, val text: String, val startedAt: Long, val photo: Boolean,
                     val reply: Boolean, val prevMadeAt: Long, val session: String?, val eatIn: Int?,
                     val job: String? = null, val stages: List<String> = emptyList(), val error: String? = null,
                     /** "under10": can I have this and stay under 10? course: a course in restaurant mode. */
                     val mode: String? = null, val course: Boolean = false,
                     /** A re-plan the bolus check asked for ahead (a server draft): adopted once it is shown. */
                     val draft: Boolean = false,
                     /** The server's "usually about" for this kind of plan, from his real recent plans; 0 = not known. */
                     val expected: Int = 0) {
        val busy get() = error == null
        fun json(): JSONObject = JSONObject().put("asking", asking).put("asked", asked).put("text", text)
            .put("started_at", startedAt).put("photo", photo).put("reply", reply).put("prev_made_at", prevMadeAt)
            .put("session", session).put("eat_in", eatIn ?: -1).put("job", job).put("mode", mode).put("course", course).put("draft", draft)
        companion object {
            fun of(j: JSONObject) = State(j.optString("asking"), j.optString("asked"), j.optString("text"),
                j.optLong("started_at"), j.optBoolean("photo"), j.optBoolean("reply"), j.optLong("prev_made_at"),
                j.optString("session").takeIf { it.isNotBlank() && it != "null" },
                j.optInt("eat_in", -1).takeIf { it >= 0 }, j.optString("job").takeIf { it.isNotBlank() && it != "null" },
                mode = j.optString("mode").takeIf { it == "under10" }, course = j.optBoolean("course"), draft = j.optBoolean("draft"))
        }
    }

    /** The run in progress, or one that failed (error set) until the Plan screen has shown it. */
    val state = MutableStateFlow<State?>(null)
    /** Goes up each time a finished plan has been saved, so an open Plan screen loads it. */
    val finished = MutableStateFlow(0)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var running: Job? = null
    private var wake: PowerManager.WakeLock? = null
    @Volatile private var visible = false

    fun start(c: Context, text: String, jpeg: ByteArray?, previous: Plan?, eatIn: Int?, mode: String? = null,
              course: Boolean = false) {
        val app = c.applicationContext
        running?.cancel()
        val asking = text.ifEmpty { "Photo" }
        val s = State(asking, if (previous == null) asking else previous.asked + "\n" + asking, text,
            System.currentTimeMillis(), jpeg != null, previous != null, previous?.madeAt ?: 0L, previous?.session, eatIn,
            mode = mode, course = course && previous == null)
        state.value = s
        save(app, s)
        go(app, s, jpeg)
    }

    /**
     * A re-plan made ahead by the bolus check ("I only ate about half", the late bolus): its server job is picked up
     * like a run in progress, so a ready one shows at once and one still working shows the usual bubble.
     */
    fun adopt(c: Context, job: String, text: String, previous: Plan) {
        val app = c.applicationContext
        running?.cancel()
        val s = State(text, previous.asked + "\n" + text, text, System.currentTimeMillis(), false, true, previous.madeAt,
            previous.session, null, job = job, draft = true)
        state.value = s
        save(app, s)
        go(app, s, null)
    }

    /** App opened: a run Android killed (job id saved) carries on where it was. */
    fun resume(c: Context) {
        val app = c.applicationContext
        if (running?.isActive == true) return
        val j = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("run", null) ?: return
        val s = runCatching { State.of(JSONObject(j)) }.getOrNull()
        // Without a job id the request never got to the server; an old one is long gone.
        if (s?.job == null || System.currentTimeMillis() - s.startedAt > 15 * 60_000L) { clear(app); return }
        state.value = s
        go(app, s, null)
    }

    /** A plan on its way (even one Android killed the app during) or one that failed and hasn't been shown. */
    fun pending(c: Context) = state.value != null ||
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("run", null) != null

    /** Cancel on the screen or the notification: stops waiting (the server finishes on its own). */
    fun cancel(c: Context) {
        running?.cancel(); running = null
        state.value = null
        clear(c.applicationContext)
        done(c.applicationContext)
    }

    /** The Plan screen has shown the error (and put his words back in the box). */
    fun dismissError() { if (state.value?.error != null) state.value = null }

    /** MainActivity onStart/onStop: the bubble only shows while he's somewhere else. */
    fun visible(c: Context, v: Boolean) {
        visible = v
        val app = c.applicationContext
        if (v) {
            PlanBubble.hide()
            app.getSystemService(NotificationManager::class.java).cancel(PlanService.READY_ID)
        } else if (state.value?.busy == true) PlanBubble.show(app)
    }

    private fun go(app: Context, first: State, jpeg: ByteArray?) {
        PlanService.start(app)
        if (!visible) PlanBubble.show(app)
        wake = (app.getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "meallog:plan").apply { setReferenceCounted(false); acquire(8 * 60_000L) }
        running = scope.launch {
            var s = first
            try {
                val api = Api(app)
                if (s.job == null) {
                    // a new meal: FX Watcher reads CamAPS's chart and active insulin first, if it can (14 Dec 2026)
                    val refresh = s.session == null && !s.course && s.mode == null && ChartRefresh.request(app)
                    s = s.copy(job = api.plan(s.text, jpeg, s.session, s.eatIn, s.mode, s.course, refresh))
                    state.value = s; save(app, s)
                }
                val pl = poll(api, s) { st, exp -> s = s.copy(stages = st, expected = if (exp > 0) exp else s.expected); state.value = s; PlanService.update(app, s) }
                if (s.draft) runCatching { api.adoptPlan(s.job!!) }.onFailure { Log.w(TAG, "adopt", it) }   // its note and log line
                apply(app, pl, s)
                state.value = null
                clear(app)
                finished.value++
                if (!visible) ready(app, pl)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "plan failed", e)
                state.value = s.copy(error = e.message ?: "The planner failed")
                clear(app)
                if (!visible) failed(app, e.message ?: "The planner failed")
            } finally {
                done(app)
            }
        }
    }

    /** Waits for the server's job. Signal blips (screen off, lifts, 4G handovers) are ridden out for a few minutes. */
    private suspend fun poll(api: Api, s: State, onStage: (List<String>, Int) -> Unit): Plan {
        var lastOk = System.currentTimeMillis()
        while (true) {
            val j = try {
                api.planStatus(s.job!!).also { lastOk = System.currentTimeMillis() }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (System.currentTimeMillis() - lastOk > 4 * 60_000L) throw e
                delay(3000); continue
            }
            j.optJSONArray("stages")?.let { a -> onStage((0 until a.length()).map { a.optString(it) }, j.optInt("expected_s", 0)) }
            when (j.optString("state")) {
                "done" -> return Plan.of(j, s.asked, System.currentTimeMillis())
                "failed" -> throw RuntimeException(j.optString("error", "The planner failed"))
                "unknown" -> throw RuntimeException("The server restarted, try again")
            }
            delay(1500)
        }
    }

    /** What the Plan screen used to do on success: the answer replaces the old plan's reminders and is saved. */
    private fun apply(c: Context, pl: Plan, s: State) {
        if (s.reply) Reminders.open(c).filter { it.setAt >= s.prevMadeAt - 5000 }.forEach { Reminders.cancel(c, it.id) }
        armPlan(c, pl)
        pl.eatingOut?.let { EatingOut.saveSession(c, it); EatingOut.armChecks(c, it) }
        val p = Prefs(c)
        p.planJson = pl.json().toString(); p.planAt = pl.madeAt
        p.planSummary = pl.summary; p.planCarbs = (pl.carbs ?: -1.0).toFloat()
    }

    private fun done(app: Context) {
        PlanBubble.hide()
        PlanService.stop(app)
        runCatching { wake?.takeIf { it.isHeld }?.release() }
        wake = null
    }

    private fun save(c: Context, s: State) =
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("run", s.json().toString()).apply()
    private fun clear(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove("run").apply()

    private fun openPlan(c: Context) = Intent(Intent.ACTION_VIEW, Uri.parse("meallog://plan"), c, MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    /** Finished while he was elsewhere: pop the app up if the screen is on, and leave a heads-up either way. */
    private fun ready(c: Context, pl: Plan) {
        val title = "Meal plan ready"
        val text = listOfNotNull(pl.summary.takeIf { it.isNotBlank() }, pl.carbs?.let { "${it.toInt()} g" },
            pl.bolusWhen.takeIf { it.isNotBlank() }).joinToString(" · ").ifBlank { "Tap to see it" }
        PlanService.notifyDone(c, title, text)
        val screenOn = (c.getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive
        // locked: the note is enough, the app would only open behind the lock screen (15 Dec 2026)
        val locked = c.getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked
        if (screenOn && !locked && Settings.canDrawOverlays(c)) runCatching { c.startActivity(openPlan(c)) }
            .onFailure { Log.w(TAG, "couldn't open the app", it) }
    }

    private fun failed(c: Context, why: String) = PlanService.notifyDone(c, "Meal plan didn't work", "$why Tap to try again.")

    internal fun openIntent(c: Context): PendingIntent =
        PendingIntent.getActivity(c, 41, openPlan(c), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
}

/**
 * Holds the app up while a plan is worked out (foreground service, ongoing notification with the
 * stage and a clock). All the work is in [PlanRun]; this only keeps Android from freezing it.
 */
class PlanService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) { PlanRun.cancel(this); stopSelf(); return START_NOT_STICKY }
        val s = PlanRun.state.value
        runCatching {
            startForeground(ID, build(this, s), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        }.onFailure { Log.w("PlanService", "no foreground", it) }
        if (s == null || !s.busy) stopSelf()
        return START_NOT_STICKY
    }

    companion object {
        const val ID = 4100
        const val READY_ID = 4101
        private const val CH_RUN = "plan_running"
        private const val CH_READY = "plan_ready"
        private const val ACTION_CANCEL = "studio.alans.meallog.PLAN_CANCEL"

        fun start(c: Context) {
            channels(c)
            runCatching { c.startForegroundService(Intent(c, PlanService::class.java)) }
                .onFailure { Log.w("PlanService", "start refused", it) }
        }

        fun stop(c: Context) {
            c.stopService(Intent(c, PlanService::class.java))
            c.getSystemService(NotificationManager::class.java).cancel(ID)
        }

        fun update(c: Context, s: PlanRun.State) {
            runCatching { c.getSystemService(NotificationManager::class.java).notify(ID, build(c, s)) }
        }

        fun notifyDone(c: Context, title: String, text: String) {
            channels(c)
            val n = Notification.Builder(c, CH_READY)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(title).setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setContentIntent(PlanRun.openIntent(c)).setAutoCancel(true)
                .setCategory(Notification.CATEGORY_STATUS)
                .setTimeoutAfter(NotifLife.life(NotifLife.Kind.PlanReady)!!)
                .build()
            runCatching { c.getSystemService(NotificationManager::class.java).notify(READY_ID, n) }
        }

        private fun build(c: Context, s: PlanRun.State?): Notification {
            val cancel = PendingIntent.getService(c, 42, Intent(c, PlanService::class.java).setAction(ACTION_CANCEL),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val what = s?.asking?.lines()?.lastOrNull().orEmpty()
            return Notification.Builder(c, CH_RUN)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(if (s?.reply == true) "Updating the meal plan" else "Planning your meal")
                .setContentText(listOfNotNull(s?.stages?.lastOrNull(), what.takeIf { it.isNotBlank() }).joinToString(" · "))
                .setOngoing(true).setOnlyAlertOnce(true)
                .setUsesChronometer(true).setWhen(s?.startedAt ?: System.currentTimeMillis()).setShowWhen(true)
                .setProgress(0, 0, true)
                .setContentIntent(PlanRun.openIntent(c))
                .addAction(Notification.Action.Builder(null as android.graphics.drawable.Icon?, "Cancel", cancel).build())
                .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
                .build()
        }

        private fun channels(c: Context) {
            val nm = c.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CH_RUN) == null) {
                nm.createNotificationChannel(NotificationChannel(CH_RUN, "Planning a meal", NotificationManager.IMPORTANCE_LOW)
                    .apply { setSound(null, null); enableVibration(false); setShowBadge(false)
                        description = "Shows while a meal plan is worked out, so it keeps going with the app closed." })
            }
            // High so it drops down over whatever is open, but silent: food things never buzz (11 Nov).
            if (nm.getNotificationChannel(CH_READY) == null) {
                nm.createNotificationChannel(NotificationChannel(CH_READY, "Meal plan ready", NotificationManager.IMPORTANCE_HIGH)
                    .apply { setSound(null, null); enableVibration(false)
                        description = "A plan finished while Meal Log wasn't open. No sound or vibration." })
            }
        }
    }
}

/**
 * A Messenger-style bubble while a plan is worked out and he's in another app: a ring that fills over
 * the usual time with the clock inside. Drag it anywhere (it settles on the nearest edge and remembers
 * the height), tap to open the plan, long-press to hide it for this plan. Needs "Display over other apps".
 */
@SuppressLint("StaticFieldLeak")
object PlanBubble {
    private val main = Handler(Looper.getMainLooper())
    private var view: BubbleView? = null
    private var hiddenFor = -1L

    fun show(c: Context) = main.post {
        val s = PlanRun.state.value ?: return@post
        if (view != null || hiddenFor == s.startedAt || !Settings.canDrawOverlays(c)) return@post
        runCatching { add(c.applicationContext) }.onFailure { Log.w("PlanBubble", "no bubble", it) }
    }

    fun hide() = main.post {
        val v = view ?: return@post
        view = null
        runCatching { v.context.getSystemService(WindowManager::class.java).removeView(v) }
    }

    private fun add(c: Context) {
        val wm = c.getSystemService(WindowManager::class.java)
        val dm = c.resources.displayMetrics
        val size = (64 * dm.density).toInt()
        val p = c.getSharedPreferences("plan_run", Context.MODE_PRIVATE)
        val lp = WindowManager.LayoutParams(size, size, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START
            val right = p.getBoolean("bubble_right", true)
            x = if (right) dm.widthPixels - size - (8 * dm.density).toInt() else (8 * dm.density).toInt()
            y = p.getInt("bubble_y", (dm.heightPixels * 0.3f).toInt())
        }
        val v = BubbleView(c)
        val slop = ViewConfiguration.get(c).scaledTouchSlop
        var downX = 0f; var downY = 0f; var sx = 0; var sy = 0; var dragging = false; var longDone = false
        val longPress = Runnable {
            longDone = true
            PlanRun.state.value?.let { hiddenFor = it.startedAt }
            hide()
        }
        v.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; sx = lp.x; sy = lp.y; dragging = false; longDone = false
                    main.postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong() + 300)
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX; val dy = e.rawY - downY
                    if (dragging || abs(dx) > slop || abs(dy) > slop) {
                        if (!dragging) main.removeCallbacks(longPress)
                        dragging = true
                        lp.x = (sx + dx).toInt().coerceIn(0, dm.widthPixels - size)
                        lp.y = (sy + dy).toInt().coerceIn(0, dm.heightPixels - size)
                        runCatching { wm.updateViewLayout(v, lp) }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    main.removeCallbacks(longPress)
                    if (dragging) {
                        val right = lp.x + size / 2 > dm.widthPixels / 2
                        lp.x = if (right) dm.widthPixels - size - (8 * dm.density).toInt() else (8 * dm.density).toInt()
                        runCatching { wm.updateViewLayout(v, lp) }
                        p.edit().putBoolean("bubble_right", right).putInt("bubble_y", lp.y).apply()
                    } else if (!longDone && e.actionMasked == MotionEvent.ACTION_UP) {
                        runCatching { PlanRun.openIntent(c).send() }
                    }
                }
            }
            true
        }
        v.contentDescription = "Meal plan in progress, tap to open"
        wm.addView(v, lp)
        view = v
    }

    private class BubbleView(c: Context) : View(c) {
        private val d = c.resources.displayMetrics.density
        private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F2182235") }
        private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 4 * d; color = Color.parseColor("#33B8C4D6")
        }
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 4 * d; strokeCap = Paint.Cap.ROUND; color = Color.parseColor("#8FD3FF")
        }
        private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; textSize = 15 * d; typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER
        }
        private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#B8C4D6"); textSize = 9 * d; textAlign = Paint.Align.CENTER
        }
        private val oval = RectF()

        init { elevation = 10 * d }

        private val tick = object : Runnable {
            override fun run() { invalidate(); if (isAttachedToWindow) postDelayed(this, 500) }
        }
        override fun onAttachedToWindow() { super.onAttachedToWindow(); post(tick) }
        override fun onDetachedFromWindow() { removeCallbacks(tick); super.onDetachedFromWindow() }

        override fun onDraw(cv: Canvas) {
            val s = PlanRun.state.value
            val w = width.toFloat(); val h = height.toFloat()
            val pad = 4 * d
            cv.drawCircle(w / 2, h / 2, w / 2 - pad / 2, bg)
            oval.set(pad, pad, w - pad, h - pad)
            cv.drawArc(oval, 0f, 360f, false, track)
            val secs = if (s == null) 0L else ((System.currentTimeMillis() - s.startedAt) / 1000).coerceAtLeast(0)
            val menu = s?.stages?.any { it.contains("menu") } == true
            val expected = PlanRun.expectedSecs(menu, s?.photo == true, s?.reply == true, s?.expected ?: 0)
            val frac = (1f - exp(-secs / expected * 1.6f)).coerceIn(0.03f, 0.95f)
            cv.drawArc(oval, -90f, 360f * frac, false, ring)
            cv.drawText("%d:%02d".format(secs / 60, secs % 60), w / 2, h / 2 + 2 * d, txt)
            cv.drawText("plan", w / 2, h / 2 + 13 * d, small)
        }
    }
}
