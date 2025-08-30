@file:OptIn(ExperimentalCoroutinesApi::class)

package com.vaeryn.echomem.feature.settings

import android.media.MediaPlayer
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.vaeryn.echomem.core.util.Date
import com.vaeryn.echomem.data.AppDatabase
import com.vaeryn.echomem.data.Note
import com.vaeryn.echomem.data.SyncStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale
import javax.inject.Inject
import kotlin.math.roundToInt
import kotlin.time.DurationUnit
import kotlin.time.toDuration

@HiltViewModel
class StoredUploadsViewModel @Inject constructor(
    db: AppDatabase,
) : ViewModel() {

    private val noteDao = db.noteDao()

    // the selected status
    val selectedStatus = MutableStateFlow(SyncStatus.FAILED)

    // notes matching the selected status
    val notes: StateFlow<List<Note>> = selectedStatus
        .flatMapLatest { status -> noteDao.getAllByStatusFlow(status) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList()
        )

    private var player: MediaPlayer? = null

    fun play(note: Note) {
        player?.release()
        player = MediaPlayer().apply {
            setDataSource(note.filePath)
            prepare()
            start()
        }
    }

    fun delete(note: Note) = viewModelScope.launch {
        player?.takeIf { it.isPlaying }?.stop()
        player?.release()
        player = null
        File(note.filePath).delete()
        noteDao.delete(note.id)
    }

    override fun onCleared() {
        player?.release()
        super.onCleared()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StoredUploadsPage(
    vm: StoredUploadsViewModel = hiltViewModel(),
    onBack: () -> Unit,
) {
    val status by vm.selectedStatus.collectAsState()
    val notes by vm.notes.collectAsState()

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Stored Recordings") },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
            }
        )

        var expanded by rememberSaveable { mutableStateOf(false) }

        ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
            OutlinedTextField(
                value = status.name,
                onValueChange = {}, // read-only
                readOnly = true,
                label = { Text("Status") },
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
                modifier = Modifier.menuAnchor().fillMaxWidth()
            )

            ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                SyncStatus.entries.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(option.name) },
                        onClick = {
                            vm.selectedStatus.value = option
                            expanded = false
                        }
                    )
                }
            }
        }

        if (notes.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No stored uploads")
            }
        } else {
            LazyColumn {
                items(notes, key = { it.id }) { note ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val duration = (note.duration * 1000).roundToInt().toDuration(DurationUnit.MILLISECONDS)
                        val durationStr = duration.toComponents { minutes, seconds, _ ->
                            String.format(Locale.getDefault(), "%02d:%02d", minutes, seconds)
                        }

                        Text(
                            Date.format(java.util.Date(note.createdAt)),
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            "($durationStr)",
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        IconButton(onClick = { vm.play(note) }) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = "Play")
                        }
                        IconButton(onClick = { vm.delete(note) }) {
                            Icon(
                                Icons.Filled.Delete,
                                contentDescription = "Delete",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }
        }
    }
}
