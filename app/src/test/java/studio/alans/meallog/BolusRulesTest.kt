package studio.alans.meallog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The phone's copy of the live bolus check rules (approved by Alan 9 Dec 2026), priority 7, 5, 6, 3, 4, 2, 2b, 1. */
class BolusRulesTest {
    private val now = 1_000_000L
    private fun d(mmol: Double?, age: Int? = 2, d15: Double? = 0.0, trend: String? = "flat", min: Double = 0.0,
                  seen: Boolean = false, waits: Int = 0, bite: Double? = null, recent: List<Double> = emptyList()) =
        BolusRules.decide(mmol, age, d15, trend, min, seen, waits, now, sinceBite = bite, recent = recent)

    @Test fun eachRule() {
        assertEquals("done", d(6.0, seen = true).verdict)
        assertEquals(7, d(null).rule); assertEquals(7, d(6.0, age = 20).rule)
        d(4.2).let { assertEquals(5, it.rule); assertEquals("meallog://hypo", it.actionUrl); assertEquals(15, it.recheckMin) }
        d(7.0, min = -46.0).let { assertEquals(6, it.rule); assertEquals("late", it.replan) }
        d(11.0).let { assertEquals(3, it.rule); assertEquals(true, it.tap) }
        d(4.8).let { assertEquals("wait", it.verdict); assertEquals(10, it.recheckMin) }
        d(4.8, waits = 2).let { assertEquals("ask", it.verdict); assertEquals(listOf("All", "About half", "Less"), it.options) }
        assertEquals(1, d(5.2, trend = "rising").rule)                          // rising: the food is in
        assertEquals(1, d(5.2).rule)                                             // 5.0 to 5.5 flat: a pre-bolus is fine (10 Dec 2026)
        assertEquals("wait", d(5.2, d15 = -0.4, trend = "falling").verdict)      // falling: under 5.5 still waits
        assertEquals("early", d(9.5, d15 = 3.5, trend = "rising", min = 20.0).verdict)
        assertEquals(1, d(9.5, d15 = 1.0, trend = "rising", min = 20.0).rule)    // not fast enough
        assertEquals("as_planned", d(7.0, min = 10.0).verdict)
    }

    @Test fun priority() {
        assertEquals(7, d(4.0, age = 30, min = -50.0).rule)            // 7 before 5 and 6
        assertEquals(5, d(4.0, min = -50.0).rule)                      // 5 before 6
        assertEquals(6, d(11.0, min = -50.0).rule)                     // 6 before 3
        assertEquals(3, d(11.0, d15 = 4.0, trend = "rising").rule)     // 3 before 2 (at time)
        assertEquals(4, d(4.8, min = 0.0, bite = 30.0, recent = listOf(4.6, 4.7, 4.8)).rule)   // 4 before 2b
        d(9.5, d15 = 3.0, trend = "rising", min = 20.0, bite = 15.0, recent = listOf(8.0, 9.0, 9.5)).let {
            assertTrue(it.line.startsWith("9.5 and rising fast"))     // 2 before 2b
        }
    }

    // Tonight's plan (19:27, 5.9 falling, bolus 30 min after first bite = 20:06): 19:31 5.9, 19:36 5.9, 19:41 6.2
    @Test fun rule2bTonight() {
        val at1941 = d(6.2, d15 = 0.3, trend = "rising", min = 25.0, bite = 5.0, recent = listOf(5.9, 5.9, 6.2))
        assertEquals(1, at1941.rule)                                    // one rise: keep waiting
        val rising1946 = d(6.5, d15 = 0.6, trend = "rising", min = 20.0, bite = 10.0, recent = listOf(5.9, 6.2, 6.5))
        assertEquals("early", rising1946.verdict); assertEquals("Bolus now", rising1946.title)
        assertEquals("You're rising, the food is in.", rising1946.line)
        val flat1946 = d(6.2, d15 = 0.3, trend = "flat", min = 20.0, bite = 10.0, recent = listOf(5.9, 6.2, 6.2))
        assertEquals("as_planned", flat1946.verdict)                    // flat: keep waiting
        assertEquals(1, d(6.5, min = 20.0, bite = 9.0, recent = listOf(5.9, 6.2, 6.5)).rule)    // under 10 min since the bite
        assertEquals(1, d(5.4, min = 20.0, bite = 15.0, recent = listOf(5.0, 5.2, 5.4)).rule)   // under 5.5
        assertEquals(1, d(6.5, min = 20.0, bite = null, recent = listOf(5.9, 6.2, 6.5)).rule)   // a pre-bolus plan
        assertTrue(BolusRules.risingTwice(listOf(5.9, 6.2, 6.5)))
        assertFalse(BolusRules.risingTwice(listOf(6.2, 6.5)))
    }

