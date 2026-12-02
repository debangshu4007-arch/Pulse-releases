package com.deb.pulse.ui.log

import com.deb.pulse.coach.Coach
import com.deb.pulse.coach.CoachProvider
import com.deb.pulse.coach.ImagePrep
import com.deb.pulse.coach.MealEstimate
import com.deb.pulse.coach.Vision
import com.deb.pulse.log.Meal
import com.deb.pulse.log.MealItem
import com.deb.pulse.log.MealTotals
import com.deb.pulse.log.MealType
import com.deb.pulse.log.SourceType
import java.time.Instant
import java.time.ZoneId

/** One editable food line on the review screen. [key] is a stable UI id (list keys, edits). */
data class DraftItem(
    val key: Long,
    val name: String = "",
    val portion: String? = null,
    val grams: Double? = null,
    val kcal: Double? = null,
    val proteinG: Double? = null,
    val carbsG: Double? = null,
    val fatG: Double? = null,
    val fiberG: Double? = null,
    val sugarG: Double? = null,
    val sodiumMg: Double? = null,
    val confidence: Double? = null,
) {
    val isBlank: Boolean get() = name.isBlank() && kcal == null && proteinG == null && carbsG == null && fatG == null

    fun toItem() = MealItem(name.trim().ifEmpty { "Food" }.take(80), portion?.trim()?.takeIf { it.isNotEmpty() }, grams, kcal,
        proteinG, carbsG, fatG, fiberG, sugarG, sodiumMg, confidence)
}

/**
 * The meal review editor's state (pure, unit-tested). Built from an AI [MealEstimate] or empty for a typed meal; every
 * field stays editable and nothing is saved until the user taps Save. Totals are always derived from the items, so an
 * edited item can never disagree with the total (log-core note: explicit totals are cleared).
 */
data class MealDraft(
    val mealType: MealType = MealType.UNKNOWN,
    val items: List<DraftItem> = emptyList(),
    val fromAi: Boolean = false,
    val model: String? = null,
    val confidence: Double? = null,
    val partial: Boolean = false,
    val aiNotes: String? = null,
    val notes: String = "",
    /** Editing an existing record (null = new). */
    val recordId: String? = null,
    private val nextKey: Long = 1,
) {
    val totals: MealTotals get() = MealTotals.of(items.filterNot { it.isBlank }.map { it.toItem() })
    val confidenceWord: String? get() = Vision.confidenceWord(confidence)
    val canSave: Boolean get() = items.any { !it.isBlank }
    val sourceType: SourceType get() = if (fromAi) SourceType.AI_ESTIMATE_EDITED else SourceType.MANUAL

    fun add(): MealDraft = copy(items = items + DraftItem(nextKey), nextKey = nextKey + 1)
    fun remove(key: Long): MealDraft = copy(items = items.filterNot { it.key == key })
    fun update(item: DraftItem): MealDraft = copy(items = items.map { if (it.key == item.key) item else it })
    fun type(t: MealType): MealDraft = copy(mealType = t)

    fun toPayload(): Meal = Meal(mealType, items.filterNot { it.isBlank }.map { it.toItem() }, totals = null, aiModel = model.takeIf { fromAi })

    companion object {
        fun fromEstimate(e: MealEstimate, mealType: MealType): MealDraft {
            val items = e.items.mapIndexed { i, it ->
                DraftItem(i + 1L, it.name, it.portion, it.grams, it.kcal, it.proteinG, it.carbsG, it.fatG, it.fiberG, it.sugarG, it.sodiumMg, it.confidence)
            }
            return MealDraft(mealType, items, fromAi = true, model = e.model, confidence = e.overallConfidence, partial = e.partial,
                aiNotes = e.notes, nextKey = items.size + 1L)
        }

        fun manual(mealType: MealType): MealDraft = MealDraft(mealType).add()

        fun of(id: String, meal: Meal, source: SourceType, confidence: Double?, notes: String?): MealDraft {
            val items = meal.items.mapIndexed { i, it ->
                DraftItem(i + 1L, it.name, it.portion, it.grams, it.kcal, it.proteinG, it.carbsG, it.fatG, it.fiberG, it.sugarG, it.sodiumMg, it.confidence)
            }
            return MealDraft(meal.mealType, items, fromAi = source == SourceType.AI_ESTIMATE_EDITED, model = meal.aiModel, confidence = confidence,
                notes = notes.orEmpty(), recordId = id, nextKey = items.size + 1L)
        }

        /** Breakfast before 11, lunch until 16, snack until 18:30, dinner after (local time). */
        fun guessType(ts: Long, zone: ZoneId = ZoneId.systemDefault()): MealType {
            val t = Instant.ofEpochMilli(ts).atZone(zone).toLocalTime()
            val m = t.hour * 60 + t.minute
            return when {
                m < 4 * 60 -> MealType.SNACK
                m < 11 * 60 -> MealType.BREAKFAST
                m < 16 * 60 -> MealType.LUNCH
                m < 18 * 60 + 30 -> MealType.SNACK
                else -> MealType.DINNER
            }
        }
    }
}

