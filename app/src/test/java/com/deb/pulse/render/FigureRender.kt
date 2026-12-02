package com.deb.pulse.render

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deb.pulse.train.data.BundledLibrary
import com.deb.pulse.ui.fx.ExerciseFigure
import com.deb.pulse.ui.fx.moveSpec
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Contact sheets of the exercise animations (every bundled exercise, 3 frames each sheet). */
@RunWith(RenderRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w400dp-h860dp-xhdpi")
class FigureRender : RenderBase() {
    private fun sheet(page: Int) {
        val lib = BundledLibrary.load(app)
        val chunk = lib.drop(page * 42).take(42)
        show {
            Column(Modifier.fillMaxSize().background(Color.Black).padding(4.dp)) {
                chunk.chunked(6).forEach { row ->
                    Row {
                        row.forEach { e ->
                            Column(Modifier.size(66.dp, 121.dp)) {
                                Box(Modifier.size(66.dp, 104.dp)) { ExerciseFigure(e.moveSpec(), Modifier.fillMaxSize(), large = true, phaseOffset = 0f) }
                                Text(e.id.take(18), color = Color.Gray, fontSize = 6.sp, maxLines = 2)
                            }
                        }
                    }
                }
            }
        }
    }

    @Test fun figures0() { sheet(0); shot("fig-sheet0-a", 10); shot("fig-sheet0-b", 700); shot("fig-sheet0-c", 700) }
    @Test fun figures1() { sheet(1); shot("fig-sheet1-a", 10); shot("fig-sheet1-b", 700); shot("fig-sheet1-c", 700) }
    @Test fun figures2() { sheet(2); shot("fig-sheet2-a", 10); shot("fig-sheet2-b", 700); shot("fig-sheet2-c", 700) }
    @Test fun figures3() { sheet(3); shot("fig-sheet3-a", 10); shot("fig-sheet3-b", 700); shot("fig-sheet3-c", 700) }
}
