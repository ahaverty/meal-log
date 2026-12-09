package studio.alans.meallog

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TestDayTest {
    // extras.test_day of a plan for breakfast at 08:30 on 10 Dec 2026 (experiment 2, meal-sync testday.py)
    private val json = """{"experiment_id":2,"label":"Breakfast test day (run 1 of 3)",
        "rules":"Porridge 30 g oats, weighed, entered as a normal meal. Start between 5 and 8. For 4 h after: no snacks, walks, alcohol, Boost or Ease-off.",
        "do":["Eat: porridge 30 g oats, weighed"],"dont":["no snacks or top-ups for 4 h after","no walks for 4 h after"],
        "runs":{"done":0,"needed":3},"date":"2026-12-10","window_end":"2026-12-10 13:51","can_skip":true,"counts":true,"why_not":null}"""

    @Test
    fun parses() {
        val t = TestDay.of(JSONObject(json))!!
        assertEquals(2, t.experimentId)
        assertEquals("Breakfast test day (run 1 of 3)", t.label)
        assertTrue(t.rules.startsWith("Porridge 30 g oats"))
        assertEquals(2, t.dont.size)
        assertEquals("2026-12-10", t.date)
        assertTrue(t.counts && t.canSkip)
        assertNull(t.whyNot)
    }

    @Test
    fun wontCount() {
        val t = TestDay.of(JSONObject(json).put("counts", false).put("why_not", "glucose 9.4, needs 5 to 8"))!!
        assertFalse(t.counts)
        assertEquals("glucose 9.4, needs 5 to 8", t.whyNot)
    }

    @Test
    fun noTest() {
        assertNull(TestDay.of(null))
        assertNull(TestDay.of(JSONObject()))
    }

    @Test
    fun planRoundTrip() {
        val pl = Plan.of(JSONObject().put("text", "x").put("extras", JSONObject().put("test_day", JSONObject(json))), "porridge", 0L)
        assertEquals(2, TestDay.of(pl.testDay)!!.experimentId)
        assertEquals(2, TestDay.of(Plan.of(pl.json(), "porridge", 0L).testDay)!!.experimentId)
        assertNull(Plan.of(JSONObject().put("text", "x").put("extras", JSONObject()), "dinner", 0L).testDay)
    }

    @Test
    fun doneWords() {
        assertTrue(TestDay.done("run").startsWith("Skipped this meal"))
        assertTrue(TestDay.done("day").startsWith("Skipped today"))
        assertTrue(TestDay.done("stop").startsWith("Test stopped"))
        listOf("run", "day", "stop").forEach { assertFalse(TestDay.done(it).contains('—') || TestDay.done(it).contains('–')) }
    }
}
