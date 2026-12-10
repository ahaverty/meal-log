package studio.alans.meallog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The eat timer's rules (9 Dec 2026: porridge bolused, eat in 10, low before the oats came through). */
class EatClockTest {
    private val m = EatClock.MIN
    private val bolus = 1_000_000_000_000L
    private fun hhmm(t: Long) = "+" + (t - bolus) / m
    /** Porridge: bolus now, eat in 10, 3 min prep (microwave + sit). */
    private fun porridge(prep: Int = 3) = EatClock.start(bolus, 10, "Porridge", 30, "plan", prep, bolus)!!

    @Test fun startsOnlyForARealPreBolus() {
        val t = porridge()
        assertEquals(bolus + 10 * m, t.eatAt)
        assertEquals(bolus + 7 * m, t.prepAt)
        assertFalse(t.prepDone)
        assertNull(EatClock.start(bolus, 0, "Porridge", 30, "plan", 3, bolus))     // "at the first bite"
        assertNull(EatClock.start(bolus, -5, "Pizza", 60, "plan", 0, bolus))       // bolus after eating
        assertNull(EatClock.start(bolus, 10, "Porridge", 30, "plan", 3, bolus + 11 * m))   // already past eat time
        assertTrue(EatClock.start(bolus, 10, "Toast", 30, "plan", 0, bolus)!!.prepDone)   // no prep minutes: no cue
    }

    @Test fun prepCueAtEatTimeMinusPrep() {
        val t = porridge()
        assertEquals(emptyList<EatCue>(), EatClock.tick(t, bolus + 6 * m).second)
        val (n, cues) = EatClock.tick(t, bolus + 7 * m)
        assertEquals(listOf(EatCue.PREP), cues)
        assertEquals(emptyList<EatCue>(), EatClock.tick(n, bolus + 8 * m).second)   // once
        assertEquals("Porridge in the microwave now", EatClock.prepLine("Porridge"))
    }

    @Test fun prepMinutesFromTheServerAfterTheStart() {
        val t = EatClock.start(bolus, 10, "Porridge", 30, "plan", 0, bolus)!!
        val n = EatClock.withPrep(t, 3, bolus + m)
        assertFalse(n.prepDone)
        assertEquals(bolus + 7 * m, n.prepAt)
        // too late for a prep cue: none
        assertTrue(EatClock.withPrep(t, 3, bolus + 8 * m).prepDone)
    }

    @Test fun eatTimeTurnsSilentlyIntoEatNow() {
        val (n, cues) = EatClock.tick(porridge(), bolus + 10 * m)
        assertEquals(listOf(EatCue.EAT_NOW), cues)   // the overtaken prep cue is not sent late
        val v = EatClock.view(n, bolus + 10 * m, ::hhmm)
        assertEquals("Porridge: eat now", v.title)
        assertFalse(v.countDown)
        val before = EatClock.view(porridge(), bolus + 2 * m, ::hhmm)
        assertEquals("Porridge: eat at +10", before.title)
        assertTrue(before.countDown)
        assertTrue(before.text.contains("Start it at +7"))
    }

    @Test fun glucoseUnder65AndFallingMeansEatNowOnce() {
        val t = porridge()
        val (n, cue) = EatClock.glucose(t, 6.1, true, bolus + 4 * m)
        assertEquals(EatCue.DROP, cue)
        assertTrue(n.eatShown)
        assertEquals(bolus + 4 * m, n.eatAt)   // the late alerts count from now
        assertNull(EatClock.glucose(n, 5.8, true, bolus + 6 * m).second)   // only once per timer
        assertEquals("Porridge: eat now", EatClock.view(n, bolus + 5 * m, ::hhmm).title)
        // falling but 6.5+, or under 6.5 and steady: nothing
        assertNull(EatClock.glucose(t, 7.0, true, bolus + 4 * m).second)
        assertNull(EatClock.glucose(t, 6.0, false, bolus + 4 * m).second)
        // after eat time the late alerts do the job
        assertNull(EatClock.glucose(t, 6.0, true, bolus + 11 * m).second)
    }

