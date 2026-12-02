package com.deb.pulse.coach

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.0: Ask Pulse routing with and without a key, for ANY provider (bring-your-own-key sheet). */
class AskRouteTest {
    private val entries = listOf("chat", "chat:RECOVERY", "chat:STRAIN", "chat:BODY_LOWER_BACK", "chat:AGE")

    @Test fun keyForTheActiveProviderOpensTheCoachWhicheverItIs() {
        CoachProvider.entries.forEach { p ->
            entries.forEach { assertEquals("$p $it", AskRoute.Go.COACH, AskRoute.decide(it, keysLoaded = true, active = p, saved = setOf(p))) }
        }
    }

    @Test fun noKeyAnywhereOpensTheSheet() {
        CoachProvider.entries.forEach { p ->
            entries.forEach { assertEquals("$p $it", AskRoute.Go.SETUP, AskRoute.decide(it, keysLoaded = true, active = p, saved = emptySet())) }
        }
    }

    @Test fun aKeyOnlyForAnotherProviderStillOpensTheSheet() {
        // the sheet's picker shows that provider as "Key saved" and can test it without re-pasting
        assertEquals(AskRoute.Go.SETUP, AskRoute.decide("chat", true, CoachProvider.OPENCODE, setOf(CoachProvider.OPENAI)))
        assertEquals(AskRoute.Go.COACH, AskRoute.decide("chat", true, CoachProvider.OPENAI, setOf(CoachProvider.OPENAI, CoachProvider.GEMINI)))
    }

    @Test fun otherRoutesAreNeverIntercepted() {
        listOf("detail:RECOVERY@Recovery", "datacheck", "workout", "routine:new:", "age", "body", "chatter", "log:meal").forEach {
            assertEquals(it, AskRoute.Go.COACH, AskRoute.decide(it, true, CoachProvider.GEMINI, emptySet()))
        }
    }

    @Test fun beforeTheVaultIsReadRoutingIsUnchanged() {
        entries.forEach { assertEquals(AskRoute.Go.COACH, AskRoute.decide(it, false, CoachProvider.OPENAI, emptySet())) }
    }

    @Test fun everyProviderButCustomHasAGetAKeyLink() {
        assertEquals("https://aistudio.google.com/apikey", AskRoute.keyUrl(CoachProvider.GEMINI))
        assertEquals("https://platform.openai.com/api-keys", AskRoute.keyUrl(CoachProvider.OPENAI))
        assertEquals("https://openrouter.ai/settings/keys", AskRoute.keyUrl(CoachProvider.OPENROUTER))
        assertEquals("https://opencode.ai/console", AskRoute.keyUrl(CoachProvider.OPENCODE))
        assertNull(AskRoute.keyUrl(CoachProvider.CUSTOM))
        CoachProvider.entries.filter { it != CoachProvider.CUSTOM }.forEach { assertTrue("$it", AskRoute.keyUrl(it)!!.startsWith("https://")) }
        assertEquals(CoachProvider.GEMINI, AskRoute.FREE_PROVIDER)
    }

    @Test fun prefixHintOnlyForTheSelectedProvidersOwnPrefix() {
        assertEquals("Google AI Studio keys start with AIza.", AskRoute.prefixHint(CoachProvider.GEMINI, "sk-or-123"))
        assertNull(AskRoute.prefixHint(CoachProvider.GEMINI, " AIzaSyExample "))
        assertNull(AskRoute.prefixHint(CoachProvider.OPENCODE, "anything")) // no AIza hint off Google
        assertNull(AskRoute.prefixHint(CoachProvider.CUSTOM, "AIza-not-needed"))
        assertNull(AskRoute.prefixHint(CoachProvider.OPENAI, "sk-proj-abc"))
        assertTrue(AskRoute.needsBase(CoachProvider.CUSTOM) && AskRoute.needsModel(CoachProvider.CUSTOM))
    }
}
