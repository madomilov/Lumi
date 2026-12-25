import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "eu.kanade.tachiyomi.source"
    compileSdk { version = release(37) }

    defaultConfig {
        minSdk = 29
        consumerProguardFiles("consumer-proguard.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions { jvmTarget = JvmTarget.JVM_17 }
}

dependencies {
    // Everything here is part of the contract with source plugins, so it's all passed on to the app.
    api(libs.bundles.source.runtime)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.runtime)
}
