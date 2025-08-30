@file:OptIn(ExperimentalCoroutinesApi::class)

package com.vaeryn.echomem.feature.settings

import android.media.MediaPlayer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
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
import androidx.lifecycle.viewModelScope
import com.vaeryn.echomem.data.AppDatabase
import com.vaeryn.echomem.data.Note
import com.vaeryn.echomem.data.SyncStatus
import com.vaeryn.echomem.feature.shared.MultiSelectList
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

@HiltViewModel
class StoredUploadsViewModel @Inject constructor(
    db: AppDatabase,
) : ViewModel() {

    private val noteDao = db.noteDao()

    // the selected status
    val selectedStatus = MutableStateFlow(SyncStatus.FAILED)

    private val _playing = MutableStateFlow<Note?>(null)
    val playing: StateFlow<Note?> = _playing

    // notes matching the selected status
    val notes: StateFlow<List<Note>> = selectedStatus
        .flatMapLatest { status -> noteDao.getAllByStatusFlow(status) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList()
        )

    private var player: MediaPlayer? = null

    fun playOrStop(note: Note) {
        player?.release()

        if (!isPlaying(note)) {
            _playing.value = note
            player = MediaPlayer().apply {
                setDataSource(note.filePath)
                prepare()
                start()
            }
        } else {
            _playing.value = null
        }
    }

    fun isPlaying(note: Note?) = note != null && _playing.value == note

    fun delete(note: Note) {
        _playing.value = null
        player?.release()
        player = null

        viewModelScope.launch {
            File(note.filePath).delete()
            noteDao.delete(note.id)
        }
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
            title = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    var expanded by rememberSaveable { mutableStateOf(false) }

                    Text("Stored uploads")

                    Box {
                        AssistChip(
                            onClick = { expanded = true },
                            label = { Text(status.name) },
                            leadingIcon = { Icon(Icons.Default.FilterList, null, Modifier.size(18.dp)) }
                        )

                        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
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
                }
            },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
            }
        )

        MultiSelectList.Content(
            items = notes,
            handler = MultiSelectList.Handler(
                emptyText = "No stored uploads",
                title = { it.description() },
            ),
            actions = listOf(
                MultiSelectList.Action(
                    verb = "Play",
                    icon = { description, item ->
                        val playing by vm.playing.collectAsState()
                        val isPlaying = playing != null && playing?.id == item?.id

                        Icon(
                            imageVector = if (isPlaying) Icons.Default.Stop else Icons.Default.PlayArrow,
                            contentDescription = description,
                            tint = LocalContentColor.current
                        )
                    },
                    execute = { vm.playOrStop(it.first()) },
                    supportsMulti = false,
                ),

                MultiSelectList.deleteAction(
                    itemDescription = { it.description() },
                    execute = { it.map { note -> vm.delete(note) }},
                    colorScheme = MaterialTheme.colorScheme,
                ),
            )
        )
    }
}
