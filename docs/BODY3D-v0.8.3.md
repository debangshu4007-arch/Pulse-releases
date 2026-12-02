# Body scan v0.8.3: why 0.8.2 showed the baked image, and the WebView renderer

Deb's frames (work/v083/sheet1.jpg, HyperOS arm64, v0.8.2): the Body page shows the **baked X-ray** (base.webp +
masks, identical pose in every frame, Front/Back toggle), and the Today card shows the baked figure too. The live
Filament figure never appeared.

## Part 1: diagnosis (code reading; no logcat or prefs dump from the phone)

The exact native or driver failure can't be proven from here: 0.8.2 never showed the reason anywhere (see 1.4).
What the code does prove is that **every failure mode, including "GL started but never drew", ends in exactly the
picture Deb sees**. Then a single bad session keeps it there for good.

### 1.1 The three ways 0.8.2 lands on the baked image

| Path | How it gets there | What Deb would see |
|---|---|---|
| **A. Mode = BAKED** (`BodyAssets.mode`) | `gl2_broken` is true. It gets set by: any throw in `BodySurface` init / `attach` (createAsset, loadResources, `MaterialInstance.duplicate`) / a frame (`guard` → `fail` → `onError` → `markBroken`); `activity == null`; the native-lib `runCatching` in `mode()`; the boot check (1.2); or `CrashLog.write` for any crash whose stack mentions filament / sceneview / BodyGl. | Baked page with **interactive = true**: drag past 18 % of the width flips front/back, double-tap flips, tap picks a mask. Card baked and wobbling ±6°. |
| **B. GL mode but never "live"** (`BodyFigure3D`) | The baked underlay is drawn until `onFrames(3)`. The GL TextureView sits on top at `graphicsLayer { alpha = 0 }`. If the swap chain never comes up, `ready()` stays false (`visible` / `resumed` / `asset`), or `renderer.beginFrame` keeps returning false (frame skipping), then `live` is never set. **There's no timeout and no fallback**, so the invisible GL view keeps the gestures forever. | Exactly "an image which flips and isn't interactive": the underlay is passed `interactive = false`, so taps go to `surface.pick`, and `View.pick` only answers after a rendered frame, so nothing happens. A drag rotates the invisible yaw, and `onDragEnd` calls `onBack(facing)` once the yaw passes 90°, so **the baked image flips**. Double-tap and the Front/Back control flip it too. |
| **C. Card never live** | The card goes live only when `gl2_ok` is set (30 frames on the page). With A or B, that never happens. | Baked card on Today, always. Matches frame 6. |

The frames fit **B** best: a flip on drag, no muscle response, an identical pose. A is also consistent, and B
turns into A on a later launch through the pending flag (1.2). Both are design flaws in the gate, not one bug in
the renderer.

### 1.2 Sticky self-disable flags (carried over from 0.8.1, re-keyed `gl2_*` in 0.8.2)

- `gl2_pending` is committed in the AndroidView factory and cleared only after 30 frames, on `ON_PAUSE` (only if
  frames < 30), or in `onRelease`. Any process death that skips those (HyperOS killing the app while the page is
  open, a native abort, an ANR kill while the 7.4 MB glb + ubershader materials load on the main thread) leaves it
  set. **The first `mode()` call of the next process then sets `gl2_broken` permanently**: "unfinished GL session".
- `gl2_broken` has **no version key, no retry and no reset in the UI**. One bad session on 0.8.2, and every later
  launch is baked. Reinstalling over it keeps the prefs.
- `markBroken` keeps the *first* reason (`getString(GL_REASON) ?: reason`), and `CrashLog.write` calls it with no
  reason. So even the stored reason can be stale or empty.
- `CrashLog.write` also marks broken for any JVM crash whose text contains "filament". That's broad, but not the
  likely trigger here.

### 1.3 GLES check, mode selection

- `reqGlEsVersion >= 0x30000`: HyperOS phones report 3.2, so this isn't the blocker. The native libs are in the 0.8.2
  APK (`lib/arm64-v8a/libfilament-jni.so`, `libgltfio-jni.so`, `libfilament-utils-jni.so`; minify is off, so no R8
  stripping). `MaterialInstance.duplicate(MI, String)` and `View.setTransparentPickingEnabled` exist in Filament
  1.56 (checked with javap). These are ruled out, though not on a device.
- `mode()` is evaluated once per composition (`remember`). The card always asks first (Today composes before the
  page), so the boot check runs on the card's call. That's correct, but it means a pending flag from the page's
  last session is converted to broken before the page is ever opened again.
- The old 0.8.1 `gl_*` keys aren't read by 0.8.2, so they didn't block it. But the same pattern (a sticky,
  unversioned flag) did.

### 1.4 Swallowed exceptions: why we still don't know the native cause

Every failure goes to `android.util.Log.w` plus a private pref (`body3d/gl2_reason`, the simple class name only).
Nothing reaches Data check, Copy report or the screen. So Deb couldn't send us the reason, and the baked image
looks like "working as designed".

### 1.5 Conclusion

