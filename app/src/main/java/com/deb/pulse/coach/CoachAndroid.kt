package com.deb.pulse.coach

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** [CoachKv] over a private SharedPreferences file. */
class PrefsKv(private val p: android.content.SharedPreferences) : CoachKv {
    override fun get(k: String): String? = p.getString(k, null)
    override fun put(k: String, v: String?) { p.edit().apply { if (v == null) remove(k) else putString(k, v) }.apply() }
    override fun has(k: String): Boolean = p.contains(k)
}

/**
 * One API key per provider, each encrypted with an AES-256-GCM key that lives in the Android Keystore (never leaves
 * secure hardware where available). The ciphertext + IV sit in private SharedPreferences as `ct_<provider>`/`iv_<provider>`
 * ([CoachStore]); the pre-0.8 single OpenCode key is moved there by [CoachStore.migrate]. Nothing here logs a key.
 */
class KeyVault(ctx: Context) {
    private val prefs = ctx.applicationContext.getSharedPreferences("coach_vault", Context.MODE_PRIVATE)
    private val alias = "pulse_coach_key_v1"
    val kv: CoachKv = PrefsKv(prefs)

    private fun secret(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(alias, null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        return g.generateKey()
    }

    fun save(p: CoachProvider, key: String?) {
        if (key.isNullOrBlank()) { prefs.edit().remove(CoachStore.ct(p)).remove(CoachStore.iv(p)).apply(); return }
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, secret()) }
        val ct = c.doFinal(key.trim().toByteArray())
        prefs.edit().putString(CoachStore.ct(p), Base64.encodeToString(ct, Base64.NO_WRAP)).putString(CoachStore.iv(p), Base64.encodeToString(c.iv, Base64.NO_WRAP)).apply()
    }

    fun load(p: CoachProvider): String? = runCatching {
        val ct = prefs.getString(CoachStore.ct(p), null) ?: return null
        val iv = prefs.getString(CoachStore.iv(p), null) ?: return null
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, secret(), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP))) }
        String(c.doFinal(Base64.decode(ct, Base64.NO_WRAP)))
    }.getOrNull()

    fun has(p: CoachProvider): Boolean = prefs.contains(CoachStore.ct(p))
}

/** Non-secret coach settings: the provider, one model per provider, the Custom base URL and the OpenCode plan. */
class CoachPrefs(ctx: Context) {
    private val p = ctx.applicationContext.getSharedPreferences("coach_prefs", Context.MODE_PRIVATE)
    val kv: CoachKv = PrefsKv(p)
    var enabled: Boolean get() = p.getBoolean("on", true); set(v) { p.edit().putBoolean("on", v).apply() }
    /** v0.8.0: OpenCode for installs from before multi-provider (set by [CoachStore.migrate]). */
    var provider: CoachProvider get() = CoachProvider.of(p.getString("provider", null)); set(v) { p.edit().putString("provider", v.id).apply() }
    fun model(pr: CoachProvider): String = p.getString(CoachStore.model(pr), null)?.takeIf { it.isNotBlank() } ?: Coach.defaultModel(pr)
    fun setModel(pr: CoachProvider, id: String) { p.edit().putString(CoachStore.model(pr), id.trim()).apply() }
    /** Ids from the last successful GET …/models, per provider (newline-separated), and when it was fetched. */
    fun models(pr: CoachProvider): List<String> = p.getString(CoachStore.models(pr), null)?.split('\n')?.filter { Coach.isChatModel(it) }.orEmpty()
    fun modelsAt(pr: CoachProvider): Long = p.getLong(CoachStore.modelsAt(pr), 0L)
    fun setModels(pr: CoachProvider, ids: List<String>, atMs: Long = System.currentTimeMillis()) {
        p.edit().apply {
            if (ids.isEmpty()) {
                remove(CoachStore.models(pr))
                remove(CoachStore.modelsAt(pr))
            } else {
                putString(CoachStore.models(pr), ids.joinToString("\n"))
                putLong(CoachStore.modelsAt(pr), atMs)
            }
        }.apply()
    }
    var base: String get() = p.getString(CoachStore.BASE_CUSTOM, "") ?: ""; set(v) { p.edit().putString(CoachStore.BASE_CUSTOM, v.trim()).apply() }
    /** v0.7.1: OpenCode Go is the default, also for installs from 0.7.0 that never stored a plan. */
    var plan: CoachPlan get() = CoachPlan.of(p.getString("plan", null)); set(v) { p.edit().putString("plan", v.id).apply() }
    /** Quiet note after the 402 fallback switched the plan (cleared when the user picks a plan). */
    var planNote: String? get() = p.getString("plan_note", null); set(v) { p.edit().apply { if (v == null) remove("plan_note") else putString("plan_note", v) }.apply() }
    /** x-opencode-session for the current Ask Pulse thread; a new one after Clear. */
    val chatSession: String get() = p.getString("chat_session", null) ?: newChatSession()
    fun newChatSession(): String = Coach.chatSession(java.util.UUID.randomUUID().toString()).also { p.edit().putString("chat_session", it).apply() }
    /** v1.3.2: Ask Pulse reply style (Plain by default) and whether the coach has asked about it once in chat. */
    var replyStyle: ReplyStyle get() = ReplyStyle.of(p.getString("reply_style", null)); set(v) { p.edit().putString("reply_style", v.id).apply() }
    var styleAsked: Boolean get() = p.getBoolean("style_asked", false); set(v) { p.edit().putBoolean("style_asked", v).apply() }
    /** v1.3.2: the first-run "build you a plan" offer was dismissed or used. */
    var planOfferDone: Boolean get() = p.getBoolean("plan_offer_done", false); set(v) { p.edit().putBoolean("plan_offer_done", v).apply() }
    /** v1.0.1: ids of cut-off Ask Pulse replies (TruncatedReplies), so "Continue" survives a restart. */
    var truncatedIds: Set<Long> get() = TruncatedReplies.decode(p.getString("truncated_ids", null))
        set(v) { p.edit().putString("truncated_ids", TruncatedReplies.encode(v)).apply() }
    /** Random per-install id so the per-day note session doesn't collide across phones. Not tied to any account. */
    val installId: String get() = p.getString("install", null) ?: java.util.UUID.randomUUID().toString().replace("-", "").also { p.edit().putString("install", it).apply() }
}

