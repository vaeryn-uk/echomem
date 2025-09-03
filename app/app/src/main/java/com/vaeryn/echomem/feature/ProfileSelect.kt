package com.vaeryn.echomem.feature

import android.util.Log
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.vaeryn.echomem.core.AppPreferences
import com.vaeryn.echomem.core.ConnState
import com.vaeryn.echomem.core.ConnectionManager
import com.vaeryn.echomem.core.PrefKey
import com.vaeryn.echomem.data.AppDatabase
import com.vaeryn.echomem.data.DataSynchronizer
import com.vaeryn.echomem.data.Profile
import com.vaeryn.echomem.feature.shared.CompactDropdown
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class ProfileSelectViewModel @Inject constructor(
    private val dataSync: DataSynchronizer,
    private val prefs: AppPreferences,
    db: AppDatabase,
    private val connMgr: ConnectionManager,
) : ViewModel() {
    val profiles: StateFlow<List<Profile>?> =
        db.profileDao().getAll() // Flow<List<Profile>>
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.Eagerly,
                initialValue = null,
            )

    val selectedProfile = prefs.profileId

    fun selectProfile(p: Profile) = prefs.saveStrings(mapOf(PrefKey.PROFILE_ID to p.id))

    fun createProfile(n: String) = viewModelScope.launch {
        dataSync.createProfile(n)
    }

    fun isConnected() = connMgr.currentState() == ConnState.Connected
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileSelect() {
    val vm: ProfileSelectViewModel = hiltViewModel()
    val profiles by vm.profiles.collectAsStateWithLifecycle()
    val selected by vm.selectedProfile.collectAsStateWithLifecycle()

    ProfileSelect(
        profiles = profiles,
        selected = selected,
        onSelect = { profile: Profile -> vm.selectProfile(profile) },
        onCreated = { name -> vm.createProfile(name) },
        isConnected = vm::isConnected,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileSelect(
    profiles: List<Profile>?,
    selected: String?,
    onSelect: (profile: Profile) -> Unit = {},
    onCreated: (name: String) -> Unit = {},
    isConnected: () -> Boolean,
) {
    when (profiles) {
        null -> {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(
                    modifier = Modifier
                        .size(20.dp)
                        .padding(end = 8.dp),
                    strokeWidth = 2.dp
                )
            }
        }
        else -> {
            val context = LocalContext.current
            var createDialogState by remember { mutableStateOf("hidden") }

            data class ProfileSelectItem(
                val profile: Profile? = null,
                val create: Boolean = false,
            )

            CompactDropdown.Content(
                items = listOf(CompactDropdown.ListItem<ProfileSelectItem>(
                    item = ProfileSelectItem(create = true),
                    icon = Icons.Default.Add
                )) + CompactDropdown.simpleList(profiles.map { ProfileSelectItem(profile = it) }),
                itemText = { if (it.create) "Create" else it.profile?.name ?: "" },
                initialItem = ProfileSelectItem(profile = profiles.firstOrNull { p -> p.id == selected }),
                onSelected = {
                    if (it.create) {
                        if (!isConnected()) {
                            Toast.makeText(context, "Must be connected to a server to create a profile", Toast.LENGTH_SHORT).show()
                        } else {
                            createDialogState = "shown"
                        }

                        return@Content false
                    } else {
                        onSelect(it.profile!!)
                    }

                    return@Content true
                },
                dropdownText = { it?.profile?.let { "Profile: ${it.name}" } ?: "Select a profile"}
            )

            var text by remember { mutableStateOf("") }
            val scope = rememberCoroutineScope()

            if (createDialogState != "hidden") {
                AlertDialog(
                    onDismissRequest = { createDialogState = "hidden" },
                    confirmButton = {
                        TextButton(onClick = {
                            if (!text.isBlank()) {
                                createDialogState = "pending"
                                scope.launch {
                                    try {
                                        onCreated(text)
                                        Toast.makeText(context, "New profile created", Toast.LENGTH_SHORT).show()
                                        createDialogState = "hidden"
                                    } catch (e: Exception) {
                                        Log.e("EchoMem", "Failed to create profile", e)
                                        Toast.makeText(context, "Could not create profile", Toast.LENGTH_SHORT).show()
                                        text = ""
                                    }
                                }
                            }
                        }) { Text("Create") }
                    },
                    dismissButton = {
                        TextButton(onClick = { createDialogState = "hidden" }) { Text("Cancel") }
                    },
                    title = { Text("Create new profile") },
                    text = {
                        if (createDialogState == "shown") {
                            OutlinedTextField(
                                value = text,
                                onValueChange = { text = it },
                                placeholder = { Text("Profile name") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else {
                            Row(
                                horizontalArrangement = Arrangement.Center
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(48.dp),
                                    strokeWidth = 4.dp,
                                )
                            }
                        }
                    }
                )
            }
        }
    }
}