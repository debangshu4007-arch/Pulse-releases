package com.deb.pulse.ui.alerts

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.deb.pulse.alerts.AlertCategory
import com.deb.pulse.alerts.AlertEngine
import com.deb.pulse.alerts.AlertNotifier
import com.deb.pulse.alerts.AlertRunner
import com.deb.pulse.alerts.AlertScheduler
import com.deb.pulse.alerts.AlertSettings
import com.deb.pulse.alerts.AlertStore
import com.deb.pulse.alerts.Feedback
import com.deb.pulse.alerts.FuelGoal
import com.deb.pulse.alerts.HabitModel
import com.deb.pulse.alerts.MealSlot
import com.deb.pulse.alerts.OemDelivery
import com.deb.pulse.alerts.PHASE1_RULES
import com.deb.pulse.alerts.Routine
import com.deb.pulse.alerts.RoutineModel
import com.deb.pulse.alerts.Weights
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.log.MtChip
import com.deb.pulse.ui.screens.SettingsCard
import com.deb.pulse.ui.screens.SettingsDivider
import com.deb.pulse.ui.screens.SettingsSection
import com.deb.pulse.ui.screens.SettingsSubPage
import com.deb.pulse.ui.screens.SettingsToggleRow
import com.deb.pulse.ui.screens.TextAction
import com.deb.pulse.ui.theme.ButtonKind
import com.deb.pulse.ui.theme.PulseButton
import com.deb.pulse.ui.theme.PulseShapes
import com.deb.pulse.ui.theme.PulseSpace
import java.time.format.TextStyle
import java.util.Locale

object AlertRoutes {
    const val SETTINGS = "settings:alerts"
}

/** Settings › Alerts as a full route (back pill, hero, the card stack). */
@Composable
fun AlertsRoute(onBack: () -> Unit) {
    SettingsSubPage("Alerts", "A few well-timed nudges from your own routine. Worked out on this phone.", onBack) { AlertsSettings() }
}

