package com.deb.pulse.ui.dash

/**
 * v0.9 dash-model: the catalogue of every card the Today dashboard can show.
 *
 * Pure Kotlin (no Compose) so the layout model is JVM-testable. The UI wave (today-dash) supplies the renderers as
 * a `Map<CardId, @Composable …>` keyed by [CardSpec.id]; a card with no renderer, or whose renderer reports no
 * content (body scan / Pulse Age before their data exists), is passed to [Layout.rows] as unavailable and skipped.
 *
 * Ids are stable strings and are persisted (DataStore `pulse_layout`). Never rename one: add the old id to
 * [CardRegistry.aliases] instead, so stored layouts carry over.
 */
typealias CardId = String

enum class CardSize { HALF, FULL }

enum class CardCategory(val label: String) {
    SCORES("Scores"), SLEEP("Sleep"), HEART("Heart & vitals"), ACTIVITY("Activity"), BODY("Body"),
    NUTRITION("Nutrition"), WELLBEING("Wellbeing"), MIND("Mind"), COACH("Coach"),
    /** v1.1 quick-log action tiles (one tap logs or opens a sheet). */
    QUICK("Quick log"),
}

/** Where tapping a card goes. The UI wave resolves these into routes (DetailRoute.encode needs a palette). */
sealed interface CardTarget {
    /** A metric detail page: [detail] is a `Detail` enum name (Format.kt). */
    data class DetailPage(val detail: String) : CardTarget
    /** Any other back-stack route string (MainActivity `push(route)`). */
    data class Route(val route: String) : CardTarget
}

data class CardSpec(
    val id: CardId,
    val title: String,
    val category: CardCategory,
    /** Shown on a fresh install / inserted on upgrade; false = catalogue only until the user adds it. */
    val defaultVisible: Boolean,
    val defaultSize: CardSize,
    /** Id this card is inserted after when it first appears; null = at the top. Walks the chain if that id is absent. */
    val defaultAfter: CardId?,
    val target: CardTarget?,
    /** `log.MetricKey` name (MEAL, WATER, …) for the card's quick-log button; null = no quick log. */
    val quickLog: String? = null,
    val emptyHint: String,
    /** Tile height at fontScale 1.0 (dp); [Sizing.tileHeightDp] scales it. 0 = content-sized (coach, body, meditation). */
    val baseHeightDp: Int = 0,
    /** Whether the user may switch HALF/FULL. FULL-only cards (sleep chart, bed & wake, coach) are false. */
    val resizable: Boolean = true,
)

/**
 * A set of card specs plus id aliases. [CardRegistry] is the app's; tests build their own to simulate a future
 * release adding or removing cards.
 */
open class CardCatalog(
    /** Catalogue order = the default dashboard order. */
    val all: List<CardSpec>,
    /** Old id -> current id, applied before unknown ids are dropped. */
    val aliases: Map<CardId, CardId> = emptyMap(),
) {
    init {
        require(all.map { it.id }.toSet().size == all.size) { "duplicate card id" }
    }
    private val byId: Map<CardId, CardSpec> = all.associateBy { it.id }

    operator fun get(id: CardId): CardSpec? = byId[id]
    fun contains(id: CardId) = id in byId
    val ids: List<CardId> get() = all.map { it.id }

    /** Catalogue grouped by category, in catalogue order inside each group. */
    fun byCategory(): Map<CardCategory, List<CardSpec>> = all.groupBy { it.category }
}

