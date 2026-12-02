plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

// Cloud backup is optional: the Google-services plugin (which turns google-services.json into Firebase resources)
// is applied only when the file is present. Without it the app builds and runs local-only ("Cloud setup pending").
val hasGoogleServices = file("google-services.json").exists()
if (hasGoogleServices) apply(plugin = "com.google.gms.google-services")

android {
    namespace = "com.deb.pulse"
    compileSdk = 36
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "com.deb.pulse"
        minSdk = 28
        targetSdk = 36
        versionCode = 34
        versionName = "1.0.6"
        buildConfigField("boolean", "CLOUD_CONFIGURED", hasGoogleServices.toString())
        // v1.3.3: private developer tools (Settings → Developer → Replay onboarding). Only with -Ppulse.devtools; public
        // builds get a constant false, so R8 drops the rows and their code.
        buildConfigField("boolean", "DEVTOOLS", providers.gradleProperty("pulse.devtools").isPresent.toString())
        // v0.8: 64-bit only (was for Filament; kept so the install stays arm64-only like 0.8.x). Packaging only.
        ndk { abiFilters += "arm64-v8a" }
    }

    signingConfigs {
        getByName("debug") {
            // keystore/debug.keystore (kept locally, not in git) gives every rebuild the same signature so APK updates
            // install over the old one. On a fresh clone without it, AGP's default ~/.android/debug.keystore is used.
            val pulseKeystore = rootProject.file("keystore/debug.keystore")
            if (pulseKeystore.exists()) storeFile = pulseKeystore
        }
    }

    buildTypes {
        debug { isMinifyEnabled = false }
        release {
            // 1.3.1: R8 shrinks + obfuscates the public APK (harder to decompile, smaller). Debug stays unminified.
            // Keep rules: proguard-rules.pro. mapping.txt (build/outputs/mapping/release/) is kept privately, never shipped.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlin { jvmToolchain(17) }
    ksp { arg("room.schemaLocation", "$projectDir/schemas") }
    buildFeatures { compose = true; buildConfig = true }
    testOptions {
        unitTests.isReturnDefaultValues = true; unitTests.isIncludeAndroidResources = true
        unitTests.all { t ->
            t.maxHeapSize = "2g"
            // Screen renders (design/screens-v0.7) need Robolectric native graphics, which ships no linux-arm64
            // library. On the arm64 build sandbox they run in an x86-64 JVM under qemu: -Ppulse.x64java=<java>.
            // Without -Ppulse.render the render class is skipped, so a normal test run is unaffected.
            providers.gradleProperty("pulse.x64java").orNull?.let { t.executable = it }
            if (providers.gradleProperty("pulse.render").isPresent) {
                t.systemProperty("pulse.render", "1")
                t.systemProperty("pulse.renderDir", rootProject.file(providers.gradleProperty("pulse.renderOut").orNull ?: "design/screens-v0.7").absolutePath)
                if (providers.gradleProperty("pulse.noShader").isPresent) t.systemProperty("pulse.noShader", "1")
                if (providers.gradleProperty("pulse.renderSplit").isPresent) t.systemProperty("pulse.renderSplit", "1")
            }
        }
    }
    lint { abortOnError = false; checkReleaseBuilds = false }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.10.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    // Pulse Live: video / switch-camera / mic / end icons (R8 keeps only the ones used).
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.compose.ui:ui-tooling-preview")

    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.webkit:webkit:1.14.0")
    // v0.8.3: the live 3D body is a three.js WebView (assets/body/web); SceneView / Filament (v0.8.0–0.8.2) removed.
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    implementation("androidx.health.connect:connect-client:1.1.0")
    implementation("androidx.work:work-runtime-ktx:2.10.5")
    implementation("androidx.datastore:datastore-preferences:1.1.7")
    // v1.0 theme engine: custom-from-image palette extraction (MMCQ swatches), ui/theme/ImagePalette.kt.
    implementation("androidx.palette:palette-ktx:1.0.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    // Pulse Live Phase 1: WebSocket transport for the Gemini Live API (BYOK, client-to-server, no backend).
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // Pulse Live Phase 3: CameraX preview + 1 FPS JPEG frames for the Live session.
    implementation("androidx.camera:camera-core:1.5.0")
    implementation("androidx.camera:camera-camera2:1.5.0")
    implementation("androidx.camera:camera-lifecycle:1.5.0")
    implementation("androidx.camera:camera-view:1.5.0")

    implementation("androidx.room:room-runtime:2.8.3")
    implementation("androidx.room:room-ktx:2.8.3")
    ksp("androidx.room:room-compiler:2.8.3")

    // Cloud (optional at runtime): Firebase Auth (Google via Credential Manager) + Firestore with offline persistence.
    implementation(platform("com.google.firebase:firebase-bom:34.6.0"))
    implementation("com.google.firebase:firebase-auth")
    implementation("com.google.firebase:firebase-firestore")
    implementation("androidx.credentials:credentials:1.5.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.5.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.10.2")
    // v0.6: Google Health API (cloud) access tokens via Google Identity Services AuthorizationClient.
    implementation("com.google.android.gms:play-services-auth:21.4.0")
    // v0.9 today-dash: drag-to-reorder in the Today edit list (ReorderableColumn + ReorderableItem).
    implementation("sh.calvin.reorderable:reorderable:3.1.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    // Compose screen smoke tests on the JVM (Robolectric); not packaged into the APK.
    testImplementation("org.robolectric:robolectric:4.16")
    testImplementation(composeBom)
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("androidx.compose.ui:ui-test-manifest")
    testImplementation("androidx.test:core:1.6.1")
    // v0.8.2 store tests: Room on the bundled SQLite driver (ships linux-arm64 and x64 natives, unlike Robolectric's SQLite).
    testImplementation("androidx.sqlite:sqlite-bundled-jvm:2.6.1")
}