/** The live screen: wires the store, the notification permission and the scheduler to [AlertsSettingsContent]. */
@Composable
fun AlertsSettings() {
    val ctx = LocalContext.current
    val store = remember { AlertStore.get(ctx) }
    val s by store.settings.collectAsStateWithLifecycle()
    val state by store.state.collectAsStateWithLifecycle()
    var resumes by remember { mutableIntStateOf(0) }
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) resumes++ }
        owner.lifecycle.addObserver(o)
        onDispose { owner.lifecycle.removeObserver(o) }
    }
    val canPost = remember(resumes, s.enabled) { AlertNotifier.canPost(ctx) }
    val exact = remember(resumes) { AlertScheduler.canExact(ctx) }
    var routine by remember { mutableStateOf<Routine?>(null) }
    LaunchedEffect(Unit) { routine = runCatching { AlertRunner.routine(ctx) }.getOrNull() }
    var tested by remember { mutableStateOf<Boolean?>(null) }
    var testHint by remember { mutableStateOf<String?>(null) }
    val xiaomi = remember { OemDelivery.isXiaomiDevice() }
    var throughPulse by remember { mutableStateOf(store.throughPulse(xiaomi)) }
    var soundNote by remember { mutableStateOf<String?>(null) }
    var diag by remember { mutableStateOf<String?>(null) }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { resumes++ }
    fun askPermission() {
        val activity = ctx as? android.app.Activity
        val blocked = store.notifAsked && Build.VERSION.SDK_INT >= 33 && activity != null &&
            !activity.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
        if (Build.VERSION.SDK_INT >= 33 && !AlertNotifier.permissionGranted(ctx) && !blocked) {
            store.notifAsked = true
            runCatching { launcher.launch(Manifest.permission.POST_NOTIFICATIONS) }
        } else openNotificationSettings(ctx)
    }
    fun update(f: (AlertSettings) -> AlertSettings) {
        val was = store.settings.value.enabled
        val n = store.updateSettings(f)
        AlertScheduler.ensure(ctx)
        // only switching Alerts on asks; while blocked, the card at the top has the "Allow notifications" button
        if (n.enabled && !was && !AlertNotifier.canPost(ctx)) askPermission()
    }

    AlertsSettingsContent(
        s = s, routine = routine, canPost = canPost, exact = exact,
        muted = PHASE1_RULES.filter { state.muted(it.id) }.map { it.id to it.label },
        paused = PHASE1_RULES.filter { state.paused(it.id) }.map { it.id to it.label },
        tested = tested,
        onUpdate = ::update,
        onAllow = ::askPermission,
        onExact = { AlertScheduler.exactSettingsIntent(ctx)?.let { runCatching { ctx.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } } },
        onUnmute = { id -> store.updateState { Weights.reset(it, id) } },
        onUnpause = { id -> store.updateState { Feedback.unpause(it, id) }; AlertScheduler.ensure(ctx) },
        onResetLearning = {
            store.updateState { Feedback.resetLearning(it) }
            update { it.copy(disabledMeals = emptySet(), pinnedMeals = emptyMap(), pinnedBedMin = null) }
        },
        onTest = {
            tested = AlertNotifier.test(ctx)
            testHint = if (tested == true) AlertNotifier.silentHint(ctx) else null
            diag = com.deb.pulse.alerts.AlertDiagnostics.collect(ctx)
            if (tested == false) askPermission()
        },
        testHint = testHint,
        testPlayedByPulse = tested == true && AlertNotifier.lastPlay?.startsWith("pulse played") == true,
        diagnostics = diag,
        sound = SoundActions(
            throughPulse = throughPulse,
            note = soundNote,
            onThroughPulse = { on -> store.setThroughPulse(on); throughPulse = on },
            onPlay = {
                val err = com.deb.pulse.alerts.AlertPlayer.play(ctx, AlertCategory.NUDGES)
                soundNote = if (err == null) "Playing the Nudges sound. If you hear nothing, check the notification volume." else "Couldn't play it: $err"
            },
            onCopy = {
                val text = com.deb.pulse.alerts.AlertDiagnostics.collect(ctx)
                diag = text
                soundNote = if (com.deb.pulse.alerts.AlertDiagnostics.copy(ctx, text)) "Diagnostics copied. Paste them into a message." else "Couldn't copy. The text is shown below the test button."
            },
        ),
        oem = if (xiaomi) OemActions(
            onAutostart = { OemDelivery.openAutostart(ctx) },
            onBattery = { OemDelivery.openBattery(ctx) },
            onNotifications = { OemDelivery.openNotifications(ctx) },
        ) else null,
    )
}

