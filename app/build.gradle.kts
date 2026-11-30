// News: the RSS reader. Keeps the application id of the earlier single app, so it updates in place.
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "io.github.mohnstollen.news.reader"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.mohnstollen.news"
        minSdk = 26
        targetSdk = 35
        // CI sets VERSION_CODE (the workflow's run number), so every release counts up
        val ciVersionCode = System.getenv("VERSION_CODE")?.toInt()
        versionCode = ciVersionCode ?: 9
        versionName = "1.8" + (ciVersionCode?.let { ".$it" } ?: "")
    }

    // Release key from the environment (CI secrets, see README). Without it, release builds stay unsigned.
    val releaseKeystore = System.getenv("ANDROID_KEYSTORE_FILE")
    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = file(releaseKeystore)
                storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("ANDROID_KEY_ALIAS") ?: "release"
                keyPassword = System.getenv("ANDROID_KEY_PASSWORD") ?: System.getenv("ANDROID_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (releaseKeystore != null) signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

dependencies {
    implementation(project(":core"))
}
