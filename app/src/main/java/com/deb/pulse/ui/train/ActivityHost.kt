package com.deb.pulse.ui.train

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.deb.pulse.score.DailyScore
import com.deb.pulse.train.ActivityCategory
import com.deb.pulse.ui.TrainViewModel

/**
 * v1.1 glue between MainActivity's route stack and the Activities area, so MainActivity only needs a one-line tab
 * call and one `when` branch. [push] / [pop] / [remove] are MainActivity's stack functions.
 */
object ActivityHost {
    @Composable
    fun Tab(
        tv: TrainViewModel, scores: List<DailyScore>, interrupted: Boolean,
        push: (String) -> Unit, onStartWorkout: () -> Unit, onResume: () -> Unit, onPlates: () -> Unit, onHistory: () -> Unit,
    ) {
        val active by tv.active.collectAsStateWithLifecycle()
        val workouts by tv.workouts.collectAsStateWithLifecycle()
        val imported by tv.imported.collectAsStateWithLifecycle()
        val library by tv.library.collectAsStateWithLifecycle()
        val timer by tv.activityTimer.collectAsStateWithLifecycle()
        val layout by tv.activitiesLayout.collectAsStateWithLifecycle()
        LaunchedEffect(Unit) { tv.refreshImported() }
        ActivitiesScreen(
            active, interrupted, workouts, imported, scores, library, timer, layout, tv::name, tv::typeOf,
            onResume = onResume, onDiscard = { tv.discard() }, onStartWorkout = onStartWorkout,
            onPick = { push(ActivityRoutes.pick(it)) }, onLog = { push(ActivityRoutes.log(it)) }, onRoutines = { push(ActivityRoutes.ROUTINES) },
            onOpenWorkout = { push("w:$it") }, onOpenImported = { push(ActivityRoutes.imported(it)) }, onLayout = tv::setActivitiesLayout,
            onLibrary = { push("library") }, onPlates = onPlates, onHistory = onHistory,
        )
    }

    /** History tab with the watch / Health Connect sessions and the hide-undo bar. */
    @Composable
    fun History(tv: TrainViewModel, push: (String) -> Unit, onStart: () -> Unit, units: com.deb.pulse.log.UnitSystem = com.deb.pulse.log.UnitSystem.METRIC) {
        val workouts by tv.workouts.collectAsStateWithLifecycle()
        val imported by tv.imported.collectAsStateWithLifecycle()
        val undo by tv.lastHidden.collectAsStateWithLifecycle()
        LaunchedEffect(Unit) { tv.refreshImported() }
        HistoryScreen(workouts, tv::name, tv::typeOf, onOpen = { push("w:$it") }, onExercises = { push("stats") }, onStart = onStart,
            imported = imported, onOpenImported = { push(ActivityRoutes.imported(it)) }, undo = undo, onUndo = { tv.undoHide() }, onUndoDismiss = { tv.clearUndo() }, units = units)
    }

    /** Routes from [ActivityRoutes.handles]. [routines] draws the routines page (MainActivity's existing TrainScreen call). */
    @Composable
    fun Route(
        r: String, tv: TrainViewModel, pop: () -> Unit, push: (String) -> Unit, remove: (String) -> Unit,
        routines: @Composable (onBack: () -> Unit) -> Unit,
    ) {
        val library by tv.library.collectAsStateWithLifecycle()
        val imported by tv.imported.collectAsStateWithLifecycle()
        val timer by tv.activityTimer.collectAsStateWithLifecycle()
        when {
            r == ActivityRoutes.ROUTINES -> routines { pop() }
            r.startsWith(ActivityRoutes.PICK) -> {
                BackHandler { pop() }
                val cat = ActivityCategory.of(r.removePrefix(ActivityRoutes.PICK))
                ActivityPicker(library, cat, cat?.label ?: "Log activity", onBack = { pop() }, onPick = { id -> remove(r); push(ActivityRoutes.log(id)) })
            }
            r.startsWith(ActivityRoutes.LOG) -> {
                val id = r.removePrefix(ActivityRoutes.LOG)
                val e = library.firstOrNull { it.id == id }
                if (e == null) { if (library.isNotEmpty()) LaunchedEffect(Unit) { remove(r) } }
                else {
                    BackHandler { pop() }
                    val account by tv.account.collectAsStateWithLifecycle()
                    val profile by androidx.compose.runtime.produceState(com.deb.pulse.score.UserProfile()) { value = tv.userProfile() }
                    ActivityLogScreen(
                        e, timer, onStartTimer = { tv.startActivityTimer(id) }, onCancelTimer = { tv.stopActivityTimer() },
                        onSave = { s, en, km, notes -> tv.logActivity(id, s, en, km, notes) { wid -> remove(r); push("w:$wid") } },
                        onBack = { pop() }, liveHr = { tv.liveHr(it) }, bodyweightKg = account.bodyweightKg, profile = profile,
                    )
                }
            }
            r.startsWith(ActivityRoutes.SPORT) -> {
                BackHandler { pop() }
                val key = r.removePrefix(ActivityRoutes.SPORT)
                val s = imported.firstOrNull { it.key == key }
                ActivityPicker(library, null, "Change sport", onBack = { pop() }, selected = s?.sportId, onPick = { id -> tv.changeImportedSport(key, id); pop() })
            }
            r.startsWith(ActivityRoutes.IMPORTED) -> {
                val key = r.removePrefix(ActivityRoutes.IMPORTED)
                val s = imported.firstOrNull { it.key == key }
                if (s == null) LaunchedEffect(Unit) { remove(r) }
                else ImportedDetailScreen(
                    s, onBack = { pop() }, onRename = { tv.renameImported(key, it) }, onChangeSport = { push(ActivityRoutes.SPORT + key) },
                    onHide = { tv.hideImported(key) }, onReadHr = { tv.readImportedHr(key) },
                )
            }
            else -> LaunchedEffect(Unit) { remove(r) }
        }
    }
}
