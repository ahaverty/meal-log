package studio.alans.meallog

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Think Like a Pancreas additions (8 Dec 2026): reminder fields, rebound guide, under 10, experiments. */
class TlapTest {
    private fun g(mmol: Double, d15: Double) = Glucose(mmol, 2, d15)

    @Test fun notTrendFromTheServer() {
        val chk = GlucoseCheck.of("""{"below":5.0,"not_trend":"rising"}""")!!
        assertEquals("rising", chk.notTrend)
        assertTrue(chk.met(g(4.4, -0.1)))      // still low, flat: ring
        assertFalse(chk.met(g(4.4, 0.6)))      // rising: it's working
        assertTrue(chk.met(g(3.6, 0.6)))       // under 4 always counts
        assertFalse(chk.met(g(5.5, -0.5)))     // not low
    }

    @Test fun aboveAndNotFalling() {
        val chk = GlucoseCheck.of("""{"above":10,"not_trend":"falling"}""")!!
        assertTrue(chk.met(g(11.2, 0.0)))
        assertFalse(chk.met(g(11.2, -0.8)))
        assertFalse(chk.met(g(9.0, 0.5)))
    }

    @Test fun olderFieldsStillWork() {
        val chk = GlucoseCheck.of("""{"below":5,"trend":"falling"}""")!!
        assertNull(chk.notTrend)
        assertTrue(chk.met(g(4.6, -0.5)))
        assertFalse(chk.met(g(4.6, 0.5)))
        assertEquals(chk, GlucoseCheck.of(chk.json().toString()))
    }

    @Test fun notFallingInWords() {
        val chk = GlucoseCheck.parse("Check glucose: above 10 and not falling? Boost for 2 h")!!
        assertEquals(10.0, chk.above!!, 0.0)
        assertEquals("falling", chk.notTrend)
        assertNull(chk.trend)
    }

    @Test fun stepKeepsTheNewFields() {
        val j = JSONObject("""{"id":"hypo-ab-recheck","in_min":13,"text":"Recheck glucose.","if_glucose":{"below":5,"not_trend":"rising"},
            "close_if":"rising","action":{"kind":"hypo","label":"Log treatment","url":"meallog://hypo"}}""")
        val st = Step.of(j)
        assertEquals("hypo-ab-recheck", st.key)
        assertEquals("rising", st.closeIf)
        assertEquals("meallog://hypo", st.action!!.optString("url"))
        assertEquals(st.key, Step.of(st.json()).key)
        // an old server's step has none of them
        val old = Step.of(JSONObject("""{"in_min":30,"text":"Check glucose"}"""))
        assertEquals("", old.key); assertNull(old.action)
    }

    @Test fun reminderRoundTripsItsAction() {
        val r = Reminder(3, 1000L, "Recheck", false, 0L, key = "k", closeIf = "rising",
            action = """{"kind":"hypo","label":"Log treatment","url":"meallog://hypo"}""")
        val back = Reminder.of(r.json())
        assertEquals("meallog://hypo", back.actionUrl)
        assertEquals("Log treatment", back.actionLabel)
        assertEquals("rising", back.closeIf)
        assertNull(Reminder(4, 0L, "x", false, 0L).actionUrl)
    }

    @Test fun planKeepsUnder10AndEatingOut() {
        val j = JSONObject("""{"text":"t","session":"s","extras":{"carbs":40,"under10":{"verdict":"likely","record":"2 of 3 under 10",
            "separates":"chips in the bolus","smallest_change":null}},"eating_out":{"id":"ab","checks":[]}}""")
        val pl = Plan.of(j, "chilli", 0L)
        assertEquals("likely", pl.under10!!.optString("verdict"))
        assertEquals("ab", pl.eatingOut!!.optString("id"))
        val again = Plan.of(pl.json())
        assertEquals("2 of 3 under 10", again.under10!!.optString("record"))
        assertEquals("ab", again.eatingOut!!.optString("id"))
    }

    @Test fun under10Words() {
        assertEquals(true, under10Headline("likely").second)
        assertEquals(false, under10Headline("unlikely").second)
        assertNull(under10Headline(null).second)
    }

    @Test fun reboundGuide() {
        val j = JSONObject("""{"bands":[{"min":0,"p25":3.2,"median":3.5,"p75":3.7},{"min":10,"p25":3.6,"median":3.9,"p75":4.3},
            {"min":120,"p25":7.0,"median":8.6,"p75":10.4}],"typical":{"n":41,"above10":23,"peak_p25":8.1,"peak_p75":11.3},
            "lows_used":79,"days":60,"low":{"at":"2026-12-08 19:31","nadir":2.8},"today":[{"min":-30,"mmol":8.0},{"min":0,"mmol":2.8},
            {"min":125,"mmol":13.4}],"line":"You're here","warnings":["A Boost is planned at 20:30"],"treated_g":15}""")
        val r = Rebound.of(j)
        assertTrue(r.hasLow)
        assertEquals(3, r.bands.size)
        assertEquals(15, r.treatedG)
        assertEquals(8.6, r.bandAt(115)!!.median, 0.0)
        assertNull(r.bandAt(60))                 // no band within 10 min
        assertEquals(13.4, r.todayAt(123)!!, 0.0)
        val (lo, hi) = r.yRange()
        assertEquals(2.0, lo, 0.0); assertEquals(13.9, hi, 1e-9)
        assertEquals(1, r.warnings.size)
        assertFalse(Rebound.of(JSONObject("""{"bands":[],"low":null,"line":"No low in the last 4 h."}""")).hasLow)
    }

    @Test fun sinceLowWords() {
        assertEquals("30 min before", sinceLow(-30))
        assertEquals("1 h 20 min", sinceLow(80))
        assertEquals("2 h", sinceLow(120))
    }

    @Test fun experimentRow() {
        val x = Experiment.of(JSONObject("""{"id":1,"name":"Dinner bolus by the Fiasp timing table","start":"2026-12-08","status":"running",
            "meals":0,"progress":"0 of 10 meals, day 0 of 14","verdict":null,"why":[]}"""))
        assertEquals("Running", x.verdictWord)
        assertEquals(0, x.meals)
        assertEquals("8 Dec", shortDate(x.start))
        assertEquals("Better", Experiment.of(JSONObject("""{"id":2,"name":"n","status":"done","verdict":"better"}""")).verdictWord)
    }
}
