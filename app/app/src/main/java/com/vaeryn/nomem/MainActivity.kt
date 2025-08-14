package com.vaeryn.nomem

import android.Manifest
import android.media.MediaRecorder
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Bundle
import android.content.Context
import android.util.Log
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.vaeryn.nomem.ui.theme.MyApplicationTheme
import androidx.room.Room
import com.vaeryn.nomem.data.AppDatabase
import com.vaeryn.nomem.data.Note
import java.text.DateFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.Date

class MainActivity : ComponentActivity() {

    private var recorder: MediaRecorder? = null
    private var currentFile: File? = null
    private var currentNoteId: String? = null
    private var startTime: Long = 0L
    private lateinit var nsdManager: NsdManager
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var serverUrl by mutableStateOf<String?>(null)
    private val db by lazy { Room.databaseBuilder(applicationContext, AppDatabase::class.java, "notes.db").build() }
    private val noteDao by lazy { db.noteDao() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        nsdManager = getSystemService(Context.NSD_SERVICE) as NsdManager
        discoverServer()
        setContent {
            MyApplicationTheme {
                MainScreen()
            }
        }
    }

    private fun startRecording() {
        currentNoteId = UUID.randomUUID().toString()
        currentFile = File(filesDir, "$currentNoteId.m4a")

        Log.i("Nomem", "Starting recording of note $currentNoteId, file: $currentNoteId.m4a")

        startTime = System.currentTimeMillis()
        recorder = MediaRecorder().apply {
            setAudioSource(MediaRecorder.AudioSource.MIC)
            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            setOutputFile(currentFile!!.absolutePath)
            prepare()
            start()
        }
    }

    private fun stopRecording(serverUrl: String?, profileId: String) {
        recorder?.run {
            try {
                stop()
            } catch (e: Exception) {
                Log.e("MainActivity", "stop failed", e)
            }
            release()
        }
        recorder = null
        val file = currentFile ?: return
        val noteId = currentNoteId ?: return
        val createdAt = System.currentTimeMillis()
        val duration = (createdAt - startTime) / 1000f
        lifecycleScope.launch {
            if (profileId.isNotBlank() && !serverUrl.isNullOrBlank()) {
                uploadNote(serverUrl, profileId, noteId, file)
            }
            noteDao.insert(
                Note(
                    id = noteId,
                    filePath = file.absolutePath,
                    createdAt = createdAt,
                    profileId = profileId,
                    duration = duration
                )
            )

            Log.i("Nomem", "note recording $noteId stored")
        }
    }

    private fun discoverServer() {
        val serviceType = "_http._tcp."
        discoveryListener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {}

            override fun onServiceFound(service: NsdServiceInfo) {
                if (service.serviceName == "nomem") {
                    nsdManager.resolveService(service, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}

                        override fun onServiceResolved(resolved: NsdServiceInfo) {
                            val host = resolved.host.hostAddress
                            val port = resolved.port
                            serverUrl = "http://$host:$port"
                            Log.i("mdns", "discovery listener found $serverUrl from $resolved")
                        }
                    })
                }
            }



            override fun onServiceLost(service: NsdServiceInfo) {
                if (service.serviceName == "nomem") {
                    // Don't actually lose the URL; we'll just fail to connect to it
                    // if it's gone. This accounts for slow mdns updates at the OS level.
                    //serverUrl = null
                }
            }

            override fun onDiscoveryStopped(serviceType: String) {}

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                nsdManager.stopServiceDiscovery(this)
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                nsdManager.stopServiceDiscovery(this)
            }
        }
        Log.i("mdns", "about to start discoverServices()")
        nsdManager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, discoveryListener)
    }

    override fun onDestroy() {
        discoveryListener?.let { nsdManager.stopServiceDiscovery(it) }
        super.onDestroy()
    }

    private suspend fun uploadNote(
        baseUrl: String,
        profileId: String,
        noteId: String,
        file: File
    ) = withContext(Dispatchers.IO) {
        try {
            val endpoint = "${baseUrl.trimEnd('/')}/profiles/$profileId/notes/$noteId"
            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "audio/mp4")
            }
            file.inputStream().use { input ->
                conn.outputStream.use { output ->
                    input.copyTo(output)
                }
            }
            conn.responseCode
            conn.disconnect()
        } catch (e: Exception) {
            Log.e("MainActivity", "upload failed", e)
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    fun MainScreen() {
        val context = LocalContext.current
        val serverUrl = this@MainActivity.serverUrl
        var profileId by remember { mutableStateOf("") }
        var connected by remember { mutableStateOf(false) }
        val notes by noteDao.getAll().collectAsState(initial = emptyList())
        val dateFormat = remember { DateFormat.getDateTimeInstance() }

        LaunchedEffect(serverUrl) {
            connected = false
            if (serverUrl != null) {
                while (true) {
                    connected = checkServerStatus(serverUrl)
                    delay(5000)
                }
            }
        }

        val permission = Manifest.permission.RECORD_AUDIO
        var hasPermission by remember {
            mutableStateOf(
                ContextCompat.checkSelfPermission(context, permission) ==
                    android.content.pm.PackageManager.PERMISSION_GRANTED
            )
        }
        val permissionLauncher =
            rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
                hasPermission = it
            }

        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(serverUrl ?: "Searching for server...")
                Spacer(Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(if (connected) Color.Green else Color.Red)
                )
            }
            Spacer(Modifier.height(8.dp))
            TextField(
                value = profileId,
                onValueChange = { profileId = it },
                label = { Text("Profile ID") },
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = {},
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInteropFilter { event ->
                        when (event.action) {
                            MotionEvent.ACTION_DOWN -> {
                                if (!hasPermission) {
                                    permissionLauncher.launch(permission)
                                } else {
                                    startRecording()
                                }
                                true
                            }

                            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                                stopRecording(serverUrl, profileId)
                                true
                            }

                            else -> false
                        }
                    }
            ) {
                Text("Hold to Record")
            }
            Spacer(Modifier.height(16.dp))
            LazyColumn {
                items(notes) { note ->
                    val date = Date(note.createdAt)
                    Text("${dateFormat.format(date)} - ${"%.1f".format(note.duration)}s")
                }
            }
        }
    }

    private suspend fun checkServerStatus(baseUrl: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val url = "${baseUrl.trimEnd('/')}/status"
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 1000
            conn.readTimeout = 1000
            val code = conn.responseCode
            conn.disconnect()
            code == 200
        } catch (e: Exception) {
            Log.e("Ping", "Error checking server", e)
            false
        }
    }
}

