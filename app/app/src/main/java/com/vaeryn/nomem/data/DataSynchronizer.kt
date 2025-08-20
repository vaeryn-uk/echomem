package com.vaeryn.nomem.data

import android.util.Log
import com.vaeryn.nomem.network.ConnState
import com.vaeryn.nomem.network.ConnectionManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.json.Json
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

open class SynchronizationException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)
class QueueFullException : SynchronizationException("Synchronization queue is full")

class DataSynchronizer(
    private val db: AppDatabase,
    private val connMgr: ConnectionManager,
    private val scope: CoroutineScope,
) {
    private var job: Job? = null

    private data class HttpTask(
        val req : Request,
        val handler : (suspend (resp: Response, body: String) -> Unit)?,
    )

    private var queue = Channel<HttpTask>(100)

    fun start() {
        stop()

        queue = Channel(100)

        job = scope.launch(Dispatchers.IO) {
            connMgr.state
                .distinctUntilChanged { a, b -> a.javaClass == b.javaClass }
                .collectLatest { state ->
                    if (state is ConnState.Connected) {
                        Log.i("nomem.DataSynchronizer", "Detected connected state. Processing")

                        syncProfiles()

                        processQueue()
                    }
                }
        }
    }

    fun stop() {
        queue.close()
        job?.cancel()
        job = null
    }

    fun syncProfiles() {
        enqueue(connMgr.httpRequest("/profiles").build()) { _, body ->
            val profiles = decodeJson<ProfilesEnvelope>(body).data.map {
                Profile(id = it.id, name = it.name)
            }

            db.profileDao().replaceAll(profiles)
        }
    }

    private fun enqueue(
        req : Request,
        handler : (suspend (resp: Response, body: String) -> Unit)? = null,
    ) {
        if (queue.trySend(HttpTask(req, handler)).isFailure) {
            throw QueueFullException()
        }
    }

    private fun getClient(): OkHttpClient {
        val client = connMgr.httpClient()
        if (client == null) {
            throw SynchronizationException("HTTP client is not available at this time")
        }
        return client
    }

    private suspend fun processQueue() {
        val client = getClient()

        for (item in queue) {
            val path = item.req.url.encodedPath
            val method = item.req.method
            client.newCall(item.req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw SynchronizationException("$method $path: HTTP ${resp.code}: ${resp.message}")
                }

                if (item.handler != null) {
                    try {
                        item.handler(resp, resp.body?.string() ?: "")

                        Log.i("nomem.DataSynchronizer", "HTTP task processed successfully: $method $path")
                    } catch (e : SynchronizationException) {
                        Log.e("nomem.DataSynchronizer", "HTTP task handler failed for $method $path", e)
                    }
                }
            }
        }
    }

    private inline fun <reified E> decodeJson(s: String) : E {
        if (s == "") {
            throw SynchronizationException("Empty response body")
        }

        val json = Json {
            ignoreUnknownKeys = true // permissive decoding.
        }

        try {
            return json.decodeFromString<E>(s)
        } catch (e: Exception) {
            throw SynchronizationException("Failed to decode JSON", e)
        }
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