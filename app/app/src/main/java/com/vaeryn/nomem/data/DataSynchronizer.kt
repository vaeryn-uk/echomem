package com.vaeryn.nomem.data

import android.util.Log
import com.vaeryn.nomem.AppPreferences
import com.vaeryn.nomem.network.ConnState
import com.vaeryn.nomem.network.ConnectionManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.json.Json
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.serialization.Serializable
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.Response
import java.io.File
import kotlin.time.TimeSource

open class SynchronizationException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)
class QueueFullException : SynchronizationException("Synchronization queue is full")

class DataSynchronizer(
    private val db: AppDatabase,
    private val connMgr: ConnectionManager,
    private val scope: CoroutineScope,
    private val prefs: AppPreferences,
) {
    private var job: Job? = null

    private data class HttpTask(
        val req : Request,
        val handler : (suspend (resp: Response, body: String) -> Unit)? = null,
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
        req: Request,
        handler: (suspend (resp: Response, body: String) -> Unit)? = null,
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

    private suspend fun processQueue() = coroutineScope {
        val client = getClient()

        // Automatically be notified when we have new notes to sync.
        val onNewNote = db.noteDao().pendingCount()
            .map { it > 0 }
            .distinctUntilChanged()
            .filter { it }               // only true -> “work available”
            .produceIn(this)             // Flow -> ReceiveChannel tied to this scope

        while (job?.isActive ?: false) {
            select {
                queue.onReceive { item ->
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

                onNewNote.onReceive {
                    val toSync = db.noteDao().claimNextForSync() ?: return@onReceive

                    val start = TimeSource.Monotonic.markNow()
                    Log.i("nomem.DataSynchronizer", "Acquired note ${toSync.id} for sync. Starting...")

                    try {
                        val file = File(toSync.filePath)
                        if (!file.exists()) {
                            throw IllegalStateException("File not found: ${toSync.filePath}")
                        }

                        val body: RequestBody = file.asRequestBody("audio/mp3".toMediaTypeOrNull())
                        val path = "/profiles/${toSync.profileId}/notes/${toSync.id}"

                        val req = connMgr.httpRequest(path).post(body).build()

                        client.newCall(req).execute().use { resp ->
                            if (!resp.isSuccessful) {
                                throw SynchronizationException("POST $path: HTTP ${resp.code}: ${resp.message}")
                            }

                            db.noteDao().markSyncStatus(toSync.id, SyncStatus.UPLOADED)
                            Log.i(
                                "nomem.DataSynchronizer",
                                "Successfully synced note ${toSync.id} in ${start.elapsedNow().inWholeMilliseconds}ms"
                            )
                        }
                    } catch (e: Exception) {
                        Log.e("nomem.DataSynchronizer", "Error syncing note ${toSync.id}", e)
                        // Return.
                        db.noteDao().markSyncStatus(toSync.id, SyncStatus.FAILED)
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