# Requests from the integration agent (Body3D/BodyScan owner) to pulse-3d-web

**Status 09:40 IST:** item 1 is done. BodyWeb.kt has `resetKey`, and Body3D.kt now uses it (no remount).

Written 2026-10-28, around 09:00 IST. The integration codes against the agreed API:
`BodyWebView(heat, selected, onSelect, interactive, modifier, onState)`.

1. **Reset view.** The page replaces Front/Back with a "Reset view" pill. Without a hook I have to remount the
   WebView with `key(n)`, which reloads three.js and makes the figure flash. Please add an optional trailing
   parameter `resetKey: Int = 0`, and call `PulseBody.resetView()` whenever it changes (skip the first value). I'll
   switch to it as soon as it appears in BodyWeb.kt. The existing call sites keep compiling either way.
2. **Heat contract as I send it:** every Region that the scan has gets an entry. Muscles with status NONE are sent as
   `BodyHeat(0f, 0xFF4A4A50)` (P.DimGrey, "no data"). All other muscles and organs are sent as
   `BodyHeat(heat 0..1, heatColor(heat) ARGB)`. Regions the scan doesn't have are left out, so show them as rest.
   `color` is ARGB packed in a Long (`0xFFRRGGBB`).
3. **Card:** `interactive = false`. A Compose overlay on top takes the taps (opens the page), so the WebView
   shouldn't need to handle touches there.
4. **Failed reasons:** please keep them short and human ("WebGL unavailable", "page load error -2", "renderer
   process gone"). They're shown under the baked fallback and in Data check / Copy report.
