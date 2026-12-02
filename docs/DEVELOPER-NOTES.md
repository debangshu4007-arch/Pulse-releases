# Pulse: personal Recovery / Strain / Sleep for the Fitbit Air, plus a Hevy-style gym logger

A sideloaded, single-user Android app (not for the Play Store). It reads your Fitbit Air data from **Health Connect** on the phone and, since v0.6, from the **Google Health API** (Google's cloud, for phones where Google Health doesn't write to Health Connect). It shows three Whoop-style scores: **Recovery 0–100 %**, **Strain 0–21** and **Sleep 0–100 %**. Since v0.4 it is also a full **workout logger** (routines, live workouts with a rest timer, history, PRs, charts) that writes finished workouts back to Health Connect. Since v0.5 the UI is black with atmospheric animated gradient heroes, frosted glass cards, gradient pills, a liquid glass dock, micro-animations and looping stick-figure animations for every exercise (references in `design/refs-v05/`, renders in `design/screens-v0.5/`). Since v0.6 every Today card opens its own page (renders in `design/screens-v0.6/`). Since v0.7 there is an optional **AI coach** (your own OpenCode Console key), the **Ask Pulse** chat, an X-ray **Body scan** of your training load and a **Pulse Age** estimate (renders in `design/screens-v0.7/`).

**Privacy:** local-first. Everything lives in Room / DataStore on the phone. With a **local profile** and no Google Health connection, nothing leaves the phone. The INTERNET permission is used only by the optional **Google sign-in + cloud backup** (Firebase, `SETUP-CLOUD.md`) and, since v0.6, the optional **read-only Google Health API** connection (`SETUP-GOOGLE-HEALTH.md`). Both are used only after you connect them. The optional **AI coach** (v0.7, `AI-COACH.md`) sends only a compact numeric daily summary to OpenCode Console, and only after you paste a key.

APK: `dist/Pulse-v0.7.0.apk` (v0.7.0, versionCode 8; installs over v0.6.1 and older) (debug-signed, cert SHA-256 `d6a80b9c…512cd5`, minSdk 28 / Android 9, target/compile SDK 36).

## 1. Install (sideload)
1. Copy `Pulse-v0.7.0.apk` to the phone (USB, Drive, Telegram…).
2. Open it. Android will ask you to allow "Install unknown apps" for the app you opened it from. Allow it, then tap **Install**.
   - Using adb instead: `adb install -r Pulse-debug.apk`
3. Play Protect may warn you about an unknown developer. Tap **More details → Install anyway**.
4. The APK is always signed with the same debug key (`keystore/debug.keystore`), so future builds install over this one without losing data.

