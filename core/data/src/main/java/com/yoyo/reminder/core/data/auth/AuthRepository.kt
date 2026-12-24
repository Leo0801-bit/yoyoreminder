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

    /** The code is wrong, expired, already used, or was sent for another email. */
    INVALID_CODE,

    /** Email and password do not match (or the account has no password yet). */
    INVALID_CREDENTIALS,

    /** The server refused the new password; the code can still be used. */
    PASSWORD_REJECTED,
    EMAIL_INVALID,
    TOO_MANY_REQUESTS,
    FORBIDDEN,
    SESSION_EXPIRED,
    SERVER,
    UNKNOWN,
}

/** What an emailed code is for: only [REGISTER] creates an account for an email the server does not know. */
enum class CodePurpose(internal val wire: String) { REGISTER("register"), LOGIN("login") }

sealed interface AuthResult {
    data object Ok : AuthResult

    /** The code is on its way; [otpId] identifies it when signing in. */
    data class CodeSent(val otpId: String) : AuthResult

    /** [detail]: the server's own message, for errors without a specific text. */
    data class Failed(val error: AuthError, val detail: String? = null) : AuthResult
}

/**
 * Account of the app against PocketBase's users collection: registering with an emailed code and a password, sign-in by
 * password or by code (see pb_hooks/otp_register.pb.js), staying signed in across launches (auth-refresh), logout and
 * deleting the account. Requests run one at a time.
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

    /**
     * Emails a code to [email] (normalised by the caller). For [CodePurpose.LOGIN] the server answers the same whether
     * or not the email has an account, but only mails an existing one.
     */
    suspend fun requestCode(email: String, purpose: CodePurpose): AuthResult = lock.withLock {
        var sent: AuthResult = AuthResult.Ok
        val result = request(Call.REQUEST_CODE) { sent = AuthResult.CodeSent(api.requestOtp(OtpRequestBody(email, purpose.wire)).otpId) }
        if (result == AuthResult.Ok) sent else result
    }

    /**
     * Signs in with the emailed [code] for [otpId]; the session is saved and the app opens home. A [newPassword] also
     * becomes the account's password (registration, forgotten password).
     */
    suspend fun loginWithCode(otpId: String, code: String, newPassword: String? = null): AuthResult = lock.withLock {
        request(Call.CODE_LOGIN) { save(api.authWithOtp(OtpAuthBody(otpId, code, newPassword))) }
    }

    /** Signs in with the password set at registration. */
    suspend fun loginWithPassword(email: String, password: String): AuthResult = lock.withLock {
        request(Call.PASSWORD_LOGIN) { save(api.authWithPassword(PasswordAuthBody(email, password))) }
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
        val result = request(Call.OTHER) {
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

    /** Which request is running: it decides what a 400 means. */
    private enum class Call { REQUEST_CODE, CODE_LOGIN, PASSWORD_LOGIN, OTHER }

    /** Runs [block], mapping failures to [AuthError]s. */
    private suspend fun request(call: Call, block: suspend () -> Unit): AuthResult =
        try {
            block()
            AuthResult.Ok
        } catch (e: HttpException) {
            failure(e, call)
        } catch (e: IOException) {
            Log.w(TAG, "account request failed: ${e.message}")
            AuthResult.Failed(AuthError.NETWORK)
        } catch (e: kotlinx.serialization.SerializationException) {
            Log.w(TAG, "unexpected server answer", e)
            AuthResult.Failed(AuthError.SERVER)
        }

    private fun failure(e: HttpException, call: Call): AuthResult.Failed {
        val body = runCatching { e.response()?.errorBody()?.string() }.getOrNull()
        val error = body?.let { runCatching { json.decodeFromString(ApiError.serializer(), it) }.getOrNull() }
        Log.w(TAG, "account request rejected: ${e.code()} ${error?.message.orEmpty()}")
        return when (e.code()) {
            HTTP_BAD_REQUEST -> badRequest(call, error)
            HTTP_UNAUTHORIZED -> AuthResult.Failed(AuthError.SESSION_EXPIRED)
            HTTP_FORBIDDEN -> AuthResult.Failed(AuthError.FORBIDDEN, error?.message)
            HTTP_NOT_FOUND -> AuthResult.Failed(AuthError.SERVER, error?.message)
            HTTP_TOO_MANY -> AuthResult.Failed(AuthError.TOO_MANY_REQUESTS)
            in HTTP_SERVER -> AuthResult.Failed(AuthError.SERVER, error?.message)
            else -> AuthResult.Failed(AuthError.UNKNOWN, error?.message)
        }
    }

    /**
     * A 400: on auth-with-otp the new password was refused (data.newPassword) or the code is wrong or expired ("Invalid
     * or expired OTP."); on auth-with-password the two do not match; on request-otp the email was refused (data.email,
     * e.g. validation_is_email); anything else keeps the server's message.
     */
    private fun badRequest(call: Call, error: ApiError?): AuthResult.Failed {
        val fields: JsonObject = error?.data ?: JsonObject(emptyMap())
        return when {
            call == Call.CODE_LOGIN && fields["newPassword"] is JsonObject -> AuthResult.Failed(AuthError.PASSWORD_REJECTED)
            call == Call.PASSWORD_LOGIN -> AuthResult.Failed(AuthError.INVALID_CREDENTIALS)
            call == Call.CODE_LOGIN -> AuthResult.Failed(AuthError.INVALID_CODE)
            fields["email"] is JsonObject -> AuthResult.Failed(AuthError.EMAIL_INVALID)
            else -> AuthResult.Failed(AuthError.UNKNOWN, error?.message)
        }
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
