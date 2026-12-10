package studio.alans.meallog

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The Experiments page from a saved GET /app/experiments answer: all closed, then each learning card and the
 * settings test open. PLAN_SHOT_DIR=<folder> EXP_JSON=<file> ./gradlew :app:testDebugUnitTest --tests '*ExperimentsShot*'
 * (writes experiments-light.png / experiments-dark.png)
 */
abstract class ExperimentsShotBase(private val name: String) {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun shot() {
        val dir = System.getenv("PLAN_SHOT_DIR")?.let(::File)
        val json = System.getenv("EXP_JSON")?.let(::File)
        assumeTrue(dir != null && dir.isDirectory && json != null && json.isFile)
        val xs = JSONObject(json!!.readText()).optJSONArray("experiments").objects().map(Experiment::of)
        val opens = listOf<Int?>(null) + xs.filter { it.learning != null || it.settingsTest || it.learningKind }.map { it.id }.take(3)
        rule.setContent {
            MealTheme {
                Row(Modifier.background(MaterialTheme.colorScheme.surface), horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top) {
                    opens.forEach { o -> Column(Modifier.width(400.dp)) { ExperimentsContent(xs, null, o, emptyMap()) {} } }
                }
            }
        }
        rule.mainClock.autoAdvance = false
        rule.mainClock.advanceTimeBy(1000)
        val root: View = rule.activity.window.decorView
        val content = (root.findViewById<View>(android.R.id.content) as android.view.ViewGroup).getChildAt(0)
        val bmp = Bitmap.createBitmap(content.width, content.height, Bitmap.Config.ARGB_8888)
        content.draw(Canvas(bmp))
        File(dir, "experiments-$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1640dp-h2600dp-notnight-mdpi")
class ExperimentsShotLight : ExperimentsShotBase("light")

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1640dp-h2600dp-night-mdpi")
class ExperimentsShotDark : ExperimentsShotBase("dark")
