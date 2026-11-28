import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.fader.mobil"
    compileSdk = 37
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "com.fader.mobil"
        minSdk = 29
        targetSdk = 35
        versionCode = 214
        versionName = "2.1.0"
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        // Ported media3/transport code is transitional until M1/M2 rewrite.
        disable += setOf("UnsafeOptInUsageError")
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            isReturnDefaultValues = true
        }
    }

    buildTypes {
        release {
            isDebuggable = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.02.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // Playback + transports ported from the previous phone app.
    implementation("androidx.media3:media3-session:1.5.1")

    // Online Radio backend: dedicated ExoPlayer instance, isolated from the
    // custom MediaCodec/PCM engine. HLS is a separate Media3 artifact.
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.5.1")

    // Deterministic JVM tests (Robolectric provides the Android runtime stubs).
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}

// Robolectric needs a writable home for its dependency cache and lock file;
// the sandbox only allows writes inside the project.
tasks.withType<Test>().configureEach {
    val roboHome = rootProject.layout.projectDirectory.dir(".robolectric-home").asFile
    doFirst { roboHome.mkdirs() }
    systemProperty("user.home", roboHome.absolutePath)
    maxHeapSize = "2g"
    jvmArgs(
        "--add-opens", "jdk.unsupported/sun.misc=ALL-UNNAMED",
        "--sun-misc-unsafe-memory-access=allow",
    )
}
