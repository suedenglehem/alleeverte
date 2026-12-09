import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
    // Room via KSP, not kapt (2026-12-08): kapt reads Kotlin metadata with
    // kotlinx-metadata-jvm (max 2.0) and rejects litertlm's 2.2 metadata —
    // -Xskip-metadata-version-check does NOT cover kapt. KSP goes through the
    // Kotlin compiler frontend, which honors the flag.
    alias(libs.plugins.ksp)
}

android {
    namespace = "dev.rallypulse.capture"
    compileSdk = 34

    defaultConfig {
        applicationId = "dev.rallypulse.capture"
        // Phase 0 decision (PRD 10.1: document the min-SDK choice):
        // API 26 = Android 8.0. Chosen for modern NotificationListenerService behavior
        // (listener hints, channel-based notifications) and broad device coverage.
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "0.1-phase0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    composeOptions {
        kotlinCompilerExtensionVersion = libs.versions.composeCompiler.get()
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    // Ship the exported Room schema with androidTest assets for migration tests.
    sourceSets {
        getByName("androidTest").assets.srcDir("$projectDir/schemas")
    }
}

// Room: export the versioned schema (PRD 10.2 — schema is versioned and exported).
ksp {
    arg("room.schemaLocation", "$projectDir/schemas".toString())
    arg("room.incremental", "true")
}

tasks.withType<KotlinCompile>().configureEach {
    kotlinOptions {
        jvmTarget = "17"
        // litertlm-android ships Kotlin-2.2 metadata (all versions, 2026-12);
        // our 1.9.22 compiler would reject it. The interop surface used by
        // LiteRtLmExtractor is plain classes/enums — no 2.2-only constructs —
        // so reading the newer metadata is safe here. Remove when the project
        // moves to Kotlin 2.x.
        freeCompilerArgs = freeCompilerArgs + "-Xskip-metadata-version-check"
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    implementation(libs.litertlm.android)
    ksp(libs.room.compiler)

    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.ext)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.rules)
}
