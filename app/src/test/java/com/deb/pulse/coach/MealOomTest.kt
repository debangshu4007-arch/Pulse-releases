package com.deb.pulse.coach

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test

/** v10b-meal: the BitmapFactory OutOfMemoryError downsample path (ImagePrep.withOomRetry), pure JVM. */
class MealOomTest {
    @Test fun firstTrySucceedsAtTheRequestedSample() {
        val seen = mutableListOf<Int>()
        val r = ImagePrep.withOomRetry(4) { s -> seen += s; "ok@$s" }
        assertEquals("ok@4", r)
        assertEquals(listOf(4), seen)
    }

    @Test fun oomDoublesTheSampleUntilItFits() {
        val seen = mutableListOf<Int>()
        val r = ImagePrep.withOomRetry(2) { s -> seen += s; if (s < 8) throw OutOfMemoryError("big") else "ok@$s" }
        assertEquals("ok@8", r)
        assertEquals(listOf(2, 4, 8), seen)
    }

    @Test fun oomOnEveryTryRethrowsSoDecodeUprightSaysTooBig() {
        val seen = mutableListOf<Int>()
        try {
            ImagePrep.withOomRetry(1) { s -> seen += s; throw OutOfMemoryError("big") }
            fail("expected OutOfMemoryError")
        } catch (e: OutOfMemoryError) { /* decodeUpright catches this and returns Vision.MSG_TOO_BIG */ }
        assertEquals(listOf(1, 2, 4), seen)
    }

    @Test fun nullDecodeIsReturnedNotRetried() {
        var calls = 0
        assertNull(ImagePrep.withOomRetry(1) { calls++; null })
        assertEquals(1, calls)
    }

    @Test fun badStartSampleIsClampedToOne() {
        val seen = mutableListOf<Int>()
        ImagePrep.withOomRetry(0) { s -> seen += s; Unit }
        assertEquals(listOf(1), seen)
    }
}
