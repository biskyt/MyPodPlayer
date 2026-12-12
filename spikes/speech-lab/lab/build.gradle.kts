plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.biskyt.mypodplayer.lab"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.biskyt.mypodplayer.lab"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = 36
        versionCode = 1
        versionName = "0.1"
    }
    signingConfigs {
        getByName("debug") {
            storeFile = file("../../../app/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }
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

kotlin { compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }

dependencies {
    implementation(project(":core"))
    implementation(libs.onnxruntime.android.qnn)
    implementation(libs.okhttp)
    implementation(libs.core.ktx)
    implementation("org.tensorflow:tensorflow-lite:2.16.1")
    implementation("com.google.mlkit:genai-prompt:1.0.0")
    implementation(libs.coroutines.android)
}
