plugins {
    alias(libs.plugins.android.application) apply false
    // Not applied yet (the screens come with the design): it sets the family's Kotlin version for the build
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.room) apply false
}
