package com.deb.pulse.render

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.ScrollState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import com.deb.pulse.coach.MealEstimate
import com.deb.pulse.coach.MealItemEstimate
import com.deb.pulse.coach.MealTotals
import com.deb.pulse.coach.Vision
import com.deb.pulse.log.Bmi
import com.deb.pulse.log.BmiCutoffs
import com.deb.pulse.log.BodyPosition
import com.deb.pulse.log.Bp
import com.deb.pulse.log.BpLocation
import com.deb.pulse.log.CheckIn
import com.deb.pulse.log.DoseStatus
import com.deb.pulse.log.Ecg
import com.deb.pulse.log.Height
import com.deb.pulse.log.LogHistory
import com.deb.pulse.log.LogPayload
import com.deb.pulse.log.LogRecords
import com.deb.pulse.log.MealType
import com.deb.pulse.log.MetricKey
import com.deb.pulse.log.SourceType
import com.deb.pulse.log.Supplement
import com.deb.pulse.log.SupplementCategory
import com.deb.pulse.log.SupplementSchedule
import com.deb.pulse.log.UnitSystem
import com.deb.pulse.log.Water
import com.deb.pulse.log.Weight
import com.deb.pulse.ui.P
import com.deb.pulse.ui.log.CheckInContent
import com.deb.pulse.ui.log.EcgAttachContent
import com.deb.pulse.ui.log.EcgFile
import com.deb.pulse.ui.log.LogSettings
import com.deb.pulse.ui.log.MealActions
import com.deb.pulse.ui.log.MealDraft
import com.deb.pulse.ui.log.MealFlowUi
import com.deb.pulse.ui.log.MealPhoto
import com.deb.pulse.ui.log.MealPhotoFlow
import com.deb.pulse.ui.log.MealStep
import com.deb.pulse.ui.log.MetricHistoryScreen
import com.deb.pulse.ui.log.QuickLogContent
import com.deb.pulse.ui.log.QuickLogContext
import com.deb.pulse.ui.log.ScheduleEditorContent
import com.deb.pulse.ui.log.SupplementsScreen
import com.deb.pulse.ui.log.VisionGate
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.TimeZone

/**
 * v0.9 log-ui renders (design/screens-v0.9/log-ui, run with -Ppulse.renderOut=design/screens-v0.9/log-ui):
 * quick-log sheets (water, weight, BP, check-in, ECG), histories (weight + BMI with HC import, water, empty BP),
 * meal flow (pick, consent, analysing ×2 frames, review, no-vision, error, manual), supplements + schedule editor,
 * log settings. Fixed clock: Wed 28 Oct 2026 13:25 IST.
 */