private fun openNotificationSettings(ctx: Context) {
    val i = if (Build.VERSION.SDK_INT >= 26) Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
        else Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:${ctx.packageName}"))
    runCatching { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

private fun slotsLine(r: Routine?): String {
    val slots = r?.slots?.values?.sortedBy { it.day.value }.orEmpty()
    if (slots.isEmpty()) return "Learning. Needs 3 of the last 4 weeks at a similar time on a weekday."
    return slots.joinToString(" · ") { it.day.getDisplayName(TextStyle.SHORT, Locale.UK) + " " + RoutineModel.clock(it.startMin) }
}

private fun sleepLine(r: Routine?): String {
    val s = r?.sleep ?: return "Learning. Needs 3 nights of sleep data."
    val base = "${RoutineModel.clock(s.bedMin)} to ${RoutineModel.clock(s.wakeMin)}, from ${s.nights} nights"
    val wd = r.sleepWeekday; val we = r.sleepWeekend
    if (wd == null || we == null || com.deb.pulse.alerts.HabitModel.apart(wd.bedMin, we.bedMin) < 30) return base
    return "Weeknights ${RoutineModel.clock(wd.bedMin)} to ${RoutineModel.clock(wd.wakeMin)} · " +
        "Fri & Sat ${RoutineModel.clock(we.bedMin)} to ${RoutineModel.clock(we.wakeMin)}"
}

/** Smart Alerts: the learned meal windows ("Lunch 13:00–13:40 · weekends 14:10"), only for meals Pulse reminds about. */
private fun mealsLine(r: Routine?): String {
    val lines = com.deb.pulse.alerts.MealSlot.entries.mapNotNull { slot ->
        val h = r?.meals?.get(slot) ?: return@mapNotNull null
        val wd = h.weekday.takeIf { it.confidence >= com.deb.pulse.alerts.HabitModel.MIN_CONFIDENCE }
        val we = h.weekend.takeIf { it.confidence >= com.deb.pulse.alerts.HabitModel.MIN_CONFIDENCE }
        fun span(w: com.deb.pulse.alerts.MealWindow) = "${RoutineModel.clock(w.startMin)}–${RoutineModel.clock(w.endMin)}"
        when {
            wd == null && we == null -> null
            wd != null && we != null && wd == we -> "${slot.label} ${span(wd)}"
            wd != null && we != null -> "${slot.label} ${span(wd)} · weekends ${span(we)}"
            wd != null -> "${slot.label} ${span(wd)} (weekdays)"
            else -> "${slot.label} ${span(we!!)} (weekends)"
        }
    }
    if (lines.isEmpty()) return if (r?.meals.isNullOrEmpty()) "Learning. Needs a week of meal logs, with a meal logged on 5 or more days."
        else "No regular meal times yet, so no meal reminders."
    return lines.joinToString("\n") + "\nA reminder comes ${com.deb.pulse.alerts.MealLog.GRACE_MIN} min after a window ends with nothing logged."
}

/** Stateless content (also used by renders): permission card, master toggle, categories, guardrails, routine, muted. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AlertsSettingsContent(
    s: AlertSettings, routine: Routine?, canPost: Boolean, exact: Boolean, muted: List<Pair<String, String>>, tested: Boolean?,
    onUpdate: ((AlertSettings) -> AlertSettings) -> Unit, onAllow: () -> Unit, onExact: () -> Unit, onUnmute: (String) -> Unit, onTest: () -> Unit,
    testHint: String? = null, oem: OemActions? = null,
    sound: SoundActions? = null, testPlayedByPulse: Boolean = false, diagnostics: String? = null,
    paused: List<Pair<String, String>> = emptyList(),
    onUnpause: (String) -> Unit = {},
    onResetLearning: () -> Unit = {},
) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type

    if (s.enabled && !canPost) {
        SettingsCard {
            Text("Notifications are off for Pulse", style = type.labelL.copy(color = tk.text.primary), maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(PulseSpace.x1))
            Text("Alerts need permission to show. You can turn categories off below at any time.", style = type.bodyS.copy(color = tk.text.secondary))
            Spacer(Modifier.height(PulseSpace.x3))
            PulseButton("Allow notifications", onAllow, Modifier.fillMaxWidth(), height = 44.dp)
        }
        Spacer(Modifier.height(PulseSpace.cardGap))
    }

    SettingsCard(padding = PulseSpace.x1) {
        SettingsToggleRow("Alerts", "Missed sessions, wind-down, low-recovery mornings, fuel gaps and wins.", s.enabled) { on -> onUpdate { it.copy(enabled = on) } }
    }
    if (!s.enabled) return

    SettingsSection("Categories")
    SettingsCard(padding = PulseSpace.x1) {
        AlertCategory.entries.forEachIndexed { i, c ->
            if (i > 0) SettingsDivider()
            SettingsToggleRow(c.label, c.help, c !in s.off) { on -> onUpdate { it.copy(off = if (on) it.off - c else it.off + c) } }
        }
    }

    SettingsSection("Guardrails")
    SettingsCard(padding = PulseSpace.x1) {
        val (qs, qe) = AlertEngine.quietHours(s, routine ?: Routine())
        SettingsToggleRow("Quiet hours follow my sleep",
            if (s.quietAuto) "${RoutineModel.clock(qs)} to ${RoutineModel.clock(qe)}. Only a late-night sleep nudge gets through." else "Set your own hours below.",
            s.quietAuto) { on -> onUpdate { it.copy(quietAuto = on, quietStartMin = qs, quietEndMin = qe) } }
        if (!s.quietAuto) {
            StepRow("Starts", RoutineModel.clock(s.quietStartMin), true, true,
                { onUpdate { it.copy(quietStartMin = (it.quietStartMin - 15).mod(1440)) } }, { onUpdate { it.copy(quietStartMin = (it.quietStartMin + 15).mod(1440)) } })
            StepRow("Ends", RoutineModel.clock(s.quietEndMin), true, true,
                { onUpdate { it.copy(quietEndMin = (it.quietEndMin - 15).mod(1440)) } }, { onUpdate { it.copy(quietEndMin = (it.quietEndMin + 15).mod(1440)) } })
        }
        SettingsDivider()
        StepRow("Daily limit", if (s.dailyCap == 1) "1 alert" else "${s.dailyCap} alerts", s.dailyCap > AlertSettings.MIN_CAP, s.dailyCap < AlertSettings.MAX_CAP,
            { onUpdate { it.copy(dailyCap = (it.dailyCap - 1).coerceAtLeast(AlertSettings.MIN_CAP)) } },
            { onUpdate { it.copy(dailyCap = (it.dailyCap + 1).coerceAtMost(AlertSettings.MAX_CAP)) } })
        SettingsDivider()
        Column(Modifier.fillMaxWidth().padding(horizontal = PulseSpace.x4, vertical = PulseSpace.x3)) {
            Text("Fuel goal", style = type.labelL.copy(color = tk.text.primary), maxLines = 1, softWrap = false)
            Text("Protein target ${"%.1f".format(Locale.UK, s.fuelGoal.proteinPerKg)} g per kg of bodyweight. Checked an hour before your usual dinner (or 19:00) on days you log meals.",
                style = type.bodyS.copy(color = tk.text.secondary))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(PulseSpace.chipGap), modifier = Modifier.padding(top = PulseSpace.x1)) {
                FuelGoal.entries.forEach { g -> MtChip(g.label, s.fuelGoal == g, tk.atmos.train) { onUpdate { it.copy(fuelGoal = g) } } }
            }
        }
    }

    if (oem != null) {
        SettingsSection("Make sure alerts arrive")
        MakeSureCard(oem, exact, onExact)
    } else if (!exact && s.on(AlertCategory.WIND_DOWN)) {
        Spacer(Modifier.height(PulseSpace.cardGap))
        SettingsCard {
            Text("On-time bedtime nudges", style = type.labelL.copy(color = tk.text.primary), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(PulseSpace.x1))
            Text("Without exact alarms Android can deliver wind-down and meal reminders a few minutes late.", style = type.bodyS.copy(color = tk.text.secondary))
            TextAction("Allow exact alarms", start = true, onClick = onExact)
        }
    }

    if (sound != null) {
        SettingsSection("Sound")
        SoundCard(sound)
    }

    SettingsSection("What Pulse has learned")
    SettingsCard {
        Text("Usual workouts", style = type.labelL.copy(color = tk.text.primary), maxLines = 1, softWrap = false)
        Text(slotsLine(routine), style = type.bodyS.copy(color = tk.text.secondary))
        Spacer(Modifier.height(PulseSpace.x3))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Usual sleep", style = type.labelL.copy(color = tk.text.primary), maxLines = 1, softWrap = false)
                Text(sleepLine(routine), style = type.bodyS.copy(color = tk.text.secondary))
            }
            val pinnedBed = s.pinnedBedMin
            TextAction(if (pinnedBed != null) "Unpin" else "Pin") {
                val fallback = routine?.sleep?.bedMin ?: (23 * 60)
                onUpdate { it.copy(pinnedBedMin = if (pinnedBed != null) null else HabitModel.round5(fallback)) }
            }
        }
        if (s.pinnedBedMin != null) {
            StepRow("Pinned bedtime", RoutineModel.clock(s.pinnedBedMin), true, true,
                { onUpdate { it.copy(pinnedBedMin = ((it.pinnedBedMin ?: 23 * 60) - 15).mod(1440)) } },
                { onUpdate { it.copy(pinnedBedMin = ((it.pinnedBedMin ?: 23 * 60) + 15).mod(1440)) } })
        }
        Spacer(Modifier.height(PulseSpace.x3))
        Text("Usual meals", style = type.labelL.copy(color = tk.text.primary), maxLines = 1, softWrap = false)
        Text(mealsLine(routine), style = type.bodyS.copy(color = tk.text.secondary))
        Spacer(Modifier.height(PulseSpace.x2))
        MealSlot.entries.forEach { slot ->
            MealHabitRow(slot, routine?.meals?.get(slot), s, onUpdate)
        }
        Spacer(Modifier.height(PulseSpace.x1))
        TextAction("Reset learning", start = true, onClick = onResetLearning)
    }

    if (muted.isNotEmpty() || paused.isNotEmpty()) {
        SettingsSection("Muted & paused")
        SettingsCard(padding = PulseSpace.x1) {
            val allMuted = muted.map { Triple(it.first, it.second, "Marked not useful" to false) } +
                paused.filter { p -> muted.none { it.first == p.first } }
                    .map { Triple(it.first, it.second, "Paused: you weren't using this" to true) }
            allMuted.forEachIndexed { i, (id, label, info) ->
                val (reason, isPaused) = info
                if (i > 0) SettingsDivider()
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = PulseSpace.x4, end = PulseSpace.x2), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = PulseSpace.x2)) {
                        Text(label, style = type.labelL.copy(color = tk.text.primary), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        Text(reason, style = type.bodyS.copy(color = tk.text.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    TextAction("Turn on") { if (isPaused) onUnpause(id) else onUnmute(id) }
                }
            }
        }
    }

    Spacer(Modifier.height(PulseSpace.section))
    PulseButton("Send a test alert", onTest, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary, height = 44.dp)
    if (tested == true) Text(when {
            testHint != null -> "Sent, but it may be silent. $testHint"
            testPlayedByPulse -> "Sent. Pulse played the Nudges sound."
            else -> "Sent. It should ring now."
        },
        style = type.bodyS.copy(color = if (testHint == null) tk.text.secondary else tk.text.primary),
        modifier = Modifier.fillMaxWidth().padding(top = PulseSpace.x2), textAlign = TextAlign.Center)
    if (diagnostics != null) Text(diagnostics, style = type.small.copy(color = tk.text.tertiary),
        modifier = Modifier.fillMaxWidth().padding(top = PulseSpace.x3))
}

@Composable
private fun MealHabitRow(
    slot: MealSlot,
    habit: com.deb.pulse.alerts.MealHabit?,
    s: AlertSettings,
    onUpdate: ((AlertSettings) -> AlertSettings) -> Unit,
) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    val off = slot in s.disabledMeals
    val pinned = s.pinnedMeals[slot]
    val summary = when {
        off -> "Off"
        pinned != null -> "Pinned for ${RoutineModel.clock(pinned)}"
        habit != null -> {
            val w = habit.weekday
            val pct = (w.confidence * 100).toInt()
            "${RoutineModel.clock(w.startMin)}–${RoutineModel.clock(w.endMin)} · $pct%"
        }
        else -> "Learning (default ~${RoutineModel.clock(HabitModel.DEFAULT_CENTER[slot] ?: 12 * 60)})"
    }
    Column(Modifier.fillMaxWidth().padding(vertical = PulseSpace.x1)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = PulseSpace.x2)) {
                Text(slot.label, style = type.labelL.copy(color = tk.text.primary), maxLines = 1, softWrap = false)
                Text(summary, style = type.bodyS.copy(color = tk.text.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (!off) {
                TextAction(if (pinned != null) "Unpin" else "Pin") {
                    val base = habit?.weekday?.endMin?.let { (it + com.deb.pulse.alerts.MealLog.GRACE_MIN).coerceAtMost(23 * 60 + 30) }
                        ?: HabitModel.DEFAULT_CENTER[slot] ?: (13 * 60)
                    onUpdate { cur ->
                        val next = if (pinned != null) cur.pinnedMeals - slot else cur.pinnedMeals + (slot to HabitModel.round5(base))
                        cur.copy(pinnedMeals = next)
                    }
                }
            }
            TextAction(if (off) "On" else "Off") {
                onUpdate { cur ->
                    cur.copy(disabledMeals = if (off) cur.disabledMeals - slot else cur.disabledMeals + slot)
                }
            }
        }
        if (!off && pinned != null) {
            StepRow("${slot.label} ping", RoutineModel.clock(pinned), pinned >= 15, pinned <= 23 * 60 + 15,
                { onUpdate { cur -> cur.copy(pinnedMeals = cur.pinnedMeals + (slot to (pinned - 15).coerceAtLeast(0))) } },
                { onUpdate { cur -> cur.copy(pinnedMeals = cur.pinnedMeals + (slot to (pinned + 15).coerceAtMost(23 * 60 + 30))) } })
        }
    }
}

/** 1.3.7-dev Sound card: Pulse-played sounds, a raw sound test and the diagnostics copy. */
class SoundActions(val throughPulse: Boolean, val note: String?, val onThroughPulse: (Boolean) -> Unit, val onPlay: () -> Unit, val onCopy: () -> Unit)

@Composable
private fun SoundCard(a: SoundActions) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    SettingsCard(padding = PulseSpace.x1) {
        SettingsToggleRow("Play alert sounds through Pulse", "Recommended on Xiaomi, where alerts can arrive silent.", a.throughPulse, onChange = a.onThroughPulse)
        SettingsDivider()
        OemRow("Play sound only", "The Nudges sound, no notification", "Play", a.onPlay)
        SettingsDivider()
        OemRow("Copy alert diagnostics", "Sound and channel details to paste", "Copy", a.onCopy)
        a.note?.let {
            Text(it, style = type.bodyS.copy(color = tk.text.secondary), maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = PulseSpace.x4, vertical = PulseSpace.x2))
        }
    }
}

