package com.vaeryn.nomem.data

import android.util.Log
import com.vaeryn.nomem.network.ConnState
import com.vaeryn.nomem.network.ConnectionManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.json.Json
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import okhttp3.OkHttpClient

class SynchronizationException(message: String) : RuntimeException(message)

class DataSynchronizer(
    private val db: AppDatabase,
    private val connMgr: ConnectionManager,
    private val scope: CoroutineScope,
) {
    private var job: Job? = null

    fun start() {
        stop()

        job = scope.launch(Dispatchers.IO) {
            connMgr.state
                .distinctUntilChanged { a, b -> a.javaClass == b.javaClass }
                .collectLatest { state ->
                    if (state is ConnState.Connected) {
                        Log.i("nomem.DataSynchronizer", "Detected connected state. Syncing profiles")

                        try {
                            syncProfiles()
                        } catch (e: SynchronizationException) {
                            Log.e("nomem.DataSynchronizer", "Failed to synchronize profiles", e)
                        }
                    }
                }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    suspend fun syncProfiles() {
        val req = connMgr.httpRequest("/profiles").build()

        getClient().newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw SynchronizationException("/profiles: HTTP ${resp.code}: ${resp.message}")
            }

            val body = resp.body?.string() ?: throw SynchronizationException("/profiles: Empty response body")

            val envelope = json.decodeFromString<ProfilesEnvelope>(body)
            val profiles = envelope.data.map { Profile(id = it.id, name = it.name) }

            db.profileDao().replaceAll(profiles)
        }
    }

    private fun getClient(): OkHttpClient {
        val client = connMgr.httpClient()
        if (client == null) {
            throw SynchronizationException("HTTP client is not available at this time")
        }
        return client
    }

    private val json = Json {
        ignoreUnknownKeys = true // ignore "__meta" and anything else we didn't model
    }

    @Serializable
    private data class ProfileDto(
        val id: String,
        val name: String,
    )

    @Serializable
    private data class ProfilesEnvelope(
        val data: List<ProfileDto> = emptyList()
    )
}