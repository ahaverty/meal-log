package studio.alans.meallog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotifLifeTest {
    private val min = 60_000L
    private val at = 1_000_000_000L
    private fun r(bolus: Boolean = false, cond: String = "", meal: Long = 0, closeIf: String = "") =
        Reminder(1, at, "x", bolus, at - 10 * min, meal = meal, cond = cond, closeIf = closeIf)

    @Test fun kinds() {
        assertEquals(NotifLife.Kind.Bolus, NotifLife.kind(r(bolus = true)))
        assertEquals(NotifLife.Kind.Check, NotifLife.kind(r(cond = """{"below":5,"trend":"falling"}""")))
        assertEquals(NotifLife.Kind.Check, NotifLife.kind(r(closeIf = "rising")))
        assertEquals(NotifLife.Kind.MealLog, NotifLife.kind(r(meal = at)))
        assertEquals(NotifLife.Kind.Step, NotifLife.kind(r()))
    }

    @Test fun anUnansweredBolusNeverExpires() {
        assertNull(NotifLife.life(NotifLife.Kind.Bolus))
        assertFalse(NotifLife.expired(NotifLife.Kind.Bolus, at, at + 24 * 60 * min))
        assertNull(NotifLife.left(NotifLife.Kind.Bolus, at, at))
    }

    @Test fun lifetimes() {
        // a plan step (Boost at 22:30) goes 45 min after its time
        assertFalse(NotifLife.expired(NotifLife.Kind.Step, at, at + 44 * min))
        assertTrue(NotifLife.expired(NotifLife.Kind.Step, at, at + 45 * min))
        assertEquals(45 * min, NotifLife.left(NotifLife.Kind.Step, at, at))
        assertEquals(15 * min, NotifLife.left(NotifLife.Kind.Step, at, at + 30 * min))
        assertEquals(min, NotifLife.left(NotifLife.Kind.Step, at, at + 50 * min))   // never under a minute
        // a glucose check 30 min after its time; missed notes, log-your-meal and the sheet 2 h; plan ready and logged 1 h
        assertTrue(NotifLife.expired(NotifLife.Kind.Check, at, at + 30 * min))
        assertEquals(120 * min, NotifLife.life(NotifLife.Kind.Missed))
        assertEquals(120 * min, NotifLife.life(NotifLife.Kind.MealLog))
        assertEquals(120 * min, NotifLife.life(NotifLife.Kind.Sheet))
        assertEquals(60 * min, NotifLife.life(NotifLife.Kind.PlanReady))
        assertEquals(60 * min, NotifLife.life(NotifLife.Kind.Logged))
    }

    @Test fun afterARestart() {
        assertTrue(NotifLife.keepAfterRestore(Reminder.MISSED, at, at + 119 * min))
        assertFalse(NotifLife.keepAfterRestore(Reminder.MISSED, at, at + 121 * min))
        assertFalse(NotifLife.keepAfterRestore(Reminder.DONE, at, at + min))      // done: its note goes at once
        assertFalse(NotifLife.keepAfterRestore(Reminder.SKIPPED, at, at + min))
    }
}