    /** A breakfast nudge's bolus, no Meal Log plan: the late buzz and alert stay. */
    private fun nudged() = EatClock.start(bolus, 10, "Porridge", 30, "breakfast", 3, bolus)!!

    @Test fun overdueOneBuzzAt5OneLoudAt15ThenNothing() {
        var t = EatClock.tick(nudged(), bolus + 10 * m).first
        var r = EatClock.tick(t, bolus + 15 * m)
        assertEquals(listOf(EatCue.OVER5), r.second); t = r.first
        assertEquals(emptyList<EatCue>(), EatClock.tick(t, bolus + 20 * m).second)
        r = EatClock.tick(t, bolus + 25 * m)
        assertEquals(listOf(EatCue.OVER15), r.second); t = r.first
        assertEquals(emptyList<EatCue>(), EatClock.tick(t, bolus + 40 * m).second)
        val v = EatClock.view(t, bolus + 26 * m, ::hhmm)
        assertEquals("Bolused at +0, not eaten", v.title)
        assertEquals("Eat or take fast carbs.", v.text)
        // phone asleep through 5 min late: only the loud one, not both
        assertEquals(listOf(EatCue.EAT_NOW, EatCue.OVER15), EatClock.tick(nudged(), bolus + 26 * m).second)
    }

    /** 10 Dec 2026: porridge planned, bolused 08:38, eat 08:47, eaten; 09:03 said "not eaten, take fast carbs". */
    @Test fun aPlansBolusCountsAsEatenAtEatTimeQuietly() {
        var t = EatClock.tick(porridge(), bolus + 10 * m).first
        var r = EatClock.tick(t, bolus + 15 * m)
        assertEquals(emptyList<EatCue>(), r.second); t = r.first   // no late buzz
        val v = EatClock.view(t, bolus + 16 * m, ::hhmm)
        assertEquals("Porridge: counted as eaten", v.title)
        assertFalse(v.text.contains("fast carbs"))
        assertFalse(v.countDown)
        r = EatClock.tick(t, bolus + 25 * m)
        assertEquals(listOf(EatCue.EATEN), r.second)                 // ends quietly, never OVER15
        assertEquals(listOf(EatCue.EATEN), EatClock.tick(porridge(), bolus + 26 * m).second)   // phone asleep, app updated
        assertFalse(r.first.over15)
    }

    /** 10 Dec 2026: pre-bolus from 5.0 flat allowed; 15 min after a plan's bolus, not eating yet = one quiet buzz. */
    @Test fun aPlansPreBolusGetsOneQuietCheck() {
        // porridge: bolus, eat at +10, check at +15. Glucose 5.6 at the bolus, 5.3 and falling at +15: buzz once
        var t = EatClock.glucose(porridge(), 5.6, false, bolus + 1 * m).first
        t = EatClock.tick(t, bolus + 10 * m).first
        t = EatClock.glucose(t, 5.3, true, bolus + 15 * m).first
        var r = EatClock.tick(t, bolus + 15 * m)
        assertEquals(listOf(EatCue.CHECK), r.second); t = r.first
        assertTrue(t.checked)
        assertEquals(emptyList<EatCue>(), EatClock.tick(t, bolus + 20 * m).second)    // once only
        assertEquals(t, EatTimer.of(t.json()))
        // rising since the bolus (he is eating), or no fresh reading: no buzz
        var u = EatClock.glucose(porridge(), 5.6, false, bolus + 1 * m).first
        u = EatClock.glucose(u, 6.0, false, bolus + 15 * m).first
        assertFalse(EatCue.CHECK in EatClock.tick(u, bolus + 15 * m).second)
        assertFalse(EatCue.CHECK in EatClock.tick(porridge(), bolus + 15 * m).second)
        // a 20 min pre-bolus: checked 5 min past eat time, not before
        val long = EatClock.start(bolus, 20, "Toast", 30, "plan", 0, bolus)!!
        assertEquals(bolus + 25 * m, EatClock.checkAt(long))
        // a nudge's timer (not a plan) keeps its own late buzz and alert, no check
        assertEquals(listOf(EatCue.EAT_NOW, EatCue.OVER15), EatClock.tick(nudged(), bolus + 26 * m).second)
    }

