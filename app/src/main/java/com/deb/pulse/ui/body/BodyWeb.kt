package com.deb.pulse.ui.body

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Color as AColor
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewFeature
import kotlin.math.abs
import com.deb.pulse.train.Region
import org.json.JSONObject
import java.io.ByteArrayInputStream

/**
 * v0.8.3 live body: a three.js renderer (assets/body/web, bundled offline: no CDN, no network) in a WebView, served
 * through [WebViewAssetLoader] at https://appassets.androidplatform.net/assets/… (no file:// access).
 *
 * The page renders assets/body/pulse_body.glb with orbit (one finger, 360° yaw + limited tilt, inertia), pinch zoom,
 * double-tap reset/flip, tap-to-pick (raycast → [onSelect]), per-region heat, bloom, idle auto-rotate.
 *
 * Robustness: WebView creation, page load, WebGL and model errors, a timeout-free "ready" handshake and a renderer
 * crash ([WebViewClient.onRenderProcessGone] returns true) all end in [BodyWebState.Failed] with a short human reason;
 * the caller shows the baked figure. The WebView is destroyed when this leaves composition.
 *
 * Bridge: JS → Kotlin `PulseBridge.post(json)` {type: ready|select|error|perf|log|view}; Kotlin → JS
 * `PulseBody.setHeat/setSelected/setInteractive/setTheme/pause/resume/resetView` (see body3d/web-src/main.js).
 */
/** [noData]: the muscle has no signal at all (status NONE); the page shows it in its own dim grey, distinct from rest. */
data class BodyHeat(val level: Float, val color: Long, val noData: Boolean = false)

sealed interface BodyWebState {
    data object Loading : BodyWebState
    data object Ready : BodyWebState
    data class Failed(val reason: String) : BodyWebState
}

/** Colours handed to the page (ARGB longs). Defaults match the Pulse X-ray palette. */
data class BodyWebTheme(
    val rest: Long = 0xFF171A28, val rim: Long = 0xFF8A96D8, val bone: Long = 0xFFA8A293,
    val boneRim: Long = 0xFFBFE9FF, val ground: Long = 0xFF5B6CFF,
) { companion object { val Default = BodyWebTheme() } }

object BodyWebAssets {
    const val HOST = "appassets.androidplatform.net"
    const val PAGE = "https://$HOST/assets/body/web/index.html"
    const val TAG = "PulseBodyWeb"
}

/**
 * The live figure. [interactive] = the Body page (gestures on); false = Today card (auto-rotate, no touches: the caller
 * overlays its own click target). [resetKey]: bump to animate the camera back to the front view without reloading.
 */
