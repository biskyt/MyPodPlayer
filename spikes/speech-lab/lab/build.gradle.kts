plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.biskyt.mypodplayer.lab"
    compileSdk = 36
    defaultConfig {
        // The phone's own kind of processor only.
        ndk { abiFilters += "arm64-v8a" }
        applicationId = "com.biskyt.mypodplayer.lab"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = 36
        versionCode = 5
        versionName = "0.5"
    }
    signingConfigs {
        getByName("debug") {
            storeFile = file("../../../app/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }
    // The advert classifier's weights, as the app has them.
    sourceSets["main"].assets.srcDir("../../../app/src/main/assets")
    // Not debuggable: Android runs a debuggable app's code and its calls into native code slower, and the lab measures time.
    buildTypes { getByName("debug") { isDebuggable = false } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging {
        jniLibs {
            excludes += setOf("**/libQnnDsp*.so", "**/libQnnGpu.so", "**/libQnnHtpV68*.so", "**/libQnnHtpV69*.so")
            useLegacyPackaging = true
        }
    }
}

// The app's own decoder, as the app has it now: the lab checks it on the phone before a release.
val appDecoder = tasks.register<Copy>("appDecoder") {
    from("../../../app/src/main/java/com/biskyt/mypodplayer/analysis/AudioDecoder.kt")
    into(layout.buildDirectory.dir("appDecoder/com/biskyt/mypodplayer/analysis"))
}
android.sourceSets["main"].kotlin.srcDir(layout.buildDirectory.dir("appDecoder"))
tasks.named("preBuild") { dependsOn(appDecoder) }

kotlin { compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }

dependencies {
    implementation(project(":core"))
    implementation(libs.onnxruntime.android.qnn)
    implementation(libs.okhttp)
    implementation(libs.core.ktx)
    implementation("org.tensorflow:tensorflow-lite:2.16.1")
    implementation(libs.coroutines.android)
}
