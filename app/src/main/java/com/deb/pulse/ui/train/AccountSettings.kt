package com.deb.pulse.ui.train

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.PermissionController
import com.deb.pulse.score.Sex
import com.deb.pulse.train.data.Account
import com.deb.pulse.train.data.AccountMode
import com.deb.pulse.train.data.Cloud
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.TrainViewModel
import com.deb.pulse.ui.screens.CardEyebrow
import com.deb.pulse.ui.screens.SettingsCard
import com.deb.pulse.ui.screens.SettingsDivider
import com.deb.pulse.ui.screens.SettingsToggleRow
import com.deb.pulse.ui.theme.ButtonKind
import com.deb.pulse.ui.theme.DialogAction
import com.deb.pulse.ui.theme.GlassToggle
import com.deb.pulse.ui.theme.PulseButton
import com.deb.pulse.ui.theme.PulseDialog
import com.deb.pulse.ui.theme.PulseSpace
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.LocalDate

/** Profile draft vs the saved profile: whether "Save profile" shows (names compare trimmed). */
object ProfileEdit {
    fun dirty(edit: ProfileDraft?, saved: ProfileDraft): Boolean = edit != null && edit.copy(name = edit.name.trim()) != saved
}

/**
 * v1.3.2 Profile screen body (was the top of Settings → Account): who you are (name, age, sex, bodyweight, height
 * with "Read height from Health Connect") and Injuries. Same data model and stores as before (Account + settings
 * profile + ProfileBody height + Pinboard injuries), so the coach and every reader see no change.
 */
@Composable
fun ProfileSection(vm: TrainViewModel, account: Account, age: Int, sex: Sex, units: com.deb.pulse.log.UnitSystem = com.deb.pulse.log.UnitSystem.METRIC, birthDate: java.time.LocalDate? = null) {
    val ctx = LocalContext.current
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    // v0.8: the form follows the saved profile (name/bodyweight from the account, age/sex from settings) until edited.
    val saved = ProfileDraft(account.name, age, sex, account.bodyweightKg, birthDate)
    var edit by remember { mutableStateOf<ProfileDraft?>(null) }
    val draft = edit ?: saved
    val heightState = com.deb.pulse.ui.shell.rememberProfileHeight() // v1.1 (shell): Height for BMI
    val dirty = ProfileEdit.dirty(edit, saved) || heightState.dirty
    LaunchedEffect(saved) { if (edit?.copy(name = edit!!.name.trim()) == saved) edit = null }
    Column(verticalArrangement = Arrangement.spacedBy(PulseSpace.cardGap)) {
        SettingsCard {
            CardEyebrow("About you")
            Spacer(Modifier.height(PulseSpace.x1))
            Text(
                when (account.mode) {
                    AccountMode.GOOGLE -> account.email ?: Cloud.currentEmail(ctx) ?: "Signed in with Google"
                    else -> "Local profile · your data stays on this phone"
                },
                style = type.bodyS.copy(color = tk.text.secondary), maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            if (account.mode == AccountMode.GOOGLE) {
                Text(account.syncMessage?.let { m -> m + (account.lastSyncAt?.let { " · " + Fmt.date(it) + " " + Fmt.time(it) } ?: "") } ?: "Not synced yet",
                    style = type.bodyS.copy(color = tk.text.secondary))
            }
            Spacer(Modifier.height(PulseSpace.x4))
            ProfileForm(draft, height = heightState.draft ?: heightState.shown, onHeight = heightState.setDraft, heightNote = heightState.note, units = units) {
                edit = it.takeIf { d -> d != saved }
            }
            if (heightState.canAskHc) com.deb.pulse.ui.screens.TextAction("Read height from Health Connect", start = true) { heightState.askHc() }
            if (dirty) {
                Spacer(Modifier.height(PulseSpace.x3))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Not saved yet", style = type.bodyS.copy(color = tk.text.secondary), modifier = Modifier.weight(1f), maxLines = 1, softWrap = false)
                    PulseButton("Save profile", { if (edit != null) vm.saveProfile(draft.name.trim(), draft.age, draft.sex, draft.bodyweight, draft.birthDate); heightState.save() }, kind = ButtonKind.Secondary, height = 44.dp)
                }
            }
        }

        // v1.2 (roadmap/v1.2/hevy.md): tagged injuries (caution marks + safer swaps, AI coach context)
        InjuriesSettings()
    }
}

/**
 * Settings → Account: a Profile row (v1.3.2: name / body / injuries moved to the Profile screen), Google sign-in /
 * sign-out and sync, Training (Health Connect write, RPE) and Backup file.
 * v1.0: neutral glass cards from tokens, one toggle style, secondary glass buttons, PulseDialog for sign-out.
 */
