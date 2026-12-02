package com.deb.pulse.log

import java.util.Locale

/**
 * v1.1 (shell): where BMI's two inputs come from. Pure, JVM-tested.
 *
 * - **Weight**: the newest of your own weight logs and the latest Health Connect weight record (a smart scale such as
 *   Eufy writes there); if there is neither, the bodyweight from Settings → Profile.
 * - **Height**: the newest of your own height logs, the latest Health Connect height record, and the height you typed
 *   in Settings → Profile (which carries the time you saved it, so a newer manual value beats an old scale reading).
 *
 * BMI itself stays derived and never stored ([Bmi]); this only picks inputs and says where each came from.
 */
object BmiInputs {
    enum class Source(val label: String) { LOG("Logged in Pulse"), HEALTH_CONNECT("Health Connect"), PROFILE("Your profile") }

    /** One candidate input. [ts] 0 = undated (profile bodyweight). [origin] = app name for Health Connect, if known. */
    data class Reading(val value: Double, val ts: Long, val source: Source, val origin: String? = null, val recordId: String? = null)

    data class Resolved(val weight: Reading?, val height: Reading?) {
        fun bmi(cutoffs: BmiCutoffs = BmiCutoffs.WHO): BmiResult? {
            val w = weight ?: return null
            val h = height ?: return null
            val v = Bmi.compute(w.value, h.value) ?: return null
            return BmiResult(v, Bmi.band(v, cutoffs), w.value, h.value, w.ts, h.ts, w.recordId, h.recordId, cutoffs)
        }
    }

    /**
     * Picks the inputs. Out-of-range values are dropped first ([Bmi.WEIGHT_KG], [Bmi.HEIGHT_CM]). On equal timestamps
     * a Pulse log beats Health Connect, which beats the profile.
     */
    fun resolve(
        logs: List<LogRecord>,
        hcWeight: Reading? = null,
        hcHeight: Reading? = null,
        profileKg: Double? = null,
        profileHeightCm: Double? = null,
        profileHeightTs: Long = 0L,
    ): Resolved {
        val live = logs.filter { !it.isDeleted }
        val order = compareBy<Reading> { it.ts }.thenBy { -it.source.ordinal }
        val wLog = live.filter { it.payload is Weight && (it.payload as Weight).kg in Bmi.WEIGHT_KG }.maxByOrNull { it.ts }
            ?.let { Reading((it.payload as Weight).kg, it.ts, if (it.sourceType.isImport) Source.HEALTH_CONNECT else Source.LOG, it.sourceName, it.id) }
        val hLog = live.filter { it.payload is Height && (it.payload as Height).cm in Bmi.HEIGHT_CM }.maxByOrNull { it.ts }
            ?.let { Reading((it.payload as Height).cm, it.ts, if (it.sourceType.isImport) Source.HEALTH_CONNECT else Source.LOG, it.sourceName, it.id) }
        val weights = listOfNotNull(wLog, hcWeight?.takeIf { it.value in Bmi.WEIGHT_KG })
        val weight = weights.maxWithOrNull(order) ?: profileKg?.takeIf { it in Bmi.WEIGHT_KG }?.let { Reading(it, 0L, Source.PROFILE) }
        val heights = listOfNotNull(hLog, hcHeight?.takeIf { it.value in Bmi.HEIGHT_CM },
            profileHeightCm?.takeIf { it in Bmi.HEIGHT_CM }?.let { Reading(it, profileHeightTs, Source.PROFILE) })
        return Resolved(weight, heights.maxWithOrNull(order))
    }

    /** "Normal 18.5–24.9" etc. for the active cut-off set (WHO, or the Asia-Pacific 23 / 27.5 set). */
    fun category(band: BmiBand, c: BmiCutoffs): String {
        fun n(v: Double) = if (v % 1.0 == 0.0) String.format(Locale.US, "%.0f", v) else String.format(Locale.US, "%.1f", v)
        fun below(v: Double) = n(Math.round((v - 0.1) * 10) / 10.0)
        return when (band) {
            BmiBand.UNDER -> "Underweight <${n(c.underweight)}"
            BmiBand.HEALTHY -> "Normal ${n(c.underweight)}–${below(c.overweight)}"
            BmiBand.OVER -> "Overweight ${n(c.overweight)}–${below(c.obese)}"
            BmiBand.HIGH -> "Obese ≥${n(c.obese)}"
        }
    }

    /** Short category word only ("Normal"), for tight places. */
    fun word(band: BmiBand): String = when (band) {
        BmiBand.UNDER -> "Underweight"; BmiBand.HEALTHY -> "Normal"; BmiBand.OVER -> "Overweight"; BmiBand.HIGH -> "Obese"
    }

    /** Where an input came from, for the transparent formula line ("Health Connect · EufyLife"). */
    fun sourceText(r: Reading): String = when {
        r.source == Source.HEALTH_CONNECT && r.origin == "Apple Health" -> "Apple Health" // v1.3: imported Apple weights
        r.source == Source.HEALTH_CONNECT && !r.origin.isNullOrBlank() -> "Health Connect · ${r.origin}"
        else -> r.source.label
    }
}
