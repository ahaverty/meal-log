package studio.alans.meallog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CoachTest {
    private fun view(show: Boolean = true, chance: Int = 60) =
        CoachView(9.7, 7.3, 11.0, chance, false, "why", show, emptyList(), null, null, null, null)

    @Test fun in10Rounds() {
        assertEquals("6 in 10", in10(60))
        assertEquals("9 in 10", in10(91))
        assertEquals("0 in 10", in10(-3))
    }

    @Test fun headline() {
        assertEquals("6 in 10 times under 10 as planned", coachHeadline(view(), false))
        assertEquals("Should stay under 10, likely about 10 (rough guess)", coachHeadline(view(show = false), true))
        assertFalse(coachHeadline(view(), true).contains("U "))
    }

    @Test fun oneLineWithNothingToChoose() {
        // a course out: no options, so one line and no Keep my plan
        val out = view(chance = 40).copy(eatingOut = true)
        assertEquals("4 in 10 times under 10 as planned (rough guess). Enjoy it, the 3 h check follows.", coachLine(out, false, true))
        assertEquals("Keeping your plan. 4 in 10 times under 10.", coachLine(out, true, false))
        assertEquals("6 in 10 times under 10 as planned.", coachLine(view(), false, false))
    }

    @Test fun onlyOptionsWorthIt() {
        // as planned 6 in 10, about 9.7: an option needs 2 in 10 more or a peak 1.0 lower
        fun opt(chance: Int, peak: Double) = CoachOption("x", "x", "", peak, chance, emptyList(), false, "")
        assertFalse(worthIt(opt(70, 9.0), view()))
        assertTrue(worthIt(opt(80, 9.5), view()))
        assertTrue(worthIt(opt(65, 8.7), view()))
    }

    @Test fun camapsStepsNumberedInTheAppsWords() {
        val bolus = CamapsStep(CamapsStep.Kind.Bolus, "Bolus", "60 g", "13:00", "at the first bite")
        val slow = CamapsStep(CamapsStep.Kind.AddMeal, "Add meal › Slowly absorbed meal", "42 g", "13:00", null)
        assertEquals("1. Bolus calculator", stepTitle(bolus, 0, 2))
        assertEquals("2. Add meal › Slowly absorbed meal", stepTitle(slow, 1, 2))
        assertEquals("Bolus calculator", stepTitle(bolus, 0, 1))
        assertEquals("toast, jam and juice", partNote("rest of the toast, jam and juice"))
        assertEquals("14g carbs + 12g fat/protein extra", partNote("14g carbs + 12g fat/protein extra"))
    }
}
