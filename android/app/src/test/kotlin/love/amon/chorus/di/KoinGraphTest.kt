package love.amon.chorus.di

import android.content.Context
import kotlinx.coroutines.runBlocking
import love.amon.chorus.data.DevicePreferences
import love.amon.chorus.media.DeviceMediaCache
import love.amon.chorus.media.PlaybackCoordinator
import love.amon.chorus.media.PlaybackDiagnosticsListener
import love.amon.chorus.network.HttpClientFactory
import love.amon.chorus.runtime.AccountId
import love.amon.chorus.runtime.ApplicationRuntime
import love.amon.chorus.runtime.BuildInfo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.stopKoin
import org.koin.plugin.module.dsl.startKoin
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class KoinGraphTest {
    @After
    fun tearDown() {
        stopKoin()
    }

    @Test
    fun koinCompositionRootResolvesApplicationAndAccountScopes() = runBlocking {
        val context: Context = RuntimeEnvironment.getApplication()
        val koinApp = startKoin<ChorusKoinApp> {
            androidContext(context)
            koin.declare(koin)
        }
        val koin = koinApp.koin

        val buildInfo: BuildInfo = koin.get()
        val httpFactory: HttpClientFactory = koin.get()
        val preferences: DevicePreferences = koin.get()
        val runtime: ApplicationRuntime = koin.get()
        val mediaCache: DeviceMediaCache = koin.get()
        val diagnostics: PlaybackDiagnosticsListener = koin.get()
        val playbackCoordinator: PlaybackCoordinator = koin.get()

        assertNotNull(buildInfo.versionName)
        assertNotNull(httpFactory)
        assertNotNull(preferences)
        assertNotNull(mediaCache)
        assertNotNull(diagnostics)
        assertNotNull(playbackCoordinator)
        assertNull(runtime.activeAccount.value)

        val session = runtime.activateAccount(AccountId("koin-test-user"))
        assertEquals(AccountId("koin-test-user"), runtime.activeAccount.value?.accountId)
        assertNotNull(koin.getScopeOrNull("account-${session.sessionInstanceId}"))

        runtime.clearAccount()
        assertNull(koin.getScopeOrNull("account-${session.sessionInstanceId}"))
        playbackCoordinator.close()
        mediaCache.close()
        runtime.shutdown()
    }
}