@Composable
fun BodyWebView(
    heat: Map<Region, BodyHeat>,
    selected: Region?,
    onSelect: (Region?) -> Unit,
    interactive: Boolean,
    modifier: Modifier = Modifier,
    onState: (BodyWebState) -> Unit = {},
    resetKey: Int = 0,
    theme: BodyWebTheme = BodyWebTheme.Default,
    /** v1.0: keep the WebView (no reload) but don't draw it, e.g. while a container transform morphs its parent:
     *  a WebView draw functor ignores the transform's rounded path clip, DstIn mask and offscreen layer. */
    hidden: Boolean = false,
) {
    val ctx = LocalContext.current
    val inspection = LocalInspectionMode.current
    val onSelectNow by rememberUpdatedState(onSelect)
    val onStateNow by rememberUpdatedState(onState)
    val interactiveNow by rememberUpdatedState(interactive)
    val host = remember { BodyWebHost() }
    host.onSelect = { onSelectNow(it) }
    host.onState = { onStateNow(it) }

    if (inspection) {
        // Previews / Robolectric: no WebView. Report it so the caller shows the baked figure.
        LaunchedEffect(Unit) { onStateNow(BodyWebState.Failed("preview")) }
        androidx.compose.foundation.layout.Box(modifier)
        return
    }

    // Pause the page whenever the figure is off screen (Today card scrolled away, page under another screen): saves
    // battery and GPU memory. Lifecycle pause is handled separately below; the host combines both.
    val rootView = LocalView.current
    AndroidView(
        modifier = modifier.onGloballyPositioned { lc ->
            val b = lc.boundsInWindow()
            val h = rootView.height.takeIf { it > 0 } ?: Int.MAX_VALUE
            val w = rootView.width.takeIf { it > 0 } ?: Int.MAX_VALUE
            host.setOnScreen(b.height > 1f && b.width > 1f && b.bottom > 0f && b.top < h && b.right > 0f && b.left < w)
        },
        factory = { c -> host.create(c) { interactiveNow } },
        update = { v -> val vis = if (hidden) View.INVISIBLE else View.VISIBLE; if (v.visibility != vis) v.visibility = vis },
        onRelease = { host.release() },
    )

    // state → page (each pushes only after the page script is up; queued state is flushed on load)
    LaunchedEffect(heat) { host.heat = heat; host.pushHeat() }
    LaunchedEffect(selected) { host.selected = selected; host.pushSelected() }
    LaunchedEffect(interactive) { host.interactive = interactive; host.pushInteractive() }
    LaunchedEffect(theme) { host.theme = theme; host.pushTheme() }
    val firstReset = remember { intArrayOf(resetKey) }
    LaunchedEffect(resetKey) { if (resetKey != firstReset[0]) { firstReset[0] = resetKey; host.js("PulseBody.resetView()") } }

    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_PAUSE -> host.setResumed(false)
                Lifecycle.Event.ON_RESUME -> host.setResumed(true)
                else -> {}
            }
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
}

/** Owns the WebView and the bridge. Main thread only, except [Bridge.post] which hops to main. */
internal class BodyWebHost {
    var onSelect: (Region?) -> Unit = {}
    var onState: (BodyWebState) -> Unit = {}
    var heat: Map<Region, BodyHeat> = emptyMap()
    var selected: Region? = null
    var interactive: Boolean = true
    var theme: BodyWebTheme = BodyWebTheme.Default

