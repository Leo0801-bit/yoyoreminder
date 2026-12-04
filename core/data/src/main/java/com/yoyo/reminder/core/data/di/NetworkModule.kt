package com.yoyo.reminder.core.data.di

import android.content.Context
import com.yoyo.reminder.core.data.BuildConfig
import com.yoyo.reminder.core.data.auth.AuthRepository
import com.yoyo.reminder.core.data.auth.CredentialStore
import com.yoyo.reminder.core.data.auth.DataStoreCredentialStore
import com.yoyo.reminder.core.data.auth.PocketBaseApi
import com.yoyo.reminder.core.data.security.FieldCipher
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

/** The account backend (PocketBase at [BuildConfig.BASE_URL]) over Retrofit + OkHttp. */
@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {
    private const val TIMEOUT_SECONDS = 15L

    @Provides @Singleton
    fun json(): Json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        coerceInputValues = true
    }

    @Provides @Singleton
    fun okHttp(): OkHttpClient =
        OkHttpClient.Builder()
            .connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .writeTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .apply {
                // Method, URL, status and timing only: bodies and headers carry passwords and tokens.
                if (BuildConfig.DEBUG) addInterceptor(HttpLoggingInterceptor().setLevel(HttpLoggingInterceptor.Level.BASIC))
            }
            .build()

    @Provides @Singleton
    fun pocketBase(client: OkHttpClient, json: Json): PocketBaseApi =
        Retrofit.Builder()
            .baseUrl(BuildConfig.BASE_URL)
            .client(client)
            .addConverterFactory(json.asConverterFactory("application/json; charset=UTF-8".toMediaType()))
            .build()
            .create(PocketBaseApi::class.java)

    @Provides @Singleton
    fun credentials(@ApplicationContext ctx: Context, cipher: FieldCipher, json: Json): CredentialStore =
        DataStoreCredentialStore(ctx, cipher, json)

    @Provides @Singleton
    fun auth(api: PocketBaseApi, store: CredentialStore, json: Json, @AppScope scope: CoroutineScope) =
        AuthRepository(api, store, json, scope)
}
