package love.amon.chorus.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Thin provisional Chorus design tokens.
 *
 * IMPORTANT: All color, shape, and proportion values here are provisional
 * defaults chosen to establish the shared Chorus visual language and pass cross-platform
 * Squint Test reviews without locking final brand colors, materials, or design tokens.
 *
 * Native Material 3 Expressive (`MaterialTheme.colorScheme`, `typography`, `shapes`,
 * `motionScheme`) remains the primary token system; this file never duplicates existing
 * Material tokens or builds a parallel theme engine.
 */
@Immutable
data class ChorusLayoutMetrics(
    val contentHorizontalPadding: Dp = 16.dp,
    val expandedHorizontalPadding: Dp = 24.dp,
    val sectionSpacing: Dp = 16.dp,
    val itemSpacing: Dp = 10.dp,
    val miniPlayerHeight: Dp = 68.dp,
    val miniPlayerArtworkSize: Dp = 44.dp,
    val minTouchTarget: Dp = 48.dp
)

val LocalChorusLayoutMetrics = staticCompositionLocalOf { ChorusLayoutMetrics() }

/**
 * Signals whether the user or system prefers reduced motion (`ANIMATOR_DURATION_SCALE == 0`).
 * Decorative transitions simplify when true; music time projection remains strictly driven
 * by Media3 / MusicTimeTracker.
 */
val LocalChorusReducedMotion = staticCompositionLocalOf { false }

/**
 * Provisional shape scale aligned with shared Chorus corner-radius hierarchy.
 * Rounded containers and rounded-rectangle artwork badges maintain visual weight parity
 * with Apple's native shell while expressing Material 3 Expressive geometry.
 */
internal val ProvisionalChorusShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

/**
 * Provisional brand light scheme (warm rehearsal-room indigo/terracotta accents, high readability).
 * Final brand palette is intentionally undecided.
 */
internal val ProvisionalChorusLightColorScheme = lightColorScheme(
    primary = Color(0xFF3E5278),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDCE4F7),
    onPrimaryContainer = Color(0xFF152440),
    secondary = Color(0xFF7B4E3B),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFFADCD0),
    onSecondaryContainer = Color(0xFF2F150B),
    tertiary = Color(0xFF47645A),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFC9EAE0),
    onTertiaryContainer = Color(0xFF0A2019),
    background = Color(0xFFF9F9FB),
    onBackground = Color(0xFF1A1C20),
    surface = Color(0xFFF9F9FB),
    onSurface = Color(0xFF1A1C20),
    surfaceVariant = Color(0xFFE3E4EC),
    onSurfaceVariant = Color(0xFF45474F),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF3F3F7),
    surfaceContainer = Color(0xFFEDEDf2),
    surfaceContainerHigh = Color(0xFFE7E7EE),
    surfaceContainerHighest = Color(0xFFE1E2EA),
    outline = Color(0xFF757780),
    outlineVariant = Color(0xFFC5C6D0)
)

/**
 * Provisional brand dark scheme tuned for low-light rehearsal and stage readability.
 * Final brand palette is intentionally undecided.
 */
internal val ProvisionalChorusDarkColorScheme = darkColorScheme(
    primary = Color(0xFFB3C7F0),
    onPrimary = Color(0xFF1B2E4E),
    primaryContainer = Color(0xFF2D4063),
    onPrimaryContainer = Color(0xFFDCE4F7),
    secondary = Color(0xFFE7BCAE),
    onSecondary = Color(0xFF462417),
    secondaryContainer = Color(0xFF603828),
    onSecondaryContainer = Color(0xFFFADCD0),
    tertiary = Color(0xFFADCEC3),
    onTertiary = Color(0xFF18362D),
    tertiaryContainer = Color(0xFF2F4C43),
    onTertiaryContainer = Color(0xFFC9EAE0),
    background = Color(0xFF121317),
    onBackground = Color(0xFFE3E4EA),
    surface = Color(0xFF121317),
    onSurface = Color(0xFFE3E4EA),
    surfaceVariant = Color(0xFF45474F),
    onSurfaceVariant = Color(0xFFC5C6D0),
    surfaceContainerLowest = Color(0xFF0D0E12),
    surfaceContainerLow = Color(0xFF1A1C21),
    surfaceContainer = Color(0xFF1E2026),
    surfaceContainerHigh = Color(0xFF282B32),
    surfaceContainerHighest = Color(0xFF33363E),
    outline = Color(0xFF8F9099),
    outlineVariant = Color(0xFF45474F)
)

/**
 * Bounded local media atmosphere colors (provisional, scoped strictly to player/artwork
 * surfaces; never overrides app-wide chrome or reduces text legibility).
 */
@Immutable
data class RecordingAtmosphere(
    val containerLight: Color,
    val contentLight: Color,
    val containerDark: Color,
    val contentDark: Color,
    val monogram: String
) {
    fun container(darkTheme: Boolean): Color = if (darkTheme) containerDark else containerLight
    fun content(darkTheme: Boolean): Color = if (darkTheme) contentDark else contentLight
}

fun provisionalRecordingAtmosphere(mediaId: String?): RecordingAtmosphere = when (mediaId) {
    "fixture-pulse-120" -> RecordingAtmosphere(
        containerLight = Color(0xFFD9E3F8),
        contentLight = Color(0xFF182A4D),
        containerDark = Color(0xFF273A5C),
        contentDark = Color(0xFFDDE7FB),
        monogram = "4/4"
    )

    "fixture-waltz-96" -> RecordingAtmosphere(
        containerLight = Color(0xFFF6DFD4),
        contentLight = Color(0xFF422114),
        containerDark = Color(0xFF563223),
        contentDark = Color(0xFFFBE3D8),
        monogram = "3/4"
    )

    else -> RecordingAtmosphere(
        containerLight = Color(0xFFE2E5EC),
        contentLight = Color(0xFF262A34),
        containerDark = Color(0xFF2B2F3A),
        contentDark = Color(0xFFE2E5EC),
        monogram = "♪"
    )
}
