package studio.alans.meallog

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Before a new plan, ask FX Watcher to read CamAPS's chart basal and active insulin (14 Dec 2026: the plan said
 * "active insulin 0.0" while Glooko's pump data stopped 1.5 h earlier and the loop had been running high).
 * FX Watcher (3.23.0+, its setting "Read CamAPS's chart when Meal Log plans a meal") answers CHART_REFRESHED at
 * once when it won't or needn't (ran=false), or opens CamAPS for 10-20 s and answers after. The answer here only
 * decides whether the server should wait for fresh numbers (insulin_refresh); the numbers themselves reach the
 * server through Nightscout.
 */
object ChartRefresh {
    private const val TAG = "ChartRefresh"
    const val FX = "studio.alans.fxwatcher"
    const val ACTION_REFRESH = "$FX.action.REFRESH_CHART"
    const val ACTION_DONE = "$FX.action.CHART_REFRESHED"
    const val PERMISSION = "$FX.permission.RECEIVE_BOLUS"
    const val MIN_FX_VERSION = 51L       // FX Watcher 3.23.0: the first with the chart reader
    const val MAX_AGE_MIN = 12
    const val REPLY_WAIT_MS = 2_000L

    data class Reply(val ok: Boolean, val ran: Boolean, val problem: String?)

    /** Whether the server should wait for CamAPS's numbers, from FX Watcher's answer within REPLY_WAIT_MS. Pure. */
    fun shouldWait(reply: Reply?): Boolean = reply == null || reply.ran

    fun fxVersion(c: Context): Long =
        runCatching { c.packageManager.getPackageInfo(FX, 0).longVersionCode }.getOrDefault(0L)

    /** Sends REFRESH_CHART and returns insulin_refresh for the plan job. Never throws. */
    suspend fun request(c: Context): Boolean {
        if (fxVersion(c) < MIN_FX_VERSION) return false
        val got = CompletableDeferred<Reply>()
        val r = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, i: Intent) {
                got.complete(Reply(i.getBooleanExtra("ok", false), i.getBooleanExtra("ran", false), i.getStringExtra("problem")))
            }
        }
        return try {
            ContextCompat.registerReceiver(c, r, IntentFilter(ACTION_DONE), PERMISSION, null, ContextCompat.RECEIVER_EXPORTED)
            c.sendBroadcast(Intent(ACTION_REFRESH).setPackage(FX).putExtra("max_age_min", MAX_AGE_MIN).putExtra("reason", "plan"))
            val reply = withTimeoutOrNull(REPLY_WAIT_MS) { got.await() }
            Log.i(TAG, "reply $reply")
            shouldWait(reply)
        } catch (e: Exception) {
            Log.w(TAG, "refresh", e)
            false
        } finally {
            runCatching { c.unregisterReceiver(r) }
        }
    }
}
