package studio.alans.meallog

import android.content.pm.ActivityInfo
import android.view.Surface
import org.junit.Assert.assertEquals
import org.junit.Test

class LinkTest {
    @Test
    fun leavingHoldsTheWayRoundItIs() {
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, heldOrientation(Surface.ROTATION_0, true))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, heldOrientation(Surface.ROTATION_90, false))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE, heldOrientation(Surface.ROTATION_270, false))
    }

    @Test
    fun unlockScreenSaysWhatItIsFor() {
        assertEquals("Unlock to plan your meal", unlockTitle("plan"))
        assertEquals("Unlock to treat your low", unlockTitle("low"))
        assertEquals("Unlock to open Meal Log", unlockTitle("settings"))
        assertEquals("Unlock to open Meal Log", unlockTitle(null))
    }
}
