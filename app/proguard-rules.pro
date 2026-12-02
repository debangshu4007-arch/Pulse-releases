# Pulse release rules (R8 on since 1.3.1: isMinifyEnabled + isShrinkResources in app/build.gradle.kts).
# Libraries (Compose, Room, WorkManager, Health Connect, Firebase, Play services, coroutines, DataStore) ship their
# own consumer rules; manifest components (activities, services, receivers, provider) are kept by AAPT's rules.
# What's below covers the places where Pulse itself depends on a class or member *name* at runtime.

# Readable crash stack traces: keep line numbers, hide the original file names. Retrace with the private
# mapping file (dist/Pulse-v<version>-mapping.txt, never shipped).
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# 3D body WebView bridge: the page calls window.PulseBridge.post(...) by name.
-keepattributes JavascriptInterface
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# WorkManager stores each enqueued job's worker CLASS NAME in its database and instantiates it by reflection.
# Jobs enqueued by 1.3.0 and earlier (unminified) name e.g. com.deb.pulse.alerts.AlertWorker, so worker names
# must stay stable across builds or existing periodic work would fail after the update.
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# Room finds the generated <Db>_Impl by name; Room's own rules cover this, kept here explicitly as well.
-keep class * extends androidx.room.RoomDatabase { <init>(); }
-keep class **_Impl { <init>(); }

# Persisted enums are read back with valueOf(name) (Stores, Codec, CloudDay, MedStats, sync...). Enum constant
# names are string literals and survive renaming; keep values()/valueOf() so valueOf keeps working.
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Credential Manager (Google sign-in) finds its Play-services provider reflectively (androidx.credentials docs).
-if class androidx.credentials.CredentialManager
-keep class androidx.credentials.playservices.** { *; }
-keep class com.google.android.libraries.identity.googleid.** { *; }

# android.os.SystemProperties is read via reflection in HealthConnectRepository (framework class, not renamed);
# nothing to keep on our side.

-dontwarn org.slf4j.**
