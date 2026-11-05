plugins { id("com.android.application") }

android {
    namespace = "io.github.tanay7.reader"
    compileSdk = 37
    defaultConfig {
        applicationId = "io.github.tanay7.reader"
        minSdk = 36      // Android 16
        targetSdk = 37   // Android 17
        versionCode = 2
        versionName = "2.0"
        ndk { abiFilters += listOf("arm64-v8a") } // all Android 16/17 phones & tablets
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("debug") // installable out of the box; swap in your own key for store releases
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    lint { checkReleaseBuilds = false }
}
// Only dependency: Tesseract OCR (native, offline). Everything else is the platform PdfRenderer/PdfDocument + framework widgets.
dependencies { implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0") }
