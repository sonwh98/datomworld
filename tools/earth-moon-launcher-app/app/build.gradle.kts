plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "world.datom.earthmoon"
    compileSdk = 36

    defaultConfig {
        applicationId = "world.datom.earthmoon"
        minSdk = 28
        targetSdk = 36
        versionCode = 1
        versionName = "0.1"
        // The jolt Android release is an aarch64 executable.
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    // jolt runs as an executable out of the native library directory, and its
    // Termux-built dependencies must exist as plain files there, so the native
    // libraries are extracted instead of being page-aligned inside the APK.
    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    // Native libraries and the program archive are produced by build.sh, which
    // also patches the jolt binary; nothing binary is kept in the source tree.
    sourceSets.getByName("main") {
        jniLibs.srcDirs(file("../../../build/android-launcher/jniLibs"))
        assets.srcDirs(file("../../../build/android-launcher/assets"))
    }
}

dependencies {
    // None: the activity uses the platform SDK only.
}
