package com.deb.pulse.ui.body

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.0 fix 3: the live WebView is hidden only while the Body card's own container transform runs. */
class BodyTransitTest {
    private val reg = setOf("BODY")
    @Test fun hiddenOnlyDuringItsOwnTransform() {
        assertTrue(BodyTransit.active("BODY", true) { it in reg })
        assertFalse("settled page", BodyTransit.active("BODY", false) { it in reg })
        assertFalse("another card's transform (Body page not composed)", BodyTransit.active("BODY", true) { false })
        assertFalse("meditation body scan has no key", BodyTransit.active(null, true) { true })
    }
}
