package studio.alans.meallog

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The bolus reminder and its checks are alarms plus saved state, so a reboot or a dead server loses nothing. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BolusRobustTest {
    private val c: Context = ApplicationProvider.getApplicationContext()
    private val am get() = c.getSystemService(AlarmManager::class.java)

    private fun plan(bolusIn: Int): Plan = Plan.of(JSONObject().put("asked", "rice and chicken").put("text", "plan")
        .put("made_at", System.currentTimeMillis()).put("session", "s-test")
        .put("extras", JSONObject().put("bolus_in_min", bolusIn).put("eat_in_min", 0).put("carbs", 60)))

    @Test fun reminderAndChecksComeBackAfterReboot() {
        val pl = plan(30)
        Prefs(c).planJson = pl.json().toString()
        armPlan(c, pl)
        val r = Reminders.open(c).first { it.bolus }
        assertNotNull(BolusCheck.state(c))
        // a reboot clears every alarm
        shadowOf(am).scheduledAlarms.toList().forEach { a -> a.operation?.let(am::cancel) }
        assertEquals(0, shadowOf(am).scheduledAlarms.size)
        BootReceiver().onReceive(c, Intent(Intent.ACTION_BOOT_COMPLETED))
        val times = shadowOf(am).scheduledAlarms.map { it.triggerAtTime }
        assertTrue("bolus ring restored: $times", r.at in times)
        assertTrue("background check restored: $times", times.any { it < r.at })
    }

    @Test fun verdictWithTheServerDown() = runBlocking {
        Prefs(c).url = "http://127.0.0.1:9"; Prefs(c).token = "x"   // nothing listens there
        val pl = plan(0)
        Prefs(c).planJson = pl.json().toString()
        BolusCheck.arm(c, pl, System.currentTimeMillis())
        val t0 = System.currentTimeMillis()
        val v = BolusCheck.refresh(c)
        assertNotNull(v)
        assertTrue("worked out on the phone", v!!.local)
        assertEquals(7, v.rule)                                    // no reading on the phone yet: check CamAPS
        assertTrue("never waits long", System.currentTimeMillis() - t0 < 4000)
        assertEquals(v.verdict, BolusCheck.cached(c)!!.verdict)   // cached for the ring
    }

    @Test fun openingThePlanSilencesButKeepsItOpen() {
        val pl = plan(1)
        Prefs(c).planJson = pl.json().toString()
        armPlan(c, pl)
        val r = Reminders.open(c).first { it.bolus }
        Reminders.silence(c, r.id)
        assertTrue(Reminders.open(c).any { it.id == r.id })
    }
}
