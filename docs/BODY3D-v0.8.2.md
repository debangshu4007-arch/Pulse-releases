# Body scan v0.8.2: live 3D without the crash, and no sample data

Files: `ui/body/BodyGl.kt` (rewritten), `ui/body/Body3D.kt` (GL gate + baked underlay), `ui/screens/BodyScan.kt`
(calibration UI), `train/BodyLoad.kt` (real-data model), `MainActivity.kt` (the `scans` block only).
Tests: `train/BodyCalibrationTest.kt`, renders `render/V082BodyRender.kt` → `design/screens-v0.8.2/`.

Live GL can't run on the JVM, so this review is the evidence for the GL part. Nothing below has run on a phone yet.

## 1. Why v0.8.0 most likely crashed (decompiled sceneview 2.3.0, `work/crash/sv`)

The exact exception is still unknown (there's no logcat). I found these defects in the old path, most likely first:

1. **SceneView is a `SurfaceView`.** The constructor calls `UiHelper.attachTo(SurfaceView)`, and with `isOpaque = false` the
   view gets a separate z-ordered-on-top window surface. The Today card sits inside `Modifier.container` (sharedBounds
   + `ScaleToBounds` + `graphicsLayer` alpha / translation) and a scrolling Column. During the container transform
   the card is drawn into the SharedTransitionLayout overlay with DstIn masks and Offscreen layers. A SurfaceView
   can't take part in any of that: its surface is created, resized (to 0 at times) and destroyed as the layout node
   moves. That surface churn happens at launch (gate CHECKING → READY, account load, first refresh).
2. **Engine lifetime tied to composition, not to the view.** `remember { createKit() }` built an EGL context, Engine,
   loaders and a 7.4 MB ModelInstance *during composition on the main thread*. `DisposableEffect.onDispose` then
   destroyed the Engine and EGL context. SceneView's own teardown runs from `onDetachedFromWindow → destroy()` and
   uses that same Engine (`safeDestroyRenderer/View/Scene`, `uiHelper.detach()`), and so does its Choreographer frame
   callback (`modelLoader.updateLoad()`, `renderer.beginFrame(swapChain)`). If the composition is disposed before the
   view is detached (AnimatedContent keeps the outgoing route; the Today tab composes / disposes as the gate settles),
   Filament runs against a destroyed Engine. That is a native abort, which no try/catch catches.
3. **Two engines at once.** The Today card and the page each built their own EGL context + Engine. They overlapped
   during the transform.
4. **Shared material instance (a correctness bug, also why the colours looked wrong).** gltfio gives every primitive
   that uses the same glTF material one shared `MaterialInstance`. All 14 muscle meshes use material 1, so `applyHeat`
   painted every muscle with whichever region it set last.
5. Ruled out (by reading the code and assets, not on device): the IBL / material assets (sceneview's `environments/` and
   `materials/` are in the APK, and v0.8.2 uses neither); KHR_mesh_quantization (gltfio supports it; the glb has no
   textures and no meshopt); Filament.init (SceneView's `<clinit>` calls Gltfio/Filament/Utils.init, and so does
   `BodyAssets.mode`).

## 2. What v0.8.2 does instead (Filament 1.56 + gltfio directly; sceneview stays only as the dependency that ships them)

- **One Engine per Activity**, made by `BodyEngine.acquire(activity)` on the main thread, together with the
  UbershaderProvider, AssetLoader, ResourceLoader, a constant-SH IndirectLight and a Filmic ColorGrading. Each surface
  ref-counts the host. On `ON_DESTROY` the host is marked dying and only destroyed once the last surface has released
  it, with `flushAndWait` first. A new Activity (rotation) gets a new host.
- **TextureView, isOpaque = false** (`UiHelper.attachTo(TextureView)`, `View.BlendMode.TRANSLUCENT`, clear colour
  0,0,0,0). It draws inside the normal view hierarchy, so container transforms, alpha, clips and the scroll viewport
  apply to it. It's wrapped in `AndroidView` with no `onReset`, so it isn't reused. Its teardown is `onRelease`, plus a
  `DisposableEffect` backup. Both call the same idempotent `destroy()`.
- **Per figure (`BodySurface`)**: its own Renderer, Scene, View, camera entity, sun light and its own `FilamentAsset`
  built from the shared glb bytes. Each renderable's material is `MaterialInstance.duplicate()`d, so every region
  colours on its own (fixes #4).
- **Model loading**: the glb is read into a direct ByteBuffer on `Dispatchers.IO` and cached. `createAsset`,
  `loadResources` and `releaseSourceData` run on the main thread, because every Filament call stays on the thread that
  created the Engine. Nothing heavy runs during composition: the surface is made in the AndroidView factory and the
  model arrives in a LaunchedEffect.
- **Frame loop**: a Choreographer callback is posted only while `ready()` holds: not destroyed, not failed, on screen
  (`onGloballyPositioned` → `boundsInWindow`, which the scroll viewport and parents clip, larger than 4 px), Activity
  resumed (lifecycle observer), and the asset in. Each frame also checks that the swap chain exists,
  `uiHelper.isReadyToRender` is true and the size is above 0 before it touches anything. Off-screen or paused, no
  frames are scheduled.
- **onFrame guard**: the per-frame work (yaw spring / inertia / turntable, root transform, heat parameters,
  `beginFrame / render / endFrame`) is inside `guard {}`. Any throw marks the surface failed, removes the callback,
  sets `gl2_broken` with the exception name and swaps in the baked figure. `Motion.step` resets a non-finite yaw.
- **Surface lifecycle**: `onNativeWindowChanged` swaps the swap chain. `onDetachedFromSurface` destroys it and calls
  `engine.flushAndWait()` before the SurfaceTexture goes away (Filament's contract). `onResized` sets the viewport and
  a 28 mm lens projection only when w, h > 0, which avoids NaN aspect / zero viewport.
- **Destroy order** (main thread, idempotent): stop callback → `uiHelper.detach()` → destroy swap chain →
  `flushAndWait` → remove entities → `destroyAsset` (renderables gone) → our duplicated material instances → sun,
  view, scene, renderer, camera → release the host. No Filament object is used after it's destroyed. The Engine
  outlives every surface.
- **Picking**: `View.pick` on the main-looper Handler, with transparent picking enabled (the shell is alpha-blended).
  The entity maps to a region through the node name (`m_*` / `o_*`).

## 3. Guards kept from v0.8.1 (last resort), re-keyed

- `BodyAssets.mode()`: BAKED in previews / Robolectric, without GLES 3.0, or if the Filament / gltfio / utils JNI libs
  don't load. The GLES 3.0 feature stays `required=false`.
- **Pending / broken**: `gl2_pending` is set when a surface starts and cleared after 30 rendered frames, on pause, or
  on release. It's checked once per process (the card can legitimately be pending while the page opens). If it's
  still set at the first check of a new process, the last GL run died natively, so `gl2_broken` is set and BAKED is
  used from then on. `PulseApp`'s crash catcher still marks broken for any stack mentioning filament / sceneview. The
  keys are new (`gl2_*`) because a SceneView-era flag says nothing about the new renderer.
- **Today card gate**: the card goes live only after GL has rendered 30 frames on this install (`gl2_ok`), which in
  practice means after the Body page has proven it on this phone. So app launch never depends on an unproven GL path.
  Worst case on a hostile driver: the Body page crashes once, the next start is baked everywhere, and the card is never
  live.
- **Baked underlay**: until a surface has 3 real frames, the baked X-ray figure is shown with the GL view at alpha 0
  on top. No blank flash, and if GL never starts the user still sees the body.
- The Crash screen and `last-crash.txt` are unchanged.

## 4. Sample data: where it came from, and what replaced it

- **Demo leftovers.** In Demo mode `Refresher` saves synthetic day timelines (a daily "Walk", plus "Strength training",
  `source = "demo"`). After Demo is turned off, `saveTimelines` starts from the old map and keeps `prev.activities` for
  any day without new HR or activities. The old code fed every non-Pulse activity into the body as a watch session, so
  demo walks lit up quads, calves, hamstrings and glutes with "Walk (watch)" top exercises. Now `BodyInputs.sessions`
  drops `demo`-sourced activities unless Demo mode is on, and `BodyInputs.scores` ignores a score cache whose sources
  include `demo`. (Suggestion for the storage owner: clear demo timelines when Demo turns off.)
- **Invented statuses.** EWMAs started from 42 assumed zero days, and watch sessions exist only in the 8-day timeline.
  So one or two real walks read as acute ≫ chronic, i.e. "Overreached / High": numbers that looked made up. Organs
  with fewer than 3 baseline days defaulted to z = 0, which showed "Typical / Steady" without any comparison.
- **Now**: an estimate until there are 7 data days ("Estimate · calibrating, day N of 7", load levels light / moderate
  / heavy from steps, watch sessions × HR intensity and logged sets). After that, the full acute / chronic model with
  bias-corrected EWMAs (today's steps count as at least the recent daily average until the day ends). Regions with no signal say "No data". Organs say
  "Learning" without a baseline and "Estimate" with less than 7 days. See ALGORITHMS.md › Body scan v0.8.2.

## 5. What to check on the phone (Deb's Xiaomi, HyperOS)

1. Fresh install of 0.8.2. The Today card is baked at first. Open Body: the figure turns live within about a second
   (drag, double-tap, tap a muscle). Go back to Today: the card now slowly turns live.
2. Scroll the card off-screen and back, background the app, rotate, open and close the Body page fast a few times: no
   crash, and frames stop while it's hidden.
3. If anything fails: `last-crash.txt` (Copy report) or the `body3d` prefs (`gl2_reason`) say why, and the app keeps
   working on the baked figure.