/** v0.8.3 Today layout in its old order, then the v0.9 additions. Aliases: none yet (v0.9 is the first persisted layout). */
object CardRegistry : CardCatalog(listOf(
        CardSpec("coach", "Coach", CardCategory.COACH, true, CardSize.FULL, null, CardTarget.Route("chat"),
            emptyHint = "Connect a coach provider in Settings for a daily note", resizable = false),
        CardSpec("recovery", "Recovery", CardCategory.SCORES, true, CardSize.HALF, "coach", CardTarget.DetailPage("DRIVERS"),
            emptyHint = "Needs a night of sleep with heart data", baseHeightDp = 140),
        CardSpec("strain", "Strain", CardCategory.SCORES, true, CardSize.HALF, "recovery", CardTarget.DetailPage("STRAIN"),
            emptyHint = "Needs heart-rate data from today", baseHeightDp = 140),
        CardSpec("sleep", "Sleep", CardCategory.SLEEP, true, CardSize.FULL, "strain", CardTarget.DetailPage("SLEEP"),
            emptyHint = "Wear your tracker to bed to see sleep", baseHeightDp = 156, resizable = false),
        CardSpec("body_scan", "Body scan", CardCategory.BODY, true, CardSize.FULL, "sleep", CardTarget.Route("body"),
            emptyHint = "Log a strength workout to see muscle load", resizable = false),
        CardSpec("pulse_age", "Pulse Age", CardCategory.SCORES, true, CardSize.FULL, "body_scan", CardTarget.Route("age"),
            emptyHint = "Needs a few weeks of data", resizable = false),
        CardSpec("meditation", "Meditation", CardCategory.MIND, true, CardSize.FULL, "pulse_age", CardTarget.Route("meditation"),
            quickLog = "MINDFULNESS", emptyHint = "Start a session written for today", resizable = false),
        CardSpec("hr", "Heart rate", CardCategory.HEART, true, CardSize.HALF, "meditation", CardTarget.DetailPage("HR"),
            emptyHint = "Needs heart-rate data from today", baseHeightDp = 156),
        CardSpec("hrv", "HRV", CardCategory.HEART, true, CardSize.HALF, "hr", CardTarget.DetailPage("HRV"),
            emptyHint = "Measured overnight", baseHeightDp = 156),
        CardSpec("rhr", "Resting HR", CardCategory.HEART, true, CardSize.HALF, "hrv", CardTarget.DetailPage("RHR"),
            emptyHint = "Measured overnight", baseHeightDp = 150),
        CardSpec("spo2", "Blood oxygen", CardCategory.HEART, true, CardSize.HALF, "rhr", CardTarget.DetailPage("SPO2"),
            emptyHint = "Measured overnight", baseHeightDp = 150),
        CardSpec("breathing", "Breathing rate", CardCategory.HEART, true, CardSize.HALF, "spo2", CardTarget.DetailPage("BREATHING"),
            emptyHint = "Measured overnight", baseHeightDp = 150),
        CardSpec("debt", "Sleep debt", CardCategory.SLEEP, true, CardSize.HALF, "breathing", CardTarget.DetailPage("DEBT"),
            emptyHint = "Needs a few nights of sleep", baseHeightDp = 150),
        CardSpec("bedwake", "Bed & wake", CardCategory.SLEEP, true, CardSize.FULL, "debt", CardTarget.DetailPage("BEDWAKE"),
            emptyHint = "Needs a few nights of sleep", baseHeightDp = 116, resizable = false),
        // v1.0 insights: Sleep Regularity Index card; catalogue only (existing layouts don't change), content-sized.
        CardSpec("regularity", "Schedule regularity", CardCategory.SLEEP, false, CardSize.FULL, "bedwake", CardTarget.Route("insights:regularity"),
            emptyHint = "Needs a week of sleep with bed and wake times", baseHeightDp = 0, resizable = false),
        CardSpec("steps", "Steps", CardCategory.ACTIVITY, true, CardSize.FULL, "bedwake", CardTarget.DetailPage("STEPS"),
            emptyHint = "Carry your phone or wear your tracker", baseHeightDp = 140),
        // v0.9 logs. Visible by default: water + weight (a pair) and meals. The rest live in the catalogue.
        CardSpec("water", "Water", CardCategory.NUTRITION, true, CardSize.HALF, "steps", CardTarget.Route("log:WATER"),
            quickLog = "WATER", emptyHint = "Tap + to log a glass", baseHeightDp = 140),
        CardSpec("weight", "Weight", CardCategory.BODY, true, CardSize.HALF, "water", CardTarget.Route("log:WEIGHT"),
            quickLog = "WEIGHT", emptyHint = "Log your weight to see BMI and trend", baseHeightDp = 140),
        CardSpec("meals", "Meals", CardCategory.NUTRITION, true, CardSize.FULL, "weight", CardTarget.Route("log:MEAL"),
            quickLog = "MEAL", emptyHint = "Snap a photo of your meal for an estimate", baseHeightDp = 150),
        CardSpec("bp", "Blood pressure", CardCategory.HEART, false, CardSize.HALF, "meals", CardTarget.Route("log:BP"),
            quickLog = "BP", emptyHint = "Log a reading from your cuff", baseHeightDp = 140),
        CardSpec("supplements", "Pills & supplements", CardCategory.WELLBEING, false, CardSize.HALF, "bp", CardTarget.Route("log:SUPPLEMENT"),
            quickLog = "SUPPLEMENT", emptyHint = "Add what you take to tick it off daily", baseHeightDp = 140),
        CardSpec("checkin", "Check-in", CardCategory.WELLBEING, false, CardSize.FULL, "supplements", CardTarget.Route("log:CHECKIN"),
            quickLog = "CHECKIN", emptyHint = "How are energy and stress today?", baseHeightDp = 130),
        CardSpec("ecg", "ECG", CardCategory.HEART, false, CardSize.HALF, "checkin", CardTarget.Route("log:ECG"),
            quickLog = "ECG", emptyHint = "Attach an ECG file or result", baseHeightDp = 140),
        // v1.1 (shell): BMI on its own (catalogue only; the Weight card keeps its BMI line). Opens the weight history.
        CardSpec("bmi", "BMI", CardCategory.BODY, false, CardSize.HALF, "weight", CardTarget.Route("log:bmi"),
            emptyHint = "Add your height in Profile (your avatar, top right)", baseHeightDp = 140),
        // v1.1 quick-log action tiles: catalogue only (existing layouts don't change); short tiles, pair two side by side.
        CardSpec("act_water", "+250 ml water", CardCategory.QUICK, false, CardSize.HALF, "bmi", null,
            emptyHint = "One tap logs a glass, with Undo", baseHeightDp = ACTION_TILE_DP),
        CardSpec("act_meal", "Meal photo", CardCategory.QUICK, false, CardSize.HALF, "act_water", null,
            emptyHint = "Opens the camera for an estimate", baseHeightDp = ACTION_TILE_DP),
        CardSpec("act_weight", "Log weight", CardCategory.QUICK, false, CardSize.HALF, "act_meal", null,
            emptyHint = "Opens the weight log", baseHeightDp = ACTION_TILE_DP),
        CardSpec("act_checkin", "Check-in", CardCategory.QUICK, false, CardSize.HALF, "act_weight", null,
            emptyHint = "Energy, stress and soreness", baseHeightDp = ACTION_TILE_DP),
        CardSpec("act_meditate", "Meditate", CardCategory.QUICK, false, CardSize.HALF, "act_checkin", null,
            emptyHint = "Starts a session picked for now", baseHeightDp = ACTION_TILE_DP),
        // v1.3: Start workout (opens the Routines page: a routine or an empty workout)
        CardSpec("act_workout", "Start workout", CardCategory.QUICK, false, CardSize.HALF, "act_meditate", null,
            emptyHint = "Pick a routine or start empty", baseHeightDp = ACTION_TILE_DP),
))

/** v1.1 action tile height at fontScale 1.0 (dp). */
const val ACTION_TILE_DP = 76
