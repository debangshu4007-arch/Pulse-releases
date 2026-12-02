# Turning on cloud backup (Firebase)

Pulse v0.4 runs **local-first**: Room on the phone is the source of truth. Without a Firebase project the app builds and runs normally. The "Sign in with Google" option shows **Cloud setup pending** and you continue with a local profile. Once the steps below are done and the APK is rebuilt, Google sign-in works. A local user can then upgrade in **Settings → Account → Sign in with Google**, and everything already on the phone uploads.

What is stored in the cloud: `users/{uid}/docs/{KIND}_{id}` with fields `kind, id, updatedAt, deleted, json, sortKey`. KIND is EXERCISE (custom exercises only), FOLDER, ROUTINE, WORKOUT, or PROFILE. Sync is last-write-wins on `updatedAt`, and deletions are tombstones. Firestore's offline cache is on, so writes made offline upload later. The live (unfinished) workout is never uploaded.

## Signing certificate of this APK (keystore/debug.keystore, alias androiddebugkey)
```
SHA-1:   C5:E2:D1:11:BB:21:E4:F8:81:A9:3A:96:4D:E4:09:24:36:B3:C1:25
SHA-256: D6:A8:0B:9C:B5:D0:3B:D7:DC:28:46:0F:56:0F:65:BF:9E:EC:6E:19:DD:F5:72:89:6E:1C:68:E0:BE:51:2C:D5
```
To print them yourself: `keytool -list -v -keystore keystore/debug.keystore -alias androiddebugkey -storepass android`

## Steps (Firebase console, about 10 minutes)
1. Go to https://console.firebase.google.com → **Add project**, name it something like `pulse-deb`. Google Analytics is not needed, so turn it off. Click **Create project**.
2. On the project overview, click the **Android** icon (**Add app**):
   - Android package name: **`com.deb.pulse`** (must match exactly)
   - App nickname: Pulse
   - Debug signing certificate SHA-1: paste the **SHA-1** above
   - Click **Register app**.
3. **Download `google-services.json`** and put it at **`app/app/google-services.json`**, next to `app/build.gradle.kts`. Skip the "add SDK" steps; the build is already set up for it.
4. Add the SHA-256 too: **Project settings** (gear icon) → **Your apps** → Pulse → **Add fingerprint** → paste the **SHA-256** above → Save.
   Google sign-in through Credential Manager needs the SHA-1; adding the SHA-256 as well does no harm.
5. Turn on Google sign-in: **Build → Authentication → Get started → Sign-in method → Google → Enable**. Choose a project support email and **Save**.
   This creates the "Web client (auto created by Google Service)" OAuth client. Its id ends up in google-services.json as `default_web_client_id`, and Pulse reads it at runtime.
   **Important:** if you downloaded google-services.json *before* enabling Google sign-in, download it again (Project settings → Your apps → google-services.json). The old file has no web client id, and Pulse would still say "Cloud setup pending".
6. Create the database: **Build → Firestore Database → Create database** → pick a location (**asia-south1 (Mumbai)** is closest to Bengaluru) → start in **production mode** → Create.
7. Security rules: **Firestore → Rules**, replace everything with the contents of `firestore.rules` in this folder (shown below), then click **Publish**.
   ```
   rules_version = '2';
   service cloud.firestore {
     match /databases/{database}/documents {
       match /users/{uid}/{document=**} {
         allow read, write: if request.auth != null && request.auth.uid == uid;
       }
       match /{document=**} {
         allow read, write: if false;
       }
     }
   }
   ```
8. Rebuild: `cd app && ./gradlew :app:assembleDebug`. With the json present, Gradle applies the `com.google.gms.google-services` plugin automatically and sets `BuildConfig.CLOUD_CONFIGURED = true`. Install over the current APK (same key, so your data stays).
9. On the phone: Settings → Account → **Sign in with Google** (or pick it on first launch). Pick your Google account. The status line then shows "Synced · N up".

## Troubleshooting
- **"Cloud setup pending"** after rebuilding: google-services.json is missing, or it has no `default_web_client_id` (see step 5).
- **Sign-in fails with "Developer console is not set up correctly" / error 10**: the SHA-1 in Firebase doesn't match the APK. Use the SHA-1 above. Builds signed with any other key need their own fingerprint.
- **"No credentials available"**: the phone has no Google account, or Google Play services is outdated.
- **"Sync failed: PERMISSION_DENIED"**: the rules weren't published (step 7).
- Firestore's free Spark plan is more than enough for one person's workouts.
