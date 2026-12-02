package com.deb.pulse.gh

/**
 * v0.6.1: pure helpers that turn a non-OK consent result (and any Google Play services status in it) into a copyable
 * explanation. No Android types here, so it is unit-tested on the JVM; [GhAuth] reads the Intent and the ApiException.
 */
object GhConsentDiag {
    const val PACKAGE = "com.deb.pulse"
    /** SHA-1 of the committed keystore (keystore/debug.keystore) that the Android OAuth client must be registered with. */
    const val EXPECTED_SHA1 = "C5:E2:D1:11:BB:21:E4:F8:81:A9:3A:96:4D:E4:09:24:36:B3:C1:25"

    /** Common status code names (CommonStatusCodes / GoogleSignInStatusCodes). */
    fun codeName(code: Int): String = when (code) {
        0 -> "SUCCESS"; 4 -> "SIGN_IN_REQUIRED"; 5 -> "INVALID_ACCOUNT"; 6 -> "RESOLUTION_REQUIRED"; 7 -> "NETWORK_ERROR"
        8 -> "INTERNAL_ERROR"; 10 -> "DEVELOPER_ERROR"; 13 -> "ERROR"; 14 -> "INTERRUPTED"; 15 -> "TIMEOUT"; 16 -> "CANCELED"
        17 -> "API_NOT_CONNECTED"; 12500 -> "SIGN_IN_FAILED"; 12501 -> "SIGN_IN_CANCELLED"; 12502 -> "SIGN_IN_CURRENTLY_IN_PROGRESS"
        else -> "STATUS_$code"
    }

    /** What a status code means for Pulse's Google Health connect. */
    fun explain(code: Int): String = when (code) {
        10 -> "DEVELOPER_ERROR: no Android OAuth client matches package $PACKAGE + SHA-1 $EXPECTED_SHA1 in a Cloud project with the Google Health API enabled. See SETUP-GOOGLE-HEALTH.md."
        16, 12501 -> "closed by the user or blocked by Google (e.g. the account isn't a test user, or the app / OAuth consent screen isn't configured)."
        7 -> "NETWORK_ERROR: no connection to Google."
        8, 13 -> "Google Play services hit an internal error. Try again; if it repeats, update Google Play services."
        else -> "${codeName(code)}."
    }

    /** "ApiException 10 (DEVELOPER_ERROR): <statusMessage> → <explanation>" */
    fun statusLine(code: Int, statusMessage: String?): String =
        "ApiException $code (${codeName(code)})" + (statusMessage?.takeIf { it.isNotBlank() }?.let { ": $it" } ?: "") + " → " + explain(code)

    /** Renders a value from an Intent extra: arrays element by element, nested maps (Bundles) recursively. */
    fun render(v: Any?): String = when (v) {
        null -> "null"
        is String -> "\"$v\""
        is Array<*> -> v.joinToString(", ", "[", "]") { render(it) }
        is IntArray -> v.contentToString()
        is LongArray -> v.contentToString()
        is BooleanArray -> v.contentToString()
        is ByteArray -> "byte[${v.size}]"
        is FloatArray -> v.contentToString()
        is DoubleArray -> v.contentToString()
        is Collection<*> -> v.joinToString(", ", "[", "]") { render(it) }
        is Map<*, *> -> v.entries.sortedBy { it.key.toString() }.joinToString(", ", "{", "}") { "${it.key}=${render(it.value)}" }
        else -> v.toString()
    }

    /** One "key = value" line per extra, sorted by key. */
    fun extrasLines(extras: Map<String, Any?>?): List<String> = when {
        extras == null -> listOf("(no extras)")
        extras.isEmpty() -> listOf("(extras empty)")
        else -> extras.entries.sortedBy { it.key }.map { "${it.key} = ${render(it.value)}" }
    }

