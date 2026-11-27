package dev.kovrax.modupdater.core

import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.UserAgent
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json

/** The one HTTP client setup for every network call (see BRAIN.md → Conventions). */
object CoreHttp {
    /** Shared client for the app. Tests build their own with [create] and a `MockEngine`. */
    val client: HttpClient by lazy { create(CIO.create()) }

    fun create(engine: HttpClientEngine): HttpClient = HttpClient(engine) {
        install(UserAgent) { agent = AppInfo.userAgent }
        install(ContentNegotiation) { json(CoreJson) }
        install(HttpTimeout) {
            connectTimeoutMillis = 10_000
            requestTimeoutMillis = 30_000
        }
    }
}
