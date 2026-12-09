package studio.alans.meallog

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LowViewTest {
    // GET /app/hypo/view for 9 Dec 2026 10:11 (trimmed): 4.3 falling after a 30 g breakfast bolus
    private val json = """{"glucose":{"mmol":4.3,"at":"2026-12-09 10:11","age_min":2,"delta15":-1.1,"trend":"falling",
        "arrow":"FortyFiveDown","delta5":-0.4},
        "readings":[["2026-12-09 10:01",5.1],["2026-12-09 10:06",4.7],["2026-12-09 10:11",4.3]],
        "forecast":[["2026-12-09 10:11",4.3],["2026-12-09 10:16",3.9],["2026-12-09 10:31",2.8]],
        "markers":[{"at":"2026-12-09 09:39","kind":"meal","label":"30 g"}],
        "verdict":{"line":"Falling, about 2.8 in 20 min. A lot of insulin still working from breakfast. Take 8 g now.","state":"falling","take_g":8},
        "context":{"last_meal":"Breakfast 30 g at 09:39","mode":null},"recheck_at":null,
        "from":"2026-12-09 07:13","to":"2026-12-09 10:13","suggest":{"grams":8,"options":[4,8,12]}}"""

    @Test
    fun parses() {
        val v = LowView.of(JSONObject(json))
        assertEquals(4.3, v.mmol!!, 0.0)
        assertEquals("FortyFiveDown", v.arrowOrDerived())
        assertEquals(3, v.readings.size)
        assertEquals(listOf("30 g"), v.marks.map { it.label })
        assertEquals(8, v.takeG)
        assertEquals("falling", v.state)
        assertEquals("Breakfast 30 g at 09:39", v.lastMeal)
        assertNull(v.mode)
        assertNull(v.recheckAt)
        assertFalse(v.stale)
        assertEquals(2.0 to 12.0, v.yRange())
        // the forecast's first point is the last reading: touch reads the reading, later points the forecast
        val f = v.forecast.last()
        assertTrue(v.isForecast(f))
        assertFalse(v.isForecast(v.readings.last()))
    }

    @Test
    fun heroText() {
        assertEquals("\u22120.4 in 5 min", LowView.deltaText(-0.4))
        assertEquals("+0.4 in 5 min", LowView.deltaText(0.4))
        assertEquals("\u00b10.0 in 5 min", LowView.deltaText(0.04))
        assertEquals("2 min ago", LowView.ageText(2))
        assertEquals("just now", LowView.ageText(0))
        assertEquals(listOf(0, 1, 2, 2, 3, 4), listOf(3.8, 4.3, 5.0, 10.0, 12.0, 14.5).map { LowView.band(it) })
    }

    @Test
    fun derivedArrowWithoutCgmArrow() {
        val v = LowView.of(JSONObject(json.replace("\"arrow\":\"FortyFiveDown\"", "\"arrow\":null")))
        assertEquals("FortyFiveDown", v.arrowOrDerived())     // -1.1 in 15 min
        val stale = LowView.of(JSONObject(json.replace("\"age_min\":2", "\"age_min\":14")))
        assertTrue(stale.stale)
    }
}
