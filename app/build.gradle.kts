import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

// The one number to raise for a new version. For Android, 1.2.3 is 10203.
val lumiVersion = providers.gradleProperty("lumiVersion").getOrElse("0.3.0")

android {
    namespace = "app.lumi"
    compileSdk { version = release(37) }

    defaultConfig {
        applicationId = "app.lumi"
        minSdk = 29
        targetSdk = 36
        versionCode = lumiVersion.split(".").fold(0) { all, part -> all * 100 + part.toInt() }
        versionName = lumiVersion
        // Where new versions come from. Tests can use another address.
        val updates = providers.gradleProperty("lumiUpdates").getOrElse("https://api.github.com/repos/madomilov/Lumi/releases/latest")
        buildConfigField("String", "UPDATES", "\"$updates\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            // Plugins call into Lumi's libraries by name, so nothing may be renamed or left out.
            isMinifyEnabled = false
            // Only so that it can be built and tried anywhere. tools/release.sh signs what goes to phones with Lumi's own key.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources.excludes += setOf("META-INF/{AL2.0,LGPL2.1}", "META-INF/versions/9/OSGI-INF/MANIFEST.MF")
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.maxHeapSize = "1200m"
                it.systemProperty("robolectric.graphicsMode", "NATIVE")
                it.systemProperty("lumi.screenshots", rootProject.file("build/screenshots").path)
            }
        }
    }
}

/** Puts the test sources inside the test app, so the tests can add them like a user would. */
abstract class CopyTestSources : DefaultTask() {
    @get:InputFiles abstract val apks: ConfigurableFileCollection
    @get:OutputDirectory abstract val out: DirectoryProperty

    @TaskAction fun copy() {
        val folder = out.get().asFile
        folder.deleteRecursively()
        folder.mkdirs()
        apks.files.forEach { it.copyTo(folder.resolve(it.name)) }
    }
}

val copyTestSources = tasks.register<CopyTestSources>("copyTestSources") {
    listOf("lib14", "lib16").forEach {
        dependsOn(":testsource:$it:assembleDebug")
        apks.from(rootProject.file("testsource/$it/build/outputs/apk/debug/$it-debug.apk"))
    }
}

androidComponents {
    onVariants {
        it.androidTest?.sources?.assets?.addGeneratedSourceDirectory(copyTestSources, CopyTestSources::out)
        // What the database looked like in every version, for the test of upgrades.
        it.androidTest?.sources?.assets?.addStaticSourceDirectory("schemas")
    }
}

kotlin {
    compilerOptions { jvmTarget = JvmTarget.JVM_17 }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(project(":source-api"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.work)
    implementation(libs.androidx.datastore)
    implementation(libs.androidx.documentfile)
    implementation(libs.androidx.javascriptengine)
    implementation(libs.coroutines.android)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.animation)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.coil.compose)
    implementation(libs.coil.okhttp)

    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.junit)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)

    androidTestImplementation(libs.androidx.room.testing)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.uiautomator)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
}
