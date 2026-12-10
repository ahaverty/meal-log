package studio.alans.meallog

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EatingOutTest {
    @Test fun deleteWordsSayWhatGoes() {
        assertEquals("Delete this night?" to "Removes the night, 1 course, with its plan and the plan notes on your glucose graph " +
            "and 2 drinks from your food diary. Your pump and CGM data stay as they are. This can't be undone.", nightConfirm(1, 2))
        assertEquals("Removes the night. Your pump and CGM data stay as they are. This can't be undone.", nightConfirm(0, 0).second)
        assertTrue(nightConfirm(3, 0).second.contains("3 courses, with their plans"))
    }

    @Test fun ideaLine() {
        val a = JSONObject().put("carbs", 45).put("range", JSONArray().put(35).put(55)).put("meal_type", "Normal")
            .put("entry", "Bolus 40 g · Slowly absorbed meal 20 g")
        assertEquals("About 45 g (35 to 55) · Normal · Bolus 40 g · Slowly absorbed meal 20 g", ideaLine(a))
        assertEquals("Worked out", ideaLine(JSONObject()))
    }

    @Test fun workingUntilBack() {
        assertTrue(EatingOut.working(JSONObject().put("menu", JSONObject().put("state", "working"))))
        assertTrue(EatingOut.working(JSONObject().put("ahead", JSONArray().put(JSONObject().put("state", "working")))))
        assertFalse(EatingOut.working(JSONObject().put("menu", JSONObject().put("state", "done"))))
        assertFalse(EatingOut.working(null))
    }

    @Test fun nightWithNoResultIsNotShown() {
        assertFalse(EatingOut.hasResult("Eating out at the flame Coolock: not enough CGM to say how it went. 1 course."))
        assertFalse(EatingOut.hasResult(""))
        assertTrue(EatingOut.hasResult("Eating out at Bar Italia: peak 11.2 at 22:10, in range 70%. 2 courses."))
    }
}
