package com.deb.pulse.train.data

import android.content.Context
import com.deb.pulse.train.Exercise
import com.deb.pulse.train.TrainCodec
import org.json.JSONArray

/** The bundled exercise library (assets/exercises.json, ~170 common lifts and cardio + v1.0.1 sports and activities). */
object BundledLibrary {
    @Volatile private var cache: List<Exercise>? = null

    fun load(ctx: Context): List<Exercise> = cache ?: synchronized(this) {
        cache ?: run {
            val text = ctx.assets.open("exercises.json").bufferedReader().use { it.readText() }
            val a = JSONArray(text)
            (0 until a.length()).map { TrainCodec.exercise(a.getJSONObject(it)) }
        }.also { cache = it }
    }

    val MUSCLES = listOf(
        "Chest", "Shoulders", "Triceps", "Biceps", "Forearms", "Lats", "Upper Back", "Traps", "Lower Back", "Abs", "Obliques",
        "Quads", "Hamstrings", "Glutes", "Calves", "Adductors", "Abductors", "Neck", "Cardio", "Full Body", com.deb.pulse.train.Activities.SPORTS,
    )
    val EQUIPMENT = listOf("Barbell", "Dumbbell", "Machine", "Cable", "Bodyweight", "Kettlebell", "Smith Machine", "EZ Bar", "Trap Bar", "Band", "Plate", "Racket", "Ball", "Other", "None")
}
