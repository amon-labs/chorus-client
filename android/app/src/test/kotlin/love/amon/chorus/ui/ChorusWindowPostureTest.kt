package love.amon.chorus.ui

import android.graphics.Rect
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowLayoutInfo
import love.amon.chorus.ui.adaptive.ChorusFoldPosture
import love.amon.chorus.ui.adaptive.toChorusFoldPosture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ChorusWindowPostureTest {
    @Test
    fun flatWhenNoFoldingFeaturePresent() {
        val layoutInfo = WindowLayoutInfo(emptyList())
        assertEquals(ChorusFoldPosture.Flat, layoutInfo.toChorusFoldPosture(density = 2f))
    }

    @Test
    fun tabletopWhenHalfOpenedHorizontal() {
        val layoutInfo = WindowLayoutInfo(
            listOf(
                FakeFoldingFeature(
                    bounds = Rect(0, 800, 1080, 840),
                    state = FoldingFeature.State.HALF_OPENED,
                    orientation = FoldingFeature.Orientation.HORIZONTAL
                )
            )
        )
        val posture = layoutInfo.toChorusFoldPosture(density = 2f)
        assertTrue(posture is ChorusFoldPosture.Tabletop)
        posture as ChorusFoldPosture.Tabletop
        assertEquals(400f, posture.hingeTop.value, 0.01f)
        assertEquals(20f, posture.hingeHeight.value, 0.01f)
    }

    @Test
    fun bookWhenHalfOpenedVertical() {
        val layoutInfo = WindowLayoutInfo(
            listOf(
                FakeFoldingFeature(
                    bounds = Rect(520, 0, 560, 1200),
                    state = FoldingFeature.State.HALF_OPENED,
                    orientation = FoldingFeature.Orientation.VERTICAL
                )
            )
        )
        val posture = layoutInfo.toChorusFoldPosture(density = 2f)
        assertTrue(posture is ChorusFoldPosture.Book)
        posture as ChorusFoldPosture.Book
        assertEquals(20f, posture.hingeWidth.value, 0.01f)
    }

    @Test
    fun flatWhenUnfoldedFlatState() {
        val layoutInfo = WindowLayoutInfo(
            listOf(
                FakeFoldingFeature(
                    bounds = Rect(520, 0, 560, 1200),
                    state = FoldingFeature.State.FLAT,
                    orientation = FoldingFeature.Orientation.VERTICAL
                )
            )
        )
        assertEquals(ChorusFoldPosture.Flat, layoutInfo.toChorusFoldPosture(density = 2f))
    }
}

private class FakeFoldingFeature(
    override val bounds: Rect,
    override val state: FoldingFeature.State,
    override val orientation: FoldingFeature.Orientation,
    override val isSeparating: Boolean = true,
    override val occlusionType: FoldingFeature.OcclusionType = FoldingFeature.OcclusionType.FULL
) : FoldingFeature
