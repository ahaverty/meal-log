package studio.alans.meallog

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChartRefreshTest {
    @Test
    fun waits_only_when_fx_is_reading() {
        assertTrue(ChartRefresh.shouldWait(null))                                          // opening CamAPS, no answer yet
        assertTrue(ChartRefresh.shouldWait(ChartRefresh.Reply(ok = true, ran = true, problem = null)))
        assertFalse(ChartRefresh.shouldWait(ChartRefresh.Reply(ok = true, ran = false, problem = null)))   // already fresh
        assertFalse(ChartRefresh.shouldWait(ChartRefresh.Reply(ok = false, ran = false, problem = "off in Settings")))
    }
}
