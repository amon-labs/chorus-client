package love.amon.chorus.runtime

import love.amon.chorus.BuildConfig

data class BuildInfo(val versionName: String, val versionCode: Int, val gitSha: String, val milestone: String) {
    companion object {
        fun fromBuildConfig(): BuildInfo = BuildInfo(
            versionName = BuildConfig.VERSION_NAME,
            versionCode = BuildConfig.VERSION_CODE,
            gitSha = BuildConfig.CHORUS_GIT_SHA,
            milestone = BuildConfig.CHORUS_MILESTONE
        )
    }
}
