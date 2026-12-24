plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
}

android {
    namespace = "sh.hnet.watch.health"
    compileSdk {
        // 37.2: Compose 1.13 (BOM 2026.12.00) needs at least 37.1
        version = release(37) { minorApiLevel = 2 }
    }
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "sh.hnet.watch.health"
        // SecondOS runs Android 11 (API 30) with the watch's stock vendor partition
        minSdk = 30
        targetSdk = 37
        versionCode = 1
        versionName = "v0.1.0"
    }

    buildTypes {
        release {
            // R8: unused code and resources out, the rest renamed (rules in proguard-rules.pro)
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // Left unsigned: the SecondOS build signs it with the platform key (secondos-vendor/apps/health)
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    buildFeatures {
        compose = true
    }
    androidResources {
        generateLocaleConfig = true
        // Libraries' translations limited to the app's languages
        localeFilters += listOf("en", "pl")
    }
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
}

room3 {
    schemaDirectory("$projectDir/schemas")
}

// Reproducible builds: no baseline profile generation
tasks.configureEach {
    if (name.contains("ArtProfile")) {
        enabled = false
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.android)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
    implementation(libs.wear.compose.material3)
    implementation(libs.wear.compose.foundation)
    implementation(libs.wear.compose.navigation3)
    // The shapes Wear's own Material is cut with, in the version it brings along: the app cuts its two scalloped shapes with it
    // What Zdrowie gives a watch face: Wear's own way for an app to be a source of data for a face's slots
    implementation(libs.watchface.complications.data.source)
    // The day as a card beside the face: a tile of Wear's
    implementation(libs.tiles)
    implementation(libs.protolayout)
    implementation(libs.protolayout.material3)
    implementation(libs.graphics.shapes)
    implementation(libs.navigation3.runtime)
    implementation(libs.navigation3.ui)

    implementation(libs.datastore.preferences)
    implementation(libs.room.runtime)
    implementation(libs.sqlite.framework)
    ksp(libs.room.compiler)

    testImplementation(libs.junit)
}
