package com.vaeryn.nomem

import android.Manifest
import android.media.MediaRecorder
import android.os.Bundle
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
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.vaeryn.nomem.ui.theme.MyApplicationTheme
import androidx.room.Room
import com.vaeryn.nomem.data.AppDatabase
import com.vaeryn.nomem.data.Note
import com.vaeryn.nomem.data.Profile
import com.vaeryn.nomem.network.ConnState
import com.vaeryn.nomem.network.ConnectionManager
import com.vaeryn.nomem.data.DataSynchronizer
import java.text.DateFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.Date
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody

class MainActivity : ComponentActivity() {

    private var recorder: MediaRecorder? = null
    private var currentFile: File? = null
    private var currentNoteId: String? = null
    private var startTime: Long = 0L
    private lateinit var connMgr: ConnectionManager
    private lateinit var dataSync: DataSynchronizer
    private lateinit var prefs: AppPreferences
    private val db by lazy {
        Room.databaseBuilder(
            applicationContext,
            AppDatabase::class.java,
            "nomem.db"
        ).build()
    }
    private val noteDao by lazy { db.noteDao() }
    private val thoughtDao by lazy { db.thoughtDao() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        prefs = AppPreferences(getSharedPreferences("conn", MODE_PRIVATE))
        connMgr = ConnectionManager(applicationContext, prefs)
        connMgr.start()

        dataSync = DataSynchronizer(db, connMgr, lifecycleScope)
        dataSync.start()

        setContent {
            MyApplicationTheme {
                AppRoot()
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

    private fun stopRecording() {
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
            val profileId = prefs.getString(PrefKey.PROFILE_ID)
            if (profileId == null) {
                Log.w("Nomem", "Cannot save recording as no profile is active?")
                return@launch
            }

            noteDao.insert(
                Note(
                    id = noteId,
                    filePath = file.absolutePath,
                    createdAt = createdAt,
                    profileId = profileId,
                    duration = duration,
                )
            )

            Log.i("Nomem", "Note recording $noteId stored")
        }
    }

    override fun onDestroy() {
        connMgr.close()
        super.onDestroy()
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    fun RecordScreen() {
        val context = LocalContext.current
        val notes by noteDao.getAll().collectAsState(initial = emptyList())
        val dateFormat = remember { DateFormat.getDateTimeInstance() }
        val state by connMgr.state.collectAsState()
        val connected = state is ConnState.Connected
        val profilesFlow = remember { db.profileDao().getAll() }

        val serverName = prefs.getString(PrefKey.BOUND_SERVER_NAME)
        val connStr = if (serverName != null && connected) {
            "Connected: $serverName"
        } else if (connMgr.hasNetwork()) {
            "Searching for server..."
        } else {
            "Offline (no network)"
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    connStr,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Box(
                    Modifier
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(if (connected) Color.Green else Color.Red)
                )
            }
            Spacer(Modifier.height(8.dp))
            ProfileSelect(
                profilesFlow = profilesFlow,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = {},
                enabled = prefs.hasString(PrefKey.PROFILE_ID),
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
                                stopRecording()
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

    @Composable
    fun NotesScreen() {
        val thoughts by thoughtDao.getAll().collectAsState(initial = emptyList())
        val dateFormat = remember { DateFormat.getDateTimeInstance() }
        val state by connMgr.state.collectAsState()
        val connected = state is ConnState.Connected
        val profilesFlow = remember { db.profileDao().getAll() }

        val serverName = prefs.getString(PrefKey.BOUND_SERVER_NAME)
        val connStr = if (serverName != null && connected) {
            "Connected: $serverName"
        } else if (connMgr.hasNetwork()) {
            "Searching for server..."
        } else {
            "Offline (no network)"
        }

        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    connStr,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Box(
                    Modifier
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(if (connected) Color.Green else Color.Red)
                )
            }
            Spacer(Modifier.height(8.dp))
            ProfileSelect(
                profilesFlow = profilesFlow,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(16.dp))
            LazyColumn {
                items(thoughts, key = { it.id }) { t ->
                    val date = Date(t.createdAt)
                    Text("${dateFormat.format(date)} - ${t.text}")
                }
            }
        }
    }

    @Composable
    fun SettingsScreen() {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("Settings coming soon")
        }
    }

    @Composable
    fun PairingScreen(state: ConnState) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(
                    text = "To get started, pair your device to a nomem server.",
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center
                )
                CircularProgressIndicator(
                    modifier = Modifier.size(48.dp),
                    strokeWidth = 4.dp
                )
                Text(
                    text = "Ensure the server is running in your local network and wait for an approval dialog.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
        }
    }

    @Composable
    fun MainTabs() {
        var selected by remember { mutableStateOf(0) }
        Scaffold(
            bottomBar = {
                NavigationBar {
                    NavigationBarItem(
                        selected = selected == 0,
                        onClick = { selected = 0 },
                        icon = { Text("R") },
                        label = { Text("Record") }
                    )
                    NavigationBarItem(
                        selected = selected == 1,
                        onClick = { selected = 1 },
                        icon = { Text("N") },
                        label = { Text("Notes") }
                    )
                    NavigationBarItem(
                        selected = selected == 2,
                        onClick = { selected = 2 },
                        icon = { Text("S") },
                        label = { Text("Settings") }
                    )
                }
            }
        ) { inner ->
            Box(modifier = Modifier.padding(inner)) {
                when (selected) {
                    0 -> RecordScreen()
                    1 -> NotesScreen()
                    2 -> SettingsScreen()
                }
            }
        }
    }

    @Composable
    fun AppRoot() {
        val state by connMgr.state.collectAsState()

        if (prefs.hasEverPaired()) {
            MainTabs()
        } else {
            PairingScreen(state)
        }

        if (state is ConnState.AwaitingApproval) {
            val approvalState = state as ConnState.AwaitingApproval
            val text = if (approvalState.isFirst) {
                "Pair with \"${approvalState.discovery.cert.serverName}\"?\n" +
                "Ensure the server presents a matching code.\n\n" +
                "Verification code:\n" + approvalState.userCode
            } else {
                "${approvalState.discovery.cert.serverName} has a new certificate.\n" +
                "Ensure the server presents a matching code.\n\n" +
                "Verification code:\n" + approvalState.userCode
            }

            AlertDialog(
                onDismissRequest = {},
                text = { Text(text) },
                confirmButton = {
                    TextButton(onClick = { connMgr.approvePairing() }) { Text("Approve") }
                },
                dismissButton = {
                    TextButton(onClick = { connMgr.rejectPairing() }) { Text("Reject") }
                }
            )
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    fun ProfileSelect(
        profilesFlow: kotlinx.coroutines.flow.Flow<List<Profile>>,
        modifier: Modifier = Modifier,
        label: String = "Profile"
    ) {
        val profiles by profilesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
        var expanded by rememberSaveable { mutableStateOf(false) }
        var selected by remember {
            mutableStateOf(profiles.firstOrNull { p -> p.id == prefs.getString(PrefKey.PROFILE_ID)})
        }

        ExposedDropdownMenuBox(
            expanded = expanded,
            onExpandedChange = { expanded = !expanded }, // click toggles open/close
            modifier = modifier.fillMaxWidth()
        ) {
            TextField(
                readOnly = true,
                value = selected?.name ?: "Select profile",
                onValueChange = {},
                label = { Text(label) },
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
                modifier = Modifier
                    .menuAnchor()
                    .fillMaxWidth(),
                singleLine = true
            )

            ExposedDropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false } // tap outside → close
            ) {
                profiles.forEach { p ->
                    DropdownMenuItem(
                        text = { Text(p.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        onClick = {
                            selected = profiles.firstOrNull { profile -> profile.id == p.id}
                            prefs.saveStrings(mapOf(Pair(PrefKey.PROFILE_ID, p.id)))
                            expanded = false // select → close
                        }
                    )
                }
            }
        }
    }
}
