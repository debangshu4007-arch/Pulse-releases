# Critic: Pulse v0.8.3 Body Scan (three.js WebView)

Independent, read-only review (no source edited). Reviewed 2026-10-28.
Inputs: `design/screens-v0.8.3/` (web-*.png, web-orbit-strip.jpg, web-contact-sheet.jpg, *-report.json, integration/70-*, 71-*),
`app/src/main/assets/body/web/` (index.html, pulse-body.js; read source in `work/body3d/web-src/main.js`, `shaders.js`, `harness.mjs`),
`ui/body/BodyWeb.kt`, `ui/body/Body3D.kt`, `ui/screens/BodyScan.kt`. Slices of the tall integration PNGs: `work/critic083/`.

## Verdict
The live figure is a real step up: the écorché reads as premium, the turntable orbit is smooth, picking is accurate
(11/11 regions in web-pick-report.json), and the Kotlin side fails safely. It is **not at 8 yet** on three things:
(1) low heat is invisible against the resting body, and the harness hides this because it doesn't use the app's palette;
(2) selection washes the muscle out to near-white, so you lose the heat of the thing you tapped;
(3) the WebView can show a blank figure while reporting Ready (the dangerous kind of failure: no fallback, no reason shown).
Also, the 500 dp figure takes every vertical drag, so the page can't be scrolled from most of the first screen.

## Scores (1-10)
| Screen | Look | Heat legibility | Selection | Polish vs premium | Overall |
|---|---|---|---|---|---|
| web-mixed-front (live, loaded) | 8 | 7 | n/a | 7.5 | **7.5** |
| web-mixed q34 / side / back / top | 8 | 7 | n/a | 7.5 | **7.5** |
| web-orbit (strip/gif) | 8.5 | 7 | n/a | 8 | **8** |
| web-mixed-selected-quads / -upperback | 7 | 5 | 5.5 | 6.5 | **6** |
| web-calib-selected-hamstrings | 7 | 5 | 5 | 6 | **5.5** |
| web-nodata-front / -back | 7.5 | n/a | n/a | 7 | **7** |
| web-calib-front/back/q34 (harness colours) | 7.5 | 6.5 | n/a | 7 | **7** (real app palette: est. **5**, see M1) |
| web-mixed-zoom-torso | 6.5 | 7 | n/a | 6 | **6.5** |
| web-mixed-q34-lowquality | 6.5 | 6.5 | n/a | 6 | **6.5** |
| integration/70-body-* (page chrome + baked fallback) | 7.5 | 5 (day-2) / 7 (calibrated) | n/a | 7 | **7** |
| integration/71-body-cards (baked) | 7.5 | 4.5 (day-2 card) / 7.5 | n/a | 7.5 | **7** |

The integration renders are all the **baked** figure (Robolectric → `Body3DMode.BAKED`). No render shows the live WebView
in the app chrome, so the shipping look (opaque indigo écorché) and the tested chrome look (X-ray skeleton) have never been
judged together (see S4).

## Must-fix (before calling v0.8.3 done)