/**
 * Who estimates meal photos and whether they can (null reason = they can). v1.0: [provider] is the meal provider
 * picked by [MealVisionPick] (not necessarily the coach's); [needsKey] = show the "add a free Google AI Studio key"
 * card with a key field.
 */
data class VisionGate(
    val ok: Boolean, val needsProbe: Boolean = false, val reason: String? = null, val providerLabel: String = "", val modelId: String = "",
    val provider: CoachProvider? = null, val needsKey: Boolean = false,
) {
    companion object {
        const val MSG_NO_KEY = "Meal photos are estimated by your AI coach. Add a key in Settings → AI coach, or type the meal in."
        const val MSG_OFF = "The AI coach is switched off in Settings, so photos can't be estimated. You can still type the meal in."
        const val AI_STUDIO_URL = "https://aistudio.google.com/apikey"
        const val MSG_NEED_ANY = "Meal photos need an AI model that can see. Add a free Google AI Studio key and Pulse uses Gemini for them, or type the meal in."
        fun msgCoachBlind(model: String) = "Your coach model ($model) can't read photos. Add a free Google AI Studio key and Pulse uses Gemini for meal photos, or type the meal in."
    }
}

/**
 * v1.0 meal-fix: which provider + model estimates meal photos. Pure, unit-tested.
 * - Setting [AUTO] (default): Google AI Studio when its key is saved (the same key as the meditation voice), on the
 *   saved Gemini model if that reads images, else [GEMINI_DEFAULT]. Otherwise the coach provider, then every other
 *   provider with a key, in the providers list order: the first whose model is known to read images
 *   ([Vision.Support.YES], a fresh probe counts). Text-only, free, unknown or unverified models are never picked
 *   automatically, so a photo is never sent to a model that can't read it.
 * - A provider id: that provider and its model; refused with a clear reason when it has no key or is text-only.
 */
object MealVisionPick {
    const val AUTO = "auto"
    val GEMINI_DEFAULT: String get() = CoachProvider.GEMINI.defaultModel

    class Env(
        val coachEnabled: Boolean,
        val coachProvider: CoachProvider,
        val hasKey: (CoachProvider) -> Boolean,
        val model: (CoachProvider) -> String,
        val base: String? = null,
        val support: (CoachProvider, String) -> Vision.Support,
    )

    fun label(p: CoachProvider) = if (p == CoachProvider.CUSTOM) "your custom provider" else p.label

    private fun usable(p: CoachProvider, env: Env) = env.hasKey(p) && (p != CoachProvider.CUSTOM || Coach.normalizeBase(env.base) != null)

    private fun ok(p: CoachProvider, m: String, s: Vision.Support) = VisionGate(true, needsProbe = s.needsProbe, providerLabel = label(p), modelId = m, provider = p)

