import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

// Short git commit id baked into the APK (user 2026-12-09: the Parameters
// page shows "AVTT B <commit>" / "AVTT D <commit>" — B = baked model,
// D = download variant). Falls back to "unknown" outside a git checkout.
val gitCommitShort = try {
    providers.exec { commandLine("git", "rev-parse", "--short", "HEAD") }
        .standardOutput.asText.get().trim()
} catch (e: Exception) {
    "unknown"
}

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
        // "AVTT complet" build (Qwen3 baked into assets/models/) vs the normal
        // slim APK that downloads the model on first launch.
        val avttFull = providers.environmentVariable("AVTT_BAKED_MODEL").isPresent
        versionName = if (avttFull) "0.1-phase0-full" else "0.1-phase0"
        buildConfigField("String", "BUILD_VARIANT", "\"" + (if (avttFull) "B" else "D") + "\"")
        buildConfigField("String", "GIT_COMMIT", "\"$gitCommitShort\"")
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
        // AGP 8 does not generate BuildConfig by default; we need it for the
        // version stamp (BUILD_VARIANT + GIT_COMMIT, user 2026-12-09).
        buildConfig = true
    }

    composeOptions {
        kotlinCompilerExtensionVersion = libs.versions.composeCompiler.get()
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    androidResources {
        // The baked .litertlm (1.7 Go, quantized weights) — deflate buys
        // nothing on it and slows the "AVTT complet" build.
        noCompress += "litertlm"
    }

    // Ship the exported Room schema with androidTest assets for migration tests.
    sourceSets {
        getByName("androidTest").assets.srcDir("$projectDir/schemas")
    }

    // "AVTT complet" build (user 2026-12-08): set AVTT_BAKED_MODEL=1 and the
    // Qwen3 bundle staged in app/baked/models/ is packed into the APK; the app
    // installs it silently on first launch — no download. The slim build has
    // no baked assets and asks the user to download the model instead.
    if (providers.environmentVariable("AVTT_BAKED_MODEL").isPresent) {
        sourceSets.getByName("main").assets.srcDir("$projectDir/baked")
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
    // Host-side Room/SQLite tests (purger query regression, 2027-01-01).
    testImplementation(libs.robolectric)
    androidTestImplementation(libs.androidx.test.ext)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.rules)
}
