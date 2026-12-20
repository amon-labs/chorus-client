package love.amon.chorus

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import love.amon.chorus.data.DevicePreferences
import love.amon.chorus.media.PlaybackCoordinator
import love.amon.chorus.runtime.ApplicationRuntime
import love.amon.chorus.ui.ChorusAppRoot
import love.amon.chorus.ui.theme.ChorusTheme
import org.koin.android.ext.android.inject

class MainActivity : ComponentActivity() {
    private val runtime: ApplicationRuntime by inject()
    private val devicePreferences: DevicePreferences by inject()
    private val playbackCoordinator: PlaybackCoordinator by inject()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.isNavigationBarContrastEnforced = false
        setContent {
            val useDynamicColor by devicePreferences.useDynamicColor.collectAsStateWithLifecycle(
                initialValue = DevicePreferences.DEFAULT_USE_DYNAMIC_COLOR
            )
            ChorusTheme(dynamicColor = useDynamicColor) {
                ChorusAppRoot(
                    runtime = runtime,
                    devicePreferences = devicePreferences,
                    playbackCoordinator = playbackCoordinator
                )
            }
        }
    }
}