@RunWith(RenderRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h900dp-xhdpi")
class V09RenderLogUi : RenderBase() {
    private val now = 1_793_174_100_000L // 2026-10-28 13:25 IST
    private val h = 3_600_000L
    private val d = 24 * h

    @Before fun tz() { TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kolkata")) }

    private fun rec(p: LogPayload, ts: Long, src: SourceType = SourceType.MANUAL, notes: String? = null) =
        if (src.isImport) LogRecords.imported(p, ts, null, 19800, src, "ref-$ts", if (src == SourceType.IMPORTED_HC) "Health Connect" else "Google Health", now)
        else LogRecords.create(p, ts, now, sourceType = src, notes = notes)

    private fun sheet(content: @androidx.compose.runtime.Composable (Modifier) -> Unit) = show {
        Box(Modifier.fillMaxSize().background(P.Bg), contentAlignment = Alignment.BottomCenter) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)))
            content(Modifier.navigationBarsPadding().padding(10.dp))
        }
    }

    /** A fake plate photo (curry, rice, salad on a white plate) drawn with android.graphics. */
    private fun food(seed: Int): androidx.compose.ui.graphics.ImageBitmap {
        val b = Bitmap.createBitmap(384, 384, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(b)
        val bg = intArrayOf(0xFF5A3A22.toInt(), 0xFF3B2A20.toInt(), 0xFF6B4A2E.toInt())[seed % 3]
        c.drawColor(bg)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = RadialGradient(192f, 192f, 170f, 0xFFF4F1EA.toInt(), 0xFFD9D4CA.toInt(), Shader.TileMode.CLAMP)
        c.drawCircle(192f + seed * 8, 200f, 165f, p); p.shader = null
        p.color = 0xFFE8B84A.toInt(); c.drawCircle(140f, 160f, 62f, p)
        p.color = 0xFFC2551E.toInt(); c.drawCircle(150f, 168f, 40f, p)
        p.color = 0xFFF7F3E8.toInt(); c.drawOval(200f, 180f, 320f, 280f, p)
        p.color = 0xFF5BA33A.toInt(); repeat(6) { i -> c.drawCircle(130f + i * 18f, 280f + (i % 2) * 14f, 16f, p) }
        p.color = 0xFFD6352B.toInt(); c.drawCircle(160f + seed * 20, 300f, 12f, p)
        return b.asImageBitmap()
    }

    private val gateOk = VisionGate(true, providerLabel = "OpenCode", modelId = "glm-5.3-flash")

    // ------------------------------------------------------------------------------------------ sheets

    @Test fun waterSheet() {
        sheet { m -> QuickLogContent(MetricKey.WATER, null, UnitSystem.METRIC, now, { _, _, _ -> }, m, context = QuickLogContext(todayWaterMl = 1250.0)) }
        shot("01-water-sheet", 1400)
    }

    @Test fun weightSheet() {
        val last = rec(Weight(72.4), now - 2 * d)
        sheet { m -> QuickLogContent(MetricKey.WEIGHT, null, UnitSystem.METRIC, now, { _, _, _ -> }, m, context = QuickLogContext(last = last)) }
        shot("02-weight-sheet", 1400)
    }

    @Test fun bpSheet() {
        val r = rec(Bp(128, 82, 68, BpLocation.LEFT_UPPER_ARM, BodyPosition.SITTING_DOWN), now - h)
        sheet { m -> QuickLogContent(MetricKey.BP, r, UnitSystem.METRIC, now, { _, _, _ -> }, m, onDelete = {}) }
        shot("03-bp-sheet-edit", 1400)
    }

    @Config(qualifiers = "w393dp-h1000dp-xhdpi")
    @Test fun checkInSheet() {
        val r = rec(CheckIn(energy = 4, stress = 2, soreness = 3, alcoholUnits = 1.0, caffeineMg = 160.0, tags = listOf("travel", "late_screen")), now - h)
        sheet { m -> CheckInContent(r, now, { _, _, _ -> }, m) }
        shot("04-checkin-sheet", 1400)
    }

    @Config(qualifiers = "w393dp-h1000dp-xhdpi")
    @Test fun ecgSheet() {
        val files = listOf(EcgFile("fitbit-ecg-2026-10-27.pdf", "application/pdf", 182_000), EcgFile("ecg-strip.jpg", "image/jpeg", 1_400_000))
        sheet { m -> EcgAttachContent(rec(Ecg("Fitbit", "Sinus rhythm", 64), now - 3 * h), files, now, {}, {}, { _, _, _, _ -> }, m, onDelete = {}) }
        shot("05-ecg-sheet", 1400)
    }

    @Test fun heightSheet() {
        sheet { m -> QuickLogContent(MetricKey.HEIGHT, null, UnitSystem.METRIC, now, { _, _, _ -> }, m) }
        shot("06-height-sheet", 1400)
    }

    // ------------------------------------------------------------------------------------------ history

    @Config(qualifiers = "w393dp-h1500dp-xhdpi")
    @Test fun weightHistory() {
        val recs = listOf(
            rec(Weight(72.1, bodyFatPct = 18.4), now - 2 * h),
            rec(Weight(72.1), now - 2 * h + 60_000, SourceType.IMPORTED_HC),
            rec(Weight(72.6), now - d - 3 * h),
            rec(Weight(72.9), now - 3 * d, SourceType.IMPORTED_HC),
            rec(Weight(73.2, bodyFatPct = 18.9), now - 5 * d, notes = "After travel"),
            rec(Weight(73.0), now - 8 * d), rec(Weight(73.5), now - 11 * d), rec(Weight(73.8), now - 14 * d),
        )
        val height = rec(Height(178.0), now - 40 * d)
        val bmi = Bmi.fromRecords(recs + height, BmiCutoffs.ASIA_PACIFIC)
        show { MetricHistoryScreen(MetricKey.WEIGHT, LogHistory.collapse(recs), UnitSystem.METRIC, now, {}, {}, {}, bmi = bmi, onRelated = {}) }
        shot("10-history-weight-bmi", 1600)
    }

    @Config(qualifiers = "w393dp-h1300dp-xhdpi")
    @Test fun waterHistory() {
        val recs = listOf(
            rec(Water(500.0), now - h), rec(Water(250.0, "coffee"), now - 3 * h), rec(Water(500.0), now - 5 * h),
            rec(Water(330.0), now - d - 2 * h, SourceType.IMPORTED_HC), rec(Water(750.0), now - d - 6 * h), rec(Water(500.0), now - 2 * d),
            rec(Water(1000.0), now - 2 * d - 4 * h),
        )
        show { MetricHistoryScreen(MetricKey.WATER, LogHistory.collapse(recs), UnitSystem.METRIC, now, {}, {}, {}, undo = "Entry deleted") }
        shot("11-history-water-undo", 1600)
    }

    @Test fun emptyBpHistory() {
        show { MetricHistoryScreen(MetricKey.BP, emptyList(), UnitSystem.METRIC, now, {}, {}, {}) }
        shot("12-history-bp-empty", 1600)
    }

    @Test fun weightNoHeight() {
        val recs = listOf(rec(Weight(72.1), now - 2 * h))
        show { MetricHistoryScreen(MetricKey.WEIGHT, LogHistory.collapse(recs), UnitSystem.METRIC, now, {}, {}, {}, bmi = null, onRelated = {}) }
        shot("13-history-weight-no-height", 1600)
    }

    // ------------------------------------------------------------------------------------------ meals

    private fun meal(ui: MealFlowUi, s: ScrollState? = null) = show { MealPhotoFlow(ui, now, MealActions(), scroll = s ?: androidx.compose.foundation.rememberScrollState()) }

    @Config(qualifiers = "w393dp-h1000dp-xhdpi")
    @Test fun mealPick() {
        meal(MealFlowUi(photos = listOf(MealPhoto("a", null, food(0)), MealPhoto("b", null, food(1))), mealType = MealType.LUNCH, gate = gateOk, ts = now,
            hint = "2 rotis, cooked in ghee"))
        shot("20-meal-pick", 1600)
    }

    @Config(qualifiers = "w393dp-h1000dp-xhdpi")
    @Test fun mealConsent() {
        meal(MealFlowUi(step = MealStep.CONSENT, photos = listOf(MealPhoto("a", null, food(0))), mealType = MealType.LUNCH, gate = gateOk, ts = now))
        shot("21-meal-consent", 1600)
    }

    @Test fun mealAnalysing() {
        meal(MealFlowUi(step = MealStep.ANALYSING, photos = listOf(MealPhoto("a", null, food(0)), MealPhoto("b", null, food(1)), MealPhoto("c", null, food(2))),
            mealType = MealType.LUNCH, gate = gateOk, ts = now, analysingSince = now))
        shot("22-meal-analysing-a", 900)
        shot("22-meal-analysing-b", 1100)
    }

    private fun estimate() = MealEstimate(
        listOf(
            MealItemEstimate("Chicken curry", "1 bowl (~250 g)", 250.0, 410.0, 32.0, 12.0, 26.0, confidence = 0.8),
            MealItemEstimate("Jeera rice", "1 cup", 180.0, 290.0, 5.5, 58.0, 4.5, confidence = 0.7),
            MealItemEstimate("Roti", "2 pieces", 80.0, 220.0, 7.0, 40.0, 4.0, fiberG = 6.0, confidence = 0.5),
            MealItemEstimate("Cucumber salad", "small side", 80.0, 25.0, 1.0, 5.0, 0.2, confidence = 0.35),
        ),
        MealTotals(945.0, 45.5, 115.0, 34.7), 0.62, "Oil amount is hard to judge from a photo.", partial = false, model = "glm-5.3-flash",
    )

    @Config(qualifiers = "w393dp-h1700dp-xhdpi")
    @Test fun mealReview() {
        meal(MealFlowUi(step = MealStep.REVIEW, draft = MealDraft.fromEstimate(estimate(), MealType.LUNCH), gate = gateOk, ts = now))
        shot("23-meal-review", 1600)
    }

    @Config(qualifiers = "w393dp-h1000dp-xhdpi")
    @Test fun mealNoVision() {
        meal(MealFlowUi(gate = VisionGate(false, reason = Vision.MSG_NO_VISION, providerLabel = "OpenCode", modelId = "glm-5.3"), mealType = MealType.DINNER, ts = now))
        shot("24-meal-no-vision", 1600)
    }

    @Config(qualifiers = "w393dp-h1000dp-xhdpi")
    @Test fun mealError() {
        meal(MealFlowUi(step = MealStep.ERROR, gate = gateOk, mealType = MealType.LUNCH, ts = now,
            error = "OpenCode didn't answer in 60 seconds. Check your connection and try again."))
        shot("25-meal-error", 1600)
    }

    @Config(qualifiers = "w393dp-h1100dp-xhdpi")
    @Test fun mealManual() {
        val dft = MealDraft.manual(MealType.SNACK).let { it.update(it.items.first().copy(name = "Masala chai", portion = "1 cup", kcal = 110.0, proteinG = 3.0, carbsG = 14.0, fatG = 4.0)) }.add()
        meal(MealFlowUi(step = MealStep.REVIEW, draft = dft, gate = gateOk, ts = now))
        shot("26-meal-manual", 1600)
    }

    @Config(qualifiers = "w393dp-h900dp-xhdpi")
    @Test fun mealNoKey() {
        meal(MealFlowUi(gate = VisionGate(false, reason = VisionGate.MSG_NO_KEY, providerLabel = "OpenCode", modelId = "glm-5.3-flash"), mealType = MealType.BREAKFAST, ts = now))
        shot("27-meal-no-key", 1600)
    }

    // ------------------------------------------------------------------------------------------ supplements

    @Config(qualifiers = "w393dp-h1500dp-xhdpi")
    @Test fun supplements() {
        val vitD = SupplementSchedule("s1", "Vitamin D3", SupplementCategory.SUPPLEMENT, 1000.0, "IU", listOf("08:00"))
        val omega = SupplementSchedule("s2", "Omega-3", SupplementCategory.SUPPLEMENT, 1.0, "capsule", listOf("08:00", "20:00"))
        val mag = SupplementSchedule("s3", "Magnesium glycinate", SupplementCategory.SUPPLEMENT, 200.0, "mg", listOf("22:00"), setOf(1, 2, 3, 4, 5))
        val med = SupplementSchedule("s4", "Cetirizine", SupplementCategory.MEDICATION, 10.0, "mg", listOf("21:00"), active = false)
        val todays = listOf(
            rec(Supplement("Vitamin D3", dose = 1000.0, unit = "IU", status = DoseStatus.TAKEN, scheduleId = "s1"), now - 5 * h),
            rec(Supplement("Omega-3", dose = 1.0, unit = "capsule", status = DoseStatus.SKIPPED, scheduleId = "s2"), now - 5 * h),
            rec(Supplement("Electrolytes", dose = 1.0, unit = "tablet", status = DoseStatus.TAKEN), now - 2 * h),
        )
        show { SupplementsScreen(listOf(vitD, omega, mag, med), todays, now, {}, { _, _ -> }, {}, {}, {}) }
        shot("30-supplements", 1600)
    }

    @Config(qualifiers = "w393dp-h1100dp-xhdpi")
    @Test fun scheduleEditor() {
        val s = SupplementSchedule("s2", "Omega-3", SupplementCategory.SUPPLEMENT, 1.0, "capsule", listOf("08:00", "20:00"), setOf(1, 2, 3, 4, 5))
        sheet { m -> ScheduleEditorContent(s, "new", {}, {}, m) }
        shot("31-schedule-editor", 1400)
    }

    private fun big(content: @androidx.compose.runtime.Composable () -> Unit) = show {
        val dd = androidx.compose.ui.platform.LocalDensity.current
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(dd.density, 1.3f)) { content() }
    }

    @Config(qualifiers = "w360dp-h1100dp-xhdpi")
    @Test fun bpSheetBigFont() {
        big {
            Box(Modifier.fillMaxSize().background(P.Bg), contentAlignment = Alignment.BottomCenter) {
                QuickLogContent(MetricKey.BP, null, UnitSystem.METRIC, now, { _, _, _ -> }, Modifier.navigationBarsPadding().padding(10.dp))
            }
        }
        shot("50-bp-sheet-360-fs13", 1400)
    }

    @Config(qualifiers = "w360dp-h1900dp-xhdpi")
    @Test fun mealReviewBigFont() {
        big { MealPhotoFlow(MealFlowUi(step = MealStep.REVIEW, draft = MealDraft.fromEstimate(estimate(), MealType.LUNCH), gate = gateOk, ts = now), now, MealActions()) }
        shot("51-meal-review-360-fs13", 1600)
    }

    @Config(qualifiers = "w360dp-h1500dp-xhdpi")
    @Test fun supplementsBigFont() {
        val vitD = SupplementSchedule("s1", "Vitamin D3", SupplementCategory.SUPPLEMENT, 1000.0, "IU", listOf("08:00"))
        val mag = SupplementSchedule("s3", "Magnesium glycinate", SupplementCategory.SUPPLEMENT, 200.0, "mg", listOf("22:00"), setOf(1, 2, 3, 4, 5))
        big { SupplementsScreen(listOf(vitD, mag), emptyList(), now, {}, { _, _ -> }, {}, {}, {}) }
        shot("52-supplements-360-fs13", 1600)
    }

    @Test fun logSettings() {
        show {
            Box(Modifier.fillMaxSize().background(P.Bg).statusBarsPadding().padding(14.dp)) {
                LogSettings(UnitSystem.METRIC, BmiCutoffs.ASIA_PACIFIC, {}, {})
            }
        }
        shot("40-log-settings", 1200)
    }
}
