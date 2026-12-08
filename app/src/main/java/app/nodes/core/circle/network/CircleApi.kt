/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.core.circle.network

import kotlinx.serialization.Serializable
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST

/**
 * Wire types for the Circle server (`server/circle_server.py`).
 *
 * Only accounts and presence travel over the network: the username, a bearer
 * token, and the "still here" heartbeat. Stories, chat messages and shared
 * songs stay on the device in this phase.
 *
 * Every field except the identifiers has a default, so a server that grows a
 * field (or drops one) does not break an installed app.
 */
@Serializable
data class CircleAccount(
    val id: String,
    val username: String,
    /** Epoch seconds of the last heartbeat; 0 when the server did not say. */
    val lastSeen: Long = 0L,
)

/** The register and login request body. */
@Serializable
data class CircleCredentials(
    val username: String,
    val password: String,
)

@Serializable
data class CircleAuthResponse(
    val token: String,
    val user: CircleAccount,
    /** Who was online at the moment of signing in. */
    val online: List<CircleAccount> = emptyList(),
)

@Serializable
data class CirclePresenceResponse(
    val now: Long = 0L,
    val count: Int = 0,
    val users: List<CircleAccount> = emptyList(),
    val me: CircleAccount? = null,
)

@Serializable
data class CircleMeResponse(
    val user: CircleAccount? = null,
)

/** The server's error shape: `{"error": "code", "message": "why"}`. */
@Serializable
data class CircleApiError(
    val error: String? = null,
    val message: String? = null,
)

/**
 * A body for the two POST endpoints that take no arguments. Retrofit refuses a
 * POST without one, and the server ignores it.
 */
@Serializable
class CircleEmptyBody

/**
 * Accounts and presence. All calls except health need `Authorization: Bearer`.
 *
 * The heartbeat returns the online list as well, so a beat and a poll are the
 * same request: the client never needs two round trips per interval.
 */
interface CircleApi {

    @POST("v1/auth/register")
    suspend fun register(@Body body: CircleCredentials): CircleAuthResponse

    @POST("v1/auth/login")
    suspend fun login(@Body body: CircleCredentials): CircleAuthResponse

    @POST("v1/auth/logout")
    suspend fun logout(
        @Header("Authorization") authorization: String,
        @Body body: CircleEmptyBody = CircleEmptyBody(),
    )

    @GET("v1/me")
    suspend fun me(@Header("Authorization") authorization: String): CircleMeResponse

    @POST("v1/presence/heartbeat")
    suspend fun heartbeat(
        @Header("Authorization") authorization: String,
        @Body body: CircleEmptyBody = CircleEmptyBody(),
    ): CirclePresenceResponse

    @GET("v1/presence/online")
    suspend fun online(@Header("Authorization") authorization: String): CirclePresenceResponse
}
