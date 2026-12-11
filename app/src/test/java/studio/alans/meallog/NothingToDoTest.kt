package studio.alans.meallog

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 11 Dec 2026: two neat whiskeys planned as "nothing to do" showed an empty CamAPS card. */
class NothingToDoTest {
    @Test fun emptyPlanIsNothing() = assertTrue(nothingToDo(0, 0.0, null, 0))
    @Test fun noCarbsAtAllIsNothing() = assertTrue(nothingToDo(0, null, null, 0))
    @Test fun aStepIsSomething() = assertFalse(nothingToDo(1, 0.0, null, 0))
    @Test fun carbsWithoutStepsAreSomething() = assertFalse(nothingToDo(0, 30.0, null, 0))
    @Test fun aReminderIsSomething() = assertFalse(nothingToDo(0, 0.0, null, 1))
}
