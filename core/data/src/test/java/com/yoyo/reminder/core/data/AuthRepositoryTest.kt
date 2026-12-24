package com.yoyo.reminder.core.data

import com.yoyo.reminder.core.data.auth.AuthError
import com.yoyo.reminder.core.data.auth.AuthRepository
import com.yoyo.reminder.core.data.auth.AuthResult
import com.yoyo.reminder.core.data.auth.AuthState
import com.yoyo.reminder.core.data.auth.CodePurpose
import com.yoyo.reminder.core.data.auth.CredentialStore
import com.yoyo.reminder.core.data.auth.Credentials
import com.yoyo.reminder.core.data.auth.PocketBaseApi
import com.yoyo.reminder.core.data.auth.UserRecord
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.util.concurrent.TimeUnit

/** The PocketBase account flow against a mock server answering like PocketBase. */
@RunWith(RobolectricTestRunner::class)
class AuthRepositoryTest {
    private class MemoryStore(var saved: Credentials? = null) : CredentialStore {
        override suspend fun read() = saved
        override suspend fun write(credentials: Credentials) { saved = credentials }
        override suspend fun clear() { saved = null }
    }

    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }
    private lateinit var server: MockWebServer
    private lateinit var api: PocketBaseApi

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
        api = Retrofit.Builder()
            .baseUrl(server.url("/"))
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(PocketBaseApi::class.java)
    }

    @After
    fun tearDown() = server.shutdown()

    private fun repo(store: CredentialStore): AuthRepository = AuthRepository(api, store, json, CoroutineScope(Dispatchers.Unconfined))

    private fun auth(token: String, id: String = "u1", email: String = "a@b.com") =
        MockResponse().setBody("""{"token":"$token","record":{"id":"$id","email":"$email","name":"Ann","verified":false,"collectionName":"users"}}""")

    private fun error(code: Int, body: String) = MockResponse().setResponseCode(code).setBody(body)

    private suspend fun settled(r: AuthRepository) = r.state.first { it != AuthState.Loading }

    @Test
    fun noStoredTokenStartsSignedOut() = runBlocking {
        val r = repo(MemoryStore())
        assertEquals(AuthState.SignedOut(), settled(r))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun storedTokenIsRefreshedWithBearer() = runBlocking {
        server.enqueue(auth("t2"))
        val store = MemoryStore(Credentials("t1", UserRecord("u1", "a@b.com")))
        val r = repo(store)
        val req = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("/api/collections/users/auth-refresh", req.path)
        assertEquals("Bearer t1", req.getHeader("Authorization"))
        r.state.first { it is AuthState.SignedIn && store.saved?.token == "t2" }
        assertEquals("Ann", (r.state.value as AuthState.SignedIn).user.name)
    }

    @Test
    fun rejectedTokenSignsOutAsExpired() = runBlocking {
        server.enqueue(error(401, """{"status":401,"message":"The request requires valid record authorization token.","data":{}}"""))
        val store = MemoryStore(Credentials("old", UserRecord("u1", "a@b.com")))
        val r = repo(store)
        assertEquals(AuthState.SignedOut(expired = true), r.state.first { it is AuthState.SignedOut })
        assertNull(store.saved)
    }

    @Test
    fun serverUnreachableKeepsTheSession() = runBlocking {
        server.shutdown()
        val store = MemoryStore(Credentials("t1", UserRecord("u1", "a@b.com")))
        val r = repo(store)
        assertTrue(settled(r) is AuthState.SignedIn)
        assertEquals("t1", store.saved?.token)
    }

    @Test
    fun requestCodeReturnsOtpId() = runBlocking {
        val r = repo(MemoryStore())
        settled(r)
        server.enqueue(MockResponse().setBody("""{"otpId":"otp1"}"""))
        assertEquals(AuthResult.CodeSent("otp1"), r.requestCode("new@b.com", CodePurpose.REGISTER))
        val req = server.takeRequest()
        assertEquals("/api/collections/users/request-otp", req.path)
        assertEquals("""{"email":"new@b.com","purpose":"register"}""", req.body.readUtf8())
        assertEquals(AuthState.SignedOut(), r.state.value)
    }

    @Test
    fun refusedEmailIsReported() = runBlocking {
        val r = repo(MemoryStore())
        settled(r)
        server.enqueue(error(400, """{"data":{"email":{"code":"validation_is_email","message":"Must be a valid email address."}},"message":"An error occurred while validating the submitted data.","status":400}"""))
        assertEquals(AuthResult.Failed(AuthError.EMAIL_INVALID), r.requestCode("nope", CodePurpose.REGISTER))
    }

    @Test
    fun codeLoginSavesTokenAndRecord() = runBlocking {
        val store = MemoryStore()
        val r = repo(store)
        settled(r)
        server.enqueue(auth("tok"))
        assertEquals(AuthResult.Ok, r.loginWithCode("otp1", "12345678"))
        val req = server.takeRequest()
        assertEquals("/api/collections/users/auth-with-otp", req.path)
        assertEquals("""{"otpId":"otp1","password":"12345678"}""", req.body.readUtf8())
        assertEquals("tok", store.saved?.token)
        assertTrue(r.state.value is AuthState.SignedIn)
    }

    @Test
    fun wrongOrExpiredCodeIsInvalidCode() = runBlocking {
        val r = repo(MemoryStore())
        settled(r)
        server.enqueue(error(400, """{"data":{},"message":"Invalid or expired OTP.","status":400}"""))
        assertEquals(AuthResult.Failed(AuthError.INVALID_CODE), r.loginWithCode("otp1", "00000000"))
        assertEquals(AuthState.SignedOut(), r.state.value)
    }

    @Test
    fun registeringSendsTheNewPasswordWithTheCode() = runBlocking {
        val store = MemoryStore()
        val r = repo(store)
        settled(r)
        server.enqueue(auth("tok"))
        assertEquals(AuthResult.Ok, r.loginWithCode("otp1", "12345678", "secret123"))
        assertEquals("""{"otpId":"otp1","password":"12345678","newPassword":"secret123"}""", server.takeRequest().body.readUtf8())
        assertEquals("tok", store.saved?.token)
    }

    @Test
    fun refusedNewPasswordIsNotAWrongCode() = runBlocking {
        val r = repo(MemoryStore())
        settled(r)
        server.enqueue(error(400, """{"data":{"newPassword":{"code":"validation_invalid_password","message":"Must be 8 to 71 characters."}},"message":"Invalid new password.","status":400}"""))
        assertEquals(AuthResult.Failed(AuthError.PASSWORD_REJECTED), r.loginWithCode("otp1", "12345678", "short"))
    }

    @Test
    fun passwordLoginSavesTokenAndRecord() = runBlocking {
        val store = MemoryStore()
        val r = repo(store)
        settled(r)
        server.enqueue(auth("tok"))
        assertEquals(AuthResult.Ok, r.loginWithPassword("a@b.com", "secret123"))
        val req = server.takeRequest()
        assertEquals("/api/collections/users/auth-with-password", req.path)
        assertEquals("""{"identity":"a@b.com","password":"secret123"}""", req.body.readUtf8())
        assertEquals("tok", store.saved?.token)
        assertTrue(r.state.value is AuthState.SignedIn)
    }

    @Test
    fun wrongPasswordIsInvalidCredentials() = runBlocking {
        val r = repo(MemoryStore())
        settled(r)
        server.enqueue(error(400, """{"data":{},"message":"Failed to authenticate.","status":400}"""))
        assertEquals(AuthResult.Failed(AuthError.INVALID_CREDENTIALS), r.loginWithPassword("a@b.com", "nope"))
        assertEquals(AuthState.SignedOut(), r.state.value)
    }

    @Test
    fun tooManyRequests() = runBlocking {
        val r = repo(MemoryStore())
        settled(r)
        server.enqueue(error(429, """{"data":{},"message":"Too Many Requests.","status":429}"""))
        assertEquals(AuthResult.Failed(AuthError.TOO_MANY_REQUESTS), r.requestCode("a@b.com", CodePurpose.REGISTER))
    }

    @Test
    fun deleteRemovesAccountAndSignsOut() = runBlocking {
        server.enqueue(auth("t1"))
        val store = MemoryStore(Credentials("t1", UserRecord("u1", "a@b.com")))
        val r = repo(store)
        r.state.first { it is AuthState.SignedIn }
        server.takeRequest()
        server.enqueue(MockResponse().setResponseCode(204))
        assertEquals(AuthResult.Ok, r.deleteAccount())
        val del = server.takeRequest()
        assertEquals("DELETE", del.method)
        assertEquals("/api/collections/users/records/u1", del.path)
        assertEquals("Bearer t1", del.getHeader("Authorization"))
        assertNull(store.saved)
        assertEquals(AuthState.SignedOut(), r.state.value)
    }

    @Test
    fun deleteRefreshesAnExpiredTokenOnce() = runBlocking {
        server.enqueue(error(500, "{}")) // launch refresh fails: still signed in
        val store = MemoryStore(Credentials("old", UserRecord("u1", "a@b.com")))
        val r = repo(store)
        r.state.first { it is AuthState.SignedIn }
        server.takeRequest()
        server.enqueue(error(401, "{}"))
        server.enqueue(auth("new"))
        server.enqueue(MockResponse().setResponseCode(204))
        assertEquals(AuthResult.Ok, r.deleteAccount())
        server.takeRequest()
        assertEquals("/api/collections/users/auth-refresh", server.takeRequest().path)
        assertEquals("Bearer new", server.takeRequest().getHeader("Authorization"))
    }
}
