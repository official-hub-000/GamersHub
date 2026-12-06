plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.gamehub.fg"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.gamehub.fg"
        minSdk = 29
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
        ndk {
            // The bundled shim is ELF64 AArch64 (machine 183, verified in CI before the build).
            abiFilters += "arm64-v8a"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = false }

    // The GameHub shim and its ICD JSON ship inside the APK, not in jniLibs: they are loaded by the
    // *target app's* Vulkan loader from a path we hand it, never by this app's own linker.
    androidResources {
        noCompress += listOf("so", "json")
    }
}

dependencies {
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.core:core-ktx:1.13.1")
}
