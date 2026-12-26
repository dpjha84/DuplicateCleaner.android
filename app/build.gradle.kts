plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Firebase (Analytics + Crashlytics) is configured by app/google-services.json, which is NOT in the
// repo (CI writes it from the GOOGLE_SERVICES_JSON secret). Without it the app builds and runs normally,
// with telemetry switched off.
if (file("google-services.json").exists()) {
    apply(plugin = "com.google.gms.google-services")
    apply(plugin = "com.google.firebase.crashlytics")
}

android {
    namespace = "com.dpjha.cloneout"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.dpjha.cloneout"
        minSdk = 26
        targetSdk = 36
        // Play Store needs a higher versionCode for every upload; CI uses the run number.
        versionCode = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionName = "1.6.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // AdMob IDs. Release builds read real IDs from the environment (GitHub secrets);
        // without them, Google's public TEST IDs are used so you never ship or click real ads by accident.
        // Public URL of the privacy policy, shown in Settings (leave empty to hide the row).
        buildConfigField("String", "PRIVACY_URL", "\"${System.getenv("PRIVACY_URL") ?: ""}\"")

        manifestPlaceholders["admobAppId"] =
            System.getenv("ADMOB_APP_ID")?.trim()?.takeIf { it.isNotEmpty() } ?: "ca-app-pub-3940256099942544~3347511713"
        buildConfigField(
            "String", "ADMOB_BANNER_ID",
            "\"${System.getenv("ADMOB_BANNER_ID")?.trim()?.takeIf { it.isNotEmpty() } ?: "ca-app-pub-3940256099942544/6300978111"}\""
        )
        buildConfigField(
            "String", "ADMOB_REWARDED_ID",
            "\"${System.getenv("ADMOB_REWARDED_ID")?.trim()?.takeIf { it.isNotEmpty() } ?: "ca-app-pub-3940256099942544/5224354917"}\""
        )
    }

    // Release signing comes from environment variables set by the GitHub workflow.
    // Without them, the release build is left unsigned.
    val keystorePath = System.getenv("KEYSTORE_PATH")
    signingConfigs {
        if (!keystorePath.isNullOrEmpty()) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        // Google Drive cleanup. Release builds include it only with DRIVE_ENABLED=true (a repository variable), so a
        // store build can't offer it before Google's sign-in is set up and verified (docs/GOOGLE_DRIVE_SETUP.md).
        val drive = System.getenv("DRIVE_ENABLED")?.trim()?.lowercase()
        debug {
            buildConfigField("boolean", "DRIVE_ENABLED", "${drive != "false"}")
            // Debug builds always use Google's test ads.
            manifestPlaceholders["admobAppId"] = "ca-app-pub-3940256099942544~3347511713"
            buildConfigField("String", "ADMOB_BANNER_ID", "\"ca-app-pub-3940256099942544/6300978111\"")
            buildConfigField("String", "ADMOB_REWARDED_ID", "\"ca-app-pub-3940256099942544/5224354917\"")
        }
        release {
            buildConfigField("boolean", "DRIVE_ENABLED", "${drive == "true"}")
            signingConfig = signingConfigs.findByName("release")
            // Code shrinking (R8) is off until a release build has been checked on a device;
            // it is the usual cause of crashes that only happen in release builds.
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
        // Safety net: Firebase pulls in libraries compiled with newer Kotlin; read their metadata anyway.
        freeCompilerArgs += "-Xskip-metadata-version-check"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.06.00")
    implementation(composeBom)
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.activity:activity-compose:1.9.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.4")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("io.coil-kt:coil-compose:2.6.0")
    implementation("io.coil-kt:coil-video:2.6.0")
    implementation("com.android.billingclient:billing:8.0.0")
    implementation("com.google.android.gms:play-services-ads:23.3.0")
    implementation("com.google.android.ump:user-messaging-platform:3.0.0")
    // Google account access for Drive, and the requests to it (OkHttp is what Coil already uses).
    implementation("com.google.android.gms:play-services-auth:21.4.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // Weekly "new duplicates" check in the background.
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    // Google Play in-app rating card.
    implementation("com.google.android.play:review:2.0.2")
    // Firebase: plain (non-ktx) artifacts, versions managed by the BoM. Kept on an older BoM that
    // works with this project's Kotlin 1.9.24.
    implementation(platform("com.google.firebase:firebase-bom:33.7.0"))
    implementation("com.google.firebase:firebase-analytics")
    implementation("com.google.firebase:firebase-crashlytics")
    debugImplementation("androidx.compose.ui:ui-tooling")

    // Plain JVM tests (app/src/test): ./gradlew testDebugUnitTest
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")

    // On-device UI tests (run in CI on an emulator by .github/workflows/ui-test.yml).
    androidTestImplementation(composeBom)
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