**M1. Low heat is invisible; the harness doesn't use the real palette.**
`harness.mjs` gives regions hand-picked colours (`calib`: QUADS 0.55 = `C.amber`; `mixed`: CALVES 0.2 = indigo). The app sends
`heatColor(h)` (stops 0 `#3B4BFF`, 0.35 `#3AD6F0`, 0.7 `#FFB347`, 1 `#FF3B4E`), so Light/Moderate (h≈0.15-0.4) arrive as
blue-to-cyan on an indigo body. In the shader `hot = smoothstep(0,1,uHeat)` gives ≈0.10 at h=0.2, and the glow term
`hot*(0.05+0.28*hot)` ≈0.008, which is nothing. A muscle at **Light reads the same as No data**. That is exactly the day-2
estimate state every new user sees first (integration 70-body-day2 / 71 card 2 already show Moderate quads and calves
invisible on the baked figure).
Fixes: (a) make the harness build heat with the app's `heatColor` stops (port the 4-stop lerp to JS) and re-shoot `calib`
with the real day-2 levels (QUADS/CALVES ~0.35 Moderate, HAMSTRINGS/GLUTES ~0.2 Light); (b) in `shaders.js` lift the floor:
`hot = uHeat > 0.001 ? mix(0.28, 1.0, smoothstep(0.0, 1.0, uHeat)) : 0.0` for any region with a target, and in `stepHeat`
lerp albedo toward `c.color*0.45` (not 0.3) with a minimum mix of ~0.35 when `t && level>0`; (c) give **No data** its own
look, distinct from rest: desaturate it (rim `#4A4A50`, albedo luminance-only) so "indigo = rested/low" and "grey = no
signal" are different reads. Target: Light vs No data must be obvious at arm's length in a front shot.

**M2. Selection whitens the muscle.**
`sel = (uHeatColor*(0.45+1.1*fres) + vec3(0.9)*pow(1-ndv,4)) * uSel * pulse` is added on top, then bloom: amber hamstrings
go cream, teal upper back goes white-cyan. You lose the heat of the muscle you just tapped. Fix: drop the white term to
≤0.25 and tint it with the heat colour; keep the boost in the *rim* (fresnel) not the face: `sel = uHeatColor * fres *
(0.6 + 0.4*pulse) * uSel`, plus a +15 % albedo saturation. Cap selected emissive luminance so bloom (threshold 0.42) only
halos the silhouette. Others dim to 0.45 albedo / 0.2 emissive; that is fine, but keep 0.6 so the heat context survives.

**M3. Blank figure that still reports Ready (silent failure on phones like Xiaomi HyperOS).**
`ready` is posted after any 2 frames (`frames >= 2`), whether or not anything drew. Two real ways for a phone to draw nothing:
- The high path renders into a `HalfFloatType` target with `samples: 4`. WebGL2 needs `EXT_color_buffer_float` (or
  `_half_float`) to render to RGBA16F; if the GPU/driver blocklist doesn't expose it, the framebuffer is incomplete and the
  composer outputs transparent. Fix: `const hf = renderer.extensions.has('EXT_color_buffer_float') ||
  renderer.extensions.has('EXT_color_buffer_half_float'); type: hf ? HalfFloatType : UnsignedByteType`, and
  `samples: isWebGL2 && hf ? 4 : 0`.
- Customised `MeshPhysicalMaterial` (clearcoat + sheen + onBeforeCompile) failing to compile/link on a Mali/Adreno driver:
  three.js logs it and keeps going. Fix: `renderer.debug.onShaderError = (gl, p, vs, fs) => { fail('shader compile'); }`.
- Belt and braces: after the first composer render, `gl.readPixels` a 9-point grid inside the body's projected bounds
  (same task as the render, so `preserveDrawingBuffer:false` is fine); if every alpha is 0, retry once on the low path, then
  `fail('blank frame')`. Only post `ready` after this probe passes.

**M4. The figure eats vertical scroll.**
`BodyWeb.kt` calls `requestDisallowInterceptTouchEvent(true)` on every ACTION_DOWN, so on a 500 dp figure (most of the
first screen) the page can't be scrolled to the Muscles/Inside cards. Pitch is only a limited tilt and worth less than
scrolling. Fix: on DOWN, don't disallow; track the move and disallow only when |dx| > touchSlop and |dx| > |dy| (or when a
2nd pointer goes down for pinch). Vertical one-finger drags then scroll the page; the JS can drop vertical pitch for one
finger (two-finger vertical drag = tilt if you want to keep it).

