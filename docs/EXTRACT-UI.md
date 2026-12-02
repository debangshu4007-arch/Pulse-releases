# Extracting Pulse's UI

Three routes, easiest first. All of them work from a fresh clone of this repo in Android Studio on Windows.

## 1. PNGs of every screen, in every theme (one command)

Pulse renders its real Compose screens off-device with Robolectric (no emulator, no phone). Each render class in
`app/src/test/java/com/deb/pulse/render/` draws a set of screens with demo data.

```
gradlew.bat :app:testDebugUnitTest -Ppulse.render -Ppulse.renderOut=design/out --tests "com.deb.pulse.render.V138PurpleRender"
```

- The PNGs land in `design/out/` (gitignored). `-Ppulse.renderOut` is resolved against the repo root (the root
  project), not `app/`, so `design/out` means `<repo>/design/out`; without it they go to `design/screens-v0.7/`.
  `-Ppulse.render` is a plain on/off flag (no value needed).
- Needs only the JDK 17 that Android Studio bundles (set `JAVA_HOME` to it, e.g. `C:\Program Files\Android\Android Studio\jbr`,
  if `gradlew.bat` can't find Java). Robolectric ships native graphics for Windows/macOS/Linux x86-64, so no
  `-Ppulse.x64java` is needed on a desktop; that flag is only for Hark's arm64 build sandbox.
- Swap the class to get other screens:
  - `V138PurpleRender`: current purple theme
  - `V138AskSetupRender`: BYOK sheet
  - `V133OnboardRender`: onboarding
  - `V12HevyRender`: workout
  - `V10ThemeRender`: all 6 themes
  - `V11ActivitiesRender`, `V10bSettingsRender`, `V111ChatRender`, and the rest
- Use `--tests "com.deb.pulse.render.*"` to render everything (slow, 20-40 min).
- Without `-Ppulse.render`, these tests are skipped, so normal test runs stay fast.

## 2. Editable Figma frames (the Pulse Importer)

`FigmaExport` / `FigmaExport2` walk the live Compose layout tree and dump every screen as JSON + image crops.
`tooling/figma` packs those, and a private Figma plugin rebuilds them as frames, text, auto-layout and 6 theme variable modes.

```
gradlew.bat :app:testDebugUnitTest -Ppulse.render -Ppulse.renderOut=tooling/figma/raw --tests "com.deb.pulse.render.FigmaExport"
python tooling/figma/pack.py tooling/figma/raw tooling/figma/out
```

Then in Figma desktop, go to Plugins > Development > Import plugin from manifest, and choose `tooling/figma/plugin/manifest.json`.
Pick `pulse-figma.json` from `tooling/figma/out/`. (`renderOut` is relative to the repo root, so `tooling/figma/raw`
stays inside the clone and is gitignored; the old `../figma/raw` wrote one folder ABOVE the repo.) The script paths in `tooling/figma/*.sh` point to Hark's sandbox, so edit the two path lines
at the top first (or run `pack.py` directly as above). Full notes: `roadmap/figma/FIGMA.md`.

## 3. Inspect or lift the code

- **Live inspection**: Android Studio > Tools > Layout Inspector, with the phone on USB debugging. You get the live Compose tree,
  sizes, paddings and colours of the running app.
- **Design tokens**: `ui/theme/Tokens.kt`, `Presets.kt` (every theme's colours: `PulsePurple`, `PulseV09` …),
  `Dimens.kt`, `Look.kt`. Fonts are in `app/src/main/res/font/`.
- **Reusable components**: `ui/components/` (CometMeter, HeroGauge, Gauges, TrendChart, DayCharts, Motion) and
  `ui/theme/Components.kt`, `PanelDraw.kt`. To reuse them in another app, copy `ui/theme` + `ui/components` + the fonts.
- **Screens**: `ui/screens`, `ui/train`, `ui/dash`, `ui/onboard`, `ui/insights`, `ui/log`, `ui/med`, `ui/profile`, `ui/shell`.
- **Compose Preview**: only one `@Preview` exists in `main`. The demo data lives in the test render classes, so the PNG route (1) is
  the quickest way to see every screen.
