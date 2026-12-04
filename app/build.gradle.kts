import java.util.Properties
import java.util.zip.ZipFile

plugins { id("com.android.application"); id("org.jetbrains.kotlin.plugin.compose") }

android {
    namespace = "io.github.tanay7.reader"
    compileSdk = 37
    defaultConfig {
        applicationId = "io.github.tanay7.reader"
        minSdk = 36      // Android 16
        targetSdk = 37   // Android 17
        versionName = "3.13"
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
    buildFeatures { compose = true; buildConfig = true } // Photo Studio's screens; its About shows the version
    packaging { resources { excludes += setOf("META-INF/AL2.0", "META-INF/LGPL2.1", "META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/*.kotlin_module") } }
    lint { checkReleaseBuilds = false; abortOnError = false; textReport = true; textOutput = file("build/reports/lint.txt") }
}
kotlin {
    compilerOptions {
        freeCompilerArgs.addAll(
            "-opt-in=androidx.compose.foundation.ExperimentalFoundationApi",
            "-opt-in=androidx.compose.material3.ExperimentalMaterial3Api",
            "-opt-in=androidx.compose.ui.ExperimentalComposeUiApi",
            "-opt-in=kotlinx.coroutines.ExperimentalCoroutinesApi",
            "-opt-in=kotlinx.coroutines.FlowPreview",
        )
    }
}
// Tesseract OCR (native, offline) for the reader; AndroidX, Jetpack Compose and Kotlin coroutines for Photo Studio (the picture
// editor and gallery, whose image engine is its own). All are inside the APK: nothing is downloaded, and the app has no internet access.
dependencies {
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")
    implementation("androidx.exifinterface:exifinterface:1.4.2")
    implementation("androidx.heifwriter:heifwriter:1.1.0")
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    testImplementation("junit:junit:4.13.2") // JVM unit tests only, not in the APK
}
// With -PslideShots: slides drawn to pictures on the computer (Robolectric's Android graphics), to compare with
// PowerPoint or LibreOffice. Only for that check: not in normal builds, the tests CI runs, or the APK.
if (providers.gradleProperty("slideShots").isPresent) {
    dependencies { testImplementation("org.robolectric:robolectric:4.18.1") }
    android.sourceSets.getByName("test").java.directories.add("src/slideshots/java")
    android.testOptions.unitTests.isIncludeAndroidResources = true // the bundled fonts
}

/**
 * Puts the app's ART profile where Android reads it while it installs the APK: assets/art-profile/baseline.prof
 * (Android 15 and later). The image engine's pixel loops and the editor's interface are then compiled to machine
 * code at install time, instead of being interpreted until the JIT or Android's maintenance run gets to them — which
 * for an APK installed by hand is a day or more. The build already makes the profile in the form Android reads, but
 * only for app stores, as a .dm file beside the APK: this takes it out of that file. (Same task as File Explorer's.)
 */
abstract class EmbedArtProfile : DefaultTask() {
    /** What the build's own profile task wrote. */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val compiled: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val output: DirectoryProperty

    @TaskAction
    fun embed() {
        val dir = compiled.files.firstOrNull { File(it, "dex-metadata-map.properties").isFile }
            ?: throw GradleException("No dex-metadata-map.properties among ${compiled.files}: the Android Gradle plugin makes its ART profiles differently now")
        val map = Properties().apply { File(dir, "dex-metadata-map.properties").inputStream().use { load(it) } }
        val newest = map.stringPropertyNames().maxByOrNull { it.toLong() } ?: throw GradleException("dex-metadata-map.properties lists nothing")
        val dm = File(dir, map.getProperty(newest))
        val profile = ZipFile(dm).use { zip ->
            val entry = zip.getEntry("primary.prof") ?: throw GradleException("$dm holds no primary.prof")
            zip.getInputStream(entry).use { it.readBytes() }
        }
        val head = String(profile, 0, minOf(8, profile.size), Charsets.ISO_8859_1)
        if (head != "pro\u0000015\u0000") throw GradleException("$dm holds a profile that starts with ${head.toByteArray(Charsets.ISO_8859_1).toList()}, not the form Android installs from")
        val out = output.get().asFile
        out.deleteRecursively()
        File(out, "art-profile").mkdirs()
        File(out, "art-profile/baseline.prof").writeBytes(profile)
        logger.lifecycle("ART profile for install-time compilation: ${profile.size} bytes from ${dm.parentFile.name}/${dm.name}")
    }
}

androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        val name = variant.name.replaceFirstChar { it.uppercase() }
        val embed = tasks.register<EmbedArtProfile>("embed${name}ArtProfile") {
            compiled.from(project.provider { tasks.named("compile${name}ArtProfile").get().outputs.files })
        }
        variant.sources.assets?.addGeneratedSourceDirectory(embed, EmbedArtProfile::output)
    }
}
