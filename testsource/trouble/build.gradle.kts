import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "lumi.trouble"
    compileSdk { version = release(37) }

    defaultConfig {
        applicationId = "lumi.trouble"
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "1.4.1"
    }

    sourceSets["main"].kotlin.directories.add("../shared/src")

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions { jvmTarget = JvmTarget.JVM_17 }
}

dependencies {
    // Only to build against. When it runs, Lumi provides all of this.
    compileOnly(libs.kit14)
    compileOnly(libs.bundles.source.runtime)
}
