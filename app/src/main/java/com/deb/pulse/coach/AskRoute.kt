package com.deb.pulse.coach

/**
 * v1.3.8 / public v1.0: Ask Pulse without a key. Tapping any Ask Pulse / AI coach entry (Today coach card, the floating
 * button, a detail page's Ask, Body scan, Pulse Age, meal plan "Ask coach", the Today Coach card) opens a
 * bring-your-own-key sheet (every provider Settings › AI coach supports) instead of a chat that can only say "add a
 * key". With a key saved for the active provider, whichever it is, the route is unchanged. Pure, so the routing is
 * unit-tested (AskRouteTest).
 */
object AskRoute {
    /** Google AI Studio issues free-tier keys; the sheet shows it as the free option, not the only one. */
    val FREE_PROVIDER = CoachProvider.GEMINI

    enum class Go { COACH, SETUP }

    /** Every chat route ("chat", "chat:RECOVERY", "chat:BODY_LOWER_BACK", "chat:AGE"). */
    fun isAsk(route: String): Boolean = route == "chat" || route.startsWith("chat:")

    /**
     * [keysLoaded] false (the vault is still being read at start-up) keeps today's behaviour, so a quick tap never
     * shows the sheet to someone who already has a key.
     */
    fun decide(route: String, keysLoaded: Boolean, hasKey: Boolean): Go =
        if (isAsk(route) && keysLoaded && !hasKey) Go.SETUP else Go.COACH

    /** Any provider: the coach opens when the ACTIVE provider has a saved key; otherwise the BYOK sheet. */
    fun decide(route: String, keysLoaded: Boolean, active: CoachProvider, saved: Set<CoachProvider>): Go =
        decide(route, keysLoaded, active in saved)

    /**
     * The provider's key page, from the same hint Settings › AI coach shows ("aistudio.google.com/apikey",
     * "opencode.ai/console → API keys"). Custom has none.
     */
    fun keyUrl(p: CoachProvider): String? {
        val h = p.keyHint.substringBefore(" → ").trim()
        if (h.isEmpty() || ' ' in h || '.' !in h) return null
        return "https://$h"
    }

    /** Soft hint when a pasted key doesn't start with the provider's known prefix (null = fine or no known prefix). */
    fun prefixHint(p: CoachProvider, key: String): String? {
        val pre = p.keyPrefix ?: return null
        val k = key.trim()
        return if (k.isNotEmpty() && !k.startsWith(pre)) "${p.short} keys start with $pre." else null
    }

    /** Custom needs a base URL and a model id before it can be tested; the others use Settings' defaults. */
    fun needsBase(p: CoachProvider) = p == CoachProvider.CUSTOM
    fun needsModel(p: CoachProvider) = p.defaultModel.isBlank()
}
