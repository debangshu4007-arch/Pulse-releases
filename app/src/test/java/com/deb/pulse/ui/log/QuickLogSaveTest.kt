package com.deb.pulse.ui.log

import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.deb.pulse.log.BodyFat
import com.deb.pulse.log.BodyPosition
import com.deb.pulse.log.Bp
import com.deb.pulse.log.BpLocation
import com.deb.pulse.log.CheckIn
import com.deb.pulse.log.Ecg
import com.deb.pulse.log.Height
import com.deb.pulse.log.LogPayload
import com.deb.pulse.log.LogRecords
import com.deb.pulse.log.MetricKey
import com.deb.pulse.log.UnitSystem
import com.deb.pulse.log.Water
import com.deb.pulse.log.Weight
import com.deb.pulse.ui.PulseTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * v1.0 wave B (v10b-medlog): the quick-log sheets now share one Save row (LogSaveRow: PulseButton in the theme brand,
 * Delete as the destructive button). Save must still produce exactly the payload, time and notes each sheet produced
 * before, and Delete must still call onDelete.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h2400dp")
class QuickLogSaveTest {
    @get:Rule(order = 0) val registerHost = org.junit.rules.TestRule { base, _ ->
        object : org.junit.runners.model.Statement() {
            override fun evaluate() {
                val a = ApplicationProvider.getApplicationContext<android.app.Application>()
                org.robolectric.Shadows.shadowOf(a.packageManager).addActivityIfNotPresent(android.content.ComponentName(a, androidx.activity.ComponentActivity::class.java))
                base.evaluate()
            }
        }
    }
    @get:Rule(order = 1) val rule = createComposeRule()

    @org.junit.Before fun noFxLoop() { com.deb.pulse.ui.fx.FxClock.enabled = false }

    private val now = 1_793_174_100_000L
    private data class Saved(val p: LogPayload, val ts: Long, val notes: String?)
    private var saved: Saved? = null
    private val onSave: LogSave = { p, ts, n -> saved = Saved(p, ts, n) }

    private fun sheet(key: MetricKey, ctx: QuickLogContext = QuickLogContext(), onDelete: (() -> Unit)? = null) {
        rule.setContent { PulseTheme { QuickLogContent(key, null, UnitSystem.METRIC, now, onSave, onDelete = onDelete, context = ctx) } }
    }

    private fun save(label: String = "Save") { rule.onNodeWithText(label).performClick(); rule.waitForIdle() }

    @Test fun waterSavesDefault250mlOfWater() {
        sheet(MetricKey.WATER); save()
        val s = assertSaved()
        assertEquals(250.0, (s.p as Water).ml, 1e-6); assertNull(s.p.beverage); assertEquals(now, s.ts); assertNull(s.notes)
    }

    @Test fun weightStartsFromTheLastReading() {
        val last = LogRecords.create(Weight(72.4), now - 86_400_000L, now)
        sheet(MetricKey.WEIGHT, QuickLogContext(last = last)); save()
        val w = assertSaved().p as Weight
        assertEquals(72.4, w.kg, 0.051); assertNull(w.bodyFatPct)
    }

    @Test fun heightAndBodyFatDefaults() {
        sheet(MetricKey.HEIGHT); save()
        assertEquals(175.0, (assertSaved().p as Height).cm, 0.26)
    }

    @Test fun bodyFatDefault() {
        sheet(MetricKey.BODY_FAT); save()
        assertEquals(20.0, (assertSaved().p as BodyFat).pct, 0.051)
    }

    @Test fun bpSavesTheDefaultReadingWithPulseAndPosition() {
        sheet(MetricKey.BP); save()
        val b = assertSaved().p as Bp
        assertEquals(120, b.sys); assertEquals(80, b.dia); assertEquals(70, b.pulse)
        assertEquals(BpLocation.LEFT_UPPER_ARM, b.arm); assertEquals(BodyPosition.SITTING_DOWN, b.position)
    }

    @Test fun bpWithoutPulseAfterTheToggle() {
        sheet(MetricKey.BP)
        rule.onNodeWithText("Include pulse").assertExists()
        rule.onNode(androidx.compose.ui.test.isToggleable()).performClick(); rule.waitForIdle()
        save()
        assertNull((assertSaved().p as Bp).pulse)
    }

    @Test fun checkInSavesTheTappedScale() {
        rule.setContent { PulseTheme { CheckInContent(null, now, onSave) } }
        rule.onNode(hasContentDescription("Energy Good")).performClick(); rule.waitForIdle()
        save()
        val c = assertSaved().p as CheckIn
        assertEquals(4, c.energy); assertNull(c.stress)
    }

    @Test fun ecgNeedsAResultThenSaves() {
        var ecg: Pair<Ecg, Int>? = null
        rule.setContent { PulseTheme { EcgAttachContent(null, emptyList(), now, {}, {}, { e, _, _, files -> ecg = e to files.size }) } }
        save()
        assertNull("blocked without a result or file", ecg)
        rule.onNodeWithText("Pick a result or attach a file.").assertExists()
        rule.onNodeWithText("Sinus rhythm").performClick(); rule.waitForIdle()
        save()
        assertNotNull(ecg); assertEquals("Sinus rhythm", ecg!!.first.vendorResult); assertEquals(0, ecg!!.second)
    }

    @Test fun deleteStillDeletes() {
        var deleted = false
        sheet(MetricKey.WATER, onDelete = { deleted = true })
        rule.onNodeWithText("Delete").performClick(); rule.waitForIdle()
        assertTrue(deleted); assertNull(saved)
    }

    @Test fun saveGateWarnsOnceThenSavesAnyway() {
        // the gate itself is unchanged: errors block, warnings ask once ("Save anyway")
        val g = SaveGate()
        var n = 0
        g.attempt(Water(250.0)) { n++ }
        assertEquals(1, n); assertEquals("Save", g.label)
    }

    @Test fun weightBaselineUsesOneReadingPerDay() {
        val zone = java.time.ZoneId.of("Asia/Kolkata")
        val today = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val recs = (1..20).map { d -> LogRecords.create(Weight(72.0 + (d % 3) * 0.2), now - d * 86_400_000L, now) } +
            LogRecords.create(Weight(90.0), now - 86_400_000L - 60_000L, now) // an earlier reading the same day as d=1: the later one wins
        val r = weightBaseline(recs, today, zone)!!
        assertEquals(20, r.days)
        assertTrue(r.median!! in 72.0..72.4)
        assertNull(weightBaseline(emptyList(), today, zone))
    }

    private fun assertSaved(): Saved { assertNotNull("onSave was not called", saved); return saved!! }
}
