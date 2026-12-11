package studio.alans.meallog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Mirrors meal-sync test_drink_tiers.py (the server's drinks.model). */
class NightModelTest {
    private val t0 = 1_800_000_000_000L
    private fun min(m: Int) = t0 + m * 60_000L
    private val guinness = Drink("Guinness", "Guinness Draught (pint)", "pint", 16.0, 18.8, false, key = "guinness")
    private val whiskey = Drink("Whiskey", "Irish whiskey", "measure", 0.0, 11.2, false, key = "whiskey")
    private fun had(d: Drink, at: Long) = Had(at.toString(), d, 1, at, emptyList(), true)

    @Test fun threePintsThenWhiskeys() {
        val h = listOf(had(guinness, min(0)), had(guinness, min(45)), had(guinness, min(90)), had(whiskey, min(135)), had(whiskey, min(180)))
        val n = NightModel.of(h, min(180))
        assertEquals(listOf(16, 16, 16, 0, 0), n.rows.map { it.enterG })
        assertEquals(min(90), n.easeStart)
        assertEquals(n.clearAt, n.easeEnd)
        assertTrue(!n.light && n.halfNow)
    }

    @Test fun fourthPintIsHalf() {
        val h = listOf(had(guinness, min(0)), had(guinness, min(40)), had(guinness, min(80)))
        assertEquals(8, NightModel.enterFor(guinness, h, min(120)))
        assertEquals(0, NightModel.enterFor(whiskey, h, min(120)))
    }

    @Test fun twoWhiskeysAtHomeAreLight() {
        val n = NightModel.of(listOf(had(whiskey, min(0)), had(whiskey, min(30))), min(30))
        assertTrue(n.light)
        assertNull(n.easeStart)
        assertTrue(NightModel.lines(n, min(30)).any { it.contains("no Ease-off") })
    }

    @Test fun clearTimeFromRate() {
        val n = NightModel.of(listOf(had(guinness, min(0))), min(0))
        assertEquals(min(0) + (18.8 / 8.0 * 3600_000L).toLong(), n.clearAt)
    }
}
