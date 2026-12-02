package com.deb.pulse.train.data

import android.app.Activity
import android.content.Context
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import com.deb.pulse.BuildConfig
import com.deb.pulse.train.Doc
import com.deb.pulse.train.DocKind
import com.deb.pulse.train.SyncMerge
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.PersistentCacheSettings
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Optional cloud backup: Firebase Auth (Google via Credential Manager) + Firestore with offline persistence.
 * Everything here is guarded: a build without app/google-services.json has no Firebase app, [available] is false,
 * and the UI shows "Cloud setup pending". Data model: users/{uid}/docs/{KIND}_{id} = {kind, id, updatedAt, deleted, json}.
 */
object Cloud {
    private const val TAG = "PulseCloud"
    private val mutex = Mutex()

    sealed class SignIn {
        data class Ok(val email: String?, val name: String?) : SignIn()
        data class Failed(val message: String) : SignIn()
        data object Cancelled : SignIn()
        data object NotConfigured : SignIn()
    }

    data class SyncResult(val ok: Boolean, val pulled: Int, val pushed: Int, val message: String)

    private fun webClientId(ctx: Context): String? {
        val id = ctx.resources.getIdentifier("default_web_client_id", "string", ctx.packageName)
        return if (id == 0) null else ctx.getString(id).takeIf { it.isNotBlank() }
    }

    @Volatile private var firestoreReady = false

    /** True only when this build has a Firebase config (google-services.json) with a Google web client id. */
    fun available(ctx: Context): Boolean {
        if (!BuildConfig.CLOUD_CONFIGURED) return false
        val app = runCatching { FirebaseApp.getApps(ctx).firstOrNull() ?: FirebaseApp.initializeApp(ctx) }.getOrNull()
        return app != null && webClientId(ctx) != null
    }

    private fun db(ctx: Context): FirebaseFirestore {
        val db = FirebaseFirestore.getInstance()
        if (!firestoreReady) {
            runCatching {
                db.firestoreSettings = FirebaseFirestoreSettings.Builder()
                    .setLocalCacheSettings(PersistentCacheSettings.newBuilder().build()) // offline persistence
                    .build()
            }
            firestoreReady = true
        }
        return db
    }

    fun currentEmail(ctx: Context): String? = if (!available(ctx)) null else runCatching { FirebaseAuth.getInstance().currentUser?.email }.getOrNull()
    /** v1.3.2 Profile avatar: the signed-in Google account's photo URL (null when local / no photo). */
    fun currentPhotoUrl(ctx: Context): String? = if (!available(ctx)) null else runCatching { FirebaseAuth.getInstance().currentUser?.photoUrl?.toString() }.getOrNull()
    fun signedIn(ctx: Context): Boolean = available(ctx) && runCatching { FirebaseAuth.getInstance().currentUser != null }.getOrDefault(false)

    suspend fun signIn(activity: Activity): SignIn {
        if (!available(activity)) return SignIn.NotConfigured
        val clientId = webClientId(activity) ?: return SignIn.NotConfigured
        return try {
            val option = GetSignInWithGoogleOption.Builder(clientId).build()
            val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
            val result = CredentialManager.create(activity).getCredential(activity, request)
            val c = result.credential
            if (c !is CustomCredential || c.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) return SignIn.Failed("Unexpected credential type")
            val google = GoogleIdTokenCredential.createFrom(c.data)
            val auth = FirebaseAuth.getInstance().signInWithCredential(GoogleAuthProvider.getCredential(google.idToken, null)).await()
            SignIn.Ok(auth.user?.email ?: google.id, auth.user?.displayName ?: google.displayName)
        } catch (e: GetCredentialCancellationException) {
            SignIn.Cancelled
        } catch (e: Exception) {
            Log.w(TAG, "sign-in failed", e)
            SignIn.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    suspend fun signOut(ctx: Context) {
        if (!available(ctx)) return
        runCatching { FirebaseAuth.getInstance().signOut() }
        runCatching { CredentialManager.create(ctx).clearCredentialState(ClearCredentialStateRequest()) }
    }

    /**
     * Two-way sync with last-write-wins: read every remote doc (from the server, or Firestore's offline cache),
     * merge with Room, upload what is newer locally, store what is newer remotely. Writes made offline are queued
     * by Firestore and uploaded when the phone is online again.
     */
    suspend fun sync(ctx: Context, repo: TrainRepository): SyncResult = mutex.withLock {
        if (!available(ctx)) return SyncResult(false, 0, 0, "Cloud setup pending")
        val user = runCatching { FirebaseAuth.getInstance().currentUser }.getOrNull() ?: return SyncResult(false, 0, 0, "Not signed in")
        try {
            val col = db(ctx).collection("users").document(user.uid).collection("docs")
            val snap = withTimeoutOrNull(20_000) { col.get().await() } ?: return SyncResult(false, 0, 0, "Cloud didn't answer (offline?)")
            val remote = snap.documents.mapNotNull { d ->
                runCatching {
                    Doc(
                        DocKind.parse(d.getString("kind"))!!, d.getString("id")!!, d.getLong("updatedAt") ?: 0,
                        d.getBoolean("deleted") ?: false, d.getString("json") ?: "{}", d.getLong("sortKey") ?: 0,
                    )
                }.getOrNull()
            }
            val plan = SyncMerge.merge(repo.allDocs(), remote)
            repo.applyIncoming(plan.toLocal)
            var queued = false
            plan.toRemote.chunked(400).forEach { chunk ->
                val batch = db(ctx).batch()
                chunk.forEach { d ->
                    batch.set(
                        col.document("${d.kind.name}_${d.id}"),
                        mapOf("kind" to d.kind.name, "id" to d.id, "updatedAt" to d.updatedAt, "deleted" to d.deleted, "json" to d.json, "sortKey" to d.sortKey),
                        SetOptions.merge(),
                    )
                }
                // Offline, the commit is stored locally and only completes once the server acknowledges it.
                if (withTimeoutOrNull(15_000) { batch.commit().await() } == null) queued = true
            }
            val msg = buildString {
                append("Synced"); if (plan.toRemote.isNotEmpty()) append(" · ${plan.toRemote.size} up"); if (plan.toLocal.isNotEmpty()) append(" · ${plan.toLocal.size} down")
                if (queued) append(" · upload queued until online")
            }
            SyncResult(true, plan.toLocal.size, plan.toRemote.size, msg)
        } catch (e: Exception) {
            Log.w(TAG, "sync failed", e)
            SyncResult(false, 0, 0, "Sync failed: ${e.message ?: e.javaClass.simpleName}")
        }
    }
}
