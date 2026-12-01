package com.mindscan.network

import android.content.Context
import com.mindscan.util.TokenManager
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit

object ApiClient {

    // ── CHANGE THIS per environment ────────────────────────────────────────────
    // Emulator    : http://10.0.2.2:8080/
    // Real device : http://YOUR_PC_LAN_IP:8080/
    // Production  : https://mindscan-backend.onrender.com/
    const val BASE_URL = "http://172.30.126.127:8080/"

    private var apiService: ApiService? = null

    fun init(context: Context) {
        val tokenManager = TokenManager(context)

        val authInterceptor = Interceptor { chain ->
            val token = runBlocking {
                try { tokenManager.getToken().first() } catch (e: Exception) { null }
            }
            val request = if (!token.isNullOrBlank()) {
                chain.request().newBuilder()
                    .addHeader("Authorization", "Bearer $token")
                    .build()
            } else chain.request()
            chain.proceed(request)
        }

        val logging = HttpLoggingInterceptor().apply {
            level = HttpLoggingInterceptor.Level.BODY
        }

        val client = OkHttpClient.Builder()
            .addInterceptor(authInterceptor)
            .addInterceptor(logging)
            .connectTimeout(60, TimeUnit.SECONDS)   // Render cold-start can be 30s+
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()

        apiService = Retrofit.Builder()
            .baseUrl(BASE_URL)
            .client(client)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(ApiService::class.java)
    }

    fun getApiService(): ApiService =
        apiService ?: throw IllegalStateException("ApiClient not initialised. Call init() first.")
}
