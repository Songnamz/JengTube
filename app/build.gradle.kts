plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

// GitHub Actions sets GITHUB_RUN_NUMBER, so every CI build gets a higher versionCode
// and installs over the previous one.
val ciRunNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
val releaseKeystore = System.getenv("JENGTUBE_KEYSTORE")?.let { file(it) }?.takeIf { it.exists() }

android {
    namespace = "xyz.jeng.jengtube"
    compileSdk {
        // Recent AndroidX/Coil releases require the 37.1+ minor SDK.
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "xyz.jeng.jengtube"
        minSdk = 26
        targetSdk = 37
        versionCode = ciRunNumber
        versionName = "0.1.$ciRunNumber"
    }

    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = releaseKeystore
                storePassword = System.getenv("JENGTUBE_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("JENGTUBE_KEY_ALIAS")
                keyPassword = System.getenv("JENGTUBE_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            // Leaves out unused code (most of the icon library, for one). What's reached by name at run
            // time is listed in proguard-rules.pro.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
        debug {
            applicationIdSuffix = ".debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
        encoding = "utf-8"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests.all {
            // Say in the CI log which check failed and why.
            it.testLogging { exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
        }
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
        // Media3 marks much of its API @UnstableApi; we use it on purpose.
        disable += "UnsafeOptInUsageError"
    }

    packaging {
        resources {
            excludes += setOf(
                "META-INF/README.md",
                "META-INF/CHANGES",
                "META-INF/COPYRIGHT",
                "META-INF/DEPENDENCIES",
                "META-INF/{AL2.0,LGPL2.1}",
            )
        }
    }
}

ksp {
    arg("room.generateKotlin", "true")
    // The database's shape at each version, kept in git (CI commits new files to main). Needed to
    // write and test migrations: without them a schema change can't be checked against the old one.
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    coreLibraryDesugaring(libs.desugar)

    implementation(libs.newpipe.extractor)
    implementation(libs.newpipe.nanojson)

    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.dash)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.session)
    implementation(libs.media3.ui)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material.icons.extended)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.webkit)

    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.okhttp)
    // Google sign-in (AuthorizationClient) for the YouTube Data API: likes, playlists, subscriptions.
    implementation(libs.play.services.auth)
    // Periodic check for new uploads from subscriptions (Notifications tab).
    implementation(libs.androidx.work.runtime)
    implementation(libs.rxjava)
    implementation(libs.rxandroid)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.guava)
    // Compose, Media3 and the other libraries ship precompiled-code profiles, but only the Play Store
    // applies them. This applies them on a sideloaded install too: faster start-up and smoother scrolling.
    implementation(libs.androidx.profileinstaller)

    // Tests run on the build machine (gradle :app:testDebugUnitTest); Robolectric stands in for Android.
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
}
