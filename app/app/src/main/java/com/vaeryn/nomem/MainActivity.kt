package com.vaeryn.nomem

import android.Manifest
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import com.vaeryn.nomem.data.Profile
import com.vaeryn.nomem.network.ConnState
import com.vaeryn.nomem.network.ConnectionManager
import com.vaeryn.nomem.data.DataSynchronizer
import java.text.DateFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.Date
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import kotlinx.coroutines.flow.flowOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.input.TextFieldValue
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
@RequiresApi(Build.VERSION_CODES.S)
class MainActivity : ComponentActivity() {
    private lateinit var recorder: Recorder
    @Inject lateinit var db: AppDatabase
    @Inject lateinit var prefs: AppPreferences
    @Inject lateinit var connMgr: ConnectionManager
    @Inject lateinit var dataSync: DataSynchronizer
    private val noteDao by lazy { db.noteDao() }
    private val thoughtDao by lazy { db.thoughtDao() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        connMgr.start()
        dataSync.start()

        recorder = Recorder(filesDir, prefs, applicationContext)

        setContent {
            MyApplicationTheme {
                AppRoot()
            }
        }
    }

    override fun onDestroy() {
        connMgr.close()
        super.onDestroy()
    }

    @RequiresApi(Build.VERSION_CODES.S)
    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    fun RecordScreen() {
        val context = LocalContext.current
        var profileId by remember { mutableStateOf(prefs.getString(PrefKey.PROFILE_ID)) }
        val notesFlow = remember(profileId) {
            profileId?.let { noteDao.getAllByProfile(it) } ?: flowOf(emptyList())
        }
        val notes by notesFlow.collectAsState(initial = emptyList())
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

        var recording: Recorder.Recording? = null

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
            ProfileSelect()
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = {
                    if (recording == null) {
                        if (!hasPermission) {
                            permissionLauncher.launch(permission)
                        } else {
                            recording = recorder.start()
                        }
                    } else {
                        recording.stop().let { note ->
                            lifecycleScope.launch (Dispatchers.IO) {
                                db.noteDao().insert(note)
                                Log.i("Nomem", "Note recording ${note.id} stored")
                            }
                        }
                    }
                },
                enabled = prefs.hasString(PrefKey.PROFILE_ID),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (recording == null) "Press to record" else "Stop recording")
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
        var profileId by remember { mutableStateOf(prefs.getString(PrefKey.PROFILE_ID)) }
        val thoughtsFlow = remember(profileId) {
            profileId?.let { thoughtDao.getAllByProfile(it) } ?: flowOf(emptyList())
        }
        val thoughts by thoughtsFlow.collectAsState(initial = emptyList())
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
                onProfileSelected = { profileId = prefs.getString(PrefKey.PROFILE_ID) }
            )
            Spacer(Modifier.height(16.dp))
            LazyColumn {
                items(thoughts, key = { it.id }) { t ->
                    Text(t.thought)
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
    fun PairingScreen() {
        Scaffold { inner ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(inner),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Text(
                        text = "Get started by pairing your device with a Nomem server.",
                        style = MaterialTheme.typography.titleMedium,
                        textAlign = TextAlign.Center
                    )
                    CircularProgressIndicator(
                        modifier = Modifier.size(48.dp),
                        strokeWidth = 4.dp
                    )
                    Text(
                        text = "The app will automatically connect to a Nomem server running on your local network. Please make sure your server is available.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }

    @Composable
    fun ProfileSetupScreen(
        profilesFlow: kotlinx.coroutines.flow.Flow<List<Profile>>,
        onSelected: (String) -> Unit
    ) {
        Scaffold { inner ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(inner),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = "Select a profile to continue.",
                        style = MaterialTheme.typography.titleMedium,
                        textAlign = TextAlign.Center
                    )
                    ProfileSelect(
                        onProfileSelected = { onSelected(prefs.requireString(PrefKey.PROFILE_ID)) },
                        label = "Profile"
                    )
                    Text(
                        text = "All your notes will be stored under the active profile.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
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
        var activeProfile by remember { mutableStateOf(prefs.getString(PrefKey.PROFILE_ID)) }
        val profilesFlow = remember { db.profileDao().getAll() }

        when {
            !prefs.hasEverPaired() -> PairingScreen()
            activeProfile == null -> ProfileSetupScreen(profilesFlow) {
                activeProfile = it
            }
            else -> MainTabs()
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
}
