# Turning on the Google Health cloud source (Google Health API v4)

Pulse v0.6 can read your Fitbit Air data straight from Google's cloud through the **Google Health API**
(`health.googleapis.com`, the successor of the Fitbit Web API). This is the fix for phones where the Google Health app
doesn't write sleep / heart rate / HRV / SpO2 into Health Connect. Health Connect stays as a source: in **Auto** mode
Pulse reads Health Connect first and fills every missing metric from the cloud.

No secret is embedded in the APK. Google identifies Pulse by its **package name + signing certificate SHA-1**, which you
register once as an *Android OAuth client* in a Google Cloud project that has the Google Health API enabled. Until that
project exists, **Connect Google Health** fails with `DEVELOPER_ERROR (10)`, and Data check says so.

## Two different Google accounts (read this first)
- **Cloud project owner**: any Google account can own the project, for example `you@example.com`.
- **Health account**: the Google account your Fitbit Air syncs to in the Google Health app. It can be a different
  account. In Pulse you pick it from the system account chooser. It has nothing to do with the Pulse / Firebase sign-in.
- While the project is in **Testing**, only listed test users can grant access. **The health account must be added as
  an OAuth test user**, even when it doesn't own the project. Add the owner too if you'd like to test with it.
- The health account must be **added on the phone** (Android Settings → Passwords & accounts → Add account → Google),
  otherwise it doesn't appear in Pulse's account chooser.
- The health account must already be **linked to Google Health**: sign in to the Google Health app with it (or migrate
  the old Fitbit login to it). Otherwise the API answers `400 FAILED_PRECONDITION / ACCOUNT_NOT_LINKED`.

## This APK's identity
```
Package name: com.deb.pulse
SHA-1:        C5:E2:D1:11:BB:21:E4:F8:81:A9:3A:96:4D:E4:09:24:36:B3:C1:25
SHA-256:      D6:A8:0B:9C:B5:D0:3B:D7:DC:28:46:0F:56:0F:65:BF:9E:EC:6E:19:DD:F5:72:89:6E:1C:68:E0:BE:51:2C:D5
```
Every Pulse build is signed with `keystore/debug.keystore` (alias `androiddebugkey`, password `android`). To print the
fingerprints yourself: `keytool -list -v -keystore keystore/debug.keystore -alias androiddebugkey -storepass android`

## Steps in Google Cloud Console (about 10 minutes)
Sign in to https://console.cloud.google.com with the account that should own the project.

1. **Create a project**: https://console.cloud.google.com/projectcreate. Project name `Pulse Health` (any name works) → **Create**.
   Make sure it is the selected project in the top bar for every step below.
2. **Enable the Google Health API**: https://console.cloud.google.com/apis/library/health.googleapis.com → **Enable**.
   (APIs & Services → Library → search "Google Health API".) Without this, every call returns
   `403 PERMISSION_DENIED … SERVICE_DISABLED` ("Google Health API has not been used in project … or it is disabled").
