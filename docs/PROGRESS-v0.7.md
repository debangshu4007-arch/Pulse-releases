# Pulse v0.7.0 progress (resume checklist)

Resumed 2026-10-27 13:56 IST after a crashed worker. Logs in work/logs/. Never run two gradle builds at once.

- [x] 1 Settings calm Local-only state (AccountScreen done; check Settings Account tile + dev text sweep)
- [x] 2 History + Exercise stats redesign (HistoryScreens changed; verify)
- [x] 3 Card→detail transform (DetailRoute palette, ShaderWarmup, late fade; verify)
- [x] 4 Data fixes (Stability, SourceMerge v2, count-up memory; verify HR baseline, banner)
- [x] 5 AI coach (model list trimmed to glm-5.3-flash + deepseek-v4.1-flash + custom; free ids rejected; key field is a password field)
- [x] 6 Ask Pulse chat (AskPulseScreen; verify)
- [x] 7 Body scan (BodyLoad.kt, BodyScan.kt; verify)
- [x] 8 Pulse Age: score/PulseAge.kt + ui/screens/PulseAgeScreen.kt, wired in MainActivity (card under Body scan, route "age", chat:AGE, coach extras pulse_age); PulseAgeTest 5/5
- [x] 9 Tests green (274 = 190 must-pass + 84 skipped renders, 0 failed) + 30 V07Render scenes, 2 critic rounds, all >= 8 (design/screens-v0.7/critique.md)
- [x] 10 Signed APK, gofile, mkzip (out/Pulse-source-v0.7.0.zip), README/CHANGELOG/ALGORITHMS/AI-COACH updated

## Log
- t21: test run after resume (t20 failure was the old CLOUD SETUP PENDING assertion; test already updated)
- t21: 238 tests, 54 skipped, 0 failed (code review: items 1-4, 6, 7 present in code)
- t22: score+coach tests green incl. PulseAgeTest
- next: V07Render (design/screens-v0.7), full test run, renders, critique, APK
- r13: V07Render (30 tests) launched 08:48Z
- docs: AI-COACH.md written (prices verified on opencode.ai/docs/zen), ALGORITHMS.md v0.7 sections added
- r13 done (30 renders, 12 min). Critic round 1 fixes: body-scan figure oversized on the page (fixed-size figure box via BoxWithConstraints, HUD uses the same width fraction, callout text kept beside the figure, compact card callouts); detail/age page palette band under the hero (container brush now a fixed 280 dp band → no seam); pace of aging too sensitive (1 + change, common factors only); OVERREACHED/HIGH outrank RECOVERING; rule note wording (steady driver, strain already above target, "Sleep score"); Ask Pulse caret + dim Send without key; price format; calibrating hero; render data progressive + consistent AI note.
- t24: full tests after round-1 fixes
- t24: 274 tests, 84 skipped renders, 0 failed (190 must-pass). r14: V07Render re-render launched
- r14 done (30/30). critique.md written, all >= 8. Next: assembleRelease b8
- b8 assembleRelease OK → dist/Pulse-v0.7.0.apk (versionCode 8, cert SHA-256 d6a80b9c…512cd5 verified, sha256 6b90c2a37750bcb7e483ab5d00e770b02783ba7b949556155b2ccc32f6842c13, md5 a83d78e0c01d90140b875c9f78d31817)
- gofile: https://gofile.io/d/1e7G7HqP (server md5 matches)
- DONE 2026-10-27 ~15:00 IST. Not done: -Ppulse.noShader fallback renders for v0.7 screens.
