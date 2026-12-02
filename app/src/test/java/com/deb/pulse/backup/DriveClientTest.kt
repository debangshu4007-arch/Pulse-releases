package com.deb.pulse.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class DriveClientTest {
    private class Fake(val replies: ArrayDeque<DriveHttp.Resp>) : DriveHttp {
        val calls = mutableListOf<Triple<String, String, Map<String, String>>>()
        var lastBody: ByteArray? = null
        override fun send(method: String, url: String, token: String, contentType: String?, body: ByteArray?, headers: Map<String, String>): DriveHttp.Resp {
            calls += Triple(method, url, headers); lastBody = body
            return replies.removeFirst()
        }
    }
    private fun ok(s: String) = DriveHttp.Resp(200, s.toByteArray())

    @Test fun findCreatesAndUpdates() {
        val f = Fake(ArrayDeque(listOf(
            ok("""{"files":[]}"""),
            ok("""{"id":"abc","name":"pulse-backup.json","size":"12","modifiedTime":"2026-10-29T18:00:00Z"}"""),
            ok("""{"files":[{"id":"abc","name":"pulse-backup.json","size":"12"}]}"""),
            ok("""{"id":"abc","name":"pulse-backup.json","size":"20"}"""),
        )))
        val c = DriveClient(f)
        assertNull(c.find("t", "pulse-backup.json"))
        assertTrue(f.calls[0].second.contains("spaces=appDataFolder"))
        val created = c.upload("t", "pulse-backup.json", "{\"a\":1}".toByteArray())
        assertEquals("abc", created.id); assertEquals(12L, created.size)
        assertTrue(f.calls[1].second.startsWith(DriveClient.UPLOAD + "?uploadType=multipart"))
        val body = String(f.lastBody!!)
        assertTrue(body.contains("\"parents\":[\"appDataFolder\"]")); assertTrue(body.contains("{\"a\":1}"))
        assertEquals("abc", c.find("t", "pulse-backup.json")!!.id)
        val upd = c.upload("t", "pulse-backup.json", "{}".toByteArray(), "abc")
        assertEquals(20L, upd.size)
        assertEquals("PATCH", f.calls[3].third["X-HTTP-Method-Override"])
        assertTrue(!String(f.lastBody!!).contains("parents"))
    }

    @Test fun errorsCarryGoogleMessage() {
        val f = Fake(ArrayDeque(listOf(DriveHttp.Resp(403, """{"error":{"message":"Insufficient Permission"}}""".toByteArray()))))
        try { DriveClient(f).find("t", "x"); fail() } catch (e: DriveException) {
            assertEquals(403, e.code); assertTrue(e.message!!.contains("Insufficient Permission"))
        }
    }

    @Test fun multipartShape() {
        val m = String(DriveClient(Fake(ArrayDeque())).multipart("{}", "X".toByteArray()))
        assertTrue(m.startsWith("--${DriveClient.BOUNDARY}\r\n"))
        assertTrue(m.endsWith("\r\n--${DriveClient.BOUNDARY}--\r\n"))
    }
}
