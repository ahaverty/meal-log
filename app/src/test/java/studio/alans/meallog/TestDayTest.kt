package studio.alans.meallog

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TestDayTest {
    // extras.test_day of a plan for breakfast at 08:30 on 10 Dec 2026 (experiment 2, meal-sync testday.py)
    private val json = """{"experiment_id":2,"label":"Breakfast test day (run 1 of 3)",
        "rules":"Porridge 30 g oats, weighed, entered as a normal meal. Start between 5 and 8. For 4 h after: no snacks, walks, alcohol, Boost or Ease-off.",
        "do":["Eat: porridge 30 g oats, weighed"],"dont":["no snacks or top-ups for 4 h after","no walks for 4 h after"],
        "runs":{"done":0,"needed":3},"date":"2026-12-10","window_end":"2026-12-10 13:51","can_skip":true,"counts":true,"why_not":null}"""

    @Test
    fun parses() {
        val t = TestDay.of(JSONObject(json))!!
        assertEquals(2, t.experimentId)
        assertEquals("Breakfast test day (run 1 of 3)", t.label)
        assertTrue(t.rules.startsWith("Porridge 30 g oats"))
        assertEquals(2, t.dont.size)
        assertEquals("2026-12-10", t.date)
        assertTrue(t.counts && t.canSkip)
        assertNull(t.whyNot)
    }

    @Test
    fun wontCount() {
        val t = TestDay.of(JSONObject(json).put("counts", false).put("why_not", "glucose 9.4, needs 5 to 8"))!!
        assertFalse(t.counts)
        assertEquals("glucose 9.4, needs 5 to 8", t.whyNot)
    }

    @Test
    fun noTest() {
        assertNull(TestDay.of(null))
        assertNull(TestDay.of(JSONObject()))
    }

    @Test
    fun planRoundTrip() {
        val pl = Plan.of(JSONObject().put("text", "x").put("extras", JSONObject().put("test_day", JSONObject(json))), "porridge", 0L)
        assertEquals(2, TestDay.of(pl.testDay)!!.experimentId)
        assertEquals(2, TestDay.of(Plan.of(pl.json(), "porridge", 0L).testDay)!!.experimentId)
        assertNull(Plan.of(JSONObject().put("text", "x").put("extras", JSONObject()), "dinner", 0L).testDay)
    }

    @Test
    fun doneWords() {
        assertTrue(TestDay.done("run").startsWith("Skipped this meal"))
        assertTrue(TestDay.done("day").startsWith("Skipped today"))
        assertTrue(TestDay.done("stop").startsWith("Test stopped"))
        listOf("run", "day", "stop").forEach { assertFalse(TestDay.done(it).contains('—') || TestDay.done(it).contains('–')) }
    }

    @Test
    fun runAndRules() {
        val t = TestDay.of(JSONObject(json))!!
        assertEquals(1, t.run)
        assertEquals("breakfast", t.meal)
        assertEquals(4, t.hours)
        assertEquals("no snacks, walks, alcohol, Boost or Ease-off", t.dontLine)
        assertEquals("Porridge 30 g oats, weighed, as a normal meal. Start between 5 and 8.", TestDay.doOf(t.rules))
    }

    @Test
    fun startsWithThePlansBolus() {
        val made = 1_000_000_000L
        assertEquals(made + 60_000L, TestRun.planBolus(made, 30.0, made + 60_000L, 30.0))
        assertNull(TestRun.planBolus(made, 30.0, made - 3_600_000L, 30.0))   // an older bolus
        assertNull(TestRun.planBolus(made, 30.0, made + 60_000L, 60.0))      // another meal's carbs
        val r = TestRun.start(TestDay.of(JSONObject(json))!!, made)
        assertEquals(made + 4 * 3_600_000L, r.endAt)
        assertTrue(r.running(made + 3_600_000L) && !r.running(r.endAt))
        assertEquals(0.25f, r.progress(made + 3_600_000L), 0.001f)
        assertTrue(r.shown(r.endAt + 1) && !r.copy(dismissed = true).shown(r.endAt + 1) && !r.shown(made + 17 * 3_600_000L))
        assertEquals(r, TestRun.of(r.json().toString()))
    }

    @Test
    fun statusWords() {
        assertEquals("Test run 1 in progress", TestDay.runningTitle(1))
        assertEquals("3h 32m left", TestDay.left((3 * 60 + 32) * 60_000L))
        assertEquals("45m left", TestDay.left(45 * 60_000L - 30_000L))
        assertEquals("No snacks, walks, alcohol, Boost or Ease-off until 12:38.",
            TestDay.untilLine("no snacks, walks, alcohol, Boost or Ease-off", "12:38"))
        assertEquals("Test run 1 done, nothing more to do.", TestDay.doneLine(1))
        val all = listOf(TestDay.runningTitle(1), TestDay.left(1), TestDay.doneLine(2), TestDay.done("void"), TestDay.done("note"))
        all.forEach { assertFalse(it.contains('\u2014') || it.contains('\u2013')) }
    }

    @Test
    fun todayBeforeTheMeal() {
        val day = """{"tests":[{"experiment_id":2,"kind":"carb_ratio","meal":"breakfast","date":"2026-12-10","status":"on",
            "rules":{"what":"Porridge 30 g oats, weighed","short":"Porridge 30 g oats, weighed, entered as a normal meal. Start between 5 and 8. For 4 h after: no snacks, walks, alcohol, Boost or Ease-off."},
            "window":{"start":"2026-12-10 07:10","end":"2026-12-10 13:51","meal_from":"2026-12-10 07:43","meal_to":"2026-12-10 09:51"},
            "meal_at":null,"runs":{"done":0,"needed":3}}]}"""
        val at8 = Api.parseStamp("2026-12-10 08:00")!!
        val t = TestToday.of(JSONObject(day), at8)!!
        assertEquals("Breakfast test today, run 1 of 3", t.title)
        assertEquals("Porridge 30 g oats, weighed", t.what)
        assertNull(TestToday.of(JSONObject(day), Api.parseStamp("2026-12-10 10:00")!!))   // eating window over
        assertNull(TestToday.of(JSONObject(day.replace("\"meal_at\":null", "\"meal_at\":\"2026-12-10 08:38\"")), at8))
        assertNull(TestToday.of(JSONObject(day.replace("\"on\"", "\"skipped\"")), at8))
    }

    // 10 Dec 2026: every run shows, counted or waiting; and the morning rise test
    private val day2 = """{"tests":[{"experiment_id":2,"kind":"carb_ratio","date":"2026-12-10","status":"done_for_today",
        "today_run":{"n":1,"time":"2026-12-10 08:38","state":"waiting","line":"Run 1 (Thu 10 Dec breakfast): waiting for pump data, usually 2 to 3 h after the 4 h window","note":"Note: Pre-breakfast rise, not food"}},
        {"experiment_id":3,"kind":"morning_rise","date":"2026-12-10","status":"on","up_at":null,
         "rules":{"short":"Get up and do your normal routine, starting between 4.5 and 8.5. For 3 h after: nothing with carbs, no bolus, Boost, Ease-off or walks. Black coffee or water are fine; under 4.5 and falling, treat it as usual."},
         "window":{"start":"2026-12-10 05:00","end":"2026-12-10 12:00"},"runs":{"done":0,"needed":3},"today_run":null}]}"""

    @Test
    fun todayRunLine() {
        val r = todayRun(JSONObject(day2), 2, "2026-12-10")!!
        assertTrue(r.pending)
        assertFalse(r.counted)
        assertEquals("Note: Pre-breakfast rise, not food", r.note)
        assertTrue(r.line.startsWith("Run 1 (Thu 10 Dec breakfast): waiting for pump data"))
        assertNull(todayRun(JSONObject(day2), 3, "2026-12-10"))
        assertNull(todayRun(JSONObject(day2), 2, "2026-12-11"))
        assertNull(todayRun(null, 2, null))
    }

    @Test
    fun morningRise() {
        val at7 = Api.parseStamp("2026-12-10 07:00")!!
        val m = MorningToday.of(JSONObject(day2), at7)!!
        assertEquals("Morning rise test today, run 1 of 3", m.title)
        assertNull(m.upAt)
        assertFalse(m.running(at7))
        assertFalse(m.done)
        assertEquals("nothing with carbs, no bolus, Boost, Ease-off or walks", TestDay.dontOf(m.rules))
        assertEquals(3, TestDay.hoursOf(m.rules))
        assertEquals("Get up and do your normal routine, starting between 4.5 and 8.5.", TestDay.doOf(m.rules))
        assertNull(MorningToday.of(JSONObject(day2), Api.parseStamp("2026-12-10 04:30")!!))   // before 05:00
        val up = JSONObject(day2.replace("\"up_at\":null", "\"up_at\":\"2026-12-10 07:34\"")
            .replace("\"end\":\"2026-12-10 12:00\"", "\"end\":\"2026-12-10 10:34\""))
        val r = MorningToday.of(up, Api.parseStamp("2026-12-10 08:04")!!)!!
        assertTrue(r.running(Api.parseStamp("2026-12-10 08:04")!!))
        assertEquals(0.5f / 3f, r.progress(Api.parseStamp("2026-12-10 08:04")!!), 0.01f)
        assertTrue(MorningToday.of(up, Api.parseStamp("2026-12-10 11:00")!!)!!.done)
    }

    @Test
    fun experimentRuns() {
        val x = Experiment.of(JSONObject("""{"id":2,"name":"Settings test: Carb ratio 06:00-11:00 (breakfast)","kind":"settings_test",
            "status":"running","start":"2026-12-10","progress":"1 of 3 clean breakfasts found","verdict":null,"why":[],
            "runs":[{"n":1,"time":"2026-12-10 08:38","state":"counted","line":"Run 1, Thu 10 Dec: 7.2 to 4.3, 2.9 lower after 4 h","note":null},
                    {"n":2,"time":"2026-12-11 08:30","state":"in_progress","line":"Run 2 (Fri 11 Dec breakfast): in progress until 12:30","note":null}],
            "not_counted":["Wed 9 Dec breakfast didn't count: snack at 10:15"],"rules":"r","context":"Typical getting-up rise: +1.8 (3 mornings)"}"""))
        assertTrue(x.settingsTest)
        assertEquals(2, x.runs.size)
        assertTrue(x.runs[0].counted)
        assertNull(x.runs[0].note)
        assertTrue(x.waiting)
        assertEquals("Running", x.verdictWord)
        assertEquals(listOf("Wed 9 Dec breakfast didn't count: snack at 10:15"), x.notCounted)
        val q = Experiment.of(JSONObject("""{"id":3,"name":"Morning rise (no breakfast)","kind":"settings_test","status":"queued","verdict":null}"""))
        assertEquals("Queued", q.verdictWord)
        assertFalse(q.waiting)
        assertTrue(q.runs.isEmpty())
        (x.runs.map { it.line } + x.notCounted).forEach { assertFalse(it.contains('\u2014') || it.contains('\u2013')) }
    }
}