    @Test fun glucoseRisingWellAfterEatTimeMeansHeAte() {
        var t = EatClock.glucose(nudged(), 6.0, false, bolus + 2 * m).first
        assertEquals(6.0, t.g0, 0.0)
        assertNull(EatClock.glucose(t, 7.0, false, bolus + 9 * m).second)   // before eat time: nothing
        t = EatClock.glucose(t, 7.0, false, bolus + 12 * m).first
        assertEquals(6.0, t.g0, 0.0)                                        // the first read stays the base
        assertNull(EatClock.glucose(t, 7.2, false, bolus + 14 * m).second)  // up 1.2: not yet
        assertEquals(EatCue.EATEN, EatClock.glucose(t, 7.6, false, bolus + 16 * m).second)
        assertNull(EatClock.glucose(t, 7.6, true, bolus + 16 * m).second)   // falling: no
        // survives the prefs round trip (app update)
        assertEquals(t, EatTimer.of(t.json()))
    }

    @Test fun outOfHomeNoPrepCueOnThePhone() {
        assertFalse(EatClock.prepOnPhone(false))
        assertTrue(EatClock.prepOnPhone(true))
        assertTrue(EatClock.prepOnPhone(null))   // server unreachable: the buzz is the safer side
    }

    @Test fun endsAnHourAfterTheBolus() {
        val t = porridge()
        assertEquals(listOf(EatCue.END), EatClock.tick(t, bolus + 60 * m).second)
        assertTrue(EatClock.nextWake(t, bolus + 59 * m) <= bolus + 60 * m)
    }

    @Test fun foodLoggedEndsItOnlyNearEatTime() {
        val t = porridge()
        assertFalse(EatClock.ateBy(t, bolus + m))       // the sheet log right after the bolus
        assertTrue(EatClock.ateBy(t, bolus + 7 * m))     // at prep time
        assertTrue(EatClock.ateBy(t, bolus + 12 * m))
    }

    @Test fun plusFiveOnlyWhenGlucoseIsFine() {
        val t = porridge()
        assertFalse(EatClock.canExtend(t, bolus + 2 * m))   // no reading yet
        val ok = EatClock.glucose(t, 7.2, false, bolus + 2 * m).first
        assertTrue(EatClock.view(ok, bolus + 3 * m, ::hhmm).plus5)
        val n = EatClock.extend(ok, bolus + 3 * m)
        assertEquals(bolus + 15 * m, n.eatAt)
        val falling = EatClock.glucose(t, 7.2, true, bolus + 2 * m).first
        assertFalse(EatClock.canExtend(falling, bolus + 3 * m))
        assertEquals(falling, EatClock.extend(falling, bolus + 3 * m))
        val low = EatClock.glucose(t, 6.3, false, bolus + 2 * m).first
        assertFalse(EatClock.canExtend(low, bolus + 3 * m))
        assertFalse(EatClock.canExtend(ok, bolus + 20 * m))   // reading too old
    }

    @Test fun nextWakeIsTheSoonestStepOrTheGlucosePoll() {
        val t = porridge()
        assertEquals(bolus + 5 * m, EatClock.nextWake(t, bolus))
        assertEquals(bolus + 7 * m, EatClock.nextWake(t, bolus + 6 * m))
        assertNotNull(EatTimer.of(t.json()).takeIf { it == t })   // survives a restart
    }
}
