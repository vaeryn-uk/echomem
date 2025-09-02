package com.vaeryn.echomem.data

import android.util.Log
import com.vaeryn.echomem.core.AppPreferences
import com.vaeryn.echomem.core.util.Json.decodeJson
import com.vaeryn.echomem.core.PrefKey
import com.vaeryn.echomem.core.ConnState
import com.vaeryn.echomem.core.ConnectionManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.supervisorScope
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
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.util.Date
import javax.inject.Inject
import kotlin.time.ExperimentalTime
import kotlin.time.TimeSource

open class SynchronizationException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)
class QueueFullException : SynchronizationException("Synchronization queue is full")

class DataSynchronizer @Inject constructor(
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
                        Log.i("EchoMem.DataSynchronizer", "Detected connected state. Processing")

                        syncProfiles()

                        queueSyncThoughts()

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
            val existing = db.profileDao().list()
            val profiles = decodeJson<ProfilesEnvelope>(body).data.map { dto ->
                val last = existing.find { it.id == dto.id }?.lastThoughtSync
                Profile(id = dto.id, name = dto.name, lastThoughtSync = last)
            }

            db.profileDao().replaceAll(profiles)
        }
    }

    fun syncThoughts() = scope.launch(Dispatchers.IO) { queueSyncThoughts() }

    private suspend fun queueSyncThoughts() {
        val profile = prefs.profileId.value?.let { db.profileDao().find(it) } ?: return
        val params = mutableListOf<String>()

        profile.lastThoughtSync?.let {
            val encoded = URLEncoder.encode(Converters().fromDate(it), "UTF-8")
            params.add("updatedAfter=$encoded")
            params.add("includeDeleted=true")
        }

        val path = buildString {
            append("/profiles/${profile.id}/thoughts")
            if (params.isNotEmpty()) append("?" + params.joinToString("&"))
        }

        // We may not have a base URL yet to make requests; just bail for now.
        val req = connMgr.tryHttpRequest(path)?.build() ?: return

        enqueue(req) { _, body ->
            val decoded = decodeJson<ThoughtsEnvelope>(body)
            var latest = profile.lastThoughtSync

            Log.i("EchoMem.DataSynchronizer", "Found ${decoded.data.size} new thoughts for profile ${profile.id}.")

            for (dto in decoded.data) {
                if (dto.deleted_at != null) {
                    db.thoughtDao().purge(dto.id)
                    val lu = Converters().toDate(dto.last_updated)
                    if (latest == null || lu.after(latest)) {
                        latest = lu
                    }
                } else {
                    val dao = dto.toDao()
                    db.thoughtDao().insert(dao)
                    val lu = dao.lastUpdated
                    if (latest == null || lu.after(latest)) {
                        latest = lu
                    }
                }
            }

            // TODO: Should use server-offered time?
            db.profileDao().updateLastThoughtSync(profile.id)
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

                Log.i("EchoMem.DataSynchronizer", "Successfully created new profile $name ($id)")
            } else {
                val exc = RuntimeException("Failed to create profile: HTTP ${resp.code} ${resp.message}")
                Log.e("EchoMem.DataSynchronizer", "Unsuccessful result from profile creation", exc)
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
    private suspend fun processQueue() = supervisorScope {
        val client = getClient()

        // Automatically be notified when we have new notes to sync.
        val onNewNote = db.noteDao().pendingCount()
            .map { it > 0 }
            .distinctUntilChanged()
            .filter { it }               // only true -> “work available”
            .produceIn(this)             // Flow -> ReceiveChannel tied to this scope

        val onDeletedThought = db.thoughtDao().pendingDeletion()
            .distinctUntilChanged()
            .filter { it > 0 }
            .produceIn(this)

        val onProfileChanged = prefs.profileId.produceIn(this)

        fun runSafely(fn: suspend () -> Unit) {
            launch {
                try { fn() }
                catch (t: Throwable) { Log.e("EchoMem.DataSynchronizer", "Sync task failed", t)}
            }
        }

        while (job?.isActive ?: false) {
            select {
                queue.onReceive { item -> runSafely { processHttpTask(client, item) }}

                onNewNote.onReceive { runSafely { uploadNextNote(client) } }

                onDeletedThought.onReceive { runSafely { processThoughtDeletions() }}

                onProfileChanged.onReceive { runSafely { queueSyncThoughts() }}

                // Periodically check for note uploads that have been completed
                // and see if there is data to fetch from them yet. Locking/run-once
                // isn't as important here as this is a cheap operation as we're
                // just pushing the request on to our main queue.
                // TODO: Configure this timeout?
                onTimeout(5_000) { runSafely { fetchProcessedNotes() } }
            }
        }
    }

    private suspend fun fetchProcessedNotes() {
        for (note in db.noteDao().getAllByStatus(SyncStatus.UPLOADED)) {
            val req = connMgr
                .httpRequest("/profiles/${note.profileId}/notes/${note.id}/thoughts")
                .build()

            enqueue(req) { resp, body ->
                val decoded = decodeJson<NotesThoughtsEnvelope>(body)

                Log.d("EchoMem.DataSynchronizer", "Checked note ${note.id} for thought readiness. Status: ${decoded.status}")

                if (decoded.status == "complete") {
                    // Stops us periodically polling this any longer.
                    db.noteDao().markSyncStatus(note.id, SyncStatus.COMPLETED)

                    var latest: Date? = null
                    for (thought in decoded.data) {
                        val dao = thought.toDao()
                        db.thoughtDao().insert(dao)
                        if (latest == null || dao.lastUpdated.after(latest)) {
                            latest = dao.lastUpdated
                        }
                    }
                    latest?.let { db.profileDao().updateLastThoughtSync(note.profileId, it) }
                    Log.i(
                        "EchoMem.DataSynchronizer",
                        "Note ${note.id} has been processed by the server. Saved ${decoded.data.size} thoughts."
                    )
                } else if (decoded.status == "failed") {
                    db.noteDao().markSyncStatus(note.id, SyncStatus.FAILED)
                    Log.w(
                        "EchoMem.DataSynchronizer",
                        "Note ${note.id} failed to process on the server."
                    )
                }
            }
        }
    }

    private suspend fun uploadNextNote(client: OkHttpClient) {
        val toSync = db.noteDao().claimNextForUpload() ?: return

        val start = TimeSource.Monotonic.markNow()
        Log.i("EchoMem.DataSynchronizer", "Acquired note ${toSync.id} for sync. Starting...")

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
                    "EchoMem.DataSynchronizer",
                    "Successfully synced note ${toSync.id} in ${start.elapsedNow().inWholeMilliseconds}ms"
                )
            }
        } catch (e: Exception) {
            Log.e("EchoMem.DataSynchronizer", "Error syncing note ${toSync.id}", e)
            // Return.
            db.noteDao().markSyncStatus(toSync.id, SyncStatus.FAILED)
        }
    }

    private suspend fun processHttpTask(client: OkHttpClient, task: HttpTask) {
        val path = task.req.url.encodedPath
        val method = task.req.method
        client.newCall(task.req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw SynchronizationException("$method $path: HTTP ${resp.code}: ${resp.message}")
            }

            if (task.handler != null) {
                try {
                    task.handler(resp, resp.body?.string() ?: "")

                    Log.i("EchoMem.DataSynchronizer", "HTTP task processed successfully: $method $path")
                } catch (e : SynchronizationException) {
                    Log.e("EchoMem.DataSynchronizer", "HTTP task handler failed for $method $path", e)
                }
            }
        }
    }

    private suspend fun processThoughtDeletions() {
        // TODO: Ideally we'd batch these deletions in one request, but
        //       then we'd have to pick out which thought was actually deleted
        //       which the server doesn't support for now.
        for (thought in db.thoughtDao().getAllDeleted()) {
            val body = JSONObject().apply {
                put("ids", JSONArray(listOf(thought.id)))
            }.toString()

            val req = connMgr
                .httpRequest("/profiles/${thought.profileId}/thoughts")
                .delete(RequestBody.create("application/json".toMediaType(), body))
                .build()

            enqueue(req) { resp, _ ->
                // We only get here if the request succeeded.
                db.thoughtDao().purge(thought.id)
            }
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
        val note_id: String? = null, // Optional for deleted notes.
        val profile_id: String,
        val thought: String? = null,
        val title: String? = null,
        val created_at: String,
        val is_todo: Boolean,
        val due_date: String? = null,
        val completed_at: String? = null,
        val tags: List<String> = emptyList(),
        val last_updated: String,
        val deleted_at: String? = null,
    ) {
        @OptIn(ExperimentalTime::class)
        fun toDao(): Thought {
            return Thought(
                id = id,
                noteId = note_id ?: "",
                profileId = profile_id,
                thought = thought ?: "",
                createdAt = Converters().toDate(created_at),
                title = title,
                isTodo = is_todo,
                dueDate = due_date?.let { Converters().toLocalDate(it) },
                completedAt = completed_at?.let { Converters().toDate(it) },
                tags = tags.joinToString("") { "|$it|" },
                lastUpdated = Converters().toDate(last_updated),
                deletedAt = deleted_at?.let { Converters().toDate(it) },
            )
        }
    }

    @Serializable
    private data class NotesThoughtsEnvelope(
        val status: String = "empty",
        val data: List<ThoughtDto> = emptyList()
    )

    @Serializable
    private data class ThoughtsEnvelope(
        val data: List<ThoughtDto> = emptyList()
    )
}