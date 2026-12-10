package studio.alans.meallog

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Meal timing learning card (Experiments review, 10 Dec 2026). */
class LearningTest {
    private val j = JSONObject("""{"id":900,"name":"Meal timing learning","kind":"learning","status":"running",
        "verdict":"learning","why":["No gain yet"],"learning":{"headline":"No gain yet: same call as the table on 11 of your last 12 meals.",
        "status":"In use within your usual safety limits.","past_only":true,"used":120,"skipped_n":29,"updated":"2026-12-10T14:09",
        "meals":[{"day":"Wed 9 Dec","name":"Home Thai coconut chicken curry…","suggested":"20 min after","table":null,"learned":null,
          "you":"30 min after","rose_min":38,"expected_min":18,"peak":8.9,"low":5.9,"past":true,"closer":"same"},
         {"day":"Fri 4 Dec","name":"Riga restaurant…","suggested":null,"table":"20 min after","learned":"23 min after",
          "you":"at the first bite","rose_min":12,"expected_min":null,"peak":11.0,"low":3.6,"past":true,"closer":"table"}],
        "foods":[{"name":"Bread","rises_min":14,"usual_min":14,"meals":8,"sure":"not sure yet"}],
        "skipped":[{"day":"Tue 8 Dec","name":"Homemade chilli con carne","why":"peak far from your usual","you_said":null}]}}""")

    @Test fun parses() {
        val x = Experiment.of(j)
        val l = x.learning
        assertNotNull(l)
        assertTrue(x.learningKind)
        assertEquals("Suggested 20 min after · you 30 min after", l!!.meals[0].timing)
        assertEquals("Rose after 38 min (expected ~18) · peak 8.9 · low 5.9", l.meals[0].outcome)
        assertEquals("Table 20 min after · learned 23 min after · you at the first bite", l.meals[1].timing)
        assertEquals("Rose after 12 min · peak 11.0 · low 3.6", l.meals[1].outcome)
        assertEquals("Learned from 120 meals, 29 unusual ones skipped · updated 10 Dec 14:09", l.footer)
        assertEquals("Tue 8 Dec Homemade chilli con carne: peak far from your usual", l.skipped[0])
    }

    @Test fun oldCardsHaveNoLearning() {
        assertEquals(null, Experiment.of(JSONObject("""{"id":1,"name":"n","status":"running"}""")).learning)
    }
}