/** Xiaomi / Redmi / POCO: the system pages that decide whether alerts arrive in the background. */
class OemActions(val onAutostart: () -> Unit, val onBattery: () -> Unit, val onNotifications: () -> Unit)

/** 1.3.6 "Make sure alerts arrive" (HyperOS): one line of why, then one row per system page. */
@Composable
private fun MakeSureCard(oem: OemActions, exact: Boolean, onExact: () -> Unit) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    SettingsCard(padding = PulseSpace.x1) {
        Text("HyperOS can stop Pulse in the background. Turn these on so alerts arrive on time and with sound.",
            style = type.bodyS.copy(color = tk.text.secondary), modifier = Modifier.padding(horizontal = PulseSpace.x4, vertical = PulseSpace.x2))
        SettingsDivider()
        OemRow("Autostart", "Let Pulse start after a restart", "Open", oem.onAutostart)
        SettingsDivider()
        OemRow("Battery", "Set to No restrictions", "Open", oem.onBattery)
        SettingsDivider()
        OemRow("Notifications", "Sound, floating and lock screen", "Open", oem.onNotifications)
        SettingsDivider()
        OemRow("Exact alarms", if (exact) "Allowed" else "For on-time bedtime nudges", if (exact) "Check" else "Allow", onExact)
    }
}