**M5. Reset view: make it hold still.** (Wiring itself is correct, see "Reset view" below.)
`resetView()` sets `view.anim` but not `view.lastTouch`. The pill is a Compose tap, so the page has been "idle" for >3.5 s
and `view.auto` is already ramping; Reset also clears the selection. Result: the camera eases to the front and starts
turning away straight after. Fix in `resetView()`: `view.lastTouch = performance.now(); view.auto = 0; view.yawVel =
view.pitchVel = 0;`.

## Should-fix
- **S1. Zoom-torso artefacts.** Lung airways/bronchi lines show through the chest as white scribbles; jagged/torn edges where
  the abdominal mesh meets the pelvis and on the serratus "teeth"; dark empty eye sockets and mouth (slightly eerie at
  zoom). Fixes: depth-fade organs behind loaded muscles (organ `uK` × (1 − 0.7·chest heat)), or draw the lungs only when
  the CHEST is not loaded/selected; soften the alpha edge of muscle borders (fresnel-weighted alpha 0.85→0.7 at grazing);
  fill the eye sockets with a dim indigo eyeball proxy or raise the face muscle albedo.
- **S2. Low-quality path looks cheap.** No bloom plus ACES makes the speculars hard and the colours plasticky. Add a fake
  rim glow (emissive ×1.3 on the low path) and drop clearcoat on low to cut shine (and cost).
- **S3. Reset on the fallback does nothing.** `BodyBakedSelf` keeps its own `back` state and never sees `resetKey`; on a
  phone that fell back, Reset only clears selection. Pass `resetKey` and `LaunchedEffect(resetKey){ back = false }`. Also the
  hint "Drag to rotate · pinch to zoom · tap a muscle" is wrong on baked (no pinch, drag flips): switch to "Drag to turn ·
  tap a muscle" when `failure != null`.
- **S4. Live vs fallback look mismatch.** Live = opaque indigo muscles with ivory bones; baked = blue X-ray skeleton. Users
  whose WebView fails see a different product, and the chrome was only signed off against the baked look. Either re-bake
  the fallback from the three.js renderer (render front/back + per-region masks from the harness, same shader) or at least
  produce one integration composite: web-mixed-front placed in the 500 dp hero slot of 70-body-calibrated, so spacing,
  hero glow and the Reset pill are judged with the real figure.
- **S5. Perf headroom on mid-range phones.** 507,658 triangles, MeshPhysical (clearcoat + sheen) per region, DPR 2, MSAA
  4× half-float composer + bloom (MSAA target alone ≈1080×1600×8 B×4 ≈ 55 MB), and it only drops to low after ~150 frames
  averaging >28 ms (≈5 s of jank). The Today card runs the same full pipeline at DPR 2 in a ~150×216 dp box, auto-rotating
  forever. Fixes: cap DPR at 1.75 on the page and 1.25 on the card; card = low path always (no composer); pause the card
  when it scrolls off Today (`onGloballyPositioned` visibility → `PulseBody.pause()`); decide quality after 45 frames, not 150.
  A LOD'd GLB (~150 k tris) for the card would help battery too.
- **S6. Heat colour of "high" reads pink, not red.** `#FF3B4E` × the albedo mix + ivory specular lands on salmon/pink
  (zoom-torso chest, mixed-front quads). Fine as a brand choice, but it should match the chips/legend; check one swatch
  side by side and nudge the shader albedo multiplier so the rendered "Overreached" equals the legend red.

## Reset view: which path is live
- `BodyScan.kt:539` `var resetKey by remember { mutableStateOf(0) }`; `:572` the GlassPill does `resetKey++; sheet = null`;
  `:564-565` passes `resetKey = resetKey` into `BodyFigure3D`.
- `Body3D.kt` `BodyFigure3D` passes it straight to `BodyWebView(..., resetKey = resetKey)`.
- `BodyWeb.kt` `LaunchedEffect(resetKey) { if (resetKey != firstReset[0]) { ...; host.js("PulseBody.resetView()") } }` →
  `main.js:415 resetView()` animates yaw to the nearest front multiple of 2π, pitch 0.06, `dist0`, `ty0`.
