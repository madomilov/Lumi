import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "lumi.test14"
    compileSdk { version = release(37) }

    defaultConfig {
        applicationId = "lumi.test14"
        minSdk = 29
        targetSdk = 36
        // Build with -PtestVersion=2 for an update.
        versionCode = providers.gradleProperty("testVersion").getOrElse("1").toInt()
        versionName = "1.4.$versionCode"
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