@Composable
fun AccountSettings(vm: TrainViewModel, account: Account, age: Int, sex: Sex, onProfile: (() -> Unit)? = null, units: com.deb.pulse.log.UnitSystem = com.deb.pulse.log.UnitSystem.METRIC, birthDate: java.time.LocalDate? = null) {
    val ctx = LocalContext.current
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    var signOut by remember { mutableStateOf(false) }
    var signInMsg by remember { mutableStateOf<String?>(null) }
    var canWrite by remember { mutableStateOf<Boolean?>(null) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { it?.let(vm::export) }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::import) }
    val hcLauncher = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { canWrite = it.containsAll(vm.writePermission) }
    LaunchedEffect(Unit) { canWrite = runCatching { vm.canWriteHc() }.getOrDefault(false) }
    val busy by vm.busy.collectAsStateWithLifecycle()

    Column(verticalArrangement = Arrangement.spacedBy(PulseSpace.cardGap)) {
        if (onProfile != null) SettingsCard(padding = PulseSpace.x1) {
            com.deb.pulse.ui.profile.ProfileRow(account, age, sex, units = units, onClick = onProfile)
        } else ProfileSection(vm, account, age, sex, units = units, birthDate = birthDate)


        SettingsCard(padding = PulseSpace.x1) {
            if (account.mode == AccountMode.GOOGLE) {
                Column(Modifier.padding(horizontal = PulseSpace.x4, vertical = PulseSpace.x3)) {
                    Text("Cloud backup", style = type.labelL.copy(color = tk.text.primary))
                    Text("Workouts, routines and profile sync to your own cloud space.", style = type.bodyS.copy(color = tk.text.secondary))
                    Spacer(Modifier.height(PulseSpace.x3))
                    Row(horizontalArrangement = Arrangement.spacedBy(PulseSpace.x2)) {
                        PulseButton("Sync now", { vm.syncNow() }, Modifier.weight(1f), kind = ButtonKind.Secondary, height = 44.dp)
                        PulseButton("Sign out", { signOut = true }, Modifier.weight(1f), kind = ButtonKind.Destructive, height = 44.dp)
                    }
                }
            } else if (vm.cloudAvailable) {
                Column(Modifier.padding(horizontal = PulseSpace.x4, vertical = PulseSpace.x3)) {
                    Text("Cloud backup", style = type.labelL.copy(color = tk.text.primary))
                    Text("Sign in with Google to back up and sync between phones.", style = type.bodyS.copy(color = tk.text.secondary))
                    Spacer(Modifier.height(PulseSpace.x3))
                    PulseButton(if (busy) "Signing in…" else "Sign in with Google", {
                        vm.signInGoogle(ctx as Activity) { r ->
                            signInMsg = when (r) {
                                is Cloud.SignIn.Ok -> "Signed in. Uploading your local data…"
                                is Cloud.SignIn.Failed -> "Sign-in didn't finish: ${r.message}"
                                Cloud.SignIn.Cancelled -> null
                                Cloud.SignIn.NotConfigured -> null
                            }
                        }
                    }, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary, height = 44.dp)
                    signInMsg?.let { Text(it, style = type.bodyS.copy(color = tk.text.secondary), modifier = Modifier.padding(top = PulseSpace.x2)) }
                }
            } else {
                // v0.7: no Firebase project in this build. v1.0: a disabled toggle instead of a 2.2:1 grey "OFF" label.
                val bk by com.deb.pulse.backup.DriveBackup.init(ctx).state.collectAsStateWithLifecycle()
                Row(Modifier.fillMaxWidth().padding(start = PulseSpace.x4, end = PulseSpace.x3, top = PulseSpace.x1, bottom = PulseSpace.x1), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = PulseSpace.x3)) {
                        Text("Cloud backup", style = type.labelL.copy(color = tk.text.primary))
                        // v1.1: Google Drive backup (hidden app folder), managed in Settings › Data & sync › Cloud backup.
                        Text(if (bk.enabled) "Daily to Google Drive" + (bk.lastAt?.let { " · last " + com.deb.pulse.ui.sources.Ago.of(it, System.currentTimeMillis()) } ?: "")
                            else "Back up to your Google Drive in Data & sync › Cloud backup, or export a file below.", style = type.bodyS.copy(color = tk.text.secondary))
                    }
                    GlassToggle(bk.enabled, { on -> com.deb.pulse.backup.DriveBackup.setEnabled(ctx, on) }, enabled = com.deb.pulse.ui.sources.DataSyncRoutes.BACKUP_ENABLED)
                }
            }
        }

        SettingsCard(padding = PulseSpace.x1) {
            Column(Modifier.padding(start = PulseSpace.x4, end = PulseSpace.x4, top = PulseSpace.x3, bottom = PulseSpace.x2)) {
                Text("Workouts in Health Connect", style = type.labelL.copy(color = tk.text.primary))
                Text(
                    when (canWrite) {
                        true -> "Finished workouts are saved to Health Connect as strength-training sessions."
                        false -> "Allow Pulse to write exercise sessions so finished workouts show up in Health Connect and Google Health."
                        null -> "Checking Health Connect…"
                    },
                    style = type.bodyS.copy(color = tk.text.secondary),
                )
                if (canWrite == false) {
                    Spacer(Modifier.height(PulseSpace.x3))
                    PulseButton("Allow writing workouts", { runCatching { hcLauncher.launch(vm.writePermission) } }, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary, height = 44.dp)
                }
            }
            SettingsDivider()
            SettingsToggleRow("RPE column in live workouts", "Rate how hard each set felt.", account.showRpe) { vm.setShowRpe(it) }
        }

        SettingsCard {
            Text("Backup file", style = type.labelL.copy(color = tk.text.primary))
            Text("Workouts, routines, folders, custom exercises and profile as one JSON file. Import merges; newer entries win.",
                style = type.bodyS.copy(color = tk.text.secondary))
            Spacer(Modifier.height(PulseSpace.x3))
            Row(horizontalArrangement = Arrangement.spacedBy(PulseSpace.x2)) {
                PulseButton("Export", { export.launch("pulse-backup-${LocalDate.now()}.json") }, Modifier.weight(1f), kind = ButtonKind.Secondary, height = 44.dp)
                PulseButton("Import", { import.launch(arrayOf("application/json", "text/plain", "*/*")) }, Modifier.weight(1f), kind = ButtonKind.Secondary, height = 44.dp)
            }
        }
    }
    if (signOut) PulseDialog("Sign out?", { signOut = false },
        confirm = DialogAction("Sign out", { signOut = false; vm.signOut() }, ButtonKind.Destructive),
        body = "Your data stays on this phone and in your cloud backup. Sign in again any time to resume syncing.",
        dismiss = DialogAction("Cancel", { signOut = false }, ButtonKind.Secondary))
}
