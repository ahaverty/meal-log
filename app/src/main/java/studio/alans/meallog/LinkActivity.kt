package studio.alans.meallog

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat

/**
 * Where every meallog:// link lands. Phone unlocked: passes it straight to [MainActivity]. Locked (the assistant's
 * meal button works over the lock screen): the app used to open behind the lock screen and the display went off
 * (15 Dec 2026). Now it says what it is waiting for, keeps the screen on for a minute and asks for the phone's own
 * unlock; the link, and so his words, goes on once it is unlocked. Shows nothing from the link: anyone can see this.
 */
class LinkActivity : ComponentActivity() {
    private var passed = false
    private var asked = 0
    private var askedAt = 0L
    private var watching = false

    private val unlocked = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = pass()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent?.data?.scheme != "meallog") { finish(); return }
        if (!locked()) { pass(); return }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.decorView.postDelayed({ window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }, KEEP_ON_MS)
        // an unlock that isn't from our own request (the fingerprint straight on the sensor) counts too
        ContextCompat.registerReceiver(this, unlocked, IntentFilter(Intent.ACTION_USER_PRESENT), ContextCompat.RECEIVER_EXPORTED)
        watching = true
        setContent { MealTheme { Ask(title(intent.data), onUnlock = { asked = 0; ask() }, onClose = { finish() }) } }
    }

    override fun onResume() {
        super.onResume()
        if (!passed && !isFinishing && !locked()) pass()
    }

    // The request waits until this window is up: earlier, Samsung's lock screen cancels it as we cover it.
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && asked == 0) window.decorView.postDelayed({ if (asked == 0) ask() }, 300)
    }

    private fun locked() = getSystemService(KeyguardManager::class.java).isKeyguardLocked

    private fun ask() {
        if (passed || isFinishing) return
        if (!locked()) { pass(); return }
        asked++
        askedAt = SystemClock.elapsedRealtime()
        getSystemService(KeyguardManager::class.java).requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() = pass()
            override fun onDismissCancelled() = again()
            override fun onDismissError() = again()
        })
    }

    /** A cancel within 1.5 s is the system's, not his: asked once more. After that the Unlock button is there. */
    private fun again() {
        if (asked < 2 && SystemClock.elapsedRealtime() - askedAt < 1_500) window.decorView.postDelayed({ ask() }, 300)
    }

    private fun pass() {
        if (passed) return
        passed = true
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, intent.data, this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        }.onFailure { Log.w("LinkActivity", "open", it) }
        finish()
    }

    override fun onDestroy() {
        if (watching) runCatching { unregisterReceiver(unlocked) }
        super.onDestroy()
    }

    companion object {
        const val KEEP_ON_MS = 60_000L
        private fun title(u: Uri?) = unlockTitle(u?.host)
    }
}

/** What the unlock screen says for a meallog:// page. Pure. */
fun unlockTitle(page: String?): String = when (page) {
    "plan" -> "Unlock to plan your meal"
    "log" -> "Unlock to log your food"
    "hypo", "low" -> "Unlock to treat your low"
    "drinks" -> "Unlock to log your drink"
    else -> "Unlock to open Meal Log"
}

@androidx.compose.runtime.Composable
private fun Ask(title: String, onUnlock: () -> Unit, onClose: () -> Unit) {
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)) {
            Text(title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            Text("It carries on by itself once you do.", style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            Button(onClick = onUnlock, modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) { Text("Unlock") }
            TextButton(onClick = onClose) { Text("Not now") }
        }
    }
}