3. **Google Auth Platform → Branding** (the OAuth consent screen): https://console.cloud.google.com/auth/branding
   (or https://console.cloud.google.com/auth/overview → **Get started**).
   - App information: App name `Pulse`, User support email = your email → Next.
   - Audience: **External** → Next.
   - Contact information: your email → Next → agree to the policy → **Create**.
4. **Audience → Test users**: https://console.cloud.google.com/auth/audience
   - User type must be **External**.
   - Under **Test users** click **+ Add users**, enter the **health account** (the one the Fitbit Air syncs to) and,
     if you like, `you@example.com` → **Save**.
   - Optional: **Publish app** (Publishing status → In production). In **Testing**, Google expires the grant after
     **7 days**, so Pulse shows `TAP TO RECONNECT` about once a week. Publishing avoids that. Google Health scopes
     are *restricted*, so an unreviewed published app keeps showing the "Google hasn't verified this app" warning
     (tap **Advanced → Go to Pulse**) and is limited to a small number of users, which is fine for personal use.
     Staying in Testing also works; you'll just reconnect weekly.
5. **Data Access → scopes**: https://console.cloud.google.com/auth/scopes → **Add or remove scopes** → filter for
   "Google Health API" → tick these three read-only scopes → **Update** → **Save**:
   - `https://www.googleapis.com/auth/googlehealth.sleep.readonly`
   - `https://www.googleapis.com/auth/googlehealth.health_metrics_and_measurements.readonly`
   - `https://www.googleapis.com/auth/googlehealth.activity_and_fitness.readonly`
6. **Create the Android OAuth client**: https://console.cloud.google.com/auth/clients → **+ Create client**
   - Application type: **Android**
   - Name: `Pulse Android`
   - Package name: **`com.deb.pulse`**
   - SHA-1 certificate fingerprint: **`C5:E2:D1:11:BB:21:E4:F8:81:A9:3A:96:4D:E4:09:24:36:B3:C1:25`**
   - **Create**. There is no client secret and nothing to download. Pulse does not need a Web client or a JSON file.
7. Wait about 5 minutes. New clients and newly enabled APIs take a little while to propagate.

## Connect in Pulse
1. Settings → **Data source** → **Connect Google Health**.
2. Pick the **health account** in the account chooser (every Google account on the phone is listed).
3. Google shows the consent screen. Testing apps first show **"Google hasn't verified this app"** → **Continue**. Then
   allow all three permissions.
4. Pulse checks the link (`users.getIdentity`), saves the account, and backfills **30 days**. Settings shows the
   connected account and its status. Data check → **Google Health cloud** lists every data type with its HTTP code,
   record count, time taken, and the error body if one failed.
5. **Switch account** opens the chooser again. **Disconnect** revokes Pulse's access for that account and deletes the
   cached cloud data from the phone.

Data source modes: **Auto** (Health Connect first, cloud for anything missing; the default), **Health Connect** (cloud
ignored), **Google Health** (cloud only; Today works even without Health Connect permissions).

## What Pulse reads (all read-only)
| Data type (`v4/users/me/dataTypes/…`) | Method | Used for |
|---|---|---|
| `sleep` | list (filter `sleep.interval.end_time`) | sleep sessions + stages (hypnogram, Sleep score) |
| `daily-resting-heart-rate` | list (filter `daily_resting_heart_rate.date`) | resting HR (Recovery) |
| `daily-heart-rate-variability` | list | nightly RMSSD (Recovery) |
| `daily-oxygen-saturation` | list | SpO2 tile and page |
| `daily-respiratory-rate` | list | breathing rate (Recovery) |
| `steps` | dailyRollUp (1-day windows) + rollUp (hourly, today) | steps tile, hourly bars |
| `total-calories` | dailyRollUp (≤ 14 days per call) | energy |
| `heart-rate` | dailyRollUp (avg/min/max) + rollUp `60s` (1-minute avg/max) | max HR, zones, **strain** |
| `exercise` | list (filter `exercise.interval.civil_start_time`) | strain by activity |
| `users/me/identity` | get | checks the account is linked |

Results are cached in Room (`cloud.db`, one row per day). The first sync backfills 30 days. Later syncs re-read the
last 3 days plus any day that didn't finish. Pulse re-authorizes silently on every sync (Google Identity Services
`AuthorizationClient`). If a token is rejected (401), Pulse drops it and retries once.

## Troubleshooting (what Data check shows)
| You see | Meaning | Fix |
|---|---|---|
| `AUTH FAILED · DEVELOPER_ERROR (10)` | No Android OAuth client matches `com.deb.pulse` + this SHA-1 in a project with the API enabled | Step 6 (check the SHA-1 and package for typos), wait 5 min |
| `Access blocked / app has not completed verification` on the consent screen | The account isn't a test user | Step 4: add the health account under Test users |
| `HTTP 403 … SERVICE_DISABLED` | Google Health API not enabled in that project | Step 2 |
| `HTTP 403 … MISSING_OAUTH_SCOPE` | A scope was unticked on the consent screen, or isn't on Data Access | Step 5, then Settings → Data source → Switch account (same account) and allow all |
| `HTTP 400 … ACCOUNT_NOT_LINKED` / `NOT LINKED` | The Google account has no Google Health profile | Sign in to the Google Health app with that account, or tap **Link Google Health** |
| `HTTP 403 … Could not mint UberMint` | The account is still a legacy Fitbit login | Migrate the Fitbit account to Google in the Google Health app |
| `TAP TO RECONNECT` | Google wants consent again (Testing mode expires grants after 7 days) | Settings → Data source → Reconnect, or publish the app (step 4) |
| `HTTP 429` | Rate limit (300 requests/min per user) | Wait a minute; Pulse retries on the next refresh |

Sources: developers.google.com/health (Set up Google Cloud and OAuth, Data types, Filters, Aggregate data, Scopes,
Troubleshooting) and the v4 discovery document `https://health.googleapis.com/$discovery/rest?version=v4`.
