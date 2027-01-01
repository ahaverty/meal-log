package studio.alans.meallog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FxRunTest {
    private fun st(kind: CamapsStep.Kind, label: String, value: String) = CamapsStep(kind, label, value, null, null)
    private fun cv(vararg s: CamapsStep) = CamapsView(null, null, s.toList(), null)
    private val now = 11 * 60 + 40

    @Test fun slowThenBoostThenMealInThatOrder() {
        val r = FxRunPlan.build(cv(
            st(CamapsStep.Kind.Bolus, "Bolus", "45 g"),
            st(CamapsStep.Kind.Mode, "Boost", "11:45 to 13:45"),
            st(CamapsStep.Kind.AddMeal, "Add meal › Slowly absorbed meal", "15 g"),
        ), now, "k")
        assertEquals("SLOW:15;BOOST:120;MEAL:45", r.steps)
        assertTrue(r.notIncluded.isEmpty())
        assertTrue(r.hasMeal)
    }

    @Test fun aBoostThatStartsLaterIsPlannedWithItsStartTime() {
        val r = FxRunPlan.build(cv(st(CamapsStep.Kind.Bolus, "Bolus", "45 g"), st(CamapsStep.Kind.Mode, "Boost", "19:40 to 21:40")), now, "k", laterOk = true)
        assertEquals("BOOST:120@19:40;MEAL:45", r.steps)
        assertTrue(r.notIncluded.isEmpty())
        assertEquals("Boost 19:40 to 21:40", r.later)
    }

    @Test fun anEaseOffPastMidnightKeepsItsClock() {
        val r = FxRunPlan.build(cv(st(CamapsStep.Kind.Mode, "Ease-off", "23:30 to 01:00")), 22 * 60, "k", laterOk = true)
        assertEquals("EASE:90@23:30", r.steps)
        assertEquals("Ease-off 23:30 to 01:00", r.later)
    }

    @Test fun anOlderFxWatcherStillGetsTheLaterOneLeftOutAndListed() {
        val r = FxRunPlan.build(cv(st(CamapsStep.Kind.Bolus, "Bolus", "45 g"), st(CamapsStep.Kind.Mode, "Boost", "20:30 to 22:30")), now, "k", laterOk = false)
        assertEquals("MEAL:45", r.steps)
        assertEquals(listOf("Boost 20:30 to 22:30"), r.notIncluded)
        assertEquals(null, r.later)
    }

    @Test fun moreThanEightHoursAheadIsLeftOut() {
        val r = FxRunPlan.build(cv(st(CamapsStep.Kind.Mode, "Boost", "20:30 to 22:30")), 11 * 60, "k", laterOk = true)
        assertEquals("", r.steps)
        assertEquals(listOf("Boost 20:30 to 22:30"), r.notIncluded)
    }

    @Test fun aBoostAboutNowIsStillNow() {
        val r = FxRunPlan.build(cv(st(CamapsStep.Kind.Mode, "Boost", "11:50 to 12:50")), now, "k", laterOk = true)
        assertEquals("BOOST:60", r.steps)
        assertEquals(null, r.later)
    }

    @Test fun untilEndStartsNow() {
        val r = FxRunPlan.build(cv(st(CamapsStep.Kind.Mode, "Ease-off", "until 13:40")), now, "k")
        assertEquals("EASE:120", r.steps)
    }

    @Test fun checksAndOtherAddMealTypesAreNeverRun() {
        val r = FxRunPlan.build(cv(
            st(CamapsStep.Kind.AddMeal, "Add meal › Meal or snack", "10 g"),
            st(CamapsStep.Kind.Check, "Check glucose", "13:00"),
            st(CamapsStep.Kind.Other, "Walk", ""),
        ), now, "k")
        assertEquals("", r.steps)
        assertEquals(3, r.notIncluded.size)
    }

    @Test fun theKeyIsStableForTheSamePlanAndChangesWithTheSteps() {
        val a = cv(st(CamapsStep.Kind.Bolus, "Bolus", "45 g"))
        val b = cv(st(CamapsStep.Kind.Bolus, "Bolus", "50 g"))
        assertEquals(FxRunPlan.build(a, now, "k").key, FxRunPlan.build(a, now + 3, "k").key)
        assertTrue(FxRunPlan.build(a, now, "k").key != FxRunPlan.build(b, now, "k").key)
        assertTrue(FxRunPlan.build(a, now, "k").key != FxRunPlan.build(a, now, "other plan").key)
        assertTrue(FxRunPlan.build(a, now, "k").key.matches(Regex("[A-Za-z0-9]{21}")))
    }

    @Test fun outOfRangeAmountsAreLeftOut() {
        val r = FxRunPlan.build(cv(st(CamapsStep.Kind.Bolus, "Bolus", "200 g"), st(CamapsStep.Kind.AddMeal, "Add meal › Slowly absorbed meal", "2 g")), now, "k")
        assertEquals("", r.steps)
    }

    @Test fun theCorrectionFollowsThePlannersTapGlucoseLine() {
        fun bolus(sub: String?) = CamapsStep(CamapsStep.Kind.Bolus, "Bolus", "36 g", null, sub)
        assertTrue(FxRunPlan.build(CamapsView(null, null, listOf(bolus("now. Tap glucose: yes, adds about 1.4 U (9.7 rising)")), null), now, "k").correction)
        assertTrue(!FxRunPlan.build(CamapsView(null, null, listOf(bolus("now. Tap glucose no, alcohol since last night")), null), now, "k").correction)
        assertTrue(!FxRunPlan.build(CamapsView(null, null, listOf(bolus(null)), null), now, "k").correction)
    }
}
