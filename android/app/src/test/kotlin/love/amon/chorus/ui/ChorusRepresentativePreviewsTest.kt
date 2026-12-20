package love.amon.chorus.ui

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import java.io.File
import java.io.FileOutputStream
import love.amon.chorus.ui.previews.ChorusCompactHomeLightPreview
import love.amon.chorus.ui.previews.ChorusCompactLibraryDarkPreview
import love.amon.chorus.ui.previews.ChorusExpandedLibraryPreview
import love.amon.chorus.ui.previews.ChorusLargeFontScalePreview
import love.amon.chorus.ui.previews.ChorusNowPlayingCompactPreview
import love.amon.chorus.ui.previews.ChorusNowPlayingTabletopPreview
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Renders the representative Compose Previews under Robolectric Native Graphics (Skia).
 *
 * Always asserts that each preview composes cleanly without crashing; when the system property
 * `chorus.screenshot.dir` is provided, also writes PNG screenshots to that directory for visual
 * review and PR documentation (never writes into the repository tree by default).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h915dp-xxhdpi")
class ChorusRepresentativePreviewsTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun captureIfRequested(name: String) {
        val dirPath = System.getProperty("chorus.screenshot.dir")?.takeIf { it.isNotBlank() } ?: return
        val dir = File(dirPath).apply { mkdirs() }
        val bitmap = composeRule.onRoot().captureToImage().asAndroidBitmap()
        FileOutputStream(File(dir, "$name.png")).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
    }

    @Test
    fun compactHomeLightRenders() {
        composeRule.setContent { ChorusCompactHomeLightPreview() }
        composeRule.waitForIdle()
        captureIfRequested("01_compact_home_light")
    }

    @Test
    @Config(sdk = [35], qualifiers = "w411dp-h915dp-night-xxhdpi")
    fun compactLibraryDarkRenders() {
        composeRule.setContent { ChorusCompactLibraryDarkPreview() }
        composeRule.waitForIdle()
        captureIfRequested("02_compact_library_dark")
    }

    @Test
    @Config(sdk = [35], qualifiers = "w960dp-h640dp-xhdpi")
    fun expandedAdaptiveRailListDetailRenders() {
        composeRule.setContent { ChorusExpandedLibraryPreview() }
        composeRule.waitForIdle()
        captureIfRequested("03_expanded_rail_list_detail")
    }

    @Test
    @Config(sdk = [35], qualifiers = "w411dp-h915dp-xxhdpi", fontScale = 1.5f)
    fun compactLargeFontScaleRenders() {
        composeRule.setContent { ChorusLargeFontScalePreview() }
        composeRule.waitForIdle()
        captureIfRequested("04_compact_large_font_1_5x")
    }

    @Test
    fun nowPlayingCompactRenders() {
        composeRule.setContent { ChorusNowPlayingCompactPreview() }
        composeRule.waitForIdle()
        captureIfRequested("05_now_playing_compact")
    }

    @Test
    @Config(sdk = [35], qualifiers = "w673dp-h841dp-xhdpi")
    fun nowPlayingTabletopPostureRenders() {
        composeRule.setContent { ChorusNowPlayingTabletopPreview() }
        composeRule.waitForIdle()
        captureIfRequested("06_now_playing_tabletop")
    }
}
