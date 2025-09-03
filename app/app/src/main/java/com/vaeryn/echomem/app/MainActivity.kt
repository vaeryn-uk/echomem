package com.vaeryn.echomem.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.navigation
import androidx.navigation.compose.rememberNavController
import com.vaeryn.echomem.app.MainActivity.Routes.SETTINGS_HOME
import com.vaeryn.echomem.core.AppPreferences
import com.vaeryn.echomem.core.ConnState
import com.vaeryn.echomem.core.ConnectionManager
import com.vaeryn.echomem.core.Recorder
import com.vaeryn.echomem.data.AppDatabase
import com.vaeryn.echomem.data.DataSynchronizer
import com.vaeryn.echomem.feature.AudioRecording
import com.vaeryn.echomem.feature.ConnectionSummary
import com.vaeryn.echomem.feature.ProfileSelect
import com.vaeryn.echomem.feature.SyncSummary
import com.vaeryn.echomem.feature.ThoughtList
import com.vaeryn.echomem.feature.settings.ManageTags
import com.vaeryn.echomem.feature.settings.SettingsEntry
import com.vaeryn.echomem.feature.settings.StoredUploadsPage
import com.vaeryn.echomem.feature.settings.SettingsHome
import com.vaeryn.echomem.feature.settings.UnlinkDevicePage
import com.vaeryn.echomem.ui.theme.MyApplicationTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject lateinit var recorder: Recorder
    @Inject lateinit var db: AppDatabase
    @Inject lateinit var prefs: AppPreferences
    @Inject lateinit var connMgr: ConnectionManager
    @Inject lateinit var dataSync: DataSynchronizer

    private object Routes {
        const val RECORD = "record"
        const val NOTES = "notes"
        const val SETTINGS_ROOT = "settings"
        const val SETTINGS_HOME = "settings/home"
        const val SETTINGS_UPLOADS = "settings/uploads"
        const val SETTINGS_UNLINK = "settings/unlink"
        const val SETTINGS_TAG_MANAGEMENT = "settings/tag_management"
    }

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

    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    fun RecordScreen(navController: NavController) {
        Column(modifier = Modifier.padding(16.dp)) {
            ConnectionSummary()
            Spacer(Modifier.height(16.dp))
            AudioRecording()
            Spacer(Modifier.weight(1.0f))
            SyncSummary(
                onFailedClick = { navController.navigate(Routes.SETTINGS_UPLOADS) }
            )
        }
    }

    @Composable
    fun NotesScreen() {
        dataSync.syncThoughts()
        Column(modifier = Modifier.padding(16.dp)) {
            ConnectionSummary()
            Spacer(Modifier.height(6.dp))
            ThoughtList()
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
                        text = "Get started by pairing your device with a EchoMem server.",
                        style = MaterialTheme.typography.titleMedium,
                        textAlign = TextAlign.Center
                    )
                    CircularProgressIndicator(
                        modifier = Modifier.size(48.dp),
                        strokeWidth = 4.dp
                    )
                    Text(
                        text = "The app will automatically connect to a EchoMem server running on your local network. Please make sure your server is available.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }

    @Composable
    fun ProfileSetupScreen() {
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
                    ProfileSelect()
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
        val nav = rememberNavController()
        val backStack by nav.currentBackStackEntryAsState()
        val current = backStack?.destination?.route

        Scaffold(
            bottomBar = {
                NavigationBar {
                    NavigationBarItem(
                        selected = current == Routes.RECORD,
                        onClick = {
                            nav.navigate(Routes.RECORD) {
                                popUpTo(nav.graph.startDestinationId) { inclusive = false }
                                launchSingleTop = true
                            }
                        },
                        icon = { Icon(Icons.Filled.Mic, contentDescription = "Record") },
                        label = { Text("Record") }
                    )
                    NavigationBarItem(
                        selected = current == Routes.NOTES,
                        onClick = {
                            nav.navigate(Routes.NOTES) {
                                popUpTo(nav.graph.startDestinationId) { inclusive = false }
                                launchSingleTop = true
                            }
                        },
                        icon = { Icon(Icons.AutoMirrored.Filled.FormatListBulleted, contentDescription = "Notes") },
                        label = { Text("Notes") }
                    )
                    NavigationBarItem(
                        selected = current == SETTINGS_HOME,
                        onClick = {
                            nav.navigate(SETTINGS_HOME) {
                                popUpTo(nav.graph.startDestinationId) { inclusive = false }
                                launchSingleTop = true
                            }
                        },
                        icon = { Icon(Icons.Filled.Settings, contentDescription = "Settings") },
                        label = { Text("Settings") }
                    )
                }
            }
        ) { inner ->
            Box(modifier = Modifier.padding(inner)) {
                NavHost(
                    navController = nav,
                    startDestination = Routes.RECORD
                ) {
                    composable(Routes.RECORD) { RecordScreen(navController = nav) }
                    composable(Routes.NOTES) { NotesScreen() }

                    // Settings nested graph
                    navigation(
                        startDestination = SETTINGS_HOME,
                        route = Routes.SETTINGS_ROOT
                    ) {
                        composable(SETTINGS_HOME) {
                            SettingsHome(
                                onNav = { route -> nav.navigate(route) },
                                SettingsEntry(
                                    route = Routes.SETTINGS_UPLOADS,
                                    label = "Stored uploads",
                                    description = "Uploads that are still on this device.",
                                ),
                                SettingsEntry(
                                    route = Routes.SETTINGS_UNLINK,
                                    label = "Unlink device",
                                    description = "Reset all & link to another server.",
                                ),
                                SettingsEntry(
                                    route = Routes.SETTINGS_TAG_MANAGEMENT,
                                    label = "Manage tags",
                                    description = "Hide tags that are not useful."
                                ),
                            )
                        }
                        composable(Routes.SETTINGS_UPLOADS) {
                            StoredUploadsPage(onBack = { nav.navigateUp() } )
                        }
                        composable(Routes.SETTINGS_UNLINK) {
                            UnlinkDevicePage(onBack = { nav.navigateUp() })
                        }
                        composable(Routes.SETTINGS_TAG_MANAGEMENT) {
                            ManageTags(onBack = { nav.navigateUp() })
                        }
                    }
                }
            }
        }
    }

    @Composable
    fun AppRoot() {
        val state by connMgr.state.collectAsState()
        val activeProfile by prefs.profileId.collectAsStateWithLifecycle()

        when {
            !prefs.hasEverPaired() -> PairingScreen()
            activeProfile == null -> ProfileSetupScreen()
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
