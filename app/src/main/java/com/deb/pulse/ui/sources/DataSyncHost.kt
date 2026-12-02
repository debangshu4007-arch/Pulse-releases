package com.deb.pulse.ui.sources

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.deb.pulse.backup.DriveBackup
import com.deb.pulse.ble.HrmManager
import com.deb.pulse.data.HealthConnectRepository
import com.deb.pulse.importer.apple.AppleHealthImporter
import com.deb.pulse.importer.apple.AppleHealthStore
import com.deb.pulse.importer.apple.AppleImportState
import com.deb.pulse.importer.apple.AppleRange
import com.deb.pulse.sources.SourceCatalog
import com.deb.pulse.sources.SourceStore
import com.deb.pulse.ui.screens.SettingsSubPage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** v1.1 Data & sync sub-pages (MainActivity: `DataSyncRoutes.isMine(r) -> DataSyncHost(r, onBack)`). */
object DataSyncRoutes {
    const val DEVICES = "settings:devices"
    const val BACKUP = "settings:backup"
    const val IMPORT_APPLE = "settings:import-apple"
    /** Feature flags: an entry that isn't solid stays hidden (never half-wired). */
    const val STRAP_ENABLED = true
    const val BACKUP_ENABLED = true
    const val APPLE_IMPORT_ENABLED = true
    fun isMine(r: String) = r == DEVICES || (r == BACKUP && BACKUP_ENABLED) || (r == IMPORT_APPLE && APPLE_IMPORT_ENABLED)
}

@Composable
fun DataSyncHost(route: String, onBack: () -> Unit) {
    when (route) {
        DataSyncRoutes.DEVICES -> SettingsSubPage("Devices & sources", "Every app and device writing to Health Connect, and which one Pulse uses for each metric.", onBack) { DevicesRoute() }
        DataSyncRoutes.BACKUP -> SettingsSubPage("Cloud backup", "A private copy in your own Google Drive.", onBack) { BackupRoute() }
        DataSyncRoutes.IMPORT_APPLE -> SettingsSubPage("Apple Health export", "Bring an iPhone and Apple Watch history into Pulse.", onBack) { AppleImportRoute() }
    }
}

@Composable
private fun rememberNow(): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(1_000); now = System.currentTimeMillis() } }
    return now
}

@Composable
private fun DevicesRoute() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val sources by SourceStore.init(ctx).state.collectAsStateWithLifecycle()
    val hrm by HrmManager.init(ctx).state.collectAsStateWithLifecycle()
    val body by com.deb.pulse.sources.BodyCompCache.init(ctx).state.collectAsStateWithLifecycle()
    var checking by remember { mutableStateOf(false) }
    val now = rememberNow()
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { HrmManager.refreshAvailability() }
    var hcWrite by remember { mutableStateOf<Boolean?>(null) }
    val hcPerm = rememberLauncherForActivityResult(androidx.health.connect.client.PermissionController.createRequestPermissionResultContract()) {
        hcWrite = com.deb.pulse.ble.HrmRecorder.WRITE_HR in it
    }
    LaunchedEffect(hrm.saved) {
        if (hrm.saved != null) hcWrite = runCatching { com.deb.pulse.ble.HrmRecorder.WRITE_HR in (HealthConnectRepository(ctx).grantedPermissionsOrNull().first ?: emptySet()) }.getOrNull()
    }
    val installed = remember { SourceCatalog.SETUP_BRANDS.map { it.pkg }.filter { HealthConnectRepository.packageVersion(ctx, it) != null }.toSet() }
    DisposableEffect(Unit) { HrmManager.refreshAvailability(); onDispose { HrmManager.stopScan() } }
    fun check() {
        if (checking) return
        checking = true
        scope.launch {
            runCatching {
                val repo = HealthConnectRepository(ctx)
                val (granted, _) = repo.grantedPermissionsOrNull()
                repo.probeSources(granted = granted)
                val today = java.time.LocalDate.now()
                com.deb.pulse.sources.BodyCompCache.save(ctx, repo.readBodyComp(today.minusDays(90), today, java.time.ZoneId.systemDefault(), granted))
            }
            checking = false
        }
    }
    LaunchedEffect(Unit) { if (sources.probedAt == null || now - (sources.probedAt ?: 0) > 6 * 3600_000L) check() }
    DevicesContent(
        sources, hrm, now,
        onOverride = { m, o -> SourceStore.setOverride(ctx, m, o) },
        onCheckNow = ::check, checking = checking,
        onStrapScan = { HrmManager.scan(ctx) }, onStrapPair = { HrmManager.pair(ctx, it) }, onStrapConnect = { HrmManager.connect(ctx) },
        onStrapDisconnect = { HrmManager.disconnect() }, onStrapForget = { HrmManager.forget(ctx) },
        onStrapPermission = { runCatching { perm.launch(HrmManager.permissions()) } },
        onBluetoothSettings = { HealthConnectRepository.startFirst(ctx, Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_ENABLE), Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) },
        installed = installed, onOpenApp = { pkg -> ctx.packageManager.getLaunchIntentForPackage(pkg)?.let { HealthConnectRepository.startFirst(ctx, it) } },
        strapEnabled = DataSyncRoutes.STRAP_ENABLED, body = body,
        hcWrite = hcWrite, onAllowHcWrite = { runCatching { hcPerm.launch(setOf(com.deb.pulse.ble.HrmRecorder.WRITE_HR)) } },
    )
}

