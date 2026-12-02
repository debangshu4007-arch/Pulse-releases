package com.deb.pulse.ui.v111

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * v1.1.1 (ui): the Activities library art must sit inside its vector viewport (the generated act_art_* paths ran past
 * the right / bottom edge, so the art was cut by the card). Conservative check: every on-curve and control point,
 * after the group translate, lies in [0, viewport].
 */
class ActArtFitTest {
    private val dir = listOf("src/main/res/drawable", "app/src/main/res/drawable").map(::File).first { it.isDirectory }

    @Test fun everyArtFitsItsViewport() {
        val files = dir.listFiles { f -> f.name.startsWith("act_art_") }!!.sortedBy { it.name }
        assertTrue(files.size >= 6)
        files.forEach { f ->
            val s = f.readText()
            val vw = Regex("viewportWidth=\"([0-9.]+)\"").find(s)!!.groupValues[1].toFloat()
            val vh = Regex("viewportHeight=\"([0-9.]+)\"").find(s)!!.groupValues[1].toFloat()
            val tx = Regex("translateX=\"(-?[0-9.]+)\"").find(s)?.groupValues?.get(1)?.toFloat() ?: 0f
            val ty = Regex("translateY=\"(-?[0-9.]+)\"").find(s)?.groupValues?.get(1)?.toFloat() ?: 0f
            val b = FloatArray(4) { if (it < 2) Float.MAX_VALUE else -Float.MAX_VALUE }
            Regex("pathData=\"([^\"]+)\"").findAll(s).forEach { m -> bounds(m.groupValues[1], b) }
            val (x0, y0, x1, y1) = listOf(b[0] + tx, b[1] + ty, b[2] + tx, b[3] + ty)
            assertTrue("${f.name}: x $x0..$x1 in 0..$vw", x0 >= -0.5f && x1 <= vw + 0.5f)
            assertTrue("${f.name}: y $y0..$y1 in 0..$vh", y0 >= -0.5f && y1 <= vh + 0.5f)
            // and the art still fills its box (same look, not shrunk): at least 85 % of the larger side
            assertTrue("${f.name} fills", maxOf(x1 - x0, y1 - y0) >= 0.85f * maxOf(vw, vh))
        }
    }

    /** Points of an SVG path (absolute and relative M L H V C S Q T Z; arcs by end point) into [b] = minX, minY, maxX, maxY. */
    private fun bounds(d: String, b: FloatArray) {
        val tok = Regex("[MmLlHhVvCcSsQqTtAaZz]|-?(?:[0-9]+\\.?[0-9]*|\\.[0-9]+)(?:[eE][-+]?[0-9]+)?").findAll(d).map { it.value }.toList()
        var i = 0; var cmd = 'M'; var x = 0f; var y = 0f; var sx = 0f; var sy = 0f
        fun num() = tok[i++].toFloat()
        fun add(px: Float, py: Float) { b[0] = minOf(b[0], px); b[1] = minOf(b[1], py); b[2] = maxOf(b[2], px); b[3] = maxOf(b[3], py) }
        while (i < tok.size) {
            if (tok[i][0].isLetter()) cmd = tok[i++][0]
            val rel = cmd.isLowerCase()
            val ox = if (rel) x else 0f; val oy = if (rel) y else 0f
            when (cmd.uppercaseChar()) {
                'Z' -> { x = sx; y = sy; continue }
                'M' -> { x = ox + num(); y = oy + num(); sx = x; sy = y; add(x, y); cmd = if (rel) 'l' else 'L' }
                'L', 'T' -> { x = ox + num(); y = oy + num(); add(x, y) }
                'H' -> { x = ox + num(); add(x, y) }
                'V' -> { y = oy + num(); add(x, y) }
                'C' -> { repeat(2) { add(ox + num(), oy + num()) }; x = ox + num(); y = oy + num(); add(x, y) }
                'S', 'Q' -> { add(ox + num(), oy + num()); x = ox + num(); y = oy + num(); add(x, y) }
                'A' -> { repeat(5) { num() }; x = ox + num(); y = oy + num(); add(x, y) }
            }
        }
    }
}
