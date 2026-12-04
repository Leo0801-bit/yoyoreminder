package com.yoyo.reminder.core.data

import com.yoyo.reminder.core.data.auth.AuthError
import com.yoyo.reminder.core.data.auth.AuthRepository
import com.yoyo.reminder.core.data.auth.AuthResult
import com.yoyo.reminder.core.data.auth.AuthState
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
    fun loginSavesTokenAndRecord() = runBlocking {
        val store = MemoryStore()
        val r = repo(store)
        settled(r)
        server.enqueue(auth("tok"))
        assertEquals(AuthResult.Ok, r.login(" a@b.com ", "password1"))
        val body = server.takeRequest().body.readUtf8()
        assertEquals("""{"identity":"a@b.com","password":"password1"}""", body)
        assertEquals("tok", store.saved?.token)
        assertTrue(r.state.value is AuthState.SignedIn)
    }

    @Test
    fun wrongPasswordIsInvalidCredentials() = runBlocking {
        val r = repo(MemoryStore())
        settled(r)
        server.enqueue(error(400, """{"status":400,"message":"Failed to authenticate.","data":{}}"""))
        assertEquals(AuthResult.Failed(AuthError.INVALID_CREDENTIALS), r.login("a@b.com", "wrongpass"))
        assertEquals(AuthState.SignedOut(), r.state.value)
    }

    @Test
    fun registerCreatesThenSignsIn() = runBlocking {
        val store = MemoryStore()
        val r = repo(store)
        settled(r)
        server.enqueue(MockResponse().setBody("""{"id":"u9","email":"n@b.com","name":"New"}"""))
        server.enqueue(auth("tok9", id = "u9", email = "n@b.com"))
        assertEquals(AuthResult.Ok, r.register("n@b.com", "password1", "password1", "New"))
        val create = server.takeRequest()
        assertEquals("/api/collections/users/records", create.path)
        assertEquals("""{"email":"n@b.com","password":"password1","passwordConfirm":"password1","name":"New"}""", create.body.readUtf8())
        assertEquals("/api/collections/users/auth-with-password", server.takeRequest().path)
        assertEquals("u9", store.saved?.user?.id)
    }

    @Test
    fun takenEmailIsReported() = runBlocking {
        val r = repo(MemoryStore())
        settled(r)
        server.enqueue(error(400, """{"status":400,"message":"Failed to create record.","data":{"email":{"code":"validation_not_unique","message":"Value must be unique."}}}"""))
        assertEquals(AuthResult.Failed(AuthError.EMAIL_TAKEN), r.register("a@b.com", "password1", "password1", ""))
        assertEquals(1, server.requestCount)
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
