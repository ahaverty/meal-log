package studio.alans.meallog

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** The Experiments page's top line and order (UX review 10 Dec 2026). */
class ExperimentsSummaryTest {
    private fun x(id: Int, status: String, verdict: String? = null, due: Boolean = false, progress: String = "", meals: Int? = null,
                  kind: String = "meal") = Experiment.of(JSONObject().put("id", id).put("name", "T$id").put("status", status)
        .put("verdict", verdict ?: JSONObject.NULL).put("verdict_due", due).put("progress", progress).put("kind", kind)
        .put("start", "2026-12-08").put("meals", meals ?: JSONObject.NULL))

    @Test fun summaryAndOrder() {
        val learn = x(900, "running", "learning")
        val dinner = x(3, "running", progress = "5 of 10 meals, day 3 of 14", meals = 5)
        val queued = x(4, "queued")
        val breakfast = x(2, "running", kind = "settings_test")
        val all = listOf(learn, breakfast, dinner, queued)
        assertEquals("2 tests running, 1 queued, nothing needs you.", experimentsSummary(all))
        assertEquals(listOf(2, 3, 900, 4), all.sortedBy { it.rank }.map { it.id })
        val ready = x(3, "running", due = true, progress = "10 of 10 meals, day 9 of 14; verdict ready")
        assertEquals("1 test running. Needs you: T3: the verdict is ready.", experimentsSummary(listOf(learn, ready)))
        assertEquals(listOf(3, 900), listOf(learn, ready).sortedBy { it.rank }.map { it.id })
    }

    @Test fun mealCountSaidOnce() {
        assertEquals("Started 8 Dec", x(3, "running", progress = "5 of 10 meals, day 3 of 14", meals = 5).subtitle)
        assertEquals("Started 8 Dec · 5 meals since", x(3, "running", meals = 5).subtitle)
    }
}