@Composable
private fun BackupRoute() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val s by DriveBackup.init(ctx).state.collectAsStateWithLifecycle()
    val now = rememberNow()
    // What to do once the consent screen returns a token.
    var after by remember { mutableStateOf<String?>(null) }
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        val a = DriveBackup.tokenFromIntent(ctx, r.data)
        val what = after; after = null
        if (a is DriveBackup.Auth.Token) scope.launch { if (what == "restore") DriveBackup.restore(ctx, a.token) else DriveBackup.backupNow(ctx, a.token) }
    }
    fun withToken(what: String) = scope.launch {
        val email = DriveBackup.defaultAccount(ctx) ?: return@launch
        DriveBackup.setAccount(ctx, email)
        when (val a = DriveBackup.authorize(ctx, email)) {
            is DriveBackup.Auth.Token -> if (what == "restore") DriveBackup.restore(ctx, a.token) else DriveBackup.backupNow(ctx, a.token)
            is DriveBackup.Auth.NeedsConsent -> { after = what; runCatching { consent.launch(IntentSenderRequest.Builder(a.intent.intentSender).build()) } }
            is DriveBackup.Auth.Failed -> {}
        }
    }
    var pending by remember { mutableStateOf<String?>(null) }
    val chooser = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        com.deb.pulse.gh.GhAuth.accountFromChooser(r.data)?.let { DriveBackup.setAccount(ctx, it); pending?.let { p -> withToken(p) } }
        pending = null
    }
    fun ensureAccount(what: String?) = scope.launch {
        if (DriveBackup.defaultAccount(ctx) == null) { pending = what; runCatching { chooser.launch(com.deb.pulse.gh.GhAuth.chooserIntent(null)) } }
        else if (what != null) withToken(what)
    }
    CloudBackupContent(s, now,
        onToggle = { on -> DriveBackup.setEnabled(ctx, on); if (on) ensureAccount("backup") },
        onBackupNow = { ensureAccount("backup") },
        onRestore = { ensureAccount("restore") },
        onAccount = { pending = null; runCatching { chooser.launch(com.deb.pulse.gh.GhAuth.chooserIntent(s.account)) } },
    )
}

@Composable
private fun AppleImportRoute() {
    val ctx = LocalContext.current
    val st by AppleHealthImporter.state.collectAsStateWithLifecycle()
    var range by remember { mutableStateOf(AppleRange.ALL) }
    var meta by remember { mutableStateOf(AppleHealthStore.meta(ctx)) }
    LaunchedEffect(st) { if (st is AppleImportState.Done) meta = AppleHealthStore.meta(ctx) }
    val now = rememberNow()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { AppleHealthImporter.start(ctx, it, range) } }
    AppleImportContent(st, meta, range, now, onRange = { range = it },
        onPick = { runCatching { pick.launch(arrayOf("application/zip", "application/x-zip-compressed", "text/xml", "application/xml", "application/octet-stream")) } },
        onCancel = { AppleHealthImporter.cancel() })
}
