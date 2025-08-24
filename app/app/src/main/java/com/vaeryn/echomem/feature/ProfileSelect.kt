package com.vaeryn.echomem.feature

import android.util.Log
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.vaeryn.echomem.core.AppPreferences
import com.vaeryn.echomem.core.PrefKey
import com.vaeryn.echomem.data.AppDatabase
import com.vaeryn.echomem.data.DataSynchronizer
import com.vaeryn.echomem.data.Profile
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
) : ViewModel() {
    val profiles: StateFlow<List<Profile>> =
        db.profileDao().getAll() // Flow<List<Profile>>
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = emptyList()
            )

    val selectedProfile = prefs.profileId

    fun selectProfile(p: Profile) = prefs.saveStrings(mapOf(PrefKey.PROFILE_ID to p.id))

    fun createProfile(n: String) = viewModelScope.launch {
        dataSync.createProfile(n)
    }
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
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileSelect(
    profiles: List<Profile>,
    selected: String?,
    onSelect: (profile: Profile) -> Unit = {},
    onCreated: (name: String) -> Unit = {},
) {
    val context = LocalContext.current

    var expanded by rememberSaveable { mutableStateOf(false) }
    var selected = profiles.firstOrNull { p -> p.id == selected }
    var createDialogState by remember { mutableStateOf("hidden") }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp), // spacing between
        modifier = Modifier.fillMaxWidth()
    ) {
        ExposedDropdownMenuBox(
            expanded = expanded,
            onExpandedChange = { expanded = !expanded }, // click toggles open/close
            modifier = Modifier.weight(1f) // take remaining width
        ) {
            TextField(
                readOnly = true,
                value = if (selected != null) "Profile: ${selected?.name}" else "Select profile",
                textStyle = MaterialTheme.typography.titleMedium.copy(fontSize = 20.sp),
                onValueChange = {},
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
                DropdownMenuItem(
                    text = { Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp), // spacing between
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "Add")
                        Text("Create new")
                    } },
                    onClick = {createDialogState = "shown" }
                )

                profiles.forEach { p ->
                    DropdownMenuItem(
                        text = { Text(p.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        onClick = {
                            selected = profiles.firstOrNull { profile -> profile.id == p.id }
                            onSelect(p)
                            expanded = false // select → close
                        }
                    )
                }
            }
        }
    }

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
                                expanded = false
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