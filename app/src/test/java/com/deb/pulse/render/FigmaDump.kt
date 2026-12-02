package com.deb.pulse.render

import android.graphics.Bitmap
import android.graphics.Paint
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.InspectableValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsConfiguration
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontListFontFamily
import androidx.compose.ui.text.font.ResourceFont
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.TextUnitType
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Figma export (roadmap/figma/FIGMA.md): walks the Compose LayoutNode tree of a rendered screen and writes a raw JSON
 * dump (bounds, modifiers via the inspector, measure policies, semantics text + resolved text styles). work/figma/pack.py
 * turns the raw dump + the two window captures (normal and text-less) into the importer JSON + PNG assets.
 *
 * Everything is reflection / inspector based so no app code changes: LayoutNode is internal, its children come from
 * `getChildren$ui_release`; modifier values come from `InspectableValue` (needs isDebugInspectorInfoEnabled); custom
 * draw modifiers are identified by the class name of their draw lambda (e.g. `com.deb.pulse.ui.fx.FxKt$glass$…`).
 */
object FigmaDump {
    var resName: (Int) -> String = { it.toString() }

    fun hex(c: Color): String = "#%08X".format(c.toArgb())

    private fun children(n: Any): List<Any> = runCatching {
        @Suppress("UNCHECKED_CAST")
        (n.javaClass.getMethod("getChildren\$ui_release").invoke(n) as List<Any>)
    }.getOrDefault(emptyList())

    /** Dumps the tree under [root] (px; [density] to convert). */
    fun dump(root: LayoutInfo, density: Density, w: Int, h: Int): JSONObject {
        var count = 0
        fun walk(n: Any, path: String, depth: Int): JSONObject? {
            val li = n as LayoutInfo
            if (!li.isPlaced) return null
            val c = li.coordinates
            if (!c.isAttached) return null
            count++
            val o = JSONObject()
            val p = c.positionInRoot()
            o.put("id", path)
            o.put("x", p.x.toDouble()); o.put("y", p.y.toDouble())
            o.put("w", c.size.width); o.put("h", c.size.height)
            runCatching { li.javaClass.getMethod("getSemanticsId").invoke(li) }.getOrNull()?.let { o.put("sid", it) }
            // measure policy (Row / Column / Box / custom) with its simple fields (arrangements, alignments)
            runCatching {
                val mp = li.javaClass.getMethod("getMeasurePolicy").invoke(li)
                if (mp != null) o.put("policy", describeObject(mp, density, 1))
            }
            // modifiers
            val mods = JSONArray()
            runCatching {
                for (mi in li.getModifierInfo()) {
                    val m = mi.modifier
                    val mo = JSONObject()
                    mo.put("cls", m.javaClass.name)
                    val mc = mi.coordinates
                    if (mc.isAttached) {
                        val mp = mc.positionInRoot()
                        mo.put("x", mp.x.toDouble()); mo.put("y", mp.y.toDouble()); mo.put("w", mc.size.width); mo.put("h", mc.size.height)
                    }
                    val sz = Size(mc.size.width.toFloat(), mc.size.height.toFloat())
                    if (m is InspectableValue) {
                        runCatching { m.nameFallback }.getOrNull()?.let { mo.put("name", it) }
                        runCatching { m.valueOverride }.getOrNull()?.let { mo.put("value", enc(it, density, sz)) }
                        val props = JSONObject()
                        runCatching { m.inspectableElements.forEach { e -> props.put(e.name, enc(e.value, density, sz)) } }
                        if (props.length() > 0) mo.put("props", props)
                    }
                    // lambdas held by the element (draw lambdas name the function that draws)
                    val lam = JSONArray()
                    var k: Class<*>? = m.javaClass
                    while (k != null && k != Any::class.java) {
                        for (f in k.declaredFields) {
                            if (java.lang.reflect.Modifier.isStatic(f.modifiers)) continue
                            runCatching {
                                f.isAccessible = true
                                val v = f.get(m)
                                if (v is Function<*>) lam.put(f.name + "=" + v.javaClass.name)
                                else if (v is Shape && !mo.has("shape")) mo.put("shape", encShape(v, density, sz))
                            }
                        }
                        k = k.superclass
                    }
                    if (lam.length() > 0) mo.put("lambdas", lam)
                    mods.put(mo)
                }
            }
            if (mods.length() > 0) o.put("mods", mods)
            // semantics
            runCatching {
                val cfg = li.javaClass.getMethod("getSemanticsConfiguration").invoke(li) as SemanticsConfiguration?
                if (cfg != null) o.put("sem", encSem(cfg, density))
            }
            val kids = JSONArray()
            children(n).forEachIndexed { i, ch -> walk(ch, "$path.$i", depth + 1)?.let { kids.put(it) } }
            if (kids.length() > 0) o.put("children", kids)
            return o
        }
        val tree = walk(root, "0", 0) ?: JSONObject()
        return JSONObject().put("density", density.density.toDouble()).put("fontScale", density.fontScale.toDouble())
            .put("width", w).put("height", h).put("nodes", count).put("root", tree)
    }

    private fun encSem(cfg: SemanticsConfiguration, d: Density): JSONObject {
        val s = JSONObject()
        cfg.getOrNull(SemanticsProperties.Text)?.let { l -> s.put("text", JSONArray(l.map { it.text })) }
        cfg.getOrNull(SemanticsProperties.EditableText)?.let { s.put("editable", it.text) }
        cfg.getOrNull(SemanticsProperties.ContentDescription)?.let { s.put("desc", JSONArray(it)) }
        cfg.getOrNull(SemanticsProperties.TestTag)?.let { s.put("tag", it) }
        cfg.getOrNull(SemanticsProperties.Role)?.let { s.put("role", it.toString()) }
        cfg.getOrNull(SemanticsProperties.Heading)?.let { s.put("heading", true) }
        if (cfg.getOrNull(SemanticsActions.OnClick) != null) s.put("click", true)
        cfg.getOrNull(SemanticsProperties.ToggleableState)?.let { s.put("toggle", it.toString()) }
        cfg.getOrNull(SemanticsProperties.Selected)?.let { s.put("selected", it) }
        cfg.getOrNull(SemanticsProperties.ProgressBarRangeInfo)?.let { s.put("progress", it.current.toDouble()) }
        cfg.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.let { act ->
            val out = mutableListOf<TextLayoutResult>()
            runCatching { act.invoke(out) }
            out.firstOrNull()?.let { s.put("layout", encText(it, d)) }
        }
        return s
    }

    private fun encText(r: TextLayoutResult, d: Density): JSONObject {
        val t = JSONObject()
        val inp = r.layoutInput
        val st = inp.style
        t.put("text", inp.text.text)
        t.put("w", r.size.width); t.put("h", r.size.height)
        t.put("lines", r.lineCount)
        t.put("maxLines", inp.maxLines)
        t.put("overflow", inp.overflow.toString())
        t.put("softWrap", inp.softWrap)
        t.put("hasOverflow", r.hasVisualOverflow)
        t.put("cWidth", inp.constraints.maxWidth)
        val ls = JSONArray()
        for (i in 0 until r.lineCount) {
            ls.put(JSONObject().put("s", r.getLineStart(i)).put("e", r.getLineEnd(i, true)).put("l", r.getLineLeft(i).toDouble())
                .put("r", r.getLineRight(i).toDouble()).put("t", r.getLineTop(i).toDouble()).put("b", r.getLineBottom(i).toDouble())
                .put("base", r.getLineBaseline(i).toDouble()).put("ell", r.isLineEllipsized(i)))
        }
        t.put("lineBoxes", ls)
        t.put("style", JSONObject().apply {
            put("family", fam(st.fontFamily))
            put("weight", st.fontWeight?.weight ?: 400)
            st.fontStyle?.let { put("italic", it.toString().contains("Italic")) }
            put("size", tu(st.fontSize))
            put("letterSpacing", tu(st.letterSpacing))
            put("lineHeight", tu(st.lineHeight))
            put("color", if (st.color != Color.Unspecified) hex(st.color) else JSONObject.NULL)
            st.brush?.let { put("brush", encBrush(it)) }
            put("align", st.textAlign.toString())
            st.fontFeatureSettings?.let { put("features", it) }
            st.textDecoration?.let { put("decoration", it.toString()) }
            st.shadow?.let { sh -> put("shadow", JSONObject().put("color", hex(sh.color)).put("blur", sh.blurRadius.toDouble()).put("x", sh.offset.x.toDouble()).put("y", sh.offset.y.toDouble())) }
            put("alpha", st.alpha.toDouble())
        })
        val spans = JSONArray()
        inp.text.spanStyles.forEach { sp ->
            val s = sp.item
            spans.put(JSONObject().put("s", sp.start).put("e", sp.end).apply {
                if (s.color != Color.Unspecified) put("color", hex(s.color))
                s.fontWeight?.let { put("weight", it.weight) }
                if (s.fontSize != TextUnit.Unspecified) put("size", tu(s.fontSize))
                s.fontFamily?.let { put("family", fam(it)) }
                if (s.letterSpacing != TextUnit.Unspecified) put("letterSpacing", tu(s.letterSpacing))
                s.brush?.let { put("brush", encBrush(it)) }
            })
        }
        if (spans.length() > 0) t.put("spans", spans)
        return t
    }

    private fun tu(u: TextUnit): Any = when (u.type) {
        TextUnitType.Sp -> JSONObject().put("sp", u.value.toDouble())
        TextUnitType.Em -> JSONObject().put("em", u.value.toDouble())
        else -> JSONObject.NULL
    }

    fun fam(f: FontFamily?): Any {
        if (f == null) return JSONObject.NULL
        if (f is FontListFontFamily) {
            val names = f.fonts.mapNotNull { (it as? ResourceFont)?.resId?.let(resName) }.distinct()
            return JSONArray(names)
        }
        return f.toString()
    }

    fun encBrush(b: Brush): JSONObject {
        val o = JSONObject().put("cls", b.javaClass.simpleName)
        if (b is SolidColor) return o.put("color", hex(b.value))
        var k: Class<*>? = b.javaClass
        while (k != null && k != Any::class.java) {
            for (f in k.declaredFields) {
                if (java.lang.reflect.Modifier.isStatic(f.modifiers)) continue
                runCatching {
                    f.isAccessible = true
                    val v = f.get(b)
                    when {
                        f.name == "colors" && v is List<*> -> o.put("colors", JSONArray(v.map { hex(it as Color) }))
                        f.name == "stops" && v is List<*> -> o.put("stops", JSONArray(v.map { (it as Float).toDouble() }))
                        f.type == java.lang.Long.TYPE -> o.put(f.name, f.getLong(b)) // packed Offset (start/end/center)
                        v is Number -> o.put(f.name, v.toDouble())
                        else -> {}
                    }
                }
            }
            k = k.superclass
        }
        return o
    }

    fun encShape(s: Shape, d: Density, size: Size): JSONObject {
        val o = JSONObject().put("cls", s.javaClass.name)
        // SquircleShape(r: Dp): Figma corner smoothing
        if (s.javaClass.simpleName == "SquircleShape") {
            runCatching {
                val f = s.javaClass.getDeclaredField("r"); f.isAccessible = true
                o.put("squircleDp", f.getFloat(s).toDouble())
            }
        }
        if (size.width > 0 && size.height > 0) runCatching {
            when (val ol = s.createOutline(size, LayoutDirection.Ltr, d)) {
                is Outline.Rectangle -> o.put("outline", "rect")
                is Outline.Rounded -> {
                    val rr = ol.roundRect
                    o.put("outline", "rounded")
                    o.put("radii", JSONArray(listOf(rr.topLeftCornerRadius.x, rr.topRightCornerRadius.x, rr.bottomRightCornerRadius.x, rr.bottomLeftCornerRadius.x).map { it.toDouble() }))
                }
                is Outline.Generic -> o.put("outline", "generic")
            }
        }
        return o
    }

