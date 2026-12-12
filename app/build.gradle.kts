plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "com.filmcraft.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.filmcraft.camera"
        minSdk = 30
        targetSdk = 36
        versionCode = 38
        versionName = "0.20.3"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Signed with the debug key so the release build is installable for device testing.
            // Replace with a real signing config before distribution.
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    if (project.hasProperty("introFrames")) {
        sourceSets.getByName("test").java.srcDir("src/introFrames/kotlin")
    }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            // ./gradlew :app:testDebugUnitTest -PintroFrames --tests '*IntroFramesTest*' renders the intro.
            all { it.systemProperty("introFrames", if (project.hasProperty("introFrames")) "1" else "") }
        }
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    implementation(project(":core:design"))
    implementation(project(":camera:core"))
    implementation(project(":image-engine:gpu"))
    implementation(project(":storage"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.exifinterface)
    // QR codes: zxing (pure Java) draws them and reads them from photos; the Play services code
    // scanner reads them live without the app needing camera access of its own.
    implementation(libs.zxing.core)
    implementation(libs.play.services.code.scanner)

    testImplementation(libs.junit)
    // Intro frame rendering (IntroFramesTest, src/introFrames): only with -PintroFrames, so the
    // regular tests never need the Robolectric runtime download.
    if (project.hasProperty("introFrames")) {
        testImplementation(libs.robolectric)
        testImplementation(platform(libs.compose.bom))
        testImplementation(libs.compose.ui.test.junit4)
        debugImplementation(libs.compose.ui.test.manifest)
    }
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}
