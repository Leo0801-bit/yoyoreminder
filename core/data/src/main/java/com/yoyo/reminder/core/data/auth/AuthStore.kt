package com.yoyo.reminder.core.data.auth

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.yoyo.reminder.core.data.security.FieldCipher
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json

/** What is kept between launches to stay signed in: the auth token and the signed-in user. */
data class Credentials(val token: String, val user: UserRecord)

/** Persistence of [Credentials]; an interface so the repository is testable without Android storage. */
interface CredentialStore {
    suspend fun read(): Credentials?
    suspend fun write(credentials: Credentials)
    suspend fun clear()
}

private val Context.authStore: DataStore<Preferences> by preferencesDataStore(name = "yoyo_auth")

/**
 * DataStore of the credentials. Token and user are encrypted with the Keystore field cipher (AES-256-GCM,
 * non-exportable key), so they are never stored in plain text (PRD 1.2). Not part of backups (allowBackup="false").
 */
class DataStoreCredentialStore(context: Context, private val cipher: FieldCipher, private val json: Json) : CredentialStore {
    private val ds = context.applicationContext.authStore

    private object K {
        val token = stringPreferencesKey("token")
        val user = stringPreferencesKey("user")
    }

    override suspend fun read(): Credentials? {
        val p = ds.data.first()
        // A key lost with a reinstall or a factory-reset Keystore decrypts to "": that is "signed out", not a crash.
        val token = p[K.token]?.let { cipher.decrypt(KEY_SCOPE, it) }.orEmpty()
        val user = p[K.user]?.let { cipher.decrypt(KEY_SCOPE, it) }.orEmpty()
        if (token.isEmpty() || user.isEmpty()) return null
        return runCatching { Credentials(token, json.decodeFromString(UserRecord.serializer(), user)) }.getOrNull()
    }

    override suspend fun write(credentials: Credentials) {
        val token = cipher.encrypt(KEY_SCOPE, credentials.token)
        val user = cipher.encrypt(KEY_SCOPE, json.encodeToString(UserRecord.serializer(), credentials.user))
        ds.edit {
            it[K.token] = token
            it[K.user] = user
        }
    }

    override suspend fun clear() {
        ds.edit { it.clear() }
    }

    private companion object {
        /** Keystore alias scope of the key; device-wide, not tied to a data namespace. */
        const val KEY_SCOPE = "device.auth"
    }
}
