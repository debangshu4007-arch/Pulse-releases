package com.deb.pulse.ui.log

import com.deb.pulse.coach.CoachClient
import com.deb.pulse.coach.ImagePrep
import com.deb.pulse.coach.MealEstimate
import com.deb.pulse.coach.Vision
import com.deb.pulse.coach.VisionImage
import com.deb.pulse.log.MealType
import java.io.File

/** One estimate run's result. */
sealed class MealRun {
    data class Ok(val draft: MealDraft) : MealRun()
    data class Failed(val error: MealError) : MealRun()
}

/**
 * v1.0 meal-fix: the photo → estimate steps without Android or the network, so every failure path is unit-tested
 * (LogViewModel supplies the real [prepare], probe and estimate). Rules:
 * - never sends anything when [VisionGate.ok] is false (a text-only model never gets images);
 * - never deletes or changes the photo files: they stay for Retry until the meal is saved or the flow is left;
 * - every failure comes back as a specific [MealError] (file, model can't see, network, bad reply, provider).
 */
object MealEngine {
    fun run(
        gate: VisionGate,
        files: List<File>,
        mealType: MealType,
        prepare: (File) -> ImagePrep.Result,
        probe: (() -> Boolean?)? = null,
        estimate: (List<VisionImage>) -> CoachClient.Outcome<MealEstimate>,
    ): MealRun {
        if (!gate.ok) return MealRun.Failed(MealError(MealError.Kind.NO_VISION, "This model can't see photos", gate.reason ?: VisionGate.MSG_NEED_ANY))
        if (files.isEmpty()) return MealRun.Failed(MealErrors.readFile(Vision.MSG_NONE))
        if (gate.needsProbe && probe != null && probe() == false) return MealRun.Failed(MealErrors.noVision(gate.providerLabel, gate.modelId))
        val images = ArrayList<VisionImage>(files.size)
        for (f in files) {
            when (val r = prepare(f)) {
                is ImagePrep.Result.Ok -> images += r.image
                is ImagePrep.Result.Failed -> return MealRun.Failed(MealErrors.readFile(r.reason))
            }
        }
        return when (val out = estimate(images)) {
            is CoachClient.Outcome.Ok -> if (out.value.items.isEmpty()) MealRun.Failed(MealErrors.noFood) else MealRun.Ok(MealDraft.fromEstimate(out.value, mealType))
            is CoachClient.Outcome.Failed -> MealRun.Failed(MealErrors.classify(out.code, out.message, gate.providerLabel, gate.modelId))
        }
    }

    /**
     * Flow state after a run. Photos are kept in both cases (Retry after a failure; on success they go when the meal
     * is saved or the flow is left). [nextGate] = the gate re-picked after a "can't see photos" answer (the client
     * cached that, so Auto may now pick another provider).
     */
    /** Cancel on the analysing screen or the consent sheet: back to the picker with every photo kept (v1.0). */
    fun cancel(ui: MealFlowUi): MealFlowUi =
        ui.copy(step = if (ui.step == MealStep.ANALYSING || ui.step == MealStep.CONSENT) MealStep.PICK else ui.step)

    /**
     * A fresh flow after process death, rebuilt around the photos [MealSession] saved: the slots come back with their
     * staged files (previews from [preview]; a file that no longer decodes is dropped), the meal type and the hint.
     * Never resumes an estimate: the user taps Estimate again (no silent send).
     */
    fun restore(ui: MealFlowUi, saved: MealSession.Saved?, newId: () -> String, preview: (File) -> androidx.compose.ui.graphics.ImageBitmap?): MealFlowUi {
        if (saved == null || ui.photos.isNotEmpty()) return ui
        val photos = saved.files.mapNotNull { f -> preview(f)?.let { MealPhoto(newId(), null, it, file = f) } }
        if (photos.isEmpty()) return ui
        return ui.copy(step = MealStep.PICK, photos = photos, mealType = if (saved.mealType == MealType.UNKNOWN) ui.mealType else saved.mealType, hint = saved.hint)
    }