    private var web: WebView? = null
    private var pageUp = false      // index.html finished loading (PulseBody exists)
    private var done = false        // Failed reported or released: never touch the WebView again
    private var reported: BodyWebState? = null
    private val main = Handler(Looper.getMainLooper())

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    fun create(c: Context, interactiveNow: () -> Boolean): View {
        report(BodyWebState.Loading)
        val w = try {
            WebView(c)
        } catch (t: Throwable) {
            // no / updating WebView provider (MissingWebViewPackageException), or a broken one: never crash the app
            Log.w(BodyWebAssets.TAG, "WebView create failed", t)
            fail("WebView unavailable")
            return View(c)
        }
        try {
            if (c.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) WebView.setWebContentsDebuggingEnabled(true)
            w.setBackgroundColor(AColor.TRANSPARENT)
            w.overScrollMode = View.OVER_SCROLL_NEVER
            w.isVerticalScrollBarEnabled = false; w.isHorizontalScrollBarEnabled = false
            w.isHapticFeedbackEnabled = false
            // HyperOS / MIUI "dark mode for third-party apps" must not re-tint the page (its greys are the design).
            runCatching { if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) WebSettingsCompat.setAlgorithmicDarkeningAllowed(w.settings, false) }
            w.settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = false
                allowFileAccess = false
                allowContentAccess = false
                setSupportZoom(false); builtInZoomControls = false; displayZoomControls = false
                mediaPlaybackRequiresUserGesture = true
                cacheMode = WebSettings.LOAD_NO_CACHE
                setGeolocationEnabled(false)
                offscreenPreRaster = false
            }
            val loader = WebViewAssetLoader.Builder().setDomain(BodyWebAssets.HOST)
                .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(c)).build()
            w.webViewClient = Client(loader)
            w.webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                    Log.d(BodyWebAssets.TAG, "js ${m.messageLevel()}: ${m.message()} (${m.sourceId()}:${m.lineNumber()})"); return true
                }
            }
            w.addJavascriptInterface(Bridge(), "PulseBridge")
            // One-finger drags orbit (yaw); the page must still scroll. Only claim the gesture from the scrolling parent
            // once it is clearly horizontal (|dx| > slop and > |dy|) or a second finger lands (pinch). A mostly-vertical
            // swipe is left to the parent, which intercepts it and scrolls the page (the page gets a pointercancel).
            val slop = ViewConfiguration.get(c).scaledTouchSlop
            var downX = 0f; var downY = 0f; var claimed = false
            w.setOnTouchListener { v, e ->
                if (!interactiveNow()) return@setOnTouchListener true   // card: swallow, the caller's overlay handles clicks
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; claimed = false }
                    MotionEvent.ACTION_POINTER_DOWN -> { claimed = true; v.parent?.requestDisallowInterceptTouchEvent(true) }
                    MotionEvent.ACTION_MOVE -> if (!claimed && e.pointerCount == 1) {
                        val dx = abs(e.x - downX); val dy = abs(e.y - downY)
                        if (dx > slop && dx > dy) { claimed = true; v.parent?.requestDisallowInterceptTouchEvent(true) }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> claimed = false
                }
                false
            }
            web = w
            // The Today card runs the cheap path (low quality, DPR ≤ 1.25, no bloom); the page caps DPR at 1.75.
            val card = !interactiveNow()
            w.loadUrl(BodyWebAssets.PAGE + "?q=" + (if (card || lowEnd(c)) "low" else "auto") + (if (card) "&card=1" else ""))
        } catch (t: Throwable) {
            Log.w(BodyWebAssets.TAG, "WebView setup failed", t)
            fail("WebView setup error")
            runCatching { w.destroy() }
            web = null
            return View(c)
        }
        return w
    }

    fun js(script: String) {
        val w = web ?: return
        if (!pageUp || done) return
        runCatching { w.evaluateJavascript("try{if(window.PulseBody){$script}}catch(e){}", null) }
    }

    fun pushHeat() {
        val o = JSONObject()
        for ((r, h) in heat) o.put(r.name, JSONObject().put("level", h.level.coerceIn(0f, 1f).toDouble()).put("color", hex(h.color))
            .apply { if (h.noData) put("nodata", true) })
        js("PulseBody.setHeat(${JSONObject.quote(o.toString())})")
    }
    fun pushSelected() = js("PulseBody.setSelected(${selected?.let { JSONObject.quote(it.name) } ?: "null"})")
    fun pushInteractive() = js("PulseBody.setInteractive($interactive)")
    fun pushTheme() {
        val t = JSONObject().put("rest", hex(theme.rest)).put("rim", hex(theme.rim)).put("bone", hex(theme.bone))
            .put("boneRim", hex(theme.boneRim)).put("ground", hex(theme.ground))
        js("PulseBody.setTheme(${JSONObject.quote(t.toString())})")
    }
    private fun pushAll() { pushTheme(); pushInteractive(); pushHeat(); pushSelected(); if (!running) js("PulseBody.pause()") }

    private var resumed = true
    private var onScreen = true
    private var running = true
    fun setResumed(on: Boolean) { resumed = on; applyRunning() }
    fun setOnScreen(on: Boolean) { if (onScreen != on) { onScreen = on; applyRunning() } }
    private fun applyRunning() {
        // Off-screen only pauses once Ready: a page paused mid-load would never report Ready (the caller's timeout).
        val want = resumed && (onScreen || reported != BodyWebState.Ready)
        if (want == running) return
        running = want
        if (want) resume() else pause()
    }
    fun pause() { val w = web ?: return; if (done) return; js("PulseBody.pause()"); runCatching { w.onPause() } }
    fun resume() { val w = web ?: return; if (done) return; runCatching { w.onResume() }; js("PulseBody.resume()") }

    fun release() {
        val w = web ?: return
        web = null; done = true; pageUp = false
        main.removeCallbacksAndMessages(null)
        runCatching {
            w.removeJavascriptInterface("PulseBridge")
            w.stopLoading()
            w.webChromeClient = null
            (w.parent as? ViewGroup)?.removeView(w)
            w.loadUrl("about:blank")
            w.destroy()
        }
    }

    private fun report(s: BodyWebState) {
        if (reported == s || reported is BodyWebState.Failed) return
        reported = s
        onState(s)
    }

    private fun fail(reason: String) {
        if (done && reported is BodyWebState.Failed) return
        Log.w(BodyWebAssets.TAG, "failed: $reason")
        report(BodyWebState.Failed(reason))
        done = true
    }

    private inner class Client(private val loader: WebViewAssetLoader) : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val u = request.url
            if (u.host == BodyWebAssets.HOST) return loader.shouldInterceptRequest(u) ?: notFound()
            // offline and private: nothing leaves the phone
            return notFound()
        }
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true
        override fun onPageFinished(view: WebView, url: String) {
            if (done || !url.startsWith(BodyWebAssets.PAGE)) return
            pageUp = true
            pushAll()
        }
        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) main.post { fail("page load error ${error.errorCode}") }
        }
        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
            if (request.isForMainFrame) main.post { fail("page load error http ${response.statusCode}") }
            else if (request.url.path?.endsWith(".js") == true || request.url.path?.endsWith(".glb") == true)
                main.post { fail("missing asset ${request.url.lastPathSegment}") }
        }
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail?): Boolean {
            // The renderer died (OOM kill or crash). Returning true keeps the app alive; this WebView is unusable now.
            val crashed = detail?.didCrash() == true
            Log.w(BodyWebAssets.TAG, "render process gone, crashed=$crashed")
            if (web === view) {
                web = null; pageUp = false
                runCatching { (view.parent as? ViewGroup)?.removeView(view); view.destroy() }
            }
            fail(if (crashed) "renderer process crashed" else "renderer process gone")
            return true
        }
    }

    private inner class Bridge {
        @JavascriptInterface
        fun post(msg: String) {
            val o = runCatching { JSONObject(msg) }.getOrNull() ?: return
            main.post { handle(o) }
        }
    }

    private fun handle(o: JSONObject) {
        if (web == null && o.optString("type") != "error") return
        when (o.optString("type")) {
            "ready" -> { pushAll(); report(BodyWebState.Ready); applyRunning(); Log.i(BodyWebAssets.TAG, "ready ${o.optString("quality")} webgl2=${o.optBoolean("webgl2")}") }
            "select" -> {
                if (!interactive) return
                val r = o.optString("region").takeIf { it.isNotEmpty() && it != "null" }?.let { n -> runCatching { Region.valueOf(n) }.getOrNull() }
                onSelect(r)
            }
            "error" -> fail(o.optString("reason").ifBlank { "3D view error" }.take(80))
            "perf" -> Log.i(BodyWebAssets.TAG, "perf avg ${o.optDouble("avgMs")} ms/frame (${o.optString("quality")})")
            else -> Log.d(BodyWebAssets.TAG, o.optString("msg"))
        }
    }

    private fun notFound() = WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))

    companion object {
        fun hex(argb: Long): String = String.format("#%06X", argb and 0xFFFFFF)
        /** Low-RAM phones (or < 3 GB) start on the cheap path (no bloom, DPR ≤ 1.5); the page also drops to it by itself if
         *  frames average > 28 ms. */
        fun lowEnd(c: Context): Boolean = runCatching {
            val am = c.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
            am.isLowRamDevice || mi.totalMem < 3L * 1024 * 1024 * 1024
        }.getOrDefault(false)
    }
}

