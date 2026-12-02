package com.deb.pulse.gh

import com.deb.pulse.data.Codec
import com.deb.pulse.diag.CloudDiagnosis
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** v0.6.1: consent-failure diagnostics (status mapping, Intent extras dump, setup line, retry account, report codec). */
class GhConsentDiagTest {

    @Test fun developerErrorNamesPackageAndSha1() {
        val l = GhConsentDiag.statusLine(10, "Unknown calling package name")
        assertTrue(l, l.startsWith("ApiException 10 (DEVELOPER_ERROR): Unknown calling package name"))
        assertTrue(l.contains("com.deb.pulse"))
        assertTrue(l.contains("C5:E2:D1:11:BB:21:E4:F8:81:A9:3A:96:4D:E4:09:24:36:B3:C1:25"))
        assertTrue(l.contains("Google Health API enabled"))
    }

    @Test fun cancelCodesExplainTestUserAndConsentScreen() {
        for (c in listOf(16, 12501)) {
            val l = GhConsentDiag.statusLine(c, null)
            assertTrue(l, l.contains("closed by the user or blocked by Google"))
            assertTrue(l.contains("test user"))
            assertTrue(l.contains("consent screen"))
            assertFalse("no ': null' when there's no status message", l.contains("null"))
        }
        assertEquals("CANCELED", GhConsentDiag.codeName(16))
        assertEquals("SIGN_IN_CANCELLED", GhConsentDiag.codeName(12501))
        assertEquals("STATUS_99", GhConsentDiag.codeName(99))
    }

    @Test fun extrasAreSortedAndRendered() {
        val lines = GhConsentDiag.extrasLines(mapOf(
            "status" to Raw("Status(code=10 DEVELOPER_ERROR, message=null, resolution=none)"),
            "a_int" to 3, "b_str" to "x", "c_arr" to arrayOf("p", "q"), "d_ints" to intArrayOf(1, 2),
            "e_nested" to mapOf("z" to 1, "y" to "w"), "f_null" to null, "g_bytes" to ByteArray(4),
        ))
        assertEquals(listOf(
            "a_int = 3", "b_str = \"x\"", "c_arr = [\"p\", \"q\"]", "d_ints = [1, 2]", "e_nested = {y=\"w\", z=1}", "f_null = null",
            "g_bytes = byte[4]", "status = Status(code=10 DEVELOPER_ERROR, message=null, resolution=none)",
        ), lines)
        assertEquals(listOf("(no extras)"), GhConsentDiag.extrasLines(null))
        assertEquals(listOf("(extras empty)"), GhConsentDiag.extrasLines(emptyMap()))
    }

    @Test fun consentFailureWithApiException() {
        val f = GhConsentDiag.consentFailure(0, true, 10, "DEVELOPER_ERROR", null, mapOf("status" to "S"))
        assertEquals(10, f.statusCode)
        assertTrue(f.message, f.message.startsWith("Consent didn't finish. ApiException 10 (DEVELOPER_ERROR)"))
        assertEquals(listOf("consent result: RESULT_CANCELED (0), data present", "status: 10 DEVELOPER_ERROR · DEVELOPER_ERROR", "intent extras:", "  status = \"S\""), f.dump)
        assertFalse(f.message.contains("Consent cancelled."))
    }

    @Test fun consentFailureWithoutDataOrException() {
        val f = GhConsentDiag.consentFailure(0, false, null, null, null, null)
        assertNull(f.statusCode)
        assertTrue(f.message.contains("no result data"))
        assertEquals(listOf("consent result: RESULT_CANCELED (0), data null"), f.dump)
        val g = GhConsentDiag.consentFailure(0, true, null, null, "NullPointerException: x", emptyMap())
        assertTrue(g.message.contains("NullPointerException"))
        assertTrue(g.dump.contains("  (extras empty)"))
    }

    @Test fun hexAndSetupLine() {
        assertEquals("00:0F:A0:FF", GhConsentDiag.hexColon(byteArrayOf(0, 15, -96, -1)))
        val ok = GhConsentDiag.setupLine("com.deb.pulse", listOf(GhConsentDiag.EXPECTED_SHA1), GhApi.SCOPES)
        assertTrue(ok, ok.startsWith("package com.deb.pulse · signing SHA-1 C5:E2:"))
        assertTrue(ok.contains("matches"))
        GhApi.SCOPES.forEach { assertTrue(ok.contains(it)) }
        val bad = GhConsentDiag.setupLine("com.deb.pulse", listOf("AA:BB"), GhApi.SCOPES)
        assertTrue(bad.contains("NOT the expected"))
        assertTrue(GhConsentDiag.setupLine("p", emptyList(), emptyList()).contains("SHA-1 unknown"))
    }

    @Test fun retryAccountPrefersPickedThenConnectedThenReported() {
        assertEquals("a@x", GhConsentDiag.retryAccount("a@x", "b@x", "c@x"))
        assertEquals("b@x", GhConsentDiag.retryAccount(null, "b@x", "c@x"))
        assertEquals("c@x", GhConsentDiag.retryAccount("", null, "c@x"))
        assertNull(GhConsentDiag.retryAccount(null, null, null))
    }

    @Test fun consentDetailSurvivesCodecAndReachesCopiedReport() {
        val f = GhConsentDiag.consentFailure(0, true, 16, null, null, mapOf("k" to "v"))
        val r = CloudReport("me@gmail.com", CloudState.AUTH_FAILED, f.message, Instant.ofEpochMilli(1_000), detail = f.dump)
        val back = Codec.decodeCloud(JSONObject(Codec.encodeCloud(r).toString()))!!
        assertEquals(r, back)
        val lines = CloudDiagnosis.reportLines(back)
        assertTrue(lines.any { it.contains("ApiException 16 (CANCELED)") })
        assertTrue(lines.contains("  consent: intent extras:"))
        assertTrue(lines.contains("  consent:   k = \"v\""))
        // Reports saved by v0.6.0 (no "det") still decode.
        val old = Codec.encodeCloud(r.copy(detail = emptyList()))
        assertFalse(old.has("det"))
        assertEquals(emptyList<String>(), Codec.decodeCloud(old)!!.detail)
    }

    @Test fun userMessageAndFriendlyFromReportHideTechnicalJargon() {
        val raw = "Consent didn't finish. ApiException 8 (INTERNAL_ERROR): [8] Unknown error [status=UNREGISTERED_ON_API_CONSOLE]."
        val friendly = GhConsentDiag.friendlyFromReport(raw)!!
        assertFalse(friendly.contains("ApiException"))
        assertFalse(friendly.contains("UNREGISTERED_ON_API_CONSOLE"))
        assertFalse(friendly.contains("RESULT_CANCELED"))
        assertFalse(friendly.contains("byte["))
        assertTrue(friendly.contains("Health Connect"))

        val cancelled = GhConsentDiag.userMessage(null, hasData = false)
        assertTrue(cancelled.contains("cancelled"))

        val offline = GhConsentDiag.userMessage(7)
        assertTrue(offline.contains("internet"))

        assertEquals("Disconnected me@gmail.com.", GhConsentDiag.friendlyFromReport("Disconnected me@gmail.com."))
    }
}
