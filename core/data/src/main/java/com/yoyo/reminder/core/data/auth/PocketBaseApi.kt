package com.yoyo.reminder.core.data.auth

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.Path

/**
 * The PocketBase REST endpoints of the users auth collection the app uses (no PocketBase SDK). Sign-in is by email
 * code: request-otp emails a code (the server hook pb_hooks/otp_register.pb.js first creates the user when the email
 * is new), auth-with-otp exchanges otpId + code for a token.
 */
interface PocketBaseApi {
    @POST("api/collections/users/request-otp")
    suspend fun requestOtp(@Body body: OtpRequestBody): OtpResponse

    @POST("api/collections/users/auth-with-otp")
    suspend fun authWithOtp(@Body body: OtpAuthBody): AuthResponse

    @POST("api/collections/users/auth-refresh")
    suspend fun authRefresh(@Header("Authorization") bearer: String): AuthResponse

    @DELETE("api/collections/users/records/{id}")
    suspend fun deleteUser(@Path("id") id: String, @Header("Authorization") bearer: String): Response<Unit>
}

@Serializable
data class OtpRequestBody(val email: String)

@Serializable
data class OtpResponse(val otpId: String)

/** [password] is the code from the email (PocketBase's field name). */
@Serializable
data class OtpAuthBody(val otpId: String, val password: String)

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
