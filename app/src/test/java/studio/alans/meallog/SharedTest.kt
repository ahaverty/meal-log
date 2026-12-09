package studio.alans.meallog

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The shared glance status and low tiers as Meal Log shows them (9 Dec 2026). */
class SharedTest {
    @Test
    fun glanceKeysMapOntoTheBandColours() {
        assertEquals(listOf(0, 0, 1, 2, 3, 4, null), listOf("low", "low_soon", "low_side", "ok", "high", "very_high", "none").map { Glance.band(it) })
        val g = Glance.of(JSONObject("""{"label":"Low in ~20 min","key":"low_soon","level":"act","trend":"falling",
            "arrow":"FortyFiveDown","value":6.0,"low_in_min":21}"""))!!
        assertEquals("Low in ~20 min", g.label)
        assertEquals(0, g.band)
        assertEquals(21, g.lowInMin)
        assertNull(Glance.of(JSONObject("""{"label":"No data","key":"none"}""")))
        assertNull(Glance.of(null))
    }

    @Test
    fun theLowPageTakesTheGlanceWordAndColour() {
        // 6.0 is "In range" by band, but the watch says a low is coming: the page says so too, in red
        val v = LowView.of(JSONObject("""{"glucose":{"mmol":6.0,"at":"2026-12-09 21:00","age_min":1},
            "glance":{"label":"Low in ~20 min","key":"low_soon","trend":"falling","value":6.0},
            "lows":[{"tier":"significant","words":"significant low","label":"significant low to 2.8","lowest":2.8,
              "lowest_at":"2026-12-08 19:31","minutes_under":25,"ongoing":false}],
            "from":"2026-12-09 18:00","to":"2026-12-09 21:00"}"""))
        assertEquals("Low in ~20 min", v.word())
        assertEquals(0, v.bandIndex())
        assertEquals(listOf("significant"), v.lows.map { it.tier })
        // no glance (an older server): the band word, as before
        val old = LowView.of(JSONObject("""{"glucose":{"mmol":6.0},"to":"2026-12-09 21:00"}"""))
        assertEquals("In range", old.word())
        assertEquals(2, old.bandIndex())
    }

    @Test
    fun tierPhrasesAreFoundOnlyWhereTheyNameALow() {
        fun tiers(s: String) = LowTier.spans(s).map { it.third }
        assertEquals(listOf("dip"), tiers("Dip to 3.6 at Wed 15:06: a dip, no timing change.").take(1))
        assertEquals(listOf("dip", "dip"), tiers("Dip to 3.6 at Wed 15:06: a dip, no timing change."))
        assertEquals(listOf("significant"), tiers("Rebound after the 2.8 significant low. It comes down on its own."))
        assertEquals(listOf("low"), tiers("After the 15:06 low (3.4)"))
        assertEquals(listOf("low"), tiers("Low to 3.2 at Tue 19:31, one step later."))
        assertEquals(emptyList<String>(), tiers("Treat a low. Low side, falling. Not low yet."))
        assertEquals(listOf("severe"), tiers("severe low to 2.4"))
        val (s, e, _) = LowTier.spans("Rebound after the 2.8 significant low.").single()
        assertEquals("significant low", "Rebound after the 2.8 significant low.".substring(s, e))
        assertEquals("Rebound after the 2.8 significant low.", LowTier.annotate("Rebound after the 2.8 significant low.", false).text)
    }

    @Test
    fun tierColoursAreTheApprovedOnes() {
        assertEquals(0xFFC48A00.toInt(), LowTier.color("dip", false).value.shr(32).toInt())
        assertEquals(0xFFE8506E.toInt(), LowTier.color("low", true).value.shr(32).toInt())
        assertEquals(LowTier.color("significant", false), LowTier.color("severe", false))
        assertEquals("significant low", LowTier.word("significant"))
    }

    @Test
    fun recentLowsSayWhenAndHowLong() {
        val e = LowEpisode.of(JSONObject("""{"tier":"dip","words":"dip","label":"dip to 3.6","lowest":3.6,
            "lowest_at":"2026-12-09 15:06","minutes_under":15,"ongoing":false}"""))!!
        val now = Api.parseStamp("2026-12-09 21:00")!!
        assertEquals("15:06, 15 min under", RecentLows.whenText(e, now))
        assertTrue(RecentLows.whenText(e, Api.parseStamp("2026-12-10 09:00")!!).startsWith("Wed 15:06"))
        assertEquals("now", RecentLows.whenText(e.copy(ongoing = true), now))
        assertNull(LowEpisode.of(JSONObject("""{"tier":"weird"}""")))
    }
}
