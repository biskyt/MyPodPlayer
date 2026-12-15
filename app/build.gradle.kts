plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.roborazzi)
}

android {
    namespace = "com.biskyt.mypodplayer"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.biskyt.mypodplayer"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = 36
        versionCode = 15
        versionName = "1.0.14"
    }

    androidResources { localeFilters += listOf("en", "en-rGB") }

    signingConfigs {
        // A shared, public debug key, so builds from any machine (or CI) install over each other. For distribution,
        // set MYPODPLAYER_KEYSTORE and MYPODPLAYER_KEYSTORE_PASSWORD (MYPODPLAYER_KEY_ALIAS defaults to "mypodplayer"
        // and MYPODPLAYER_KEY_PASSWORD to the keystore password).
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        create("release") {
            val store = System.getenv("MYPODPLAYER_KEYSTORE")
            if (store != null) {
                storeFile = file(store)
                storePassword = System.getenv("MYPODPLAYER_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("MYPODPLAYER_KEY_ALIAS") ?: "mypodplayer"
                keyPassword = System.getenv("MYPODPLAYER_KEY_PASSWORD") ?: storePassword
            } else {
                initWith(getByName("debug"))
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("release")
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
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            // A test JVM per two cores, up to 4 (each needs about 1 GB).
            it.maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4)
            it.systemProperty("robolectric.graphicsMode", "NATIVE")
            // Store graphics and screenshots (StoreAssetsTest) are made only when asked for: -PstoreAssets
            it.systemProperty("storeAssets", project.hasProperty("storeAssets").toString())
            // Robolectric downloads its Android image from Google's mirror of Maven Central, as Gradle does: Central
            // refuses busy cloud machines now and then (HTTP 429).
            it.systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2")
        }
    }

    packaging {
        jniLibs {
            // Qualcomm's runtime brings every backend. The app needs only the NPU (HTP) of recent Snapdragon chips:
            // V73 (8 Gen 2), V75 (8 Gen 3, as in the Galaxy Z Fold 6), V79 (8 Elite) and V81.
            excludes += setOf(
                "**/libQnnDsp*.so",
                "**/libQnnGpu.so",
                "**/libQnnHtpV68*.so",
                "**/libQnnHtpV69*.so",
            )
            // Compressed in the APK: Qualcomm's libraries are large, and are unpacked once at install.
            useLegacyPackaging = true
        }
    }

    lint {
        abortOnError = true
        warningsAsErrors = false
        disable += setOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion")
    }
}

// Unit tests run against debug only: a release run would only repeat them.
androidComponents {
    beforeVariants(selector().withBuildType("release")) {
        it.hostTests[com.android.build.api.variant.HostTestBuilder.UNIT_TEST_TYPE]?.enable = false
    }
}

kotlin {
    compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.generateKotlin", "true")
}

dependencies {
    implementation(project(":core"))

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
    implementation(libs.core.ktx)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.service)
    implementation(libs.coroutines.android)
    implementation(libs.coroutines.guava)
    implementation(libs.okhttp)
    implementation(libs.onnxruntime.android.qnn)
    implementation(libs.tensorflow.lite)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.session)
    implementation(libs.media3.datasource.okhttp)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.work.runtime)
    implementation(libs.datastore.preferences)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)

    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.work.testing)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
}
