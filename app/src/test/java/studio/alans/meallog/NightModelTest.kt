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
        assertTrue(NightModel.short(n, min(30)).contains("No Ease-off needed"))
    }

    @Test fun clearTimeFromRate() {
        val n = NightModel.of(listOf(had(guinness, min(0))), min(0))
        assertEquals(min(0) + (18.8 / 8.0 * 3600_000L).toLong(), n.clearAt)
    }

    @Test fun camapsOpensOnlyWhenThereIsSomethingToDo() {
        // first pint: 16 g, no Ease-off yet
        val p1 = had(guinness, min(0))
        assertEquals(listOf("16 g"), NightModel.camapsFor(emptyList(), p1, min(0)).map { it.value })
        // whiskey at home, light: nothing, CamAPS stays shut
        assertTrue(NightModel.camapsFor(emptyList(), had(whiskey, min(0)), min(0)).isEmpty())
        // the 3rd pint starts Ease-off: grams and Ease-off together
        val two = listOf(p1, had(guinness, min(45)))
        val s3 = NightModel.camapsFor(two, had(guinness, min(90)), min(90))
        assertEquals(listOf(CamapsStep.Kind.Bolus, CamapsStep.Kind.Mode), s3.map { it.kind })
        assertTrue(s3[1].value.startsWith("until "))
        // FX Watcher runs it like a meal: Ease-off first, then the grams in the calculator
        val r = FxRunPlan.build(CamapsView(null, null, s3, null),
            java.util.Calendar.getInstance().apply { timeInMillis = min(90) }.let { it.get(java.util.Calendar.HOUR_OF_DAY) * 60 + it.get(java.util.Calendar.MINUTE) }, "k")
        assertTrue(r.steps.matches(Regex("""EASE:\d+;MEAL:16""")))
        assertTrue(r.notIncluded.isEmpty())
        // 4th pint: half, and Ease-off is already on, so only the grams
        val s4 = NightModel.camapsFor(two + had(guinness, min(90)), had(guinness, min(135)), min(135))
        assertEquals(listOf("8 g"), s4.map { it.value })
        // whiskey after 3 pints: nothing to do
        assertTrue(NightModel.camapsFor(two + had(guinness, min(90)), had(whiskey, min(135)), min(135)).isEmpty())
    }

    @Test fun shortLinesAreShort() {
        val h = listOf(had(guinness, min(0)), had(guinness, min(45)), had(guinness, min(90)), had(guinness, min(135)))
        val lines = NightModel.short(NightModel.of(h, min(135)), min(135))
        assertEquals("Guinness: 8 g (half)", lines[0])
        assertTrue(lines.all { it.length <= 36 })
    }

    @Test fun easeOffCappedAtSixHours() {
        val st = NightModel.easeStep(min(600), min(0))
        assertEquals("until " + Api.hhmm(min(360)), st.value)
        assertTrue(st.sub!!.contains("6 h"))
    }
}
