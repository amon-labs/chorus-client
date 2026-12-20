package love.amon.chorus.ui.adaptive

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import androidx.window.layout.WindowLayoutInfo

/**
 * Semantic foldable posture derived from Jetpack WindowManager [FoldingFeature].
 *
 * Used selectively for real consumers (e.g., Tabletop Now Playing split avoiding hinge occlusion,
 * Book posture awareness alongside Material 3 Adaptive `ListDetailSceneStrategy`).
 */
@Immutable
sealed interface ChorusFoldPosture {
    data object Flat : ChorusFoldPosture

    data class Book(val hingeWidth: Dp) : ChorusFoldPosture

    data class Tabletop(val hingeTop: Dp, val hingeHeight: Dp) : ChorusFoldPosture
}

fun WindowLayoutInfo.toChorusFoldPosture(density: Float): ChorusFoldPosture {
    val foldingFeature = displayFeatures.filterIsInstance<FoldingFeature>().firstOrNull()
        ?: return ChorusFoldPosture.Flat
    if (foldingFeature.state != FoldingFeature.State.HALF_OPENED) {
        return ChorusFoldPosture.Flat
    }
    val safeDensity = density.coerceAtLeast(1f)
    return when (foldingFeature.orientation) {
        FoldingFeature.Orientation.HORIZONTAL -> ChorusFoldPosture.Tabletop(
            hingeTop = (foldingFeature.bounds.top / safeDensity).dp,
            hingeHeight = (foldingFeature.bounds.height() / safeDensity).dp
        )

        FoldingFeature.Orientation.VERTICAL -> ChorusFoldPosture.Book(
            hingeWidth = (foldingFeature.bounds.width() / safeDensity).dp
        )

        else -> ChorusFoldPosture.Flat
    }
}

@Composable
fun rememberChorusFoldPosture(override: ChorusFoldPosture? = null): ChorusFoldPosture {
    if (override != null) return override
    val context = LocalContext.current
    val density = LocalDensity.current.density
    val activity = context.findActivity()
    val posture by produceState<ChorusFoldPosture>(
        initialValue = ChorusFoldPosture.Flat,
        key1 = activity,
        key2 = density
    ) {
        if (activity == null) {
            value = ChorusFoldPosture.Flat
            return@produceState
        }
        WindowInfoTracker.getOrCreate(activity)
            .windowLayoutInfo(activity)
            .collect { layoutInfo ->
                value = layoutInfo.toChorusFoldPosture(density)
            }
    }
    return posture
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
