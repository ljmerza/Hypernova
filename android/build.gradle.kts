plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.kmp.library) apply false
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.compose.multiplatform) apply false
    alias(libs.plugins.kotlin.compose) apply false
    // AGP 9 compiles Kotlin with whichever KGP this file puts on the classpath, and Haze 2 and Compose 1.12 need 2.4.
    alias(libs.plugins.kotlin.android) apply false
}