// ------------------------------------------------------------------------------------------------- Room

@Entity(tableName = "coach_notes")
data class NoteRow(@PrimaryKey val date: String, val inputHash: String, val json: String, val source: String, val createdAt: Long)

@Entity(tableName = "chat_messages")
data class ChatRow(@PrimaryKey(autoGenerate = true) val id: Long = 0, val role: String, val text: String, val focus: String?, val at: Long, val failed: Boolean = false)

@Dao
interface CoachDao {
    @Query("SELECT * FROM coach_notes WHERE date = :date LIMIT 1") suspend fun note(date: String): NoteRow?
    @Upsert suspend fun putNote(n: NoteRow)
    @Query("DELETE FROM coach_notes WHERE date < :before") suspend fun pruneNotes(before: String)
    @Query("SELECT * FROM chat_messages ORDER BY id") suspend fun chat(): List<ChatRow>
    @Insert suspend fun addChat(r: ChatRow): Long
    @Query("DELETE FROM chat_messages") suspend fun clearChat()
    /** v1.3.2: "Continue" appends to an assistant reply in place (no schema change). */
    @Query("UPDATE chat_messages SET text = :text WHERE id = :id") suspend fun updateChat(id: Long, text: String)
}

@Database(entities = [NoteRow::class, ChatRow::class], version = 1, exportSchema = true)
abstract class CoachDb : RoomDatabase() {
    abstract fun dao(): CoachDao
    companion object {
        @Volatile private var inst: CoachDb? = null
        fun get(ctx: Context): CoachDb = inst ?: synchronized(this) {
            inst ?: Room.databaseBuilder(ctx.applicationContext, CoachDb::class.java, "coach.db").build().also { inst = it }
        }
    }
}

// ------------------------------------------------------------------------------------------------- HTTP

/** HttpURLConnection transport. Headers are set on the connection only (never logged). */
class UrlCoachHttp : CoachHttp {
    private fun open(url: String, headers: Map<String, String>, timeoutMs: Int): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; doOutput = true; connectTimeout = timeoutMs; readTimeout = timeoutMs
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }

    private fun err(c: HttpURLConnection) = runCatching { c.errorStream?.bufferedReader()?.use { it.readText() } }.getOrNull()

    /** Only the rate-limit headers the client reads for a 429 ("resets in …"). */
    private fun hdrs(c: HttpURLConnection): Map<String, String> = listOf("retry-after", "x-ratelimit-reset", "x-ratelimit-reset-requests", "ratelimit-reset")
        .mapNotNull { k -> c.getHeaderField(k)?.let { k to it } }.toMap()

    override fun post(url: String, headers: Map<String, String>, body: String, timeoutMs: Int): CoachHttp.Resp = try {
        val c = open(url, headers, timeoutMs)
        c.outputStream.use { it.write(body.toByteArray()) }
        val code = c.responseCode
        val text = if (code in 200..299) c.inputStream.bufferedReader().use { it.readText() } else err(c)
        val h = hdrs(c)
        c.disconnect()
        CoachHttp.Resp(code, text, headers = h)
    } catch (e: SocketTimeoutException) { CoachHttp.Resp(-2, null, "timeout") } catch (e: Exception) { CoachHttp.Resp(-1, null, e.javaClass.simpleName) }

    override fun get(url: String, headers: Map<String, String>, timeoutMs: Int): CoachHttp.Resp = try {
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"; connectTimeout = timeoutMs; readTimeout = timeoutMs
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        val code = c.responseCode
        val text = if (code in 200..299) c.inputStream.bufferedReader().use { it.readText() } else err(c)
        c.disconnect()
        CoachHttp.Resp(code, text)
    } catch (e: SocketTimeoutException) { CoachHttp.Resp(-2, null, "timeout") } catch (e: Exception) { CoachHttp.Resp(-1, null, e.javaClass.simpleName) }

    override fun stream(url: String, headers: Map<String, String>, body: String, timeoutMs: Int, onLine: (String) -> Boolean): CoachHttp.Resp = try {
        val c = open(url, headers + ("Accept" to "text/event-stream"), timeoutMs)
        c.outputStream.use { it.write(body.toByteArray()) }
        val code = c.responseCode
        if (code !in 200..299) CoachHttp.Resp(code, err(c), headers = hdrs(c)).also { c.disconnect() }
        else {
            BufferedReader(InputStreamReader(c.inputStream)).use { r ->
                while (true) { val l = r.readLine() ?: break; if (!onLine(l)) break }
            }
            c.disconnect()
            CoachHttp.Resp(code, null)
        }
    } catch (e: SocketTimeoutException) { CoachHttp.Resp(-2, null, "timeout") } catch (e: Exception) { CoachHttp.Resp(-1, null, e.javaClass.simpleName) }
}

/** Debug log: only ever receives [Redact]ed text from [CoachClient]. */
object CoachLog {
    fun line(s: String) { runCatching { Log.d("PulseCoach", s) } }
}
