package love.amon.chorus

import android.app.Application
import love.amon.chorus.di.ChorusKoinApp
import org.koin.android.ext.koin.androidContext
import org.koin.plugin.module.dsl.startKoin
import timber.log.Timber

class ChorusApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.DEBUG) {
            Timber.plant(Timber.DebugTree())
        }
        startKoin<ChorusKoinApp> {
            androidContext(this@ChorusApplication)
            koin.declare(koin)
        }
    }
}
