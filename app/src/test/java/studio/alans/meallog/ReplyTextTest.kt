package studio.alans.meallog

import org.junit.Assert.assertEquals
import org.junit.Test

/** 29 Dec 2026: the ticked answers and the typed words went separately, so one half was always lost. */
class ReplyTextTest {
    private val asks = listOf(Ask("Before or after cooking?", listOf("Before cooking", "After cooking")),
        Ask("Any label?", listOf("No label", "Add a photo")))

    @Test fun ticksAndWordsGoTogether() = assertEquals("Before or after cooking? Before cooking\nand ketchup",
        replyText(asks, mapOf(0 to "Before cooking"), false, " and ketchup "))
    @Test fun aPhotoAnswersTheQuestionThatAskedForIt() = assertEquals("Before or after cooking? After cooking\nAny label? Photo attached",
        replyText(asks, mapOf(0 to "After cooking"), true, ""))
    @Test fun aTickBeatsThePhoto() = assertEquals("Any label? No label", replyText(asks, mapOf(1 to "No label"), true, ""))
    @Test fun wordsAlone() = assertEquals("a 30g bag", replyText(asks, emptyMap(), false, "a 30g bag"))
    @Test fun photoWithNoQuestions() = assertEquals("", replyText(emptyList(), emptyMap(), true, ""))
}
