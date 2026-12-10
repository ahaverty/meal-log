package studio.alans.meallog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
}