    /**
     * The message shown after a non-OK consent result.
     * [apiCode]/[apiMessage]: the ApiException from getAuthorizationResultFromIntent (null if none was thrown).
     * [otherError]: a non-ApiException failure, or a result that unexpectedly came back with a token.
     */
    fun consentFailure(resultCode: Int, hasData: Boolean, apiCode: Int?, apiMessage: String?, otherError: String?, extras: Map<String, Any?>?): ConsentFailure {
        val head = when {
            apiCode != null -> "Consent didn't finish. " + statusLine(apiCode, apiMessage)
            otherError != null -> "Consent didn't finish (result $resultCode). $otherError"
            !hasData -> "Consent didn't finish (result ${resultName(resultCode)}, no result data). Closed before Google answered, or Google refused to show the consent screen."
            else -> "Consent didn't finish (result ${resultName(resultCode)})."
        }
        val dump = buildList {
            add("consent result: ${resultName(resultCode)}, data ${if (hasData) "present" else "null"}")
            apiCode?.let { add("status: $it ${codeName(it)}" + (apiMessage?.let { m -> " · $m" } ?: "")) }
            otherError?.let { add("error: $it") }
            if (hasData) { add("intent extras:"); extrasLines(extras).forEach { add("  $it") } }
        }
        return ConsentFailure(head, dump, apiCode)
    }

    fun resultName(code: Int): String = when (code) { -1 -> "RESULT_OK (-1)"; 0 -> "RESULT_CANCELED (0)"; else -> "$code" }

    /** Colon-separated upper-case hex, as the Cloud Console shows a SHA-1. */
    fun hexColon(bytes: ByteArray): String = bytes.joinToString(":") { "%02X".format(it.toInt() and 0xff) }

    /** "package com.deb.pulse · signing SHA-1 … · scopes …" for Data check and the copied report. */
    fun setupLine(pkg: String, sha1s: List<String>, scopes: List<String>): String {
        val sha = when {
            sha1s.isEmpty() -> "unknown"
            else -> sha1s.joinToString(" / ") + if (sha1s.any { it.equals(EXPECTED_SHA1, ignoreCase = true) }) " (matches the registered keystore)" else " (NOT the expected $EXPECTED_SHA1)"
        }
        return "package $pkg · signing SHA-1 $sha · scopes ${scopes.joinToString(", ")}"
    }

    /** Which account "Retry connect" re-authorizes: the one just picked, else the last attempted/connected one. Null → chooser. */
    fun retryAccount(pending: String?, connected: String?, lastReported: String?): String? =
        pending?.takeIf { it.isNotBlank() } ?: connected?.takeIf { it.isNotBlank() } ?: lastReported?.takeIf { it.isNotBlank() }

    /** Plain-English message for Settings & banners; technical details remain in [ConsentFailure.dump] / Data check. */
    fun userMessage(code: Int?, rawMessage: String? = null, hasData: Boolean = true): String = when {
        rawMessage?.contains("UNREGISTERED_ON_API_CONSOLE", ignoreCase = true) == true || code == 10 ->
            "Google Health sign-in isn't enabled for this app build yet. You can keep using Health Connect on your phone."
        code == 7 ->
            "No internet connection. Check your network and try again."
        code == 16 || code == 12501 || (!hasData && code == null) ->
            "Google Health sign-in was cancelled. Tap Connect Google Health to try again."
        code == 8 || code == 13 ->
            "Google Play services ran into a temporary issue. Please try again in a moment."
        else ->
            "Couldn't connect to Google Health right now. Please try again."
    }

    /** Translates a stored/cached [CloudReport.message] if it contains technical markers, otherwise returns it as-is. */
    fun friendlyFromReport(message: String?): String? {
        val m = message?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val technical = listOf(
            "ApiException", "UNREGISTERED_ON_API_CONSOLE", "RESULT_CANCELED",
            "intent extras", "DEVELOPER_ERROR", "INTERNAL_ERROR", "STATUS_",
        ).any { m.contains(it, ignoreCase = true) }
        if (!technical) return m
        val code = Regex("""\bApiException\s+(\d+)\b""").find(m)?.groupValues?.get(1)?.toIntOrNull()
            ?: Regex("""\bstatus:\s*(\d+)\b""").find(m)?.groupValues?.get(1)?.toIntOrNull()
        val hasData = !m.contains("no result data", ignoreCase = true) && !m.contains("data null", ignoreCase = true)
        return userMessage(code, m, hasData)
    }
}

/** An extra value already rendered (e.g. a Play services Status); printed as is, without string quotes. */
class Raw(private val text: String) { override fun toString() = text }

data class ConsentFailure(val message: String, val dump: List<String>, val statusCode: Int?)
