package com.mindscan.network

import retrofit2.Response
import retrofit2.http.*

/**
 * Retrofit interface — maps to Spring Boot backend endpoints.
 *
 * Base URL: https://mindscan-backend.onrender.com/  (set in ApiClient)
 *
 * Auth header is added automatically by the OkHttp interceptor in ApiClient.
 */
interface ApiService {

    // ── Auth (no JWT required) ────────────────────────────────────────────────

    @POST("api/auth/register")
    suspend fun register(@Body request: RegisterRequest): Response<AuthResponse>

    @POST("api/auth/login")
    suspend fun login(@Body request: LoginRequest): Response<AuthResponse>

    @POST("api/auth/consent")
    suspend fun recordConsent(
        @Query("username") username: String,
        @Query("accepted") accepted: Boolean
    ): Response<Void>

    // ── Stress Prediction (JWT required) ──────────────────────────────────────

    @POST("api/stress/predict")
    suspend fun predict(@Body request: StressPredictRequest): Response<StressPredictResponse>

    @GET("api/stress/history")
    suspend fun getHistory(): Response<HistoryResponse>

    @GET("api/stress/stats")
    suspend fun getStats(): Response<StatsResponse>

    // ── Behavior / Trend (JWT required) ───────────────────────────────────────

    @GET("api/behavior/history")
    suspend fun getBehaviorHistory(): Response<BehaviorHistoryResponse>

    @GET("api/behavior/trend")
    suspend fun getAppTrend(
        @Query("app")  app:  String,
        @Query("days") days: Int = 7
    ): Response<AppTrendResponse>
}

// Placeholder class needed for BehaviorHistory response
data class BehaviorHistoryResponse(
    val success: Boolean,
    val data: List<Any>?
)
