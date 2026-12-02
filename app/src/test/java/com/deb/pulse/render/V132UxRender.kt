package com.deb.pulse.render

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.deb.pulse.data.AppSettings
import com.deb.pulse.data.CachedState
import com.deb.pulse.data.Diagnostics
import com.deb.pulse.score.Sex
import com.deb.pulse.score.UserProfile
import com.deb.pulse.train.Exercise
import com.deb.pulse.train.ExerciseType
import com.deb.pulse.train.LoggedSet
import com.deb.pulse.train.PlannedSet
import com.deb.pulse.train.Routine
import com.deb.pulse.train.RoutineExercise
import com.deb.pulse.train.Workout
import com.deb.pulse.train.WorkoutOps
import com.deb.pulse.train.data.Account
import com.deb.pulse.train.data.AccountMode
import com.deb.pulse.train.data.BundledLibrary
import com.deb.pulse.train.data.HealthWorkouts
import com.deb.pulse.ui.WorkoutActions
import com.deb.pulse.ui.profile.LocalProfileAvatar
import com.deb.pulse.ui.profile.ProfileAvatar
import com.deb.pulse.ui.profile.ProfileRow
import com.deb.pulse.ui.profile.ProfileScreen
import com.deb.pulse.ui.screens.CardEyebrow
import com.deb.pulse.ui.screens.SettingsCard
import com.deb.pulse.ui.screens.SettingsScreen
import com.deb.pulse.ui.screens.TextAction
import com.deb.pulse.ui.train.ActivityLogScreen
import com.deb.pulse.ui.train.InjuriesCard
import com.deb.pulse.ui.train.LiveWorkoutRequests
import com.deb.pulse.ui.train.LiveWorkoutScreen
import com.deb.pulse.ui.train.ProfileDraft
import com.deb.pulse.ui.train.ProfileForm
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * v1.3.2 UX (Deb's 1 Nov device test #6-#9): Profile screen, Settings with the avatar + Profile row, the Log
 * activity timer with and without heart rate, and the Finish sheet (nothing ticked; sets show numbers).
 * → -Ppulse.renderOut=design/screens-v1.3.2/ux
 */
@RunWith(RenderRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h1600dp-xhdpi")
class V132UxRender : RenderBase() {
    private val lib by lazy { BundledLibrary.load(app) }
    private val now = System.currentTimeMillis()
    private val min = 60_000L
    private val acct = Account(mode = AccountMode.LOCAL, name = "Debangshu Singh", bodyweightKg = 65.0, loaded = true)
    private val avatar: @androidx.compose.runtime.Composable () -> Unit = { ProfileAvatar(acct.name, acct.email, null, 40.dp) {} }

    // ------------------------------------------------------------------ Profile

    @Test fun a01Profile() {
        show {
            ProfileScreen(acct, null, onBack = {}) {
                Column {
                    SettingsCard {
                        CardEyebrow("About you")
                        androidx.compose.material3.Text("Local profile · your data stays on this phone", style = com.deb.pulse.ui.PulseTheme.type.bodyS.copy(color = com.deb.pulse.ui.PulseTheme.tokens.text.secondary))
                        Spacer(Modifier.height(16.dp))
                        ProfileForm(ProfileDraft(acct.name, 24, Sex.MALE, 65.0), height = 172.0, onHeight = {}, heightNote = "For BMI · entered by you") {}
                        TextAction("Read height from Health Connect", start = true) {}
                    }
                    Spacer(Modifier.height(12.dp))
                    InjuriesCard(listOf(com.deb.pulse.train.Injury(com.deb.pulse.train.BodyArea.LOWER_BACK, updatedAt = now - 3 * 86_400_000L)), { _, _ -> }) {}
                }
            }
        }
        shot("01-profile")
    }

    // ------------------------------------------------------------------ Settings

    private fun settings(name: String, scrollTo: Int) {
        val sc = ScrollState(0)
        show {
            CompositionLocalProvider(LocalProfileAvatar provides avatar) {
                SettingsScreen(AppSettings(profile = UserProfile(24, Sex.MALE)), CachedState(), emptySet(), Diagnostics(), onSave = {}, onDemo = {},
                    onAnimations = {}, onHaptics = {}, onDataCheck = {}, onBack = {}, showBack = false, onOpen = {}, scroll = sc,
                    account = { SettingsCard(padding = 4.dp) { ProfileRow(acct, 24, Sex.MALE) {} } },
                    appearance = { androidx.compose.material3.Text("THEME-PICKER") })
            }
        }
        if (scrollTo > 0) rule.runOnIdle { sc.dispatchRawDelta(scrollTo.toFloat()) }
        shot(name)
    }

    @Test fun b01SettingsTop() = settings("02-settings-top", 0)

    // ------------------------------------------------------------------ Log activity timer

    private fun timer(name: String, hr: HealthWorkouts.HrResult?) {
        val e = lib.first { it.id == "badminton" }
        show {
            ActivityLogScreen(e, "badminton" to now - 24 * min, {}, {}, { _, _, _, _ -> }, {},
                liveHr = { hr ?: HealthWorkouts.HrResult(null, null, null, 0.0, 0, "No heart rate from your watch in Health Connect for this window yet") },
                bodyweightKg = if (hr == null) null else 65.0, profile = UserProfile(24, Sex.MALE))
        }
        shot(name)
    }

    @Test fun c01TimerNoHr() = timer("03-timer-no-hr", null)
    @Test fun c02TimerHr() = timer("04-timer-hr", HealthWorkouts.HrResult(6.8, 128.0, 161.0, 22.0, 140, null, lastBpm = 142.0, lastAt = now - 40_000))

    @Test fun c03LogPreview() {
        val e = lib.first { it.id == "badminton" }
        show { ActivityLogScreen(e, null, {}, {}, { _, _, _, _ -> }, {}, bodyweightKg = 65.0, profile = UserProfile(24, Sex.MALE)) }
        shot("05-log-preview")
    }

    // ------------------------------------------------------------------ Finish sheet

    private fun typeOf(id: String) = lib.firstOrNull { it.id == id }?.type ?: ExerciseType.WEIGHT_REPS
    private inner class Fake(start: Workout) : WorkoutActions {
        var w by mutableStateOf(start)
        override fun typeOf(id: String) = this@V132UxRender.typeOf(id)
        override fun name(id: String) = lib.firstOrNull { it.id == id }?.name ?: id
        override fun exercise(id: String) = lib.firstOrNull { it.id == id }
        override fun previous(exerciseId: String) = emptyList<LoggedSet>()
        override fun edit(f: (Workout, Long) -> Workout) { w = f(w, System.currentTimeMillis()) }
        override fun toggleSet(uid: String, index: Int, prev: LoggedSet?): Boolean = false
        override fun addExercises(ids: List<String>) {}
        override fun swapExercise(uid: String, id: String) {}
        override fun saveCustomExercise(name: String, primary: String, secondary: List<String>, equipment: String, type: ExerciseType, onSaved: (Exercise) -> Unit) {}
        override fun setShowRpe(on: Boolean) {}
        override fun finishWorkout() {}
        override fun discard() {}
        override fun ensureService() {}
        override fun routine(id: String?) = null
    }

    private fun finish(name: String, prefilled: Boolean) {
        val id = if (lib.any { it.id == "romanian_deadlift_barbell" }) "romanian_deadlift_barbell" else "bench_press_barbell"
        val r = Routine("r1", "Workout", exercises = listOf(RoutineExercise("x1", id, List(2) { if (prefilled) PlannedSet(kg = 8.0, reps = 6) else PlannedSet() }, restSec = 90)))
        val f = Fake(WorkoutOps.fromRoutine(r, emptyList(), now - 16 * min, 65.0))
        LiveWorkoutRequests.openFinish = true
        show { LiveWorkoutScreen(f, f.w, lib, emptyList(), false, onMinimize = {}, onOpenExercise = {}) }
        shot(name)
    }

    @Test fun d01FinishSuggested() = finish("06-finish-tick-all", true)
    @Test fun d02FinishNothing() = finish("07-finish-nothing", false)
}
