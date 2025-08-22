package com.vaeryn.nomem.data

import android.util.Log
import com.vaeryn.nomem.AppPreferences
import com.vaeryn.nomem.PrefKey
import com.vaeryn.nomem.network.ConnState
import com.vaeryn.nomem.network.ConnectionManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.json.Json
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.selects.onTimeout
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
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.File
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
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

    suspend fun createProfile(name: String) = withContext(Dispatchers.IO) {
        val body = "{\"name\":\"$name\"}".toRequestBody("application/json".toMediaType())
        val req = connMgr.httpRequest("/profiles").post(body).build()
        val client = connMgr.httpClient() ?: throw RuntimeException("Cannot create profile as not connected/no client")

        client.newCall(req).execute().use { resp ->
            if (resp.isSuccessful) {
                // Save the result immediately so we can use the profile.
                val json = JSONObject(resp.body?.string() ?: "")
                val id = json.getString("id")
                val pname = json.getString("name")

                db.profileDao().insert(Profile(id, pname))
                prefs.saveStrings(mapOf(PrefKey.PROFILE_ID to id))

                syncProfiles()

                Log.i("Nomem.DataSynchronizer", "Successfully created new profile $name ($id)")
            } else {
                val exc = RuntimeException("Failed to create profile: HTTP ${resp.code} ${resp.message}")
                Log.e("Nomem.DataSynchronizer", "Unsuccessful result from profile creation", exc)
                throw exc
            }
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

    @OptIn(ExperimentalCoroutinesApi::class)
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
                    val toSync = db.noteDao().claimNextForUpload() ?: return@onReceive

                    val start = TimeSource.Monotonic.markNow()
                    Log.i("nomem.DataSynchronizer", "Acquired note ${toSync.id} for sync. Starting...")

                    try {
                        val file = File(toSync.filePath)
                        if (!file.exists()) {
                            throw IllegalStateException("File not found: ${toSync.filePath}")
                        }

                        val body: RequestBody = file.asRequestBody("audio/mp4".toMediaTypeOrNull())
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

                // Periodically check for note uploads that have been completed
                // and see if there is data to fetch from them yet. Locking/run-once
                // isn't as important here as this is a cheap operation as we're
                // just pushing the request on to our main queue.
                // TODO: Configure this timeout?
                onTimeout(5_000) {
                    for (note in db.noteDao().getAllByStatus(SyncStatus.UPLOADED)) {
                        val req = connMgr
                            .httpRequest("/profiles/${note.profileId}/notes/${note.id}/thoughts")
                            .build()

                        enqueue(req) { resp, body ->
                            val decoded = decodeJson<NotesThoughtsEnvelope>(body)

                            Log.d("nomem.DataSynchronizer", "Checked note ${note.id} for thought readiness. Status: ${decoded.status}")

                            if (decoded.status == "complete") {
                                // Stops us periodically polling this any longer.
                                db.noteDao().markSyncStatus(note.id, SyncStatus.COMPLETED)

                                for (thought in decoded.data) {
                                    db.thoughtDao().insert(thought.toDao())
                                }
                                Log.i("nomem.DataSynchronizer", "Note ${note.id} has been processed by the server. Saved ${decoded.data.size} thoughts.")
                            }
                        }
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

    @Serializable
    private data class ThoughtDto(
        val id: String,
        val note_id: String,
        val profile_id: String,
        val thought: String,
        val is_todo: Boolean,
        val due_date: String? = null,
        val completed_at: String? = null,
        val tags: List<String> = emptyList()
    ) {
        @OptIn(ExperimentalTime::class)
        fun toDao() : Thought {
            return Thought(
                id,
                note_id,
                profile_id,
                thought,
                is_todo,
                due_date?.let { Instant.parse(it).toEpochMilliseconds() },
                completed_at?.let { Instant.parse(it).toEpochMilliseconds() },
                tags.joinToString(","),
            )
        }
    }

    @Serializable
    private data class NotesThoughtsEnvelope(
        val status: String = "empty",
        val data: List<ThoughtDto> = emptyList()
    )
}