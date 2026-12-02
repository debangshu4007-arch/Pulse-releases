plugins {
    id("com.android.application") version "8.13.2" apply false
    id("org.jetbrains.kotlin.android") version "2.2.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.21" apply false
    id("com.google.devtools.ksp") version "2.3.2" apply false
    // Applied by :app only when app/google-services.json exists (see SETUP-CLOUD.md).
    id("com.google.gms.google-services") version "4.4.4" apply false
}
