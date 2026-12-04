package com.yoyo.reminder.core.data.auth

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import retrofit2.HttpException
import java.io.IOException

/** Signed-in state of the app. [Loading] only until the stored credentials have been read at launch. */
sealed interface AuthState {
    data object Loading : AuthState

    /** [expired]: the server no longer accepted the stored session (the login page says so). */
    data class SignedOut(val expired: Boolean = false) : AuthState

    data class SignedIn(val user: UserRecord) : AuthState
}

/** Why an account request failed; the pages turn each into a message in Chinese. */
enum class AuthError {
    NETWORK,
    INVALID_CREDENTIALS,
    EMAIL_TAKEN,
    EMAIL_INVALID,
    PASSWORD_INVALID,
    CONFIRM_MISMATCH,
    NAME_INVALID,
    TOO_MANY_REQUESTS,
    FORBIDDEN,
    SESSION_EXPIRED,
    SERVER,
    UNKNOWN,
}

sealed interface AuthResult {
    data object Ok : AuthResult

    /** [detail]: the server's own message, for errors without a specific text. */
    data class Failed(val error: AuthError, val detail: String? = null) : AuthResult
}

/**
 * Account of the app against PocketBase's users collection: register, login, staying signed in across launches
 * (auth-refresh), logout and deleting the account. Requests run one at a time.
 */
