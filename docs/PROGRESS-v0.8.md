# Pulse v0.8.0 (versionCode 9) progress — signed APK built 2026-10-28 04:46 IST (not uploaded yet)
Backup of the 0.7.0 sources: work/backup-v0.7.0-src/

## A. OpenCode Go hotfix
- [x] versionCode 9 / versionName 0.8.0 (Coach.APP_VERSION 0.8.0, UA Pulse/0.8.0 (Android))
- [x] Coach.kt: CoachPlan (GO default / ZEN), Target (plan, session, UA), headers, errorText (401/402/403 region/429 reset), chatFailure, 402 fallback in CoachClient
- [x] CoachAndroid: CoachPrefs.plan/planNote/chatSession/installId, response rate-limit headers
- [x] CoachViewModel: plan routing, remember switched plan, sessions
- [x] Settings UI plan selector + plan note; Ask Pulse plan note
- [x] CoachTest updated + 6 new tests; t25: 280 tests, 196 passed, 84 skipped renders, 0 failed
- [ ] AI-COACH.md, CHANGELOG
## B. Video critique of v0.7.0 (files/uploads/1000247443-f6af23b9d6da.mp4)
- [ ] contact sheets (work/vid3) -> design/video-critique-v070.md
- [ ] fixes
## C. Unit tests, renders (V07Render filter), critic >= 8
## D. Signed APK, gofile, mkzip
- [x] Signed APK dist/Pulse-v0.8.0.apk (b9c); [x] source zip out/Pulse-source-v0.8.0.zip; [ ] gofile upload (not done)

## Scope as of 15:28/15:32 (Deb's v0.8 brief): NO APK; Go fix + (b) transform (c) card gradients (d) bodyweight (e) sex pill (f) "receiving" (g) libraries; Body scan = full 3D (SceneView 2.3.0, Écorché glTF CC BY-SA 4.0), Inter font.
- [x] Inter 4.1 bundled (res/font/inter_*.ttf, assets/licenses/Inter-OFL.txt), Barlow removed, T.* retuned; compileDebugKotlin OK (t28)
- [x] (d)(e) ProfileForm controlled (no frozen remember), SegmentedControl, EditableStepper; "Type a value" removed
- [x] (f) Settings "Data arriving" -> summary + dot chips (the RECEIVING list at ~2:56-3:04 in the video is in Settings, not Ask Pulse); Ask Pulse typing = shimmer skeleton, streaming tail dot (no ▍ caret)
- [x] (b)(c) DetailContainer (RemeasureToBounds skin + fixed-size content fade), card zIndex 2 fades on top; SunsetCard stops shared by Bed&wake card / container / GradientHero; HRV hero stat now opens HRV (was Recovery)
- [x] 3D model: web/downloads/ecorche (Charleeh/ecorche, CC BY-SA 4.0); work/body3d/build.mjs -> out/pulse_body.glb (6.4 MB, 406k tris, per-region meshes m_*, skeleton); export.mjs + xray.py offline renderer (point splat)
- [ ] organs from BodyParts3D partof zip (downloading to web/downloads/bp3d/partof.zip), align, rebuild
- [ ] SceneView 2.3.0 (Java 17 bytecode, Kotlin 2.0.21, Filament 1.56) BodyScene + fallback PNGs; BodyScan page redesign + Today card (top 3)
- [ ] renders (V08Render), critic, video-critique-v070.md, AI-COACH.md/CHANGELOG

## Decision 2026-10-27 18:41 IST
- Deb left ABI choice to us: ship v0.8.0 with abiFilters "arm64-v8a" only (~53 MB vs ~66 MB universal).

## Decision 2026-10-27 22:24 IST
- Deb: finish the card-animation polish (critic >8), then build, sign and host v0.8.0 on gofile before 06:00 IST 2026-10-28. This counts as approval to build after the critic passes.

## Release build 2026-10-28 (04:29–04:50 IST)
- r95 (12 V08Render transform tests) EXIT 0, 12/12 passed, 35m53s. `body3d/sheets.py design/screens-v0.8` rebuilt 21-<card>-transform-strip / 22-<card>-back-strip for all 12 cards + 3D sheet; tools/trimcoach.py trimmed 40, 44–47; `design/screens-v0.8/STRIPS-READY` touched (04:29 IST).
- b9 (assembleRelease --offline) was killed by a sandbox reset at ~04:34 IST (no EXIT line). b9b failed: Format.kt:292 `Unresolved reference 'clipRect'` (the v0.8.4 N3 edit called the DrawScope extension fully qualified; r96 failed on the same line). Fixed by calling the imported `clipRect(...)`; b9c BUILD SUCCESSFUL in 2m36s (EXIT 0).
- The APK therefore includes the Format.kt / HomeScreen.kt edits saved at 04:36 IST (v0.8.4 N3 etc.), which r95's renders and the strips do NOT show (they were rendered before those edits).
- dist/Pulse-v0.8.0.apk: com.deb.pulse versionCode 9, versionName 0.8.0, native-code arm64-v8a only, APK Signature Scheme v2, cert SHA-256 d6a80b9cb5d03bd7dc28460f560f65bf9eec6e19ddf572896e1c68e0be512cd5 (keystore/debug.keystore, CN=Android Debug).
  - size 57,894,417 bytes (55.2 MiB)
  - sha256 99f007d55484a7e354d922242f12febbfae68421747838e5ad29b0a5642c41e8
  - md5 0f5d7310da9b684fe1b926eff2996243
- Source zip: `tools/mkzip.sh 0.8.0` → work/out/Pulse-source-v0.8.0.zip (no build outputs, dist, .gradle, .kotlin, local.properties; aapt2 override stripped from the zip's gradle.properties).
- Not uploaded (gofile pending).
