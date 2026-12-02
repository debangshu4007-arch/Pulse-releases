# Pulse v0.8.3 body: critic fixes (2026-10-28)

Response to `CRITIC-v0.8.3.md`. No version bump, no APK. Format.kt / HomeScreen.kt / DetailScreen.kt untouched.

## Must-fix
| # | Fix | Where |
|---|---|---|
| M1a | Harness builds heat with the app's `heatColor` (stops #3B4BFF/#3AD6F0/#FFB347/#FF3B4E, Oklab lerp = Compose `lerp`) and the real No data payload (level 0, #4A4A50, nodata). `calib` = the real day-2 map exported by the new unit test `render/BodyHeatExportTest` (bodyHeatMap of the V082BodyRender day-2 scan: QUADS 0.227 Moderate, CALVES Moderate, HAMSTRINGS 0.159 / GLUTES 0.136 Light, everything else No data, organs HEART/LUNGS 0.30, HEAD 0.15). | web-src/harness.mjs, heat-day2.json, test/.../render/BodyHeatExportTest.kt |
| M1b | Root cause of the washed low end found: the backdrop halo sprite had `depthTest:false`, so it was added on top of the figure. It now depth-tests. Heat floor: `hot = uLive * mix(0.28, 1, smoothstep(0,1,h))`; albedo mix ≥ 0.35 for any loaded muscle, tint factor 0.5 → 0.26 as level rises. | main.js, shaders.js |
| M1c | No data has its own look: graphite albedo #2c2c31, final colour luminance-only (×0.9), rim #4A4A50. `BodyHeat.noData` is sent as `nodata:true` (JS also treats a level-0 grey as no data). | Body3D.kt bodyHeatMap, BodyWeb.kt pushHeat, main.js |
| S6 | High heat now renders the legend red (the halo was the pink). Sheen follows the heat hue. See web-light-vs-nodata.png (swatch under each figure). | main.js |
| M2 | Selection = heat-coloured fresnel boost (×1.6, pulsing), face term 0.07, white edge 0.2 (≤ 0.25), capped; +15 % albedo saturation; others 0.6 albedo / 0.35 emissive. | shaders.js, main.js |
| M3 | `ready` only after a 3×3 `readPixels` probe on the torso finds ≥ 3 opaque pixels; blank → retry on the low path → `fail('blank frame')`. Composer target RGBA16F + MSAA only with EXT_color_buffer_float/_half_float, else RGBA8 without MSAA. `renderer.debug.onShaderError` → `fail('shader compile: …')`. | main.js |
| M4 | `requestDisallowInterceptTouchEvent(true)` only once a drag is clearly horizontal (|dx| > touchSlop and > |dy|) or a 2nd finger lands; vertical swipes go to the page scroll. One-finger pitch reduced to 0.3× (tilt rides along with a horizontal drag). | BodyWeb.kt, main.js |
| M5 | `resetView()` sets lastTouch = now, auto = 0, yawVel = pitchVel = 0. Harness `behav`: auto stays 0 after Reset. | main.js |

## HyperOS risks
- Retry once: after Failed, the next real ON_RESUME bumps `attempt` and a fresh WebView is built under `key(attempt)` (the replayed ON_RESUME from addObserver is skipped).
- `webglcontextlost` → wait up to 3 s for `webglcontextrestored` (env map, halo texture, composer rebuilt) before failing. Harness `behav`: lose → restore logged, rendering continues.
- Timeouts 35 s: JS counts rendering (rAF) time only; Kotlin READY_TIMEOUT_MS 25 → 35 s (resumed time). `renderer.compileAsync` when present.
- `WebSettingsCompat.setAlgorithmicDarkeningAllowed(false)` (feature-checked).
- Today card: `?card=1` → low path (no composer/bloom), DPR ≤ 1.5 (1.25 looked visibly jaggy at the card size; 1.5 is still ~2.4× fewer pixels than device DPR 2.75). Page DPR ≤ 1.75. Auto quality decides after 45 frames (was 150). The WebView pauses when off screen (onGloballyPositioned bounds vs window; only after Ready so a paused load can't time out) and on lifecycle pause.

## Should-fix done
- S1 zoom torso: lungs ×0.55, fade behind a loaded chest and at zoom; brain and heart glows halve at zoom. Jagged serratus edges are in the mesh and were not touched.
- S2 low path: no clearcoat, wider/stronger fake rim glow (×1.3).
- S3: baked fallback honours Reset (`resetKey` → back = false); hint reads "Drag to turn · tap a muscle" on the still (BodyFigure3D `onStill`).
- S4 (partial): `integration/72-body-live-composite-day2.png` / `-calibrated.png` = transparent live figure (harness `alpha`) in the 500 dp hero slot of the 70-* renders, baked figure blurred out underneath. The calibrated one uses the harness `mixed` heat, not the real calibrated scan, so its chips don't match the figure.
- Bloom spill fades at the canvas edges (the glow showed a hard line at the WebView box top in the composite).

## Not done / notes
- Mid-ramp heat (≈0.45–0.55) is a pale mint because `heatColor` lerps cyan → amber in Oklab; a selected UPPER_BACK at 0.5 therefore still looks pale. That's the palette, not the selection (heat hue is kept); changing it would change chips/legend app-wide.
- Eye sockets / mouth at zoom, serratus "teeth": unchanged.
- LOD'd GLB for the card: not done.
- M4 and the off-screen pause can't be exercised headlessly; verify on the phone.

## Verification
- Unit suite: 374 tests, 0 failures, 133 skipped (render tests without -Ppulse.render). compileDebugKotlin OK. Logs: work/logs/t083fix3.log.
- Tap-pick harness: 11/11 (design/screens-v0.8.3/web-pick-report.json); drag, inertia, double-tap flip, pinch, empty-tap deselect all still pass.
- Renders: design/screens-v0.8.3/web-*.png, web-light-vs-nodata.png, web-card-calib.png, web-*-lowquality.png, web-contact-sheet.jpg, web-orbit.mp4/.gif/-strip.jpg.