class AuthRepository(
    private val api: PocketBaseApi,
    private val store: CredentialStore,
    private val json: Json,
    scope: CoroutineScope,
) {
    private val _state = MutableStateFlow<AuthState>(AuthState.Loading)
    val state: StateFlow<AuthState> = _state.asStateFlow()
    private val lock = Mutex()

    init {
        scope.launch { restore() }
    }

    /**
     * Launch: with stored credentials the app opens signed in straight away and the session is refreshed in the
     * background. Only a server that rejects the token signs out; no network or a server error keeps the session, so
     * the app still opens offline.
     */
    internal suspend fun restore() = lock.withLock {
        val saved = runCatching { store.read() }.getOrNull()
        if (saved == null) {
            _state.value = AuthState.SignedOut()
            return@withLock
        }
        _state.value = AuthState.SignedIn(saved.user)
        try {
            save(api.authRefresh(bearer(saved.token)))
        } catch (e: HttpException) {
            if (e.code() in REJECTED) {
                store.clear()
                _state.value = AuthState.SignedOut(expired = true)
            } else {
                Log.w(TAG, "auth-refresh failed with ${e.code()}, staying signed in")
            }
        } catch (e: IOException) {
            Log.w(TAG, "auth-refresh unreachable, staying signed in: ${e.message}")
        } catch (e: kotlinx.serialization.SerializationException) {
            Log.w(TAG, "auth-refresh answer not understood, staying signed in", e)
        }
    }

    suspend fun login(email: String, password: String): AuthResult = lock.withLock {
        request(loginFailure = true) { save(api.authWithPassword(PasswordAuthBody(email.trim(), password))) }
    }

    /** Creates the account, then signs in with it, so registering lands on the home page. */
    suspend fun register(email: String, password: String, confirm: String, name: String): AuthResult = lock.withLock {
        val mail = email.trim()
        val created = request(loginFailure = false) { api.register(RegisterBody(mail, password, confirm, name.trim())) }
        if (created != AuthResult.Ok) return@withLock created
        request(loginFailure = true) { save(api.authWithPassword(PasswordAuthBody(mail, password))) }
    }

    /** Forgets the credentials on this device; the account itself stays. */
    suspend fun logout() = lock.withLock {
        store.clear()
        _state.value = AuthState.SignedOut()
    }

    /**
     * Deletes the account on the server, then signs out. An expired token is refreshed once and the delete retried
     * (PRD R29.3); an account already gone counts as deleted.
     */
    suspend fun deleteAccount(): AuthResult = lock.withLock {
        val saved = store.read() ?: return@withLock AuthResult.Failed(AuthError.SESSION_EXPIRED)
        val result = request(loginFailure = false) {
            var token = saved.token
            var response = api.deleteUser(saved.user.id, bearer(token))
            if (response.code() == HTTP_UNAUTHORIZED) {
                token = api.authRefresh(bearer(token)).token
                response = api.deleteUser(saved.user.id, bearer(token))
            }
            if (!response.isSuccessful && response.code() != HTTP_NOT_FOUND) throw HttpException(response)
        }
        if (result == AuthResult.Ok) {
            store.clear()
            _state.value = AuthState.SignedOut()
        } else if ((result as? AuthResult.Failed)?.error == AuthError.SESSION_EXPIRED) {
            store.clear()
            _state.value = AuthState.SignedOut(expired = true)
        }
        result
    }

    private suspend fun save(auth: AuthResponse) {
        store.write(Credentials(auth.token, auth.record))
        _state.value = AuthState.SignedIn(auth.record)
    }

    /** Runs [block], mapping failures; [loginFailure]: a 400 means wrong email or password. */
    private suspend fun request(loginFailure: Boolean, block: suspend () -> Unit): AuthResult =
        try {
            block()
            AuthResult.Ok
        } catch (e: HttpException) {
            failure(e, loginFailure)
        } catch (e: IOException) {
            Log.w(TAG, "account request failed: ${e.message}")
            AuthResult.Failed(AuthError.NETWORK)
        } catch (e: kotlinx.serialization.SerializationException) {
            Log.w(TAG, "unexpected server answer", e)
            AuthResult.Failed(AuthError.SERVER)
        }

    private fun failure(e: HttpException, loginFailure: Boolean): AuthResult.Failed {
        val body = runCatching { e.response()?.errorBody()?.string() }.getOrNull()
        val error = body?.let { runCatching { json.decodeFromString(ApiError.serializer(), it) }.getOrNull() }
        Log.w(TAG, "account request rejected: ${e.code()} ${error?.message.orEmpty()}")
        return when (e.code()) {
            HTTP_BAD_REQUEST -> if (loginFailure) AuthResult.Failed(AuthError.INVALID_CREDENTIALS) else fieldFailure(error)
            HTTP_UNAUTHORIZED -> AuthResult.Failed(AuthError.SESSION_EXPIRED)
            HTTP_FORBIDDEN -> AuthResult.Failed(AuthError.FORBIDDEN, error?.message)
            HTTP_NOT_FOUND -> AuthResult.Failed(AuthError.SERVER, error?.message)
            HTTP_TOO_MANY -> AuthResult.Failed(AuthError.TOO_MANY_REQUESTS)
            in HTTP_SERVER -> AuthResult.Failed(AuthError.SERVER, error?.message)
            else -> AuthResult.Failed(AuthError.UNKNOWN, error?.message)
        }
    }

    /** A 400 of the record API names the fields that failed: the first one decides the message. */
    private fun fieldFailure(error: ApiError?): AuthResult.Failed {
        val fields: JsonObject = error?.data ?: JsonObject(emptyMap())
        fun code(field: String) = (fields[field] as? JsonObject)?.get("code")?.jsonPrimitive?.content
        val email = code("email")
        return when {
            email == "validation_not_unique" || isDuplicateMessage(fields) -> AuthResult.Failed(AuthError.EMAIL_TAKEN)
            email != null -> AuthResult.Failed(AuthError.EMAIL_INVALID)
            code("password") != null -> AuthResult.Failed(AuthError.PASSWORD_INVALID)
            code("passwordConfirm") != null -> AuthResult.Failed(AuthError.CONFIRM_MISMATCH)
            code("name") != null -> AuthResult.Failed(AuthError.NAME_INVALID)
            else -> AuthResult.Failed(AuthError.UNKNOWN, error?.message)
        }
    }

    /** Some PocketBase versions report a taken email under another code, with "already in use" / "unique" in the text. */
    private fun isDuplicateMessage(fields: JsonObject): Boolean {
        val text = (fields["email"] as? JsonObject)?.get("message")?.jsonPrimitive?.content.orEmpty()
        return text.contains("in use", ignoreCase = true) || text.contains("unique", ignoreCase = true)
    }

    private companion object {
        const val TAG = "YoyoAuth"
        const val HTTP_BAD_REQUEST = 400
        const val HTTP_UNAUTHORIZED = 401
        const val HTTP_FORBIDDEN = 403
        const val HTTP_NOT_FOUND = 404
        const val HTTP_TOO_MANY = 429
        val HTTP_SERVER = 500..599

        /** A refresh answered with these means the session is gone (expired, revoked, or the user was deleted). */
        val REJECTED = setOf(HTTP_UNAUTHORIZED, HTTP_FORBIDDEN, HTTP_NOT_FOUND)
    }
}
