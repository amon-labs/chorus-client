package love.amon.chorus.ui.theme

import android.content.Context
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/**
 * Chorus Material 3 Expressive theme.
 *
 * - Brand theme is default (`dynamicColor = false`); Android 12+ dynamic color is an explicit opt-in.
 * - Uses `MaterialExpressiveTheme` + `MotionScheme.expressive()` with provisional Chorus shapes.
 * - Exposes [LocalChorusLayoutMetrics] and [LocalChorusReducedMotion] without duplicating
 *   MaterialTheme tokens.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ChorusTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    reducedMotionOverride: Boolean? = null,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val colorScheme =
        when {
            dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            }

            darkTheme -> ProvisionalChorusDarkColorScheme

            else -> ProvisionalChorusLightColorScheme
        }

    val reducedMotion = reducedMotionOverride ?: remember(context) {
        isSystemReducedMotionEnabled(context)
    }

    CompositionLocalProvider(
        LocalChorusLayoutMetrics provides ChorusLayoutMetrics(),
        LocalChorusReducedMotion provides reducedMotion
    ) {
        MaterialExpressiveTheme(
            colorScheme = colorScheme,
            shapes = ProvisionalChorusShapes,
            motionScheme = if (reducedMotion) MotionScheme.standard() else MotionScheme.expressive(),
            content = content
        )
    }
}

private fun isSystemReducedMotionEnabled(context: Context): Boolean = runCatching {
    Settings.Global.getFloat(
        context.contentResolver,
        Settings.Global.ANIMATOR_DURATION_SCALE,
        1f
    ) == 0f
}.getOrDefault(false)
