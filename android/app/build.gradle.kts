plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// From CI, so every APK says which run it came from and a newer one installs over an older one.
val runNumber = (System.getenv("GITHUB_RUN_NUMBER") ?: "0").toInt()

android {
    namespace = "wtf.oops.aero.claudestt"
    // Compose 1.13 needs the 37.1 SDK to compile against.
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "wtf.oops.aero.claudestt"
        minSdk = 29
        // Not 37: apps targeting Android 17 have to ask for permission to reach the local network.
        targetSdk = 36
        versionCode = 100 + runNumber
        versionName = "0.1.$runNumber"
    }

    // CI signs with a private key from repository secrets (see the workflow), so every CI build has the same signature and a new APK installs over the previous one, keeping its pairing. Without that key, as in a local build, Android's per-machine debug key is used.
    val ciKeystore = System.getenv("SIGNING_KEYSTORE")
    signingConfigs {
        if (ciKeystore != null) {
            create("ci") {
                storeFile = file(ciKeystore)
                storePassword = System.getenv("SIGNING_KEYSTORE_PASSWORD")
                keyAlias = "claudestt"
                keyPassword = System.getenv("SIGNING_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("ci") ?: signingConfigs.getByName("debug")
        }
    }

    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.activity.compose)
    implementation(libs.okhttp)
    implementation(libs.zxing.android.embedded)

    testImplementation(libs.junit)
    testImplementation(libs.mockwebserver)
    // Android's own is only a stub in JVM tests.
    testImplementation(libs.org.json)
}