    fun choose(setting: String?, env: Env): VisionGate {
        val coachModel = env.model(env.coachProvider)
        if (!env.coachEnabled) return VisionGate(false, reason = VisionGate.MSG_OFF, providerLabel = label(env.coachProvider), modelId = coachModel, provider = env.coachProvider)
        val order = (listOf(env.coachProvider, CoachProvider.GEMINI) + CoachProvider.entries).distinct()
        for (p in order) {
            if (!usable(p, env)) continue
            if (p == CoachProvider.GEMINI) {
                val saved = env.model(CoachProvider.GEMINI)
                val m = if (Vision.modelFor(saved, CoachProvider.GEMINI) != null && env.support(CoachProvider.GEMINI, saved) == Vision.Support.YES) saved else GEMINI_DEFAULT
                return ok(CoachProvider.GEMINI, m, env.support(CoachProvider.GEMINI, m).let { if (it == Vision.Support.NO) Vision.Support.UNKNOWN else it })
            }
            val m = env.model(p)
            if (Vision.modelFor(m, p) == null) continue
            if (env.support(p, m) == Vision.Support.YES) return ok(p, m, Vision.Support.YES)
        }
        val reason = if (env.hasKey(env.coachProvider) && coachModel.isNotBlank()) VisionGate.msgCoachBlind(coachModel) else VisionGate.MSG_NEED_ANY
        return VisionGate(false, reason = reason, providerLabel = label(env.coachProvider), modelId = coachModel, provider = null, needsKey = true)
    }
}

/** What went wrong with an estimate, for the error card. Never says the photos were deleted (they're kept). */
data class MealError(val kind: Kind, val title: String, val body: String) {
    enum class Kind { READ_FILE, NO_VISION, NETWORK, BAD_REPLY, NO_FOOD, PROVIDER }
    /** Retry makes sense (the same photos may work next time); for READ_FILE / NO_VISION it won't. */
    val retryable: Boolean get() = kind == Kind.NETWORK || kind == Kind.BAD_REPLY || kind == Kind.PROVIDER || kind == Kind.NO_FOOD
}

object MealErrors {
    const val EMPTY_REPLY = "empty reply"
    const val BAD_FORMAT = "reply didn't match the meal format"
    const val MSG_NO_FOOD = "No food found in the photos. Try a closer shot, or type it in."

    fun readFile(reason: String) = MealError(MealError.Kind.READ_FILE, "Couldn't read the photo", reason)
    fun noVision(providerLabel: String, model: String) = MealError(MealError.Kind.NO_VISION, "This model can't see photos",
        "$providerLabel · $model didn't read the photos. Add a free Google AI Studio key, pick a vision model, or type the meal in.")
    val noFood = MealError(MealError.Kind.NO_FOOD, "No food found", MSG_NO_FOOD)

    /** A [com.deb.pulse.coach.CoachClient.Outcome.Failed] from VisionClient → the error card. */
    fun classify(code: Int, message: String, providerLabel: String, model: String): MealError = when {
        message == Vision.MSG_NO_VISION -> noVision(providerLabel, model)
        message in ImagePrep.READ_MESSAGES -> readFile(message)
        code == -1 || message.endsWith("no connection") -> MealError(MealError.Kind.NETWORK, "No connection",
            "Couldn't reach $providerLabel. Check your internet, then tap Retry.")
        code == -2 || code == 408 || message.endsWith("timed out") -> MealError(MealError.Kind.NETWORK, "No answer in time",
            "$providerLabel didn't answer within a minute. Tap Retry; a weak connection or a busy model can do this.")
        message == EMPTY_REPLY || message == BAD_FORMAT || message.endsWith(BAD_FORMAT) || message.endsWith(EMPTY_REPLY) -> MealError(MealError.Kind.BAD_REPLY, "Unexpected reply",
            "$providerLabel answered, but not with an estimate Pulse could read. Tap Retry, it usually works the second time.")
        else -> MealError(MealError.Kind.PROVIDER, "$providerLabel said no", message)
    }
}
