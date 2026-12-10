package studio.alans.meallog

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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

/**
 * The stay under 10 coach states the live data can't always show (a walk option up front, Using: split), made-up
 * numbers. Set PLAN_SHOT_DIR to a folder: ./gradlew :app:testDebugUnitTest --tests '*CoachShot*'
 * (writes coach-light.png / coach-dark.png)
 */
abstract class CoachShotBase(private val name: String) {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun shot() {
        val dir = System.getenv("PLAN_SHOT_DIR")?.let(::File)
        assumeTrue(dir != null && dir.isDirectory)
        val walk = CoachOption("walk", "15 min easy walk at 13:25", "Walk at an easy pace from 13:25, bolus as planned.",
            8.9, 70, listOf("walk"), false, "")
        val split = CoachOption("split", "Split: 18 g now, 18 g with the second slice",
            "Bolus 18 g at the first bite, eat the second slice at 13:20 and bolus 18 g as you start it.", 8.2, 90,
            listOf("split"), false, "")
        val slower = CoachOption("slower", "Take 25 min over it", "Eat slowly, a bite then a pause; the bolus as planned.",
            9.1, 80, listOf("slower"), false, "")
        val base = CoachView(9.7, 7.3, 11.0, 60, false, "Wholemeal bread hits you in 14 min, but the bolus waits 10 min.",
            true, listOf(walk, split, slower), null, null, null, null)
        val used = base.copy(chosen = "split", committedLabel = split.label, committedChance = 90, committedPeak = 8.2)
        rule.setContent {
            MealTheme {
                Row(Modifier.background(MaterialTheme.colorScheme.surface).padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Top) {
                    Column(Modifier.width(360.dp)) {
                        Text("Walk option up front", style = MaterialTheme.typography.labelMedium)
                        CoachBlock(base, kept = false, rough = false, busy = false, noWalk = false, {}, {}, {}, {}, {})
                    }
                    Column(Modifier.width(360.dp)) {
                        Text("Using: split", style = MaterialTheme.typography.labelMedium)
                        CoachBlock(used, kept = false, rough = false, busy = false, noWalk = false, {}, {}, {}, {}, {})
                        Text("Kept", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 24.dp))
                        CoachBlock(base, kept = true, rough = false, busy = false, noWalk = false, {}, {}, {}, {}, {})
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
        File(dir, "coach-$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w800dp-h700dp-notnight-xhdpi")
class CoachShotLight : CoachShotBase("light")

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w800dp-h700dp-night-xhdpi")
class CoachShotDark : CoachShotBase("dark")
