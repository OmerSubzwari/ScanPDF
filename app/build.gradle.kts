plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// The app's version, shown in Android's app info. Change it here when you release an update.
val appVersion = "1.5"

// Output file name, e.g. ScanPDF-v1.0-debug.apk instead of app-debug.apk
base {
    archivesName = "ScanPDF-v$appVersion"
}

android {
    namespace = "com.personal.scanpdf"
    // Compose 1.13 needs API 37.1+, so compile against the 37.2 minor release
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "com.personal.scanpdf"
        minSdk = 28 // Android 9+
        targetSdk = 37
        versionCode = 6
        versionName = appVersion
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.11.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    // Google's on-device document scanner: camera, edge detection, crop, filters
    implementation("com.google.android.gms:play-services-mlkit-document-scanner:16.0.0")
    // Drag-and-drop reordering for the page grid
    implementation("sh.calvin.reorderable:reorderable:3.1.0")

    // Unit tests that run on the PC (not shipped in the app)
    testImplementation("junit:junit:4.13.2")
    // Android's org.json is only a stub in PC tests; this real copy lets MarkupJsonTest run
    testImplementation("org.json:json:20261213")
}
