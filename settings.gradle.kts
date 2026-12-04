pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        if (providers.gradleProperty("slideShots").isPresent) mavenLocal() // the slide-picture check only (see app/build.gradle.kts)
        google(); mavenCentral()
        maven("https://jitpack.io") { content { includeGroup("cz.adaptech.tesseract4android") } } // offline OCR engine only
    }
}
rootProject.name = "LeanReader"
include(":app")
