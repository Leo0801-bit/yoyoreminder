package com.yoyo.reminder.core.data.auth

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.Path

/** The PocketBase REST endpoints of the users auth collection the app uses (no PocketBase SDK). */
interface PocketBaseApi {
    @POST("api/collections/users/records")
    suspend fun register(@Body body: RegisterBody): UserRecord

    @POST("api/collections/users/auth-with-password")
    suspend fun authWithPassword(@Body body: PasswordAuthBody): AuthResponse

    @POST("api/collections/users/auth-refresh")
    suspend fun authRefresh(@Header("Authorization") bearer: String): AuthResponse

    @DELETE("api/collections/users/records/{id}")
    suspend fun deleteUser(@Path("id") id: String, @Header("Authorization") bearer: String): Response<Unit>
}

@Serializable
data class RegisterBody(val email: String, val password: String, val passwordConfirm: String, val name: String)

@Serializable
data class PasswordAuthBody(val identity: String, val password: String)

/** The fields of a users record the app keeps; PocketBase sends more, they are ignored. */
@Serializable
data class UserRecord(
    val id: String,
    val email: String = "",
    val name: String = "",
    val verified: Boolean = false,
    val avatar: String = "",
)

@Serializable
data class AuthResponse(val token: String, val record: UserRecord)

/** PocketBase's error body: {"status"/"code": 400, "message": "...", "data": {"email": {"code": "...", "message": "..."}}}. */
@Serializable
data class ApiError(val message: String = "", val data: JsonObject = JsonObject(emptyMap()))

fun bearer(token: String) = "Bearer $token"
