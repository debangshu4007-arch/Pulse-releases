package com.deb.pulse.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.deb.pulse.ui.fx.Atmos

/**
 * Interpolates two token sets (the animated theme switch). Colours blend in Compose's OKLab `lerp`; ids, names and
 * the dark flag switch at the midpoint. Lists of different length switch at the midpoint too.
 */
fun lerpTokens(a: PulseTokens, b: PulseTokens, t: Float): PulseTokens {
    if (t <= 0f) return a
    if (t >= 1f) return b
    fun c(x: Color, y: Color) = lerp(x, y, t)
    fun f(x: Float, y: Float) = x + (y - x) * t
    fun at(x: Atmos, y: Atmos) = Atmos(c(x.hi, y.hi), c(x.mid, y.mid), c(x.deep, y.deep), c(x.glow, y.glow), c(x.ink, y.ink))
    fun l(x: List<Color>, y: List<Color>) = if (x.size == y.size) x.zip(y) { p, q -> c(p, q) } else if (t < 0.5f) x else y
    val late = t >= 0.5f
    val sa = a.surface; val sb = b.surface
    val ga = a.glass; val gb = b.glass
    val ta = a.text; val tb = b.text
    val ha = a.hue; val hb = b.hue
    val ma = a.metric; val mb = b.metric
    val aa = a.atmos; val ab = b.atmos
    val ka = aa.sky; val kb = ab.sky
    val ca = a.chart; val cb = b.chart
    val da = a.dock; val db = b.dock
    val xa = a.xray; val xb = b.xray
    return PulseTokens(
        id = if (late) b.id else a.id, name = if (late) b.name else a.name, dark = if (late) b.dark else a.dark,
        surface = SurfaceTokens(c(sa.page, sb.page), c(sa.tile, sb.tile), c(sa.raised, sb.raised), c(sa.sheet, sb.sheet),
            c(sa.overlay, sb.overlay), c(sa.track, sb.track), c(sa.fade, sb.fade), c(sa.barBase, sb.barBase), c(sa.scrim, sb.scrim), c(sa.media, sb.media)),
        glass = GlassTokens(c(ga.base, gb.base), c(ga.plate, gb.plate), c(ga.chipPlate, gb.chipPlate), c(ga.tint, gb.tint), f(ga.fillAlpha, gb.fillAlpha),
            c(ga.chip, gb.chip), c(ga.hairline, gb.hairline), c(ga.borderTop, gb.borderTop), c(ga.borderMid, gb.borderMid), c(ga.borderBottom, gb.borderBottom),
            c(ga.lineColor, gb.lineColor), f(ga.lineGain, gb.lineGain), c(ga.fillColor, gb.fillColor), f(ga.fillGain, gb.fillGain), f(ga.shineGain, gb.shineGain),
            c(ga.shadow, gb.shadow), f(ga.glowGain, gb.glowGain), c(ga.dropShadow, gb.dropShadow), c(ga.knobTop, gb.knobTop), c(ga.knobBottom, gb.knobBottom),
            c(ga.knobDarkTop, gb.knobDarkTop), c(ga.knobDarkBottom, gb.knobDarkBottom), c(ga.knobDarkCore, gb.knobDarkCore)),
        text = TextTokens(c(ta.primary, tb.primary), c(ta.secondary, tb.secondary), c(ta.tertiary, tb.tertiary), c(ta.muted, tb.muted), c(ta.soft, tb.soft), c(ta.ink, tb.ink)),
        hue = HueTokens(c(ha.green, hb.green), c(ha.lime, hb.lime), c(ha.yellow, hb.yellow), c(ha.orange, hb.orange), c(ha.red, hb.red),
            c(ha.cyan, hb.cyan), c(ha.teal, hb.teal), c(ha.blue, hb.blue), c(ha.purple, hb.purple), c(ha.pink, hb.pink)),
        metric = MetricTokens(c(ma.recovery, mb.recovery), c(ma.strain, mb.strain), c(ma.sleep, mb.sleep), c(ma.coach, mb.coach),
            c(ma.bodyScan, mb.bodyScan), c(ma.pulseAge, mb.pulseAge), c(ma.meditation, mb.meditation), c(ma.hr, mb.hr), c(ma.hrv, mb.hrv),
            c(ma.rhr, mb.rhr), c(ma.spo2, mb.spo2), c(ma.breathing, mb.breathing), c(ma.debt, mb.debt), c(ma.bedwake, mb.bedwake),
            c(ma.steps, mb.steps), c(ma.water, mb.water), c(ma.weight, mb.weight), c(ma.meals, mb.meals), c(ma.bp, mb.bp),
            c(ma.supplements, mb.supplements), c(ma.checkin, mb.checkin), c(ma.ecg, mb.ecg), c(ma.train, mb.train), c(ma.figure, mb.figure)),
        status = StatusTokens(c(a.status.success, b.status.success), c(a.status.warn, b.status.warn), c(a.status.error, b.status.error), c(a.status.info, b.status.info)),
        atmos = AtmosTokens(at(aa.recovery, ab.recovery), at(aa.recoveryMid, ab.recoveryMid), at(aa.recoveryLow, ab.recoveryLow), at(aa.strain, ab.strain),
            at(aa.sleep, ab.sleep), at(aa.train, ab.train), at(aa.trainHero, ab.trainHero), at(aa.dusk, ab.dusk), at(aa.graphite, ab.graphite),
            at(aa.sunset, ab.sunset), at(aa.sunsetCard, ab.sunsetCard), l(aa.sunsetCardStops, ab.sunsetCardStops), at(aa.rest, ab.rest),
            at(aa.age, ab.age), at(aa.xray, ab.xray), at(aa.heart, ab.heart), at(aa.mind, ab.mind), at(aa.bp, ab.bp), at(aa.ecg, ab.ecg),
            at(aa.medCalm, ab.medCalm), at(aa.medFocus, ab.medFocus), at(aa.medSleep, ab.medSleep), at(aa.medRecovery, ab.medRecovery),
            at(aa.medBox, ab.medBox), at(aa.medOpen, ab.medOpen), at(aa.medHome, ab.medHome),
            SkyTokens(c(ka.recovery, kb.recovery), c(ka.recoveryLow, kb.recoveryLow), c(ka.strain, kb.strain), c(ka.detail, kb.detail),
                c(ka.meal, kb.meal), c(ka.history, kb.history), c(ka.supplements, kb.supplements), c(ka.bodyScan, kb.bodyScan),
                c(ka.coach, kb.coach), c(ka.settings, kb.settings), c(ka.pulseAge, kb.pulseAge), c(ka.train, kb.train),
                c(ka.historyWeek, kb.historyWeek), c(ka.historyMonth, kb.historyMonth), c(ka.sunset, kb.sunset)),
            c(aa.ember, ab.ember), f(aa.vignette, ab.vignette), f(aa.grain, ab.grain)),
        chart = ChartTokens(c(ca.grid, cb.grid), c(ca.axis, cb.axis),
            if (ca.heat.size == cb.heat.size) ca.heat.zip(cb.heat) { p, q -> f(p.first, q.first) to c(p.second, q.second) } else if (late) cb.heat else ca.heat,
            l(ca.sleepMeter, cb.sleepMeter), l(ca.bedWake, cb.bedWake), c(ca.protein, cb.protein), c(ca.carbs, cb.carbs), c(ca.fat, cb.fat),
            c(ca.bmiLow, cb.bmiLow), c(ca.ageYounger, cb.ageYounger), c(ca.ageOlder, cb.ageOlder), c(ca.trainGlow, cb.trainGlow), c(ca.barInk, cb.barInk)),
        dock = DockTokens(c(da.fill, db.fill), c(da.sheenTop, db.sheenTop), c(da.sheenBottom, db.sheenBottom), c(da.borderTop, db.borderTop),
            c(da.borderBottom, db.borderBottom), c(da.shadow, db.shadow), c(da.iconIdle, db.iconIdle), c(da.iconActive, db.iconActive), c(da.badge, db.badge)),
        xray = XrayTokens(c(xa.panel, xb.panel), c(xa.flesh, xb.flesh), c(xa.fleshMid, xb.fleshMid), c(xa.fleshDeep, xb.fleshDeep), c(xa.bloom, xb.bloom),
            c(xa.rim, xb.rim), c(xa.bone, xb.bone), c(xa.region, xb.region), c(xa.regionLine, xb.regionLine), c(xa.scan, xb.scan),
            c(xa.scanLine, xb.scanLine), c(xa.chromaA, xb.chromaA), c(xa.chromaB, xb.chromaB), c(xa.ring, xb.ring), c(xa.tick, xb.tick),
            c(xa.heatCool, xb.heatCool), c(xa.heatGlow, xb.heatGlow)),
        brand = at(a.brand, b.brand),
        look = if (late) b.look else a.look,
    )
}
