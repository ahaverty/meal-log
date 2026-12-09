package studio.alans.meallog

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.Calendar

/**
 * The top of the plan card (timeline, next step, bell line, chips, the live check) and the sensor/site lines, for a
 * bolus after the first bite and a pre-bolus, made-up numbers. Set PLAN_SHOT_DIR to a folder:
 * ./gradlew :app:testDebugUnitTest --tests '*PlanCardShot*'   (writes plan-card-light.png / plan-card-dark.png)
 */
abstract class PlanCardShotBase(private val name: String) {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun at(h: Int, m: Int): Long = Calendar.getInstance().apply {
        set(2026, Calendar.DECEMBER, 9, h, m, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    @Test fun shot() {
        val dir = System.getenv("PLAN_SHOT_DIR")?.let(::File)
        assumeTrue(dir != null && dir.isDirectory)
        val h = 3600_000L
        val late = CardModel(now = at(19, 54), madeAt = at(19, 27), eatAt = at(19, 36), bolusAt = at(20, 6), slowAt = null,
            checks = listOf(at(21, 36)), bolusedAt = null, ringAt = at(20, 6), started = true, finishedAt = 0L,
            verdict = BolusRules.decide(6.2, 2, 0.3, "rising", 12.0, false, 0, at(19, 52), local = false),
            tap = false, mmol = 5.9, trend = "falling", timing = "30 min after first bite",
            why = "Falling at 5.9, so the food goes in before the insulin.")
        val pre = CardModel(now = at(19, 31), madeAt = at(19, 27), eatAt = at(19, 45), bolusAt = at(19, 30), slowAt = at(20, 15),
            checks = listOf(at(21, 30)), bolusedAt = null, ringAt = at(19, 30), started = false, finishedAt = 0L,
            verdict = BolusRules.decide(11.2, 1, 1.2, "rising", -1.0, false, 0, at(19, 31), local = false),
            tap = true, mmol = 11.2, trend = "rising", timing = "15 min before eating",
            why = "Over 10 and rising, so the insulin gets a head start.")
        val care = listOf(CareLines.sensor(at(8, 32) - 4 * 24 * h, at(8, 32) + 6 * 24 * h, at(20, 32) + 6 * 24 * h, at(19, 54))!!,
            CareLines.site(at(9, 0) - 2 * 24 * h, at(9, 0) + 24 * h, at(19, 54))!!)
        rule.setContent {
            MealTheme {
                Row(Modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                    listOf(late to "60 g", pre to "45 g").forEach { (m, g) ->
                        Column(Modifier.width(360.dp).background(MaterialTheme.colorScheme.surface).padding(16.dp)) {
                            CareLinesView(care)
                            Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                                Column(Modifier.padding(bottom = 12.dp)) {
                                    TimelineBlock(m, {}, {})
                                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                                    Text("Bolus", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 16.dp, top = 12.dp))
                                    Text(g, style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(start = 16.dp, bottom = 6.dp))
                                    BolusChips(m) {}
                                }
                            }
                        }
                    }
                }
            }
        }
        rule.mainClock.autoAdvance = false
        rule.mainClock.advanceTimeBy(1000)
        val root: View = rule.activity.window.decorView
        val content = (root.findViewById<View>(android.R.id.content) as android.view.ViewGroup).getChildAt(0)
        val bmp = Bitmap.createBitmap(content.width, content.height, Bitmap.Config.ARGB_8888)
        content.draw(Canvas(bmp))
        File(dir, "plan-card-$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w800dp-h1100dp-notnight-xhdpi")
class PlanCardShotLight : PlanCardShotBase("light")

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w800dp-h1100dp-night-xhdpi")
class PlanCardShotDark : PlanCardShotBase("dark")
