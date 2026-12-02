package com.deb.pulse.ui.shell

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.deb.pulse.data.BodyHc
import com.deb.pulse.data.ProfileBody
import com.deb.pulse.log.BmiInputs
import kotlinx.coroutines.launch

/**
 * v1.1 (shell): the Height row of Settings → Profile. Shows the height BMI uses (newest of Health Connect, e.g. an
 * Eufy scale, and the one typed here), keeps an unsaved draft for the profile's "Save profile" button, and can ask
 * Health Connect for read access to height and weight.
 */
class ProfileHeightState internal constructor(
    val shown: Double?, val note: String, val draft: Double?, val canAskHc: Boolean,
    val setDraft: (Double) -> Unit, val save: () -> Unit, val askHc: () -> Unit,
) {
    val dirty: Boolean get() = draft != null && draft != shown
}

object ProfileHeightText {
    /** Help line under "Height": where the shown value comes from. */
    fun note(r: BmiInputs.Reading?): String = when {
        r == null -> "For BMI"
        r.source == BmiInputs.Source.HEALTH_CONNECT -> "For BMI · from " + BmiInputs.sourceText(r)
        else -> "For BMI · entered by you"
    }
}

@Composable
fun rememberProfileHeight(): ProfileHeightState {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { ProfileBody.load(ctx); BodyHc.refresh(ctx) }
    val ph by ProfileBody.height.collectAsStateWithLifecycle()
    val hc by BodyHc.latest.collectAsStateWithLifecycle()
    var draft by remember { mutableStateOf<Double?>(null) }
    val resolved = BmiInputs.resolve(emptyList(), hcHeight = hc.height, profileHeightCm = ph?.cm, profileHeightTs = ph?.ts ?: 0L).height
    val launcher = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) {
        scope.launch { BodyHc.refresh(ctx) }
    }
    val hcAvailable = remember { runCatching { com.deb.pulse.data.HealthConnectRepository.availability(ctx) == com.deb.pulse.data.HcAvailability.AVAILABLE }.getOrDefault(false) }
    return ProfileHeightState(
        shown = resolved?.value?.let { Math.round(it * 10) / 10.0 }, note = ProfileHeightText.note(resolved), draft = draft,
        canAskHc = hcAvailable && !hc.heightAllowed,
        setDraft = { draft = it },
        save = { draft?.let { ProfileBody.setHeight(ctx, it) }; draft = null },
        askHc = { runCatching { launcher.launch(BodyHc.READ_PERMISSIONS) } },
    )
}
