package com.deb.pulse.ui.log

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.deb.pulse.ui.theme.ButtonKind
import com.deb.pulse.ui.theme.PulseButton
import com.deb.pulse.ui.theme.PulseShapes
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.deb.pulse.log.Ecg
import com.deb.pulse.log.LogRecord
import com.deb.pulse.log.MetricKey
import com.deb.pulse.ui.fx.GlassCard
import com.deb.pulse.ui.fx.GlassChip
import com.deb.pulse.ui.fx.GlassPill
import com.deb.pulse.ui.fx.GradientPill
import com.deb.pulse.ui.fx.IconChip
import com.deb.pulse.ui.fx.SquircleShape
import com.deb.pulse.ui.train.NumField
import com.deb.pulse.ui.train.TextInput

// v1.0 wave B (v10b-medlog): theme tokens for this file (composable getters; capture into a local before a draw lambda).
private val tk: com.deb.pulse.ui.theme.PulseTokens
    @androidx.compose.runtime.Composable @androidx.compose.runtime.ReadOnlyComposable get() = com.deb.pulse.ui.PulseTheme.tokens
private val ty: com.deb.pulse.ui.PulseType
    @androidx.compose.runtime.Composable @androidx.compose.runtime.ReadOnlyComposable get() = com.deb.pulse.ui.PulseTheme.type

/** A file in the ECG sheet: already stored ([attachmentId]) or just picked ([uri], copied on Save). */
data class EcgFile(val name: String, val mime: String, val bytes: Long?, val attachmentId: String? = null, val uri: android.net.Uri? = null)

/** Saves an ECG: payload (attachmentIds of kept files only), entry time, notes, and the newly picked files to copy in. */
typealias EcgSave = (Ecg, Long, String?, List<EcgFile>) -> Unit

private val RESULTS = listOf("Sinus rhythm", "Atrial fibrillation", "Inconclusive", "High heart rate", "Low heart rate", "Poor recording")

@Composable
fun EcgAttachSheet(initial: LogRecord?, files: List<EcgFile>, now: Long, onDismiss: () -> Unit, onPick: () -> Unit, onRemoveFile: (EcgFile) -> Unit,
                   onSave: EcgSave, onDelete: (() -> Unit)? = null) {
    LogSheet(onDismiss) { m -> EcgAttachContent(initial, files, now, onPick, onRemoveFile, onSave, m, onDelete) }
}

/**
 * ECG result + files (PDF / image from the device's app). Local only, never interpreted: Pulse keeps what the device
 * said and the file, nothing more.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EcgAttachContent(
    initial: LogRecord?, files: List<EcgFile>, now: Long, onPick: () -> Unit, onRemoveFile: (EcgFile) -> Unit, onSave: EcgSave,
    modifier: Modifier = Modifier, onDelete: (() -> Unit)? = null,
) {
    val e0 = initial?.payload as? Ecg
    val a = logAtmos(MetricKey.ECG)
    val ac = tk.readable(a.hi)
    var device by remember { mutableStateOf(e0?.device.orEmpty()) }
    var result by remember { mutableStateOf(e0?.vendorResult) }
    var hr by remember { mutableStateOf(e0?.avgHr?.toDouble()) }
    var notes by remember { mutableStateOf(initial?.notes.orEmpty()) }
    var ts by remember { mutableLongStateOf(initial?.ts ?: now) }
    val gate = remember { SaveGate() }
    LogSheetCard(a, modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            LogSheetHeader(if (initial != null) "Edit ECG" else "Add ECG", "Result from your device")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                RESULTS.forEach { r -> GlassChip(r, result == r, ac, upper = false) { result = if (result == r) null else r } }
            }
            TextInput(device, { device = it.take(60) }, "Device (e.g. your watch, KardiaMobile)", Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Average heart rate", style = ty.labelL, modifier = Modifier.weight(1f))
                NumField(hr, { hr = it }, decimals = false, placeholder = "—", width = 72.dp)
                Text("bpm", style = ty.unit)
            }
            Text("Files", style = ty.labelL)
            files.forEach { f ->
                GlassCard(Modifier.fillMaxWidth(), glow = 0f, shape = PulseShapes.m, padding = 12.dp) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconChip(size = 36.dp, tint = a.hi) { MetricGlyph(MetricKey.ECG, ac, size = 16.dp) }
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(f.name, style = ty.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(listOfNotNull(if (f.mime.contains("pdf")) "PDF" else "Image", f.bytes?.let { size(it) }).joinToString(" · "), style = ty.bodyS, maxLines = 1)
                        }
                        PulseButton("Remove", { onRemoveFile(f) }, kind = ButtonKind.Secondary, height = 36.dp)
                    }
                }
            }
            if (files.size < 10) PulseButton("Attach a PDF or image", onPick, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary, height = 44.dp)
            TextInput(notes, { notes = it.take(500) }, "Note (optional)", Modifier.fillMaxWidth())
            WhenRow(ts, now, a.hi) { ts = minOf(it, now) }
            Text("Stored on this phone only. Pulse doesn't read or interpret ECGs; ask a clinician about results.", style = ty.bodyS)
            LogGateMessage(gate.message, gate.isError)
            LogSaveRow("Save", {
                val p = Ecg(device.trim().ifEmpty { null }, result, hr?.toInt(), files.mapNotNull { it.attachmentId })
                if (result == null && files.isEmpty()) { gate.message = "Pick a result or attach a file."; gate.isError = true }
                else gate.attempt(p) { onSave(p, ts, notes.trim().ifEmpty { null }, files.filter { it.attachmentId == null }) }
            }, onDelete)
        }
    }
}

private fun size(b: Long): String = when {
    b >= 1_000_000 -> String.format(java.util.Locale.US, "%.1f MB", b / 1_000_000.0)
    b >= 1000 -> "${b / 1000} KB"
    else -> "$b B"
}
