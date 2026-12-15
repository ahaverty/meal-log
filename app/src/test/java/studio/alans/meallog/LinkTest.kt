package studio.alans.meallog

import org.junit.Assert.assertEquals
import org.junit.Test

class LinkTest {
    @Test
    fun unlockScreenSaysWhatItIsFor() {
        assertEquals("Unlock to plan your meal", unlockTitle("plan"))
        assertEquals("Unlock to treat your low", unlockTitle("low"))
        assertEquals("Unlock to open Meal Log", unlockTitle("settings"))
        assertEquals("Unlock to open Meal Log", unlockTitle(null))
    }
}
