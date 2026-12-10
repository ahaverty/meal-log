package studio.alans.meallog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class PlanTimelineTest {
    private fun at(h: Int, m: Int): Long = Calendar.getInstance().apply {
        set(2026, Calendar.DECEMBER, 9, h, m, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    @Test fun nowBolusIsNotItsCheck() {
        // 10 Dec 2026: a course planned 15:25 with "bolus now" armed its "did you bolus?" check for 15:35,
        // and the card said "Bolus in 9 min (15:35)". The bolus is due at 15:25; 15:35 is only the ring.
        val planned = at(15, 25); val check = at(15, 35)
        assertEquals(planned, PlanTimeline.bolusAt(0, planned, check))
        assertEquals("Bolus now", PlanTimeline.next(at(15, 26), PlanTimeline.bolusAt(0, planned, check), null)!!.text)
        assertFalse(PlanTimeline.afterBite(planned, PlanTimeline.bolusAt(0, planned, check)))
        // a later bolus follows its reminder (moved by +10)
        assertEquals(at(15, 55), PlanTimeline.bolusAt(20, at(15, 45), at(15, 55)))
        assertEquals(at(15, 45), PlanTimeline.bolusAt(20, at(15, 45), null))
        assertNull(PlanTimeline.bolusAt(null, null, null))
    }

    @Test fun timingThatOnlyRepeatsTheTime() {
        assertTrue(PlanTimeline.sameAsHeadline("now"))
        assertTrue(PlanTimeline.sameAsHeadline("15:21"))
        assertTrue(PlanTimeline.sameAsHeadline("at 9:05"))
        assertFalse(PlanTimeline.sameAsHeadline("30 min after first bite"))
    }

    @Test fun nextStepLine() {
        val bolus = at(20, 6)
        assertEquals("Bolus in 12 min (20:06)", PlanTimeline.next(at(19, 54), bolus, null)!!.text)
        assertEquals("Bolus in 1 h 6 min (20:06)", PlanTimeline.next(at(19, 0), bolus, null)!!.text)
        assertTrue(PlanTimeline.next(at(20, 6), bolus, null)!!.now)
        assertEquals("Bolus now", PlanTimeline.next(at(20, 9), bolus, null)!!.text)
        val done = PlanTimeline.next(at(20, 9), bolus, at(20, 7))!!
        assertEquals("Bolused 20:07", done.text); assertTrue(done.done)
        assertNull(PlanTimeline.next(at(20, 0), null, null))
    }

    @Test fun preBolusTimelineOrder() {
        // pre-bolus: bolus 19:30, eat 19:45
        val ms = PlanTimeline.marks(at(19, 27), at(19, 45), at(19, 30), null, listOf(at(21, 45)))
        assertEquals(listOf(PlanTimeline.Kind.Plan, PlanTimeline.Kind.Bolus, PlanTimeline.Kind.Eat, PlanTimeline.Kind.Check), ms.map { it.kind })
        assertFalse(PlanTimeline.afterBite(at(19, 45), at(19, 30)))
        assertEquals(0f, PlanTimeline.fraction(at(19, 0), ms), 0f)
        assertEquals(1f, PlanTimeline.fraction(at(23, 0), ms), 0f)
        assertEquals(0.5f, PlanTimeline.fraction(at(20, 36), ms), 0.01f)
    }

    @Test fun startedEatingReanchors() {
        // planned eat 19:36, bolus 30 min after: tapping at 19:41 moves everything 5 min, the bolus to 20:11
        val eat = at(19, 36); val bolus = at(20, 6)
        assertTrue(PlanTimeline.afterBite(eat, bolus))
        val ms = PlanTimeline.startedShift(at(19, 41), eat)
        assertEquals(at(20, 11), bolus + ms)
        assertEquals(at(19, 31) - eat, PlanTimeline.startedShift(at(19, 31), eat))   // early: moves back
    }

    @Test fun reassureUsesRealTime() {
        assertEquals("Your phone rings at 20:26 and every 5 min until CamAPS shows the bolus.", PlanTimeline.reassure(at(20, 26)))
        assertNull(PlanTimeline.reassure(null))
        assertEquals("Your phone keeps ringing every 5 min until CamAPS shows the bolus.", PlanTimeline.reassure(at(20, 0), at(20, 1)))
    }

    @Test fun subline() {
        val sub = "30 min after first bite · Tap glucose no, falling"
        assertEquals("30 min after first bite", PlanTimeline.timing(sub))
        assertEquals(false, PlanTimeline.tapFrom(sub))
        assertEquals(true, PlanTimeline.tapFrom("now · Tap glucose: yes, 11.2"))
        assertEquals("Tap glucose no, falling", PlanTimeline.tapSegment(sub))
        assertEquals("Don't add glucose", PlanTimeline.tapLabel(false))
        assertEquals("The calculator doses only for the carbs, no correction on top.", PlanTimeline.tapWhy(false))
        assertTrue(PlanTimeline.tapWhy(true).contains("correction"))
    }

    @Test fun clockNear() {
        assertEquals(at(20, 6), PlanTimeline.clockNear("20:06", at(19, 36)))
        assertEquals(at(0, 10) + 24 * 3600_000L, PlanTimeline.clockNear("00:10", at(23, 50)))
        assertNull(PlanTimeline.clockNear("soon", at(19, 0)))
    }

    @Test fun noUnitsOrDashes() {
        val words = listOf(PlanTimeline.tapWhy(true), PlanTimeline.tapWhy(false), PlanTimeline.reassure(at(20, 0))!!,
            PlanTimeline.next(at(19, 0), at(20, 0), null)!!.text)
        words.forEach { w ->
            assertFalse(w, Regex("""\d\s*(U|units?)\b""").containsMatchIn(w))
            assertFalse(w, w.contains('–') || w.contains('—'))
        }
    }
}

class CareLinesTest {
    private val h = 3600_000L
    private val start = 1_000_000_000_000L

    @Test fun sensorBattery() {
        val end = start + 240 * h; val grace = end + 12 * h
        val fresh = CareLines.sensor(start, end, grace, start + 24 * h)!!
        assertEquals(0.9f, fresh.fill, 0.001f); assertEquals(CareLines.Level.Ok, fresh.level)
        assertTrue(fresh.label, fresh.label.startsWith("Sensor: 9d left, change "))
        val soon = CareLines.sensor(start, end, grace, end - 20 * h)!!
        assertEquals(CareLines.Level.Soon, soon.level); assertTrue(soon.label.startsWith("Sensor: 20h left"))
        val g = CareLines.sensor(start, end, grace, end + 7 * h)!!
        assertEquals("Sensor: grace, 5h left", g.label); assertEquals(CareLines.Level.Bad, g.level)
        assertNull(CareLines.sensor(start, end, grace, grace + 1))       // gone: hidden
        assertNull(CareLines.sensor(0, end, grace, start))                // unknown: hidden
    }

    @Test fun siteBattery() {
        val end = start + 72 * h
        val l = CareLines.site(start, end, start + 42 * h)!!
        assertTrue(l.label, l.label.startsWith("Site: 1d 6h left, change "))
        assertEquals(30f / 72f, l.fill, 0.001f); assertEquals(CareLines.Level.Ok, l.level)
        assertEquals(CareLines.Level.Soon, CareLines.site(start, end, end - 11 * h)!!.level)
        val due = CareLines.site(start, end, end + h)!!
        assertEquals("Site: change now", due.label); assertEquals(0f, due.fill, 0f); assertEquals(CareLines.Level.Bad, due.level)
        assertNull(CareLines.site(start, end, end + 25 * h))               // older than its life: stale, hidden
    }

    @Test fun siteWithPlannedChangeAndNextSpot() {   // 10 Dec 2026: "Site: 2d 23h left, change Sun, next C4"
        val end = start + 72 * h
        val now = start + h
        val plannedAt = end - 2 * h
        val l = CareLines.site(start, end, now, plannedAt, "C4")!!
        assertEquals("Site: 2d 23h left, " + CareLines.changeWhen(plannedAt, now) + ", next C4", l.label)
        // a planned time past the due time, or already gone: the due time
        assertEquals(CareLines.site(start, end, now)!!.label + ", next C4", CareLines.site(start, end, now, end + h, "C4")!!.label)
        assertEquals("Site: change now, next C4", CareLines.site(start, end, end + h, plannedAt, "C4")!!.label)
        assertEquals(CareLines.site(start, end, now)!!.label, CareLines.site(start, end, now, 0L, null)!!.label)
        // the /app/care answer
        val json = """{"site":{"start":"2026-12-10 08:26","end":"2026-12-13 08:16","change_at":"2026-12-13 08:00","next":"C4"}}"""
        val line = careLines(json, Api.parseStamp("2026-12-10 08:47")!!).single()
        assertTrue(line.label, line.label.startsWith("Site: 2d 23h left, change Sun") && line.label.endsWith(", next C4"))
    }

    @Test fun spans() {
        assertEquals("3d 4h", CareLines.span(76 * h))
        assertEquals("5h", CareLines.span(5 * h))
        assertEquals("40m", CareLines.span(40 * 60_000L))
        assertEquals("2d", CareLines.span(48 * h))
    }
}
