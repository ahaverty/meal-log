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
import androidx.compose.foundation.layout.height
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
 * The top of the Plan page at phone size (411 x 880 dp, Alan's S24 Ultra), made-up numbers: what is above the fold
 * with the compact coach (UX review 10 Dec 2026). The eating time row is drawn as a stand-in (it needs a live Plan).
 * PLAN_SHOT_DIR=<folder> ./gradlew :app:testDebugUnitTest --tests '*PlanTopShot*'  (writes plan-top-light/dark.png)
 */
abstract class PlanTopShotBase(private val name: String) {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun at(h: Int, m: Int): Long = Calendar.getInstance().apply {
        set(2026, Calendar.DECEMBER, 10, h, m, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    @Test fun shot() {
        val dir = System.getenv("PLAN_SHOT_DIR")?.let(::File)
        assumeTrue(dir != null && dir.isDirectory)
        val h = 3600_000L
        val m = CardModel(now = at(12, 58), madeAt = at(12, 55), eatAt = at(13, 0), bolusAt = null, slowAt = null,
            checks = listOf(at(15, 0)), bolusedAt = null, ringAt = at(13, 10), started = false, finishedAt = 0L,
            verdict = BolusRules.decide(8.6, 1, -0.2, "flat", 3.0, false, 0, at(12, 58), local = false),
            tap = false, mmol = 8.6, trend = "steady", timing = "at the first bite", why = "Steady at 8.6.")
        val care = listOf(CareLines.sensor(at(8, 32) - 4 * 24 * h, at(8, 32) + 6 * 24 * h, at(20, 32) + 6 * 24 * h, at(12, 58))!!,
            CareLines.site(at(9, 0) - 2 * 24 * h, at(9, 0) + 24 * h, at(12, 58))!!)
        val walk = CoachOption("walk", "Walk 15 min, starting 25 min after your first bite (about 13:25)", "", 10.9, 50,
            listOf("walk"), false, "")
        val slower = CoachOption("slower", "Take 25 min over it", "", 12.1, 30, listOf("slower"), false, "")
        val coach = CoachView(12.4, 10.1, 14.5, 20, true, "White toast and juice hit you in 10 min.", true, listOf(walk, slower),
            null, null, null, null)
        val bolus = CamapsStep(CamapsStep.Kind.Bolus, "Bolus", "60 g", "13:00", "at the first bite")
        val slow = CamapsStep(CamapsStep.Kind.AddMeal, "Add meal › Slowly absorbed meal", "42 g", "13:00",
            "toast, jam and juice")
        rule.setContent {
            MealTheme {
                val cs = MaterialTheme.colorScheme
                Column(Modifier.width(411.dp).height(880.dp).background(cs.surface).padding(horizontal = 16.dp, vertical = 8.dp)) {
                    CareLinesView(care)
                    Text("4 slices of white toast with jam and a glass of orange juice", style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold, color = cs.onSurface, modifier = Modifier.padding(top = 8.dp))
                    Text("Normal meal  ·  planned 12:55", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    CoachBlock(coach, kept = false, rough = true, busy = false, noWalk = false, {}, {}, {}, {}, {})
                    Surface(shape = RoundedCornerShape(24.dp), color = cs.primaryContainer, contentColor = cs.onPrimaryContainer,
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                        Column(Modifier.padding(bottom = 12.dp)) {
                            TimelineBlock(m, {}, {})
                            HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                            Text("Eating 13:00        +10        +20", style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 18.dp))
                            HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                            BolusHero(bolus.copy(label = stepTitle(bolus, 0, 2)), "13:00", showTime = false)
                            BolusChips(m) {}
                            HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                            StepRow(slow.copy(label = stepTitle(slow, 1, 2)), "13:00")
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
        File(dir, "plan-top-$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h900dp-notnight-xxhdpi")
class PlanTopShotLight : PlanTopShotBase("light")

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h900dp-night-xxhdpi")
class PlanTopShotDark : PlanTopShotBase("dark")