@Composable
private fun OemRow(label: String, help: String, action: String, onClick: () -> Unit) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = PulseSpace.x4, end = PulseSpace.x2), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = PulseSpace.x2)) {
            Text(label, style = type.labelL.copy(color = tk.text.primary), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            Text(help, style = type.bodyS.copy(color = tk.text.secondary), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        }
        TextAction(action, onClick = onClick)
    }
}

/** Label on the left, value between a − and a + button (48 dp targets). */
@Composable
private fun StepRow(label: String, value: String, canDown: Boolean, canUp: Boolean, onDown: () -> Unit, onUp: () -> Unit) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = PulseSpace.x4, end = PulseSpace.x2), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = type.labelL.copy(color = tk.text.primary), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        StepBtn("−", "Less", canDown, onDown)
        Text(value, style = type.labelL.copy(color = tk.text.primary, fontFeatureSettings = "tnum"), maxLines = 1, softWrap = false,
            textAlign = TextAlign.Center, modifier = Modifier.widthIn(min = 72.dp))
        StepBtn("+", "More", canUp, onUp)
    }
}

@Composable
private fun StepBtn(text: String, desc: String, enabled: Boolean, onClick: () -> Unit) {
    val tk = PulseTheme.tokens
    Box(Modifier.size(48.dp).clip(PulseShapes.full).clickable(enabled = enabled, onClick = onClick).semantics { role = Role.Button; contentDescription = desc },
        contentAlignment = Alignment.Center) {
        Box(Modifier.size(34.dp).clip(PulseShapes.full).background(tk.glass.fill(if (enabled) 0.10f else 0.04f)).border(1.dp, tk.glass.line(if (enabled) 0.22f else 0.10f), PulseShapes.full),
            contentAlignment = Alignment.Center) {
            Text(text, style = PulseTheme.type.labelL.copy(color = if (enabled) tk.text.primary else tk.text.tertiary), maxLines = 1, softWrap = false)
        }
    }
}
