plugins { id("com.android.application") }

android {
    namespace = "io.github.tanay7.reader"
    compileSdk = 37
    defaultConfig {
        applicationId = "io.github.tanay7.reader"
        minSdk = 36      // Android 16
        targetSdk = 37   // Android 17
        versionCode = 1
        versionName = "1.0"
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.getByName("debug") // installable out of the box; swap in your own key for store releases
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    lint { checkReleaseBuilds = false }
}
// No dependencies: platform PdfRenderer, PdfDocument and framework widgets only.
