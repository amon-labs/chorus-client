import groovy.json.JsonSlurper
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.TaskAction

abstract class ValidateChorusReleaseVersion : DefaultTask() {
    @get:Input
    abstract val resolvedVersionName: Property<String>

    @get:Input
    abstract val resolvedVersionSha: Property<String>

    @get:Input
    abstract val explicitVersionCode: Property<Int>

    @TaskAction
    fun validate() {
        if (!resolvedVersionName.get().matches(Regex("\\d+\\.\\d+\\.\\d+")) ||
            !resolvedVersionSha.get().matches(Regex("[0-9a-fA-F]{40}"))
        ) {
            throw GradleException(
                "Release builds require complete, clean Git version metadata from ./android/bin/gradle"
            )
        }
        if (explicitVersionCode.get() < 1) {
            throw GradleException(
                "Release builds require explicit -PchorusVersionCode or CHORUS_ANDROID_VERSION_CODE (>= 1)"
            )
        }
    }
}

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.koin.compiler)
    alias(libs.plugins.room3)
}

@Suppress("UNCHECKED_CAST")
val versionMetadata = JsonSlurper().parse(rootProject.file("version.json")) as Map<String, Any>
val versionMajor = (versionMetadata["major"] as Number).toInt()
val versionMinor = (versionMetadata["minor"] as Number).toInt()
val versionMilestone = versionMetadata["milestone"].toString()

val explicitCodeRaw =
    (findProperty("chorusVersionCode") as String?)
        ?: providers.environmentVariable("CHORUS_ANDROID_VERSION_CODE").orNull
val derivedVersionCode =
    if (!explicitCodeRaw.isNullOrBlank()) {
        explicitCodeRaw.trim().toIntOrNull()?.takeIf { it >= 1 }
            ?: throw GradleException(
                "Invalid CHORUS_ANDROID_VERSION_CODE / -PchorusVersionCode: '$explicitCodeRaw' (must be integer >= 1)"
            )
    } else {
        1
    }

val derivedVersionName =
    providers.environmentVariable("CHORUS_ANDROID_RESOLVED_VERSION_NAME").orNull
        ?.takeIf { it.matches(Regex("\\d+\\.\\d+\\.\\d+(-dev)?")) }
        ?: "$versionMajor.$versionMinor.0-dev"

val resolvedVersionShaMetadata =
    providers.environmentVariable("CHORUS_ANDROID_RESOLVED_VERSION_SHA").orNull.orEmpty()
val gitCommitSha = resolvedVersionShaMetadata.ifBlank { "unknown" }

android {
    namespace = "love.amon.chorus"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "love.amon.chorus"
        minSdk = 29
        targetSdk = 36
        versionCode = derivedVersionCode
        versionName = derivedVersionName
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField("String", "CHORUS_GIT_SHA", "\"$gitCommitSha\"")
        buildConfigField("String", "CHORUS_MILESTONE", "\"$versionMilestone\"")
        manifestPlaceholders["chorusBuildCommit"] = gitCommitSha
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            isReturnDefaultValues = true
            all {
                it.maxHeapSize = "2048m"
                it.jvmArgs("--enable-native-access=ALL-UNNAMED")
                val screenshotDir = providers.systemProperty("chorus.screenshot.dir").orNull
                if (screenshotDir != null) {
                    it.systemProperty("chorus.screenshot.dir", screenshotDir)
                }
            }
        }
    }

    lint {
        abortOnError = true
        warningsAsErrors = false
        ignoreTestSources = true
    }
}

room3 {
    schemaDirectory("$projectDir/schemas")
}

koinCompiler {
    compileSafety = true
}

val validateChorusReleaseVersion =
    tasks.register<ValidateChorusReleaseVersion>("validateChorusReleaseVersion") {
        resolvedVersionName.set(derivedVersionName)
        resolvedVersionSha.set(resolvedVersionShaMetadata)
        explicitVersionCode.set(explicitCodeRaw?.trim()?.toIntOrNull() ?: 0)
    }

androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        variant.lifecycleTasks.registerPreBuild(validateChorusReleaseVersion)
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material3.adaptive.navigation.suite)
    implementation(libs.androidx.compose.material.icons.extended)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.navigation3.ui)
    implementation(libs.androidx.lifecycle.viewmodel.navigation3)
    implementation(libs.androidx.compose.material3.adaptive)
    implementation(libs.androidx.compose.material3.adaptive.layout)
    implementation(libs.androidx.compose.material3.adaptive.navigation3)
    implementation(libs.androidx.window)

    implementation(libs.koin.android)
    implementation(libs.koin.androidx.compose)
    implementation(libs.koin.annotations)

    implementation(libs.androidx.room3.runtime)
    implementation(libs.androidx.sqlite.bundled)
    ksp(libs.androidx.room3.compiler)
    implementation(libs.androidx.datastore.preferences)

    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.ktor.client.content.negotiation)
    implementation(libs.ktor.serialization.kotlinx.json)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.guava)

    implementation(libs.androidx.media3.common)
    implementation(libs.androidx.media3.database)
    implementation(libs.androidx.media3.datasource.okhttp)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.session)

    implementation(libs.timber)

    testImplementation(libs.junit4)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.koin.test)
    testImplementation(libs.ktor.client.mock)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.sqlite.bundled.jvm)
    testImplementation(libs.androidx.sqlite.framework)
    testImplementation(libs.androidx.media3.test.utils)
    testImplementation(libs.androidx.media3.test.utils.robolectric)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.androidx.window.testing)

    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
}
