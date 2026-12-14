package studio.alans.meallog

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The plan timeline view (extras.visual). Fixture: the 14 Dec 2026 dinner, as meal-sync timeline.py built it. */
class MealTimelineTest {
    private fun fixture() = JSONObject(javaClass.classLoader!!.getResource("visual_1214.json")!!.readText())

    @Test
    fun tonight() {
        val v = MealTimeline.of(fixture())!!
        assertEquals(1, v.foods.size)
        val fries = v.foods[0]
        assertEquals("156 g sweet potato fries · 42 g", fries.title)
        assertEquals("27 g per 100 g, label · GI 66", fries.sub)
        assertTrue(fries.start!! < fries.peak!! && fries.peak!! < fries.end!!)
        assertEquals(listOf("stuffed chicken supreme", "salad"), v.counted.map { it.name })
        val ins = v.insulin!!
        assertEquals("Bolus 27 g + slow 15 g", ins.title)
        assertEquals("insulin known up to 17:20", v.known.note)
        assertTrue(v.hasForecast)
        assertEquals(4, v.why.size)
        assertNotNull(v.eatAtMs)
        assertEquals("sweet potato fries: actually ", MealTimeline.fixText(fries))
    }

    @Test
    fun fresh_camaps_insulin_note() {
        val k = MealTimeline.Known("17:20", 1.4, "18:35", true)
        assertEquals("on board 1.4 U (CamAPS 18:35)", k.note)
        assertNull(MealTimeline.Known(null, null, null, false).note)
    }

    @Test
    fun forecast_and_past_readout() {
        val v = MealTimeline.of(fixture())!!
        val (lo, mid, hi) = MealTimeline.forecastAt(v, v.fcT[3])!!
        assertTrue(lo <= mid && mid <= hi)
        assertNull(MealTimeline.forecastAt(v, 1000))
        val last = v.past.last()
        assertEquals(last.second, MealTimeline.pastAt(v, last.first, 0)!!, 0.001)
        assertEquals(last.second, MealTimeline.pastAt(v, last.first - 10, 10)!!, 0.001)   // the meal moved 10 min later
        assertNull(MealTimeline.pastAt(v, last.first + 30, 0))
    }

    @Test
    fun empty_and_bad() {
        assertNull(MealTimeline.of(null))
        assertNull(MealTimeline.of(JSONObject("{}")))
        val v = MealTimeline.of(JSONObject("""{"lanes":[{"kind":"food","name":"toast","carbs":30,"start":15,"peak":45,"end":110}],
            "forecast":{"t":[0,5],"p15":[5],"p50":[5,6],"p85":[5,6]}}"""))!!
        assertFalse(v.hasForecast)                     // mismatched arrays are dropped, not drawn
        assertEquals("toast · 30 g", v.foods[0].title)
        assertEquals("estimate", v.foods[0].sub)
    }
}
