package com.deb.pulse.train.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.accountStore: DataStore<Preferences> by preferencesDataStore(name = "account")

enum class AccountMode { NONE, LOCAL, GOOGLE }

data class Account(
    val mode: AccountMode = AccountMode.NONE,
    val name: String = "",
    val bodyweightKg: Double? = null,
    val email: String? = null,
    val profileUpdatedAt: Long = 0,
    val lastSyncAt: Long? = null,
    val syncMessage: String? = null,
    val showRpe: Boolean = false,
    /** null until the first read finished (avoids flashing the login screen). */
    val loaded: Boolean = false,
)

class AccountStore(private val ctx: Context) {
    private object K {
        val MODE = stringPreferencesKey("mode")
        val NAME = stringPreferencesKey("name")
        val BW = doublePreferencesKey("bodyweight")
        val EMAIL = stringPreferencesKey("email")
        val PUPD = longPreferencesKey("profile_updated")
        val SYNC_AT = longPreferencesKey("sync_at")
        val SYNC_MSG = stringPreferencesKey("sync_msg")
        val RPE = booleanPreferencesKey("show_rpe")
    }

    val account: Flow<Account> = ctx.accountStore.data.map { p ->
        Account(
            mode = runCatching { AccountMode.valueOf(p[K.MODE] ?: "NONE") }.getOrDefault(AccountMode.NONE),
            name = p[K.NAME] ?: "", bodyweightKg = p[K.BW], email = p[K.EMAIL], profileUpdatedAt = p[K.PUPD] ?: 0,
            lastSyncAt = p[K.SYNC_AT], syncMessage = p[K.SYNC_MSG], showRpe = p[K.RPE] ?: false, loaded = true,
        )
    }

    suspend fun current() = account.first()

    suspend fun setProfile(name: String, bodyweight: Double?, at: Long = System.currentTimeMillis()) = ctx.accountStore.edit {
        it[K.NAME] = name
        if (bodyweight != null) it[K.BW] = bodyweight else it.remove(K.BW)
        it[K.PUPD] = at
    }

    suspend fun setMode(mode: AccountMode, email: String? = null) = ctx.accountStore.edit {
        it[K.MODE] = mode.name
        if (email != null) it[K.EMAIL] = email else it.remove(K.EMAIL)
    }

    suspend fun setSync(at: Long?, message: String?) = ctx.accountStore.edit {
        if (at != null) it[K.SYNC_AT] = at
        if (message != null) it[K.SYNC_MSG] = message else it.remove(K.SYNC_MSG)
    }

    suspend fun setShowRpe(on: Boolean) = ctx.accountStore.edit { it[K.RPE] = on }
}
