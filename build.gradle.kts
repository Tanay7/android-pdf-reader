plugins {
    id("com.android.application") version "9.5.0" apply false
    // Photo Studio (the picture editor and gallery) is Kotlin with Jetpack Compose: AGP 9 builds Kotlin itself; these pin the version
    id("org.jetbrains.kotlin.android") version "2.4.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21" apply false
}