    /** JSON-friendly inspector value. */
    fun enc(v: Any?, d: Density, size: Size): Any = when (v) {
        null -> JSONObject.NULL
        is Boolean, is String -> v
        is Number -> v.toDouble().let { if (it.isNaN() || it.isInfinite()) it.toString() else it }
        is Dp -> JSONObject().put("dp", v.value.toDouble().let { if (it.isNaN()) 0.0 else it })
        is Color -> JSONObject().put("color", hex(v))
        is TextUnit -> tu(v)
        is Brush -> encBrush(v)
        is Shape -> encShape(v, d, size)
        is Enum<*> -> v.name
        is Function<*> -> JSONObject().put("fn", v.javaClass.name)
        is androidx.compose.ui.unit.DpSize -> JSONObject().put("wdp", v.width.value.toDouble()).put("hdp", v.height.value.toDouble())
        is androidx.compose.foundation.layout.PaddingValues -> JSONObject()
            .put("start", v.calculateLeftPadding(LayoutDirection.Ltr).value.toDouble()).put("top", v.calculateTopPadding().value.toDouble())
            .put("end", v.calculateRightPadding(LayoutDirection.Ltr).value.toDouble()).put("bottom", v.calculateBottomPadding().value.toDouble())
        else -> JSONObject().put("cls", v.javaClass.name).put("str", v.toString().take(160))
    }

    /** Shallow description of a measure policy / arrangement object (class + simple fields, nested arrangements). */
    fun describeObject(o: Any, d: Density, depth: Int): JSONObject {
        val j = JSONObject().put("cls", o.javaClass.name)
        if (depth > 2) return j
        var k: Class<*>? = o.javaClass
        while (k != null && k != Any::class.java) {
            for (f in k.declaredFields) {
                if (java.lang.reflect.Modifier.isStatic(f.modifiers)) continue
                runCatching {
                    f.isAccessible = true
                    val v = f.get(o)
                    when {
                        v == null -> {}
                        v is Number || v is Boolean || v is String -> j.put(f.name, v)
                        v is Enum<*> -> j.put(f.name, v.name)
                        v.javaClass.name.startsWith("androidx.compose.foundation.layout.Arrangement") ||
                            v.javaClass.name.startsWith("androidx.compose.ui.Alignment") ||
                            v.javaClass.name.startsWith("androidx.compose.ui.BiasAlignment") ||
                            v.javaClass.name.contains("CrossAxisAlignment") -> j.put(f.name, describeObject(v, d, depth + 1).put("str", v.toString().take(120)))
                        else -> j.put(f.name, v.javaClass.name)
                    }
                }
            }
            k = k.superclass
        }
        return j
    }

    // ----------------------------------------------------------------------------------------- captures

    /** A software canvas that drops every text draw: the "plate" under live Figma text. */
    class NoTextCanvas(b: Bitmap) : android.graphics.Canvas(b) {
        override fun drawText(text: CharArray, index: Int, count: Int, x: Float, y: Float, paint: Paint) {}
        override fun drawText(text: String, x: Float, y: Float, paint: Paint) {}
        override fun drawText(text: String, start: Int, end: Int, x: Float, y: Float, paint: Paint) {}
        override fun drawText(text: CharSequence, start: Int, end: Int, x: Float, y: Float, paint: Paint) {}
        override fun drawTextRun(text: CharArray, index: Int, count: Int, contextIndex: Int, contextCount: Int, x: Float, y: Float, isRtl: Boolean, paint: Paint) {}
        override fun drawTextRun(text: CharSequence, start: Int, end: Int, contextStart: Int, contextEnd: Int, x: Float, y: Float, isRtl: Boolean, paint: Paint) {}
        override fun drawTextRun(text: android.graphics.text.MeasuredText, start: Int, end: Int, contextStart: Int, contextEnd: Int, x: Float, y: Float, isRtl: Boolean, paint: Paint) {}
        override fun drawTextOnPath(text: CharArray, index: Int, count: Int, path: android.graphics.Path, hOffset: Float, vOffset: Float, paint: Paint) {}
        override fun drawTextOnPath(text: String, path: android.graphics.Path, hOffset: Float, vOffset: Float, paint: Paint) {}
        override fun drawGlyphs(glyphIds: IntArray, glyphIdOffset: Int, positions: FloatArray, positionOffset: Int, glyphCount: Int, font: android.graphics.fonts.Font, paint: Paint) {}
    }

    fun save(b: Bitmap, f: File) { f.parentFile?.mkdirs(); f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
}
