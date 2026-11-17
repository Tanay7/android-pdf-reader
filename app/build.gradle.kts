plugins { id("com.android.application") }

android {
    namespace = "io.github.tanay7.reader"
    compileSdk = 37
    defaultConfig {
        applicationId = "io.github.tanay7.reader"
        minSdk = 36      // Android 16
        targetSdk = 37   // Android 17
        versionName = "3.10"
        // major.minor, then the CI run (0 for a local build): a new version installs over every older one, and a CI build
        // over a local build of the same version (the old scheme, CI run + 2, reached 40 with v3.2)
        versionCode = versionName!!.split(".").let { (a, b) -> (a.toInt() * 100 + b.toInt()) * 10000 } +
            minOf((System.getenv("GITHUB_RUN_NUMBER") ?: "0").toInt(), 9999)
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") } // OCR engine: ARM phones/tablets plus Intel/AMD ChromeOS and emulators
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