- `grep "key("` in BodyScan.kt / Body3D.kt / BodyWeb.kt finds **no** `key(resetKey)` wrapper. **The param path is the live
  one; the integrator's `key(resetKey)` approach is not in the code.** Good: a `key()` would have torn down the
  AndroidView (`onRelease` → `destroy()`) and reloaded the 7.4 MB GLB + recompiled 23 programs on every tap.
- Reset does **not** reload the WebView: the AndroidView factory runs once (stable `remember { BodyWebHost() }`), and
  `mode` is `remember(forceBaked)`. The 7D/30D toggle also only re-pushes heat (`remember(scan)` → `LaunchedEffect(heat)`).
- Caveats: a Reset tapped before `pageUp` is dropped by `js()` (harmless); M5 (auto-rotate resumes at once); S3 (no-op on
  the baked fallback).

## Xiaomi HyperOS: ways the live view could fail or fall back
Ordered by risk. "Silent" means the user sees no reason.
1. **Silent blank, no fallback** (M3): RGBA16F/MSAA target not renderable, or a shader that fails to compile on the driver,
   while `ready` still fires. The highest risk, because nothing records it in Data check either.
2. **Renderer process killed** (HyperOS is aggressive with background and cached processes; a WebView auto-update from the
   Play Store does it too). `onRenderProcessGone` → baked with "renderer process gone". Both WebViews (card + page) share
   one renderer, so **both** go baked, and `failure` is held in composition with no retry, so the card stays "Still image ·
   3D off" for the session. Fix: on `ON_RESUME` after a renderer-gone failure, retry once by bumping an `attempt` key
   around `BodyWebView` (this is the one place `key()` is right).
3. **WebGL context lost** (GPU memory pressure: two contexts with big MSAA composers during the Today→Body transform) →
   `fail('WebGL context lost')` → baked for the session. Fix: handle `webglcontextrestored` (rebuild composer and
   materials) before failing; fail only if not restored within ~2 s. S5 shrinks the memory that triggers it.
4. **Timeouts on a cold first launch.** JS fails at 20 s *wall clock* from script start (`now - loadT0 > 20000`), counting
   time the app spent paused, while Kotlin counts only resumed time (25 s). A user who opens Body scan and switches away
   during the first load can come back to a false "model load timed out". Also meshopt decode + `renderer.compile` of 23
   programs on a cold Mali shader cache can approach 20 s on budget phones. Fix: count only visible time in JS (accumulate
   dt while `!paused`), raise both to ~35 s, and use `renderer.compileAsync` (KHR_parallel_shader_compile).
5. **Force dark.** HyperOS has a per-app "dark mode for third-party apps". The page background is transparent so the risk is
   low, but turn it off explicitly: `WebSettingsCompat.setAlgorithmicDarkeningAllowed(settings, false)` (webkit 1.14 is on
   the classpath) so tinted greys can't shift.
6. **GPU blocklist / no WebGL** → `fail('WebGL unavailable')` → baked with a visible reason. This one is not silent: fine.
7. Not a risk: `isRobolectric()` checks `Build.FINGERPRINT` for "robolectric", and no persisted flag gates WEB any more
   (Body3D.kt `mode()`), so the old sticky gl2_* problem can't recur.
To verify on the phone: Data check › 3D body rows plus `adb logcat -s PulseBodyWeb` (`ready … webgl2=`, `perf avg …`), and
`chrome://inspect` (debuggable builds enable `setWebContentsDebuggingEnabled`).

## Re-shoot list after fixes
1. calib (day-2) with the **real heatColor** (front/back) and a Light vs No-data split image.
2. Selected quads / hamstrings / upper back (heat hue must survive selection).
3. Zoom torso (organs and edges).
4. One live composite in app chrome (calibrated + day-2).
5. Low path front.
Target: every row ≥ 8.
