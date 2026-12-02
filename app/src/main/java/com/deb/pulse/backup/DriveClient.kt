package com.deb.pulse.backup

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Minimal HTTP for the Drive REST API (HttpURLConnection on the phone, a fake in tests). */
interface DriveHttp {
    data class Resp(val code: Int, val body: ByteArray, val error: String? = null) {
        val ok get() = code in 200..299
        val text get() = String(body, Charsets.UTF_8)
    }
    fun send(method: String, url: String, token: String, contentType: String? = null, body: ByteArray? = null, headers: Map<String, String> = emptyMap()): Resp
}

class UrlDriveHttp(private val timeoutMs: Int = 30_000) : DriveHttp {
    override fun send(method: String, url: String, token: String, contentType: String?, body: ByteArray?, headers: Map<String, String>): DriveHttp.Resp = try {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = method; c.connectTimeout = timeoutMs; c.readTimeout = timeoutMs
        c.setRequestProperty("Authorization", "Bearer $token")
        headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
        if (body != null) {
            c.doOutput = true
            contentType?.let { c.setRequestProperty("Content-Type", it) }
            c.setFixedLengthStreamingMode(body.size)
            c.outputStream.use { it.write(body) }
        }
        val code = c.responseCode
        val bytes = (if (code in 200..299) c.inputStream else c.errorStream)?.use { it.readBytes() } ?: ByteArray(0)
        c.disconnect()
        DriveHttp.Resp(code, bytes)
    } catch (e: IOException) {
        DriveHttp.Resp(-1, ByteArray(0), "${e.javaClass.simpleName}: ${e.message}")
    }
}

data class DriveFile(val id: String, val name: String, val size: Long?, val modifiedTime: String?)

class DriveException(message: String, val code: Int) : Exception(message)

/**
 * Google Drive v3, appDataFolder only (scope drive.appdata): Pulse's hidden per-app folder in the user's own Drive.
 * The user can't see or edit these files in Drive (only their size, under Manage apps) and other apps can't read them.
 */
class DriveClient(private val http: DriveHttp) {
    companion object {
        const val SCOPE = "https://www.googleapis.com/auth/drive.appdata"
        const val FILES = "https://www.googleapis.com/drive/v3/files"
        const val UPLOAD = "https://www.googleapis.com/upload/drive/v3/files"
        const val BOUNDARY = "pulse-backup-boundary-7d1f"
    }

    private fun check(r: DriveHttp.Resp, what: String): DriveHttp.Resp {
        if (r.ok) return r
        val msg = r.error ?: runCatching { JSONObject(r.text).getJSONObject("error").optString("message") }.getOrNull()?.takeIf { it.isNotBlank() } ?: "HTTP ${r.code}"
        throw DriveException("$what: $msg", r.code)
    }

    private fun parse(o: JSONObject) = DriveFile(o.getString("id"), o.optString("name"), o.optString("size").toLongOrNull(), o.optString("modifiedTime").ifBlank { null })

    fun find(token: String, name: String): DriveFile? {
        val q = URLEncoder.encode("name = '$name' and trashed = false", "UTF-8")
        val url = "$FILES?spaces=appDataFolder&q=$q&fields=${URLEncoder.encode("files(id,name,size,modifiedTime)", "UTF-8")}&orderBy=modifiedTime%20desc"
        val r = check(http.send("GET", url, token), "List backups")
        val a = JSONObject(r.text).optJSONArray("files") ?: return null
        return if (a.length() == 0) null else parse(a.getJSONObject(0))
    }

    /** Creates [name] in appDataFolder, or replaces the content of [existingId]. Multipart: metadata + JSON body. */
    fun upload(token: String, name: String, content: ByteArray, existingId: String? = null): DriveFile {
        val meta = JSONObject().put("name", name).put("mimeType", "application/json")
        if (existingId == null) meta.put("parents", org.json.JSONArray().put("appDataFolder"))
        val body = multipart(meta.toString(), content)
        val fields = "fields=id,name,size,modifiedTime"
        val r = if (existingId == null) http.send("POST", "$UPLOAD?uploadType=multipart&$fields", token, "multipart/related; boundary=$BOUNDARY", body)
        // HttpURLConnection has no PATCH; Google APIs accept POST + X-HTTP-Method-Override.
        else http.send("POST", "$UPLOAD/$existingId?uploadType=multipart&$fields", token, "multipart/related; boundary=$BOUNDARY", body, mapOf("X-HTTP-Method-Override" to "PATCH"))
        return parse(JSONObject(check(r, "Upload $name").text))
    }

    fun download(token: String, id: String): ByteArray = check(http.send("GET", "$FILES/$id?alt=media", token), "Download backup").body

    fun multipart(metaJson: String, content: ByteArray): ByteArray {
        val head = "--$BOUNDARY\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$metaJson\r\n--$BOUNDARY\r\nContent-Type: application/json\r\n\r\n"
        val tail = "\r\n--$BOUNDARY--\r\n"
        return head.toByteArray() + content + tail.toByteArray()
    }
}
