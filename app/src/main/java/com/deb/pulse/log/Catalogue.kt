package com.deb.pulse.log

enum class MetricCategory { NUTRITION, BODY, HEART, MEDS, WELLBEING, MIND }

/** What a record's primary number is. */
enum class ValueType { QUANTITY, PAIR, SCALE, EVENT, ATTACHMENT }

/** How one day of entries rolls up on a card / chart. */
enum class DayAggregate { SUM, LATEST, AVERAGE, COUNT }

/**
 * Display hints shared by the dashboard, quick-log sheets and history. Ruler values are in canonical units.
 * [icon] is a symbolic name the UI maps to a glyph.
 */
data class DisplayConfig(
    val icon: String,
    val decimals: Int = 0,
    val aggregate: DayAggregate = DayAggregate.LATEST,
    val rulerMin: Double? = null,
    val rulerMax: Double? = null,
    val rulerStep: Double? = null,
    /** One-tap quick-log amounts (e.g. water 250 / 500 ml). */
    val quickAmounts: List<Double> = emptyList(),
    val emptyHint: String,
)

/**
 * Code catalogue of every log metric (AUDIT §B: "a code catalogue, not a table"). [id] is the stable string used by
 * the dashboard registry; [key] is null for derived metrics (BMI), which are computed and never stored.
 * [hcRecord] names the Health Connect record type Pulse writes, null = local only.
 */
data class MetricDefinition(
    val id: String,
    val key: MetricKey?,
    val label: String,
    val unit: String?,
    val category: MetricCategory,
    val valueType: ValueType,
    val allowedSources: Set<SourceType>,
    val isDerived: Boolean = false,
    val hcRecord: String? = null,
    val display: DisplayConfig,
) {
    val hcWritable: Boolean get() = hcRecord != null
}

object Catalogue {
    private val OWN = setOf(SourceType.MANUAL)
    private val OWN_HC = setOf(SourceType.MANUAL, SourceType.IMPORTED_HC)
    private val OWN_HC_GH = setOf(SourceType.MANUAL, SourceType.IMPORTED_HC, SourceType.IMPORTED_GH)

    val MEAL = MetricDefinition(
        "meals", MetricKey.MEAL, "Meals", Units.KCAL, MetricCategory.NUTRITION, ValueType.QUANTITY,
        OWN_HC_GH + SourceType.AI_ESTIMATE_EDITED, hcRecord = "NutritionRecord",
        display = DisplayConfig("meal", aggregate = DayAggregate.SUM, emptyHint = "Snap or type a meal"),
    )
    val WATER = MetricDefinition(
        "water", MetricKey.WATER, "Water", Units.ML, MetricCategory.NUTRITION, ValueType.QUANTITY, OWN_HC_GH,
        hcRecord = "HydrationRecord",
        display = DisplayConfig("water", aggregate = DayAggregate.SUM, rulerMin = 50.0, rulerMax = 1500.0, rulerStep = 50.0,
            quickAmounts = listOf(250.0, 500.0), emptyHint = "Tap to add a glass"),
    )
    val WEIGHT = MetricDefinition(
        "weight", MetricKey.WEIGHT, "Weight", Units.KG, MetricCategory.BODY, ValueType.QUANTITY, OWN_HC_GH + SourceType.IMPORTED_APPLE, // v1.3 Apple import
        hcRecord = "WeightRecord",
        display = DisplayConfig("scale", decimals = 1, rulerMin = 30.0, rulerMax = 200.0, rulerStep = 0.1, emptyHint = "Log your weight"),
    )
    val HEIGHT = MetricDefinition(
        "height", MetricKey.HEIGHT, "Height", Units.CM, MetricCategory.BODY, ValueType.QUANTITY, OWN_HC,
        hcRecord = "HeightRecord",
        display = DisplayConfig("ruler", rulerMin = 120.0, rulerMax = 220.0, rulerStep = 0.5, emptyHint = "Add your height for BMI"),
    )
    val BODY_FAT = MetricDefinition(
        "body_fat", MetricKey.BODY_FAT, "Body fat", Units.PCT, MetricCategory.BODY, ValueType.QUANTITY, OWN_HC_GH,
        hcRecord = "BodyFatRecord",
        display = DisplayConfig("body", decimals = 1, rulerMin = 3.0, rulerMax = 60.0, rulerStep = 0.1, emptyHint = "Log a body-fat reading"),
    )
    val BP = MetricDefinition(
        "bp", MetricKey.BP, "Blood pressure", Units.MMHG, MetricCategory.HEART, ValueType.PAIR, OWN_HC,
        hcRecord = "BloodPressureRecord",
        display = DisplayConfig("bp", aggregate = DayAggregate.LATEST, emptyHint = "Log a reading"),
    )
    val ECG = MetricDefinition(
        "ecg", MetricKey.ECG, "ECG", null, MetricCategory.HEART, ValueType.ATTACHMENT, OWN,
        display = DisplayConfig("ecg", aggregate = DayAggregate.COUNT, emptyHint = "Attach an ECG result"),
    )
    val SUPPLEMENT = MetricDefinition(
        "supplements", MetricKey.SUPPLEMENT, "Pills & supplements", null, MetricCategory.MEDS, ValueType.EVENT, OWN,
        display = DisplayConfig("pill", aggregate = DayAggregate.COUNT, emptyHint = "Mark a dose taken"),
    )
    val CHECKIN = MetricDefinition(
        "checkin", MetricKey.CHECKIN, "Check-in", null, MetricCategory.WELLBEING, ValueType.SCALE, OWN,
        display = DisplayConfig("checkin", aggregate = DayAggregate.LATEST, rulerMin = 1.0, rulerMax = 5.0, rulerStep = 1.0,
            emptyHint = "How are you today?"),
    )
    val MINDFULNESS = MetricDefinition(
        "mindfulness", MetricKey.MINDFULNESS, "Mindfulness", Units.MIN, MetricCategory.MIND, ValueType.QUANTITY, OWN_HC,
        hcRecord = "MindfulnessSessionRecord",
        display = DisplayConfig("lotus", aggregate = DayAggregate.SUM, emptyHint = "Start a session"),
    )
    /** Derived from the latest weight + height ([Bmi]); never stored, never written to HC. */
    val BMI = MetricDefinition(
        "bmi", null, "BMI", "kg/m²", MetricCategory.BODY, ValueType.QUANTITY, emptySet(), isDerived = true,
        display = DisplayConfig("bmi", decimals = 1, emptyHint = "Needs a weight and a height"),
    )

    /** Every definition, in catalogue display order. */
    val all: List<MetricDefinition> = listOf(MEAL, WATER, WEIGHT, BMI, HEIGHT, BODY_FAT, BP, ECG, SUPPLEMENT, CHECKIN, MINDFULNESS)

    private val byKey: Map<MetricKey, MetricDefinition> = all.filter { it.key != null }.associateBy { it.key!! }
    private val byId: Map<String, MetricDefinition> = all.associateBy { it.id }

    fun of(key: MetricKey): MetricDefinition = byKey.getValue(key)
    fun byId(id: String): MetricDefinition? = byId[id]
    fun inCategory(c: MetricCategory) = all.filter { it.category == c }
}