The Filament path is too fragile to keep iterating on blind: native aborts can't be caught, frame production is
invisible until it works, and the gate turns any hiccup into "baked forever". v0.8.3 replaces it with a WebView +
three.js renderer (the pulse-3d-web agent's `BodyWebView`), which reports `Loading / Ready / Failed(reason)` and
can't take the process down with it. The baked image is kept only as a visible, explained fallback.

## Part 2: v0.8.3 integration (this agent; the renderer itself is pulse-3d-web's BodyWeb.kt + assets/body/web/)

### Runtime path
- `BodyAssets.mode(inspection, forceBaked)` returns WEB everywhere except JVM previews / Robolectric / `forceBaked`.
  **No persisted flag is read.** The 0.8.1 `gl_*` and 0.8.2 `gl2_*` keys are kept only so Data check can show what
  0.8.2 recorded on the phone ("Old GL flags (ignored)"). `markBroken` (still called by `CrashLog` for filament
  stacks, and covered by LaunchTest) only writes them now.
- `BodyFigure3D(scan, interactive, selected, onSelect: (Region?) -> Unit, resetKey, forceBaked, onCardClick)`:
  - composes `BodyWebView(bodyHeatMap(scan), selected, onSelect, interactive, onState)`, **fully visible from the
    first frame** (no alpha-0 underlay this time). A small Xray-tinted BouncingDots shows while it's Loading;
  - `Failed(reason)`, or not Ready in time (see below): the baked figure, plus a small grey line,
    "Still image: the 3D view couldn't start (reason)" on the page, "Still image · 3D off" on the card. Nothing is
    stored that would stop the next composition from trying the WebView again;
  - every state change goes to `BodyRenderDiag.record` (prefs `body3d`: web_state / web_reason / web_at /
    web_where / web_ready_ever).
- Today card: live and non-interactive (`interactive = false`, the renderer auto-rotates). A transparent clickable
  overlay takes every touch, so the WebView can't swallow the card's click.
- Body page: interactive. A tap on a muscle opens the existing Region / Organ sheet (`sheet = region`). The
  **Front/Back control is gone**. In its place: a small sentence-case glass pill, "Reset view" (`GlassPill(upper =
  false, 32 dp)`), and the hint "Drag to rotate · pinch to zoom · tap a muscle" (one line, ellipsised).
  `initialBack` is still accepted, but ignored, so the old render tests compile.
- Reset view: the pill bumps `resetKey`, which goes to BodyWebView's `resetKey`
  (`PulseBody.resetView()`, an animated camera reset with no reload). It also closes any open sheet.
- Ready timeout: 25 s, counting only time while the Activity is resumed, so a backgrounded app isn't a failure. After
  it, the WebView is removed and the baked still shows with "not ready after 25 s".

### Heat mapping (`bodyHeatMap`, Body3D.kt; tests in `ui/body/BodyHeatMapTest.kt`)
- Muscle with status NONE: `BodyHeat(0f, 0xFF4A4A50)` (P.DimGrey, the Muscles list's no-data grey).
- Any other muscle: `BodyHeat(heat.coerceIn(0, 1), heatColor(heat) as ARGB Long)`, the same ramp the chips, rows,
  legend and baked figure use.
- Organs (brain = HEAD, heart, lungs): `BodyHeat(organ.heat, heatColor(organ.heat))`.
- Regions the scan doesn't have are left out (the renderer shows rest).

### Filament removed
- `ui/body/BodyGl.kt` deleted (copy kept in work/backup-v0.8.3-pre-web/). `io.github.sceneview:sceneview:2.3.0`
  dropped from app/build.gradle.kts. Nothing else used Filament. This drops libfilament-jni, libgltfio-jni and
  libfilament-utils-jni (about 7.4 MB uncompressed) plus SceneView's materials and environments. The baked webps and
  `pulse_body.glb` stay (the web renderer loads `../pulse_body.glb`).

### Data check: "3D body" section (also in Copy report, as a "3D body:" block)
Renderer · WebView (provider package + version, `WebView.getCurrentWebViewPackage()`) · WebGL (yes once Ready has
been seen, no when the failure reason names WebGL, otherwise "not known yet") · Last state (state · page/card · time)
· Last error · Old GL flags (ignored). The old flags line is what will finally tell us what 0.8.2 hit on the Xiaomi.

### Still to verify on the phone
WebView inside the container transform (sharedBounds + ScaleToBounds + DstIn/Offscreen layers): WebView draws through
a functor inside the normal view hierarchy, so it should compose like the TextureView did. But that's unproven on
HyperOS. Also: two WebViews (card + page) during the transform, and the first-use WebView init cost (~200–500 ms on
the main thread) when Today opens.

### Verification (2026-10-28, sandbox)
- `:app:testDebugUnitTest` (plain, arm64 JDK, built against the real BodyWeb.kt): **373 tests, 0 failures, 0 errors,
  133 skipped** (renders, plus the one LaunchTest case that needs the x64 JDK). The new `ui/body/BodyHeatMapTest` has
  6 tests, all passing. Log: work/logs/t083c.log.
- x64 run (`-Ppulse.render`, V082BodyRender + LaunchTest; log work/logs/r083a.log): EXIT 0, so LaunchTest passed
  3/3, including the CrashLog → `gl2_broken` case. This run used the temporary stub, before BodyWeb.kt landed;
  Robolectric never reaches the WebView, because `mode()` returns BAKED there.
- Renders: design/screens-v0.8.3/integration/70-body-{none,day2,calibrated}.png, 71-body-cards.png (forceBaked):
  the Reset view pill and the one-line hint sit under the figure, and the Front/Back control is gone.
- `:app:assembleDebug` OK. `lib/arm64-v8a` now holds only libandroidx.graphics.path.so and
  libdatastore_shared_counter.so (Filament / gltfio / filament-utils are gone, about 7.4 MB uncompressed). No release
  build was made (not allowed), so the release size isn't measured. Expect about 7 MB smaller than 0.8.2's 58.2 MB,
  minus the about 0.6 MB web bundle and androidx.webkit.
