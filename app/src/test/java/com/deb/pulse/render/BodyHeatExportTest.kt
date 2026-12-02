package com.deb.pulse.render

import com.deb.pulse.data.DemoData
import com.deb.pulse.score.ScoreEngine
import com.deb.pulse.score.UserProfile
import com.deb.pulse.train.BodyLoad
import com.deb.pulse.train.ExerciseType
import com.deb.pulse.train.LoadStatus
import com.deb.pulse.ui.body.BodyWebHost
import com.deb.pulse.ui.body.bodyHeatMap
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/**
 * v0.8.3: exports the real day-2 (calibrating) heat map exactly as BodyWebView sends it (bodyHeatMap → level + heatColor
 * hex) so the three.js harness (work/body3d/web-src/harness.mjs) shoots the app's real palette. Plain JVM, no render flag.
 */
class BodyHeatExportTest {
    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.now(zone)

    @Test fun exportDay2HeatMap() {
        val demo = ScoreEngine.computeAll(DemoData.generate(120, zone), UserProfile(), zone).takeLast(90)
        val day2 = demo.takeLast(2).mapIndexed { i, sc -> sc.copy(steps = if (i == 0) 9400L else 4200L) }
        val scan = BodyLoad.scan(emptyList(), { null }, { ExerciseType.WEIGHT_REPS }, { it }, 72.0, today, zone, emptyList(), day2, UserProfile().maxHr, 7)
        val map = bodyHeatMap(scan)
        val o = JSONObject()
        for ((r, h) in map) {
            val l = scan.loads[r]
            o.put(r.name, JSONObject().put("level", h.level.toDouble()).put("color", BodyWebHost.hex(h.color))
                .put("status", l?.status?.label ?: "ORGAN").put("nodata", l?.status == LoadStatus.NONE && scan.organs[r] == null))
        }
        val out = File(System.getProperty("pulse.heatOut") ?: "build/pulse-heat-day2.json")
        out.parentFile?.mkdirs(); out.writeText(o.toString(1))
        assertTrue(map.isNotEmpty())
    }
}
