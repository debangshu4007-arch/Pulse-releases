package com.deb.pulse.log

import java.time.ZoneId

/** Shared fixtures: one fully-populated and one minimal payload per metric. */
object LogFixtures {
    val IST: ZoneId = ZoneId.of("Asia/Kolkata")
    /** 2026-10-28T12:30:00+05:30 */
    const val T0 = 1_793_170_800_000L
    const val NOW = T0 + 60_000

    val fullMeal = Meal(
        MealType.LUNCH,
        listOf(
            MealItem("Dal tadka", "1 bowl", 200.0, 230.0, 12.0, 28.0, 8.0, 6.0, 2.0, 480.0, 0.8),
            MealItem("Jeera rice, \"basmati\"", "1 cup", 160.0, 210.0, 4.0, 45.0, 2.5, 1.0, 0.2, 5.0, 0.7),
        ),
        MealTotals(440.0, 16.0, 73.0, 10.5, 7.0, 2.2, 485.0), 40.0, "glm-5.3-flash", "{\"items\":[]}",
    )

    val full: List<LogPayload> = listOf(
        fullMeal,
        Water(500.0, "tea"),
        Weight(72.4, 18.5, 59.0, 55.0),
        Height(178.0),
        BodyFat(18.2),
        Bp(122, 81, 64, BpLocation.LEFT_UPPER_ARM, BodyPosition.SITTING_DOWN),
        Ecg("Kardia", "Normal sinus rhythm", 66, listOf("att-1", "att-2")),
        Supplement("Vitamin D3", SupplementCategory.SUPPLEMENT, 1000.0, "IU", DoseStatus.TAKEN, "sch-1"),
        CheckIn(4, 2, 3, false, 1.5, 120.0, listOf("travel", "jet_lag")),
        Mindfulness(MeditationMode.BOX_BREATHING, 10.0, true),
    )

    val minimal: List<LogPayload> = listOf(
        Meal(items = listOf(MealItem("Apple"))),
        Water(250.0), Weight(80.0), Height(165.5), BodyFat(25.0), Bp(110, 70), Ecg(), Supplement("Metformin"),
        CheckIn(energy = 3), Mindfulness(MeditationMode.OPEN_TIMER, 3.5, false),
    )

    fun rec(p: LogPayload, ts: Long = T0, src: SourceType = SourceType.MANUAL, id: String = "id-${p.key.name.lowercase()}") =
        if (src.isImport) LogRecords.imported(p, ts, null, 19800, src, "ref-$id", "Fitbit", NOW)
        else LogRecords.create(p, ts, NOW, IST, src, id = id)
}
