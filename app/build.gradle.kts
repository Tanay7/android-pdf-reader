plugins { id("com.android.application") }

android {
    namespace = "io.github.tanay7.reader"
    compileSdk = 37
    defaultConfig {
        applicationId = "io.github.tanay7.reader"
        minSdk = 36      // Android 16
        targetSdk = 37   // Android 17
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "3").toInt() + 2 // grows every CI build, so updates install in place
        versionName = "2.2"
        ndk { abiFilters += listOf("arm64-v8a") } // OCR engine ABI: Android 16/17 phones & tablets are arm64 (x86_64 emulators translate it)
    }
    // One stable key for every build (CI included), so new APKs update over old ones and keep your data.
    signingConfigs { create("lean") { storeFile = file("lean-reader.keystore"); storePassword = "leanreader"; keyAlias = "lean"; keyPassword = "leanreader" } }
    buildTypes {
        debug { signingConfig = signingConfigs.getByName("lean") }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("lean")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    lint { checkReleaseBuilds = false; abortOnError = false; textReport = true; textOutput = file("build/reports/lint.txt") }
}
// Only dependency: Tesseract OCR (native, offline). Everything else is the platform PdfRenderer/PdfDocument + framework widgets.
dependencies {
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")
    testImplementation("junit:junit:4.13.2") // JVM unit tests only, not in the APK
}