    fun after(ui: MealFlowUi, r: MealRun, nextGate: VisionGate? = null): MealFlowUi = when (r) {
        is MealRun.Ok -> ui.copy(step = MealStep.REVIEW, draft = r.draft, error = null, errorInfo = null)
        is MealRun.Failed -> ui.copy(step = MealStep.ERROR, error = r.error.body, errorInfo = r.error,
            gate = if (r.error.kind == MealError.Kind.NO_VISION) (nextGate ?: ui.gate.copy(ok = false, reason = r.error.body, needsKey = true)) else ui.gate)
    }
}

/**
 * v1.0 wave B: the meal flow's photos survive process death (HyperOS killing Pulse while the camera app is open, or
 * the OS reclaiming it in the background). The ViewModel writes this small manifest next to the staged photos
 * whenever they change; a fresh ViewModel reads it back and rebuilds the slots from the files, instead of showing an
 * empty picker while the photos sit orphaned in `logs/tmp`. Rotation never needs it (the ViewModel survives).
 *
 * Plain text, no JSON (works in pure JVM tests): `v1`, `type=…`, `hint=…` (URL-encoded), one `photo=<name>` per photo.
 * Only bare file names inside the scratch dir are ever restored: `../x`, absolute paths, missing files and anything
 * outside `filesDir/logs/tmp` are dropped. The manifest lives in `logs/tmp` too, so wipeTemp / wipeStale remove it
 * with the photos.
 */
object MealSession {
    const val FILE = "meal-session.txt"

    data class Saved(val files: List<File>, val mealType: MealType, val hint: String)

    fun save(dir: File, ui: MealFlowUi) {
        if (!ImagePrep.isTmpDir(dir)) return
        val names = ui.photos.mapNotNull { it.file }.filter { ImagePrep.inTmp(it, dir) && it.parentFile?.canonicalFile == dir.canonicalFile }.map { it.name }
        val f = File(dir, FILE)
        if (names.isEmpty()) { f.delete(); return }
        dir.mkdirs()
        val enc = java.net.URLEncoder.encode(ui.hint.take(200), "UTF-8")
        val body = buildString {
            append("v1\n"); append("type=").append(ui.mealType.name).append('\n'); append("hint=").append(enc).append('\n')
            names.forEach { append("photo=").append(it).append('\n') }
        }
        val tmp = File(dir, "$FILE.part")
        tmp.writeText(body)
        if (!tmp.renameTo(f)) { f.writeText(body); tmp.delete() }
    }

    fun restore(dir: File): Saved? {
        if (!ImagePrep.isTmpDir(dir)) return null
        val f = File(dir, FILE)
        val lines = runCatching { f.readLines() }.getOrNull() ?: return null
        if (lines.firstOrNull() != "v1") return null
        var type = MealType.UNKNOWN; var hint = ""
        val files = ArrayList<File>()
        for (l in lines.drop(1)) {
            val k = l.substringBefore('='); val v = l.substringAfter('=', "")
            when (k) {
                "type" -> type = runCatching { MealType.valueOf(v) }.getOrDefault(MealType.UNKNOWN)
                "hint" -> hint = runCatching { java.net.URLDecoder.decode(v, "UTF-8") }.getOrDefault("").take(200)
                "photo" -> if (v.isNotEmpty() && !v.contains('/') && !v.contains('\\') && v != "." && v != "..") {
                    val p = File(dir, v)
                    if (p.isFile && p.length() > 0 && ImagePrep.inTmp(p, dir) && p !in files) files += p
                }
            }
        }
        if (files.isEmpty()) return null
        return Saved(files.take(Vision.MAX_IMAGES), type, hint)
    }

    fun clear(dir: File) { if (ImagePrep.isTmpDir(dir)) File(dir, FILE).delete() }
}