## v0.6: Google Health cloud (when Health Connect stays empty)
On some phones (Deb's Xiaomi, Android 14, HyperOS) the Google Health app writes only steps, or nothing, to Health Connect. Pulse can then read the Fitbit data from the **Google Health API** instead:
1. Once: create the Cloud project, enable the API, add your health account as a test user, and register the Android OAuth client. The exact steps are in **`SETUP-GOOGLE-HEALTH.md`** (about 10 minutes, no secret goes into the app).
2. In Pulse: **Settings → Data source → Connect Google Health**, pick the Google account your Fitbit Air syncs to (any account on the phone; it doesn't have to be the one you sign in to Pulse with), and allow access. Pulse backfills 30 days.
3. **Data source**: **Auto** (picks the better source for each metric: the band's cloud data for sleep and heart metrics, the larger daily total for steps and calories; the default), **Health Connect** only, or **Google Health** only. Settings shows the connected account with **Switch account** and **Disconnect**.
4. **Data check → Google Health cloud** lists every data type with its HTTP code, record count, timing and the exact error body (for example `403 SERVICE_DISABLED` = API not enabled, `400 ACCOUNT_NOT_LINKED`, `401`).

## v0.7: AI coach, Ask Pulse, Body scan, Pulse Age
- **AI coach** (optional): Settings → **AI coach** → paste an OpenCode Console key → **Test key**. How to get a key, the models (GLM 5.3 Flash default, DeepSeek V4.1 Flash, custom id), what is sent and what it costs (≈ $0.09 a month on the default model) are in **`AI-COACH.md`**. Without a key you get the same Coach card with rule-based text.
- **Coach card** at the top of Today and **"What this means"** on every metric page; **Ask Pulse** (the card's button, or **Ask about this** on any page) is a chat that answers from your last 30 days.
- **Body scan** (middle of Today): where your training load sits, per muscle, from your Pulse workouts (and watch sessions at lower confidence), plus brain / heart / lungs from sleep and heart data. Tap to flip front/back, tap a muscle for its 30-day chart, top exercises and a tip.
- **Pulse Age** (below Body scan): an estimate of how old your habits look, from 90-day averages; it says "Calibrating x/21 days" until it has 21 days. An estimate, not medical advice (`ALGORITHMS.md`).

## 2. Make Google Health share to Health Connect
The Fitbit Air syncs only to the **Google Health** app. Pulse reads what Google Health **writes** to Health Connect.
1. Open **Google Health** → **Connections** (top left) → **Partner apps** → **Sync your favorite health apps** → **Set up** → Accept.
2. On the fitness & wellness sheet, allow Google Health to **write**: Sleep, Heart rate, Resting heart rate, Heart rate variability, Respiratory rate, Steps, Exercise, Total calories burned. Also allow history/background access when it asks.
3. To check it worked: Google Health → Connections → Partner apps → **Manage Health Connect** should say "Synced …". Tap Sync (top right) to force it.
   Health Connect → App permissions → Health → **See app data** shows what is actually being written.
4. The Google Health app's package is `com.fitbit.FitbitMobile` (it is the renamed Fitbit app). Google Fit (`com.google.android.apps.fitness`) is a different app.

## If tiles are empty: Data check
Pulse checks itself on every refresh. Tap the orange banner, any empty tile, or **Settings → Data check** to see, per data type: OK / EMPTY / TIMEOUT / NO PERMISSION / QUOTA / ERROR, record count, newest record, which app wrote it, and how long the read took. It also shows the Health Connect version (built into Android 14+, or the Health Connect app on 13 and lower), Google Health's version, and every permission. **Copy report** puts all of it on the clipboard as text.
- **"Fitbit data isn't reaching Health Connect"**: Health Connect works, but Google Health isn't writing to it. Follow the steps on the card (section 2 above), then Health Connect → App permissions → Health → Allow all.
- **"Health Connect isn't answering"**: every read timed out (8 s, tried twice). On Xiaomi/HyperOS: Settings → Apps → Pulse → Autostart ON, Battery saver "No restrictions" (on Android 13 and lower also for the Health Connect app), then pull to refresh.
- **"Pulse can't read …"**: a permission is missing; open Health Connect → App permissions → Pulse → Allow all.

## 3. Grant Pulse permissions
1. Open Pulse and tap **Connect Health Connect**. The system sheet opens. Tap **Allow all**, including *Access past data* and *Access data in the background* if offered.
2. If Health Connect is missing (Android 13 or lower), the **Install Health Connect** button opens its Play Store page. On Android 14+ it is built into Settings.
3. You can change permissions later: Settings → Security & privacy → Privacy → Health Connect → App permissions → **Pulse**, or use **Open Health Connect** in Pulse's settings.
4. To try the UI without data, tap **Preview with demo data** (the screen is marked DEMO DATA; turn it off in Settings).

## First launch (v0.4): choose an account
- **Local profile**: name, age, sex and bodyweight (kg). Data stays on the phone.
- **Sign in with Google**: cloud backup and sync through your own Firebase project. Until that project exists (see `SETUP-CLOUD.md`), this option shows **Cloud setup pending** and continues with a local profile. You can upgrade later in Settings → Account; local data uploads on the first sync.
- Updating from v0.3 keeps all score data. You only pick an account once; age and sex are pre-filled.

## Navigation
Floating glass dock: **Today** (the v0.3 dashboard under a recovery hero; the Health Connect onboarding appears here if permission is missing) · **Train** · **History** · **Settings**. The active tab sits on a gradient blob that slides between tabs. A pulsing lime dot on Train means a workout is in progress.

## v0.5 look and motion
- Each screen opens on a slowly moving gradient in its own colours: recovery green / amber / red, strain orange, sleep indigo, train lime, history blue, settings graphite. Android 13+ draws it with an AGSL shader; Android 9–12 uses animated gradient layers.
- Cards are frosted glass with a coloured inner glow. Big values are thin numerals that count up. Primary buttons are gradient pills with a moving sheen. Progress bars are striped and carry their label inside.
- Small animations mark state changes: a spinner and sync bars while refreshing, bouncing dots / ball in empty states, a pendulum on the rest timer, an hourglass for an unfinished workout, a check that draws itself with a dot burst when you tick a set, and confetti sparks for PRs.
- **Exercise animations**: every exercise (all 168 bundled ones, plus custom ones by keyword / muscle) has a looping lime scanline stick figure with its equipment. They are small in the library and on routine cards, and large on the exercise page and on each exercise card in a live workout.
- Everything follows Pulse's **Animations** switch (off = still frames, no springs) and the **Haptics** switch.

## Training (v0.4)
- **Exercise library**: 168 bundled exercises (`app/src/main/assets/exercises.json`: name, primary and secondary muscles, equipment, type). Types are weight × reps, bodyweight reps (optional +kg), assisted (−kg), duration, and distance + time. Search, plus muscle and equipment filter chips. **+ Custom** adds your own; tap the CUSTOM badge to delete one.
- **Routines**: Train → **+ Routine**. Name, folder, notes, and exercises, which you can reorder (⋮ → Move up/down), replace, remove, or link into a **superset** (⋮ → Superset with next; a coloured bar marks the group). Each exercise has a note, a **rest time** (±15 s) and planned sets: tap the set number to cycle **W** warm-up → **1** normal → **D** drop → **F** failure; set target kg and reps (or seconds, or km and minutes). Empty targets use last session's values. Folders: **+ Folder**, or ⋮ on a folder (rename, delete, add routine). ⋮ on a routine: duplicate, move, move to folder, delete.
- **Live workout**: **Start routine** or **Start empty workout**. Each set row shows SET · **PREVIOUS** (same set position last time; tap it to copy) · KG · REPS · (RPE) · ✓. The grey placeholders are last time's values. **Tap a KG / REPS cell** (or TIME / KM / MIN) to open the **liquid ruler**. Drag or fling it and it snaps to 1.25 kg / 1 rep / 5 s / 0.1 km steps with a haptic tick. Tap the big number to type the value instead; the ± pills nudge it, and "Last …" copies last session. **Tick ✓** to complete a set: haptic, the row turns green, and an empty set takes the PREVIOUS values. Ticking starts the **rest timer** for that exercise; inside a superset it starts only after the last exercise of the round. The rest bar has −15, +15 and Skip. A **foreground service** keeps an ongoing notification (elapsed time, or the rest countdown with +30 s / Skip) and vibrates and notifies when rest is over, even with the screen off. The vibration follows Pulse's own Haptics switch. Mid-workout: add, swap, remove or reorder exercises, supersets, per-exercise rest, notes, a workout note, set type (tap the set number; Delete set is there too), an optional **RPE** column, and a plate calculator for barbell lifts. The workout is saved after every change. **Leaving the app** (home button, screen off) keeps the clock and notification running; tap the notification to return. **Discard** stops the clock, the rest timer, the service and the notification at once and deletes the draft. **Swiping Pulse away from recents, or the phone killing it,** stops the service and removes the notification. The unfinished workout stays saved, and the next launch asks **Resume workout / Discard** (Train also shows it as "Unfinished workout"). Resuming continues the clock from the original start time.
- **Finish**: unticked sets are dropped. The summary shows duration, volume (kg), sets, **PRs** with badges, and **workout strain** (see below). **Save as routine** turns the workout into a routine.
- **History**: list (by month, PR count, volume, strain) or **calendar** (dots on workout days; tap a day). Workout detail shows every set with per-set PR badges, and lets you rename, delete, save as routine, or retry heart rate / Health Connect. **Exercise stats** lists each exercise; its page has charts for **best-set e1RM (Epley)**, **session volume** and **max weight** (last 20 sessions, drag to scrub), records (heaviest, best 1RM, best set volume, best session volume, rep records per weight) and full history.
- **PR rules**: completed non-warm-up sets only, compared against workouts that started earlier. An exercise needs one earlier session before it can earn PRs. A rep PR means more reps than ever at that weight or heavier. e1RM = kg × (1 + reps / 30), and a single rep counts as the weight itself. Volume = kg × reps; assisted sets add no volume, and bodyweight sets count only added kg.
- **Health Connect**: on the first finish Pulse asks for **write exercise** permission (or Settings → Training → Allow writing workouts). Each finished workout is written as a strength-training `ExerciseSessionRecord` with clientRecordId `pulse-<id>`, so rewriting updates it instead of duplicating. Pulse's own sessions don't count as a data source in Data check, and overlapping exercise sessions (Pulse + Google Health auto-detect) count once in daily exercise minutes.
- **Workout strain**: Fitbit heart rate (read from Health Connect) in the workout window is turned into TRIMP and mapped to 0–21 with the same curve as daily strain. It needs ≥ 5 min of HR. The Fitbit syncs in batches, so HR often arrives later. Tap **Retry**; Pulse also retries automatically for workouts from the last 48 h whenever it opens.
- **Backup**: Settings → Backup → **Export JSON** / **Import JSON** saves or loads a `pulse-backup` file with everything: workouts, routines, folders, custom exercises, profile. Import merges, and newer entries win.

## Using it (scores)
- **Today**: the recovery hero, then tiles for Recovery drivers, Strain (dotted arc), Sleep stages (4 donuts), Heart rate zones (neon rings), HRV (range bar vs your baseline), Resting HR (segmented meter), SpO2 and Breathing (glowing waveforms), Sleep debt (capsules), Bed & wake (sunset tile) and Steps (dot matrix). Labels never wrap: a short chip (`NO DATA`, `TIMED OUT`…) shows the state, and the reason sits under the tile.
- **Tap any card** (v0.6) and it expands into its own page (container transform; Back shrinks it again): a big value with a **vs your baseline** card (your ±1 sd band and today's marker), a **7D / 30D / 90D** trend (drag to scrub, baseline dashed), the **day breakdown** (sleep hypnogram, heart rate through the day on zone bands, strain by activity, the last 7 nights vs your band, asleep vs need, bed→wake windows, hourly steps), **contributing factors**, **how it's computed**, and an empty state with a Data check button.
- **Pull down** to refresh. A WorkManager job also refreshes once a day at about 09:30. That needs the background-read permission; without it, the app refreshes whenever you open it, if the data is more than 30 minutes old.
- **Settings**: Account (profile, Google sign-in / sync / sign out), Training (Health Connect write, RPE column), Backup, then age (sets max HR = 208 − 0.7 × age, default 28), sex (TRIMP weighting), sleep-need override, **Animations** (default on; plays even when Android's animation scale is 0, which HyperOS often sets), **Haptics** (with a Test button), demo mode, Data check, and a "which data is arriving" list.
- Recovery shows **CALIBRATING n/4** until it has 4 days of baseline.

## Real vs estimated
| Metric | Status | Notes |
|---|---|---|
| Heart rate | **Real** (Health Connect `HeartRateRecord`: raw samples for today and yesterday, one call per day, used for strain; daily avg/min/max aggregates for history; older days get raw samples backfilled 5 per refresh) | written by Google Health |
| Resting heart rate | **Real** when Google Health writes `RestingHeartRateRecord`; otherwise **estimated** (lowest 5-minute rolling mean of per-minute minimum HR during the main sleep, marked `BPM*`) | |
| HRV (RMSSD) | **Real** if Google Health writes it (listed as writable in Google's help). Some users report gaps. | If missing, Recovery falls back to **RHR + sleep + breathing** and says so |
| Sleep session + stages | **Real** | without stages, asleep = whole session (estimate) |
| Respiratory rate | **Real** if written | optional input to Recovery |
| Steps, exercise sessions, total calories | **Real** (Health Connect aggregates) | |
| SpO2 | **Real via the Google Health cloud** (`daily-oxygen-saturation`). Google Health does not write SpO2 to Health Connect, so without the cloud source the tile shows NO DATA. | |
| Active calories | Usually **not available** (Google Health writes *total* calories, not active). The app shows total kcal instead. | |
| **Recovery, Strain, Sleep scores** | **Estimated**: transparent approximations (see `ALGORITHMS.md`), not Whoop's algorithms | |
| Max HR | **Estimated** from age (Tanaka formula) | |
| Sleep need, sleep debt, HR zones, TRIMP | **Derived** from the real data above | |

Sources: Google Health Help, "How do I use Health Connect with the Google Health app?" (https://support.google.com/googlehealth/answer/14506680). Google Health community thread on SpO2 not being written (https://support.google.com/googlehealth/thread/456198095).

## Building from source
```
cd app
export JAVA_HOME=<JDK 17>; export ANDROID_HOME=<Android SDK with platforms;android-36 + build-tools;36.0.0>
./gradlew :app:testDebugUnitTest :app:assembleDebug
```
On a normal x86-64 PC or Android Studio, **delete the `android.aapt2FromMavenOverride` line in `gradle.properties`**. It points to an arm64 aapt2 that was only needed in the build sandbox.

Stack (v0.6 adds Google Identity Services `play-services-auth` 21.4.0 for Google Health API tokens): Kotlin 2.2.21, AGP 8.13.2, Gradle 8.14.3, Compose BOM 2025.10.01 (Material 3), Health Connect client 1.1.0, WorkManager 2.10.5, DataStore 1.1.7 (score cache as JSON), Room 2.8.3 (KSP 2.3.2), Firebase BOM 34.6.0 (Auth + Firestore), Credential Manager 1.5.0 + googleid 1.1.1. Charts and gauges are plain Compose Canvas.

Cloud is optional at build time: `app/build.gradle.kts` applies `com.google.gms.google-services` only when `app/google-services.json` exists, and sets `BuildConfig.CLOUD_CONFIGURED` accordingly. Tests: `./gradlew :app:testDebugUnitTest` runs the JVM tests (v0.7: 274 tests: 190 that must pass, plus 84 design renders skipped without `-Ppulse.render`; v0.6: 197 tests: 143 unit/smoke tests that must pass, including 20 Google Health API tests on recorded fixtures in `src/test/resources/gh/`, plus 54 design renders that are reported as skipped unless `-Ppulse.render` is given), including Robolectric smoke renders of every training screen (the sandbox needs `app/src/test/resources/robolectric.properties` with legacy SQLite/graphics and Conscrypt off; harmless elsewhere).

### Design renders (critic loop)
`./gradlew :app:testDebugUnitTest --tests 'com.deb.pulse.render.*' -Ppulse.render` renders every main screen (several animation frames) and the exercise-figure contact sheets to `design/screens-v0.7/` (older renders stay in `design/screens-v0.5/` and `-v0.6/`). `V07Render` (v0.7) adds Today with the Coach card, Body scan and Pulse Age, detail pages with "What this means", the Strain card → page transform frames, History and Exercise stats (empty and typical), Settings → Account and AI coach, Ask Pulse, Body scan (empty / typical / heavy legs, front and back, region sheet) and Pulse Age (settled and calibrating). `V06Render` adds Today with the real empty state and with demo data, all 12 detail pages, the card → page transform frames, Data check / Settings with cloud errors, and the **word-break check**, which fails if any Today text breaks inside a word at 360 dp and font scale 1.3, using Robolectric native graphics (x86-64 Linux / macOS / Windows). Add `-Ppulse.noShader` to render the Android 9–12 gradient fallback. In the arm64 build sandbox the render JVM was an x86-64 JDK run through qemu-user: `-Ppulse.x64java=<x86-64 JDK>/bin/java` (a wrapper script), installed by `work/tools/setup-x64.sh`.

## Code map
- `coach/` (v0.7): `Coach.kt` (pure: OpenCode models, request builders, strict-JSON note parsing and validation, SSE parser, key redaction, cache policy, `CoachClient` behind a `CoachHttp` seam), `Summary.kt` (the compact numeric summary / 30-day chat context, the rule-based coach), `CoachAndroid.kt` (Keystore-encrypted `KeyVault`, Room `coach.db` for notes and chat, HttpURLConnection transport). `ui/CoachViewModel.kt`, `ui/screens/CoachScreens.kt` (Coach card, Settings → AI coach, Ask Pulse).
- `train/BodyLoad.kt` + `ui/screens/BodyScan.kt` (v0.7 Body scan: load math; X-ray figure, AGSL post pass, HUD, page, region sheet). `score/PulseAge.kt` + `ui/screens/PulseAgeScreen.kt` (v0.7 Pulse Age). `score/Stability.kt` (v0.7 no partial publishes).
- `gh/` (v0.6): Google Health API. `GhApi.kt` (pure: endpoints, filters, bodies, JSON parsing, error bodies), `GhFetcher.kt` (pure fetch plan behind a `GhHttp` seam: per-kind statuses with HTTP codes, paging, backfill window), `CloudDay.kt` (per-day cache model + codec, cloud → `DailyInputs`), `SourceMerge.kt` (Auto / Health Connect / Google Health merge), `GhAndroid.kt` (Room `cloud.db`, HttpURLConnection transport, `GhAuth` with AuthorizationClient + account chooser, `GhRepository` sync).
- `score/Timeline.kt` + `data/TimelineStore.kt` (v0.6): day breakdowns for the detail pages (stages, 5-minute heart rate, activities with strain, hourly steps).
- `ui/screens/DetailScreen.kt` (v0.6 metric pages), `ui/components/DayCharts.kt` (hypnogram, heart-rate-with-zones chart, zone bars, nightly bars, need bars, sleep windows, hourly bars, activity rows), `ui/screens/DataSource.kt` (Settings → Data source, Data check cloud tile).
- `score/`: pure Kotlin models and math (Strain / Sleep / Recovery / engine), no Android dependencies. Tests are in `app/src/test`.
- `diag/`: pure Kotlin read planner (`ReadPlan.kt`: priority order, chunking, per-type status, hang guard, error classes) and diagnosis (`Diagnosis.kt`: banners, empty-state reasons, copyable report). Unit-tested.
- `score/DayBuilder.kt`: turns converted Health Connect data into per-day inputs (pure, tested).
- `data/HealthConnectRepository.kt`: one timed call at a time (8 s + 1 retry, abandonable), setup check, deep-link intents.
- `data/Refresher.kt`: sequential refresh pipeline that publishes after every call, daily `DailyRefreshWorker`, demo data.
- `ui/screens/DataCheckScreen.kt`: the Data check screen.
- `data/Stores.kt`: DataStore settings and cached daily scores.
- `train/`: pure training model and math (no Android): `Model.kt`, `TrainMath.kt` (e1RM, volume, previous sets, PR records/detection, per-exercise history, plate calculator), `Editing.kt` (routine editor and live-workout operations), `Codec.kt` (JSON, backup format, last-write-wins `SyncMerge`). Tested in `src/test/.../train`.
- `train/data/`: Room (`Db.kt`, one `docs` table), `TrainRepository` (source of truth; in-memory live workout written through to Room), `Account.kt` (DataStore account and profile), `Cloud.kt` (Firebase Auth via Credential Manager + Firestore sync, all guarded when unconfigured), `HealthWorkouts.kt` (Health Connect write + workout HR/strain), `WorkoutService.kt` (foreground service + `RestTimer`).
- `ui/train/`: account, Train tab, routine editor, exercise picker, live workout (+ plate and rest dialogs), finish summary, history/calendar, workout and exercise detail, settings tiles. `ui/TrainViewModel.kt`.
- `train/Lifecycle.kt` (pure state machine: IDLE / RUNNING / INTERRUPTED and its effects, tested) + `train/data/WorkoutSession.kt` (runs the effects: service, notifications, rest timer, draft).
- `train/Moves.kt`: procedural exercise animations (skeleton, two-bone IK, 44 movement templates, props, exercise → template mapping; pure, tested). `ui/fx/FigureView.kt` draws them (scanlines + bloom).
- `ui/fx/`: v0.5 design system: `Fx.kt` (shared frame clock, palettes, squircle, AGSL mesh atmosphere + fallback, glass, glow, sheen, stripes), `Pills.kt` (gradient / glass pills, chips, striped and gradient bars, toggles, back pill), `Micro.kt` (loaders, set tick, sparks, empty states), `Dock.kt`, `Ruler.kt` (liquid ruler). `ui/train/RulerSheet.kt` = the set editor, `ui/train/ResumePrompt.kt` = resume / discard prompt.
- `ui/`: theme (v0.5: Barlow ExtraLight hero numerals, Barlow Medium titles, Barlow Condensed caps labels, tabular figures), motion helpers (spring sweeps, count-up, stagger, press-scale, haptics, reduced-motion), gauges, chart, screens.
