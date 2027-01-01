plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.example.bnkeyboard"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.example.bnkeyboard"
        minSdk = 24
        targetSdk = 34
        // CI passes the build number, so each release is newer than the last
        versionCode = (project.findProperty("appVersionCode") as String?)?.toIntOrNull() ?: 1
        versionName = (project.findProperty("appVersionName") as String?) ?: "1.0"
    }

    // Release signing reads from environment variables (set from GitHub Secrets in CI).
    // If they are missing, the release build falls back to the debug key so it still installs.
    val ksPath = System.getenv("KEYSTORE_PATH")
    if (!ksPath.isNullOrEmpty()) {
        signingConfigs {
            create("release") {
                storeFile = file(ksPath)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = if (!ksPath.isNullOrEmpty()) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.work:work-runtime-ktx:2.9.0")
    implementation("com.google.android.gms:play-services-mlkit-document-scanner:16.0.0-beta1")
    // On-device text recognition (Latin script). Bengali is not covered by this model.
    implementation("com.google.mlkit:text-recognition:16.0.1")
    // Bengali OCR engine (Tesseract). The Bengali language file is downloaded on the phone at first use.
    implementation("com.rmtheis:tess-two:9.1.0")
    // On-device translation between Bengali and English. Language files download once.
    implementation("com.google.mlkit:translate:17.0.3")

    // AI document scanner: live camera preview, frame analysis and still capture
    implementation("androidx.activity:activity-ktx:1.8.2")
    implementation("androidx.camera:camera-core:1.3.4")
    implementation("androidx.camera:camera-camera2:1.3.4")
    implementation("androidx.camera:camera-lifecycle:1.3.4")
    implementation("androidx.camera:camera-view:1.3.4")
}
