package studio.alans.meallog

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeFallbackTest {
    private val t0 = 1_800_000_000_000L
    private fun min(m: Int) = t0 + m * 60_000L
    private val whiskey = Drink("Whiskey", "Irish whiskey", "measure", 0.0, 11.2, false, key = "whiskey")
    private val guinness = Drink("Guinness", "Guinness Draught (pint)", "pint", 16.0, 18.8, false, key = "guinness")
    private fun had(d: Drink, at: Long) = Had(at.toString(), d, 1, at, emptyList(), true)

    @Test fun twoWhiskeysNoEaseOffOneCheck() {
        val p = HeadingHome.fallbackFor(listOf(had(whiskey, min(0)), had(whiskey, min(30))), min(60), "x")
        val steps = p.getJSONArray("steps")
        assertEquals("Nothing", steps.getJSONObject(0).getString("do"))
        assertEquals(1, p.getJSONArray("checks").length())
    }

    @Test fun checksNeverBunchUp() {
        val h = listOf(had(guinness, min(0)), had(guinness, min(45)), had(guinness, min(90)))
        val p = HeadingHome.fallbackFor(h, min(90 + 170), "x")   // asked late: 2 h and 3 h are both "soon"
        val mins = (0 until p.getJSONArray("checks").length()).map { p.getJSONArray("checks").getJSONObject(it) }
            .filter { it.getJSONObject("if_glucose").has("trend") }.map { it.getInt("in_min") }
        assertTrue(mins.zipWithNext().all { (a, b) -> b - a >= 40 })
        assertEquals("Ease-off", p.getJSONArray("steps").getJSONObject(0).getString("do"))
    }

    @Test fun cardGoesWhenNightOver() {
        val at = min(0)
        assertEquals(at + 6 * 3600_000L, HeadingHome.shownUntil(JSONObject().put("at", at)))
        val late = JSONObject().put("at", at).put("clear_at", Api.stamp(at + 9 * 3600_000L))
        assertEquals(at + 10 * 3600_000L, HeadingHome.shownUntil(late))
        val huge = JSONObject().put("at", at).put("clear_at", Api.stamp(at + 20 * 3600_000L))
        assertEquals(at + 12 * 3600_000L, HeadingHome.shownUntil(huge))
    }
}
