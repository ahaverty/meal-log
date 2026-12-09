package studio.alans.meallog

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
 * Renders the Treat a low page from saved GET /app/hypo/view answers, side by side on 360 dp wide phones, to look at
 * before shipping. His readings are not in this public repo: set LOW_SHOT_DIR to a folder with *.json answers.
 * ./gradlew :app:testDebugUnitTest --tests '*LowPageShot*'   (writes low-page-light.png / low-page-dark.png there)
 */
abstract class LowPageShotBase(private val name: String) {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun shot() {
        val dir = System.getenv("LOW_SHOT_DIR")?.let(::File)
        assumeTrue(dir != null && dir.isDirectory)
        val pages = dir!!.listFiles { f -> f.name.endsWith(".json") }!!.sorted().map { JSONObject(it.readText()) }
        rule.setContent {
            MealTheme {
                Row(Modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest),
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                    pages.forEach { j ->
                        Box(Modifier.width(360.dp).background(MaterialTheme.colorScheme.surface)) {
                            HypoBody(j, null, false, null, null) {}
                        }
                    }
                }
            }
        }
        rule.waitForIdle()
        val root: View = rule.activity.window.decorView
        val content = (root.findViewById<View>(android.R.id.content) as android.view.ViewGroup).getChildAt(0)
        val bmp = Bitmap.createBitmap(content.width, content.height, Bitmap.Config.ARGB_8888)
        content.draw(Canvas(bmp))
        File(dir, "low-page-$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1150dp-h1400dp-notnight-xhdpi")
class LowPageShotLight : LowPageShotBase("light")

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1150dp-h1400dp-night-xhdpi")
class LowPageShotDark : LowPageShotBase("dark")
