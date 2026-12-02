package com.deb.pulse.v101

import com.deb.pulse.score.RecoveryLabels
import com.deb.pulse.score.RecoveryStatus
import com.deb.pulse.ui.components.CometMath
import com.deb.pulse.ui.screens.cometPrefix
import com.deb.pulse.ui.screens.recoveryCometLabel
import com.deb.pulse.ui.screens.recoveryStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** v1.0.1: "Calibrating · day X of 4" and "Baseline: N days". */
class RecoveryLabelsTest {
    private val today = LocalDate.of(2026, 11, 5)

    @Test fun calibratingCountsTonight() {
        assertEquals("Calibrating · day 1 of 4", RecoveryLabels.calibrating(0))
        assertEquals("Calibrating · day 3 of 4", RecoveryLabels.calibrating(2))
        assertEquals("Calibrating · day 4 of 4", RecoveryLabels.calibrating(3))
        assertEquals("Calibrating · day 4 of 4", RecoveryLabels.calibrating(9))
    }

    @Test fun baselineIsCapped() {
        assertEquals("Baseline: 1 day", RecoveryLabels.baseline(1))
        assertEquals("Baseline: 12 days", RecoveryLabels.baseline(12))
        assertEquals("Baseline: 30 days", RecoveryLabels.baseline(45))
    }

    @Test fun detailLine() {
        assertEquals("Calibrating · day 3 of 4", RecoveryLabels.detailLine(V101Fixtures.rec(null, RecoveryStatus.CALIBRATING, 2)))
        assertEquals("Baseline: 30 days", RecoveryLabels.detailLine(V101Fixtures.rec(71, baselineDays = 30)))
        assertNull(RecoveryLabels.detailLine(V101Fixtures.rec(null, RecoveryStatus.NO_DATA, 3)))
        assertNull(RecoveryLabels.detailLine(null))
    }

    @Test fun heroAndChipUseTheLabel() {
        val cal = V101Fixtures.day(today, V101Fixtures.rec(null, RecoveryStatus.CALIBRATING, 1))
        assertEquals("Calibrating · day 2 of 4", recoveryStatus(cal).text)
        assertEquals("Calibrating · day 2 of 4", recoveryCometLabel(cal))
        assertEquals("", cometPrefix(cal))
        val ok = V101Fixtures.day(today, V101Fixtures.rec(72))
        assertEquals("Optimal", recoveryCometLabel(ok)); assertEquals("Recovery", cometPrefix(ok))
        assertTrue(com.deb.pulse.ui.dash.StatusRule.notable(recoveryStatus(cal).text))
        assertEquals("Calibrating · day 2 of 4", com.deb.pulse.ui.dash.StatusRule.sentence(recoveryStatus(cal).text))
    }

    @Test fun cometLabelShrinksToFit() {
        assertEquals(1f, CometMath.labelScale("RECOVERY · OPTIMAL".length))
        assertTrue(CometMath.labelScale("CALIBRATING · DAY 2 OF 4".length) < 1f)
        assertEquals(0.72f, CometMath.labelScale(200))
    }
}
