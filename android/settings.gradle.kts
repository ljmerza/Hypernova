// Modified by Leonardo Merza, 2026. See NOTICE.
// Gradle settings for the whole Hypernova build.
//
// Google mirror: on a network where dl.google.com is slow or blocked, add a line such as
//     hypernova.googleMirror=https://mirror.example.com/google
// to your own ~/.gradle/gradle.properties. That Maven repository then replaces Google's in both the
// plugin and the dependency repositories, with the same group filter, and dl.google.com is never
// contacted. Without the property, Google's own repository is used.

pluginManagement {
    // Gradle evaluates this block before the rest of the script and lets nothing in it be shared with
    // the rest, so the mirror lookup and Google's group filter are written here once more below.
    val googleMirror = providers.gradleProperty("hypernova.googleMirror").orNull?.takeIf { it.isNotBlank() }
    val googleGroups = listOf("com\\.android.*", "com\\.google.*", "androidx.*")

    repositories {
        // Google's repository (or the mirror) is asked only for Google's own groups.
        if (googleMirror != null) {
            maven {
                name = "googleMirror"
                url = uri(googleMirror)
                content { googleGroups.forEach { includeGroupByRegex(it) } }
            }
        } else {
            google {
                content { googleGroups.forEach { includeGroupByRegex(it) } }
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

// The same mirror setting and filter as in pluginManagement above.
val googleMirror: String? = providers.gradleProperty("hypernova.googleMirror").orNull?.takeIf { it.isNotBlank() }
val googleGroups = listOf("com\\.android.*", "com\\.google.*", "androidx.*")

dependencyResolutionManagement {
    // Every repository is declared here; a module may not add its own.
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    // A local copy, so the null check below holds inside the lambdas.
    val mirror = googleMirror
    repositories {
        if (mirror != null) {
            maven {
                name = "googleMirror"
                url = uri(mirror)
                content { googleGroups.forEach { includeGroupByRegex(it) } }
            }
        } else {
            google {
                content { googleGroups.forEach { includeGroupByRegex(it) } }
            }
        }
        mavenCentral()
    }
}

rootProject.name = "Hypernova"

include(":app", ":shared", ":desktop", ":sharedui")
