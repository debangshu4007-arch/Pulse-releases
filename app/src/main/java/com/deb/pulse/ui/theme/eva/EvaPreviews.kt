package com.deb.pulse.ui.theme.eva

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Specimen of every EVA console piece with sample values (preview + render sheet only; nothing here is shown in the
 * app). Values are labelled as samples and never reach a real screen.
 */
@Composable
fun EvaSpecimen(modifier: Modifier = Modifier, title: TextStyle = TextStyle(fontSize = 22.sp), label: TextStyle = EvaLabelStyle) {
    val e = EvaPalette
    Column(modifier.background(e.Black).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("EVA CONSOLE · SPECIMEN", style = label.copy(color = e.Muted))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            EvaPalette.all.forEach { (n, c) ->
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.width(48.dp).height(28.dp).background(c).consoleFrame(ConsoleFrameStyle(line = e.Muted, fill = Color.Transparent, cut = 4.dp, ticks = false, wedge = 0.dp)))
                    Text(n.uppercase(), style = label.copy(color = e.Muted, fontSize = 11.sp))
                }
            }
        }
        // full console frame with segmented hero + block-step bar
        Box(Modifier.fillMaxWidth().height(170.dp).consoleFrame(ConsoleFrameStyle(marks = true)).padding(16.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("SAMPLE", style = title.copy(color = e.Amber))
                    EvaStatusBanner("High", EvaLevel.Alert)
                    EvaStatusBanner("Stable", EvaLevel.Stable)
                }
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SegmentedNumeral("22.7", 56.dp)
                    Text("YRS", style = label.copy(color = e.Amber, fontSize = 14.sp))
                }
                BlockStepBar(0.5f, 7, height = 20.dp)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.width(170.dp).height(120.dp).consoleFrame(ConsoleFrameStyle(alert = true)).padding(14.dp)) {
                Canvas(Modifier.fillMaxWidth().height(80.dp).align(Alignment.BottomStart)) {
                    val v = listOf(0.3f, 0.45f, 0.4f, 0.6f, 0.55f, 0.7f, 0.8f, 0.75f, 0.9f, 1f)
                    drawStepBars(v, { i, _ -> if (i >= 8) e.Red else if (i >= 5) e.Amber else e.Mint }, baseline = e.Mint.copy(alpha = 0.6f))
                }
            }
            Box(Modifier.width(170.dp).height(120.dp).consoleFrame(ConsoleFrameStyle(active = true)).padding(14.dp)) {
                Canvas(Modifier.fillMaxWidth().height(18.dp).align(Alignment.Center)) {
                    drawSegmentMeter(0.7f, 28, e.Mint, e.Teal.copy(alpha = 0.35f), marker = 0.55f)
                }
                Canvas(Modifier.fillMaxWidth().height(10.dp).align(Alignment.BottomStart)) {
                    drawCalibrationRuler(0f, size.width, size.height, e.Amber.copy(alpha = 0.8f))
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(60.dp).background(e.Black).evaScanlines(0.5f, e.Amber).consoleFrame(ConsoleFrameStyle(ticks = false)))
    }
}

@Preview(widthDp = 393, heightDp = 640, backgroundColor = 0xFF050706, showBackground = true)
@Composable
private fun EvaSpecimenPreview() = EvaSpecimen()