    @Test fun prepareOnlyWhatIsNeeded() {
        assertEquals(listOf("half", "quarter"), d(4.8).prepare)
        assertEquals(listOf("late"), d(7.0, min = -31.0).prepare)
        assertTrue(d(7.0, min = -10.0).prepare.isEmpty())
        assertTrue(d(7.0, min = -50.0).prepare.isEmpty())   // late itself replans, nothing more ahead
    }

    @Test fun ateAllEndsTheWait() {
        val v = BolusRules.afterAte(d(4.8, waits = 2), "all")
        assertEquals("as_planned", v.verdict); assertNull(v.recheckMin)
        assertEquals("wait", BolusRules.afterAte(d(4.8), null).verdict)
    }

    @Test fun checkTimes() {
        val m = 60_000L; val bolus = 100 * 60 * m
        assertEquals(bolus - 60 * m, BolusRules.nextCheckAt(bolus - 90 * m, bolus))
        assertEquals(bolus - 5 * m, BolusRules.nextCheckAt(bolus - 6 * m, bolus))
        assertEquals(bolus - 2 * m, BolusRules.nextCheckAt(bolus - 4 * m, bolus))
        assertEquals(bolus + 30 * m, BolusRules.nextCheckAt(bolus, bolus))
        assertEquals(bolus + 45 * m, BolusRules.nextCheckAt(bolus + 31 * m, bolus))
        assertNull(BolusRules.nextCheckAt(bolus + 46 * m, bolus))
    }

    @Test fun alarmButtons() {
        assertEquals("Run in CamAPS" to "meallog://plan?bolus=7&run=1", BolusCheck.actionsFor(7, d(7.0), true).first())
        assertEquals("Open plan" to "meallog://plan?bolus=7", BolusCheck.actionsFor(7, null, false).first())
        assertEquals(listOf("All", "About half", "Less"), BolusCheck.actionsFor(7, d(4.8, waits = 2), true).map { it.first })
        assertEquals("meallog://hypo", BolusCheck.actionsFor(7, d(4.0), true).first().second)
    }

    @Test fun verdictSurvivesPrefs() {
        val v = d(4.8, waits = 2)
        val back = Verdict.of(v.json())
        assertEquals(v.verdict, back.verdict); assertEquals(v.options, back.options); assertEquals(v.asOf, back.asOf)
        assertEquals(v.mmol, back.mmol)
    }

    @Test fun noUnitsOrDashes() {
        val all = listOf(d(6.0, seen = true), d(null), d(4.2), d(7.0, min = -46.0), d(11.0), d(5.2), d(5.2, waits = 2),
            d(9.5, d15 = 3.5, trend = "rising", min = 20.0), d(6.5, min = 20.0, bite = 10.0, recent = listOf(5.9, 6.2, 6.5)), d(7.0))
        all.flatMap { listOf(it.title, it.line) }.forEach { w ->
            assertFalse(w, Regex("""\d\s*(U|units?)\b""").containsMatchIn(w))
            assertFalse(w, w.contains('–') || w.contains('—'))
        }
    }
}
