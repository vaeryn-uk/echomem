package com.vaeryn.echomem.feature.settings

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.HideImage
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.vaeryn.echomem.data.AppDatabase
import com.vaeryn.echomem.data.Tag
import com.vaeryn.echomem.feature.shared.MultiSelectList
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class ManageTagsViewModel @Inject constructor(
    val db: AppDatabase,
) : ViewModel()
{
    val tags: StateFlow<List<Tag>> =
        db.tagDao().getAllTags()
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = emptyList()
            )

    fun toggleVisibility(name: String) {
        viewModelScope.launch {
            db.tagDao().toggleVisibility(name)
        }
    }
}


@Composable
fun ManageTags(
    onBack: () -> Unit = {}
) {
    val vm: ManageTagsViewModel = hiltViewModel()
    val tags by vm.tags.collectAsStateWithLifecycle()

    ManageTags(
        tags = tags,
        onBack = onBack,
        toggleVisibility = { vm.toggleVisibility(it.name) }
    )
}

@Composable
fun ManageTags(
    tags: List<Tag>,
    onBack: () -> Unit,
    toggleVisibility: (t : Tag) -> Unit,
) {
    SettingsPage(
        onBack = onBack,
        title = {
            Text("Manage tags")
        }
    ) {
        Text(
            text = "Tags are automatically generated any applied to your notes by the server.",
            style = MaterialTheme.typography.bodySmall,
        )

        Spacer(Modifier.height(8.dp))

        Text(
            text = "Use this page to show or hide tags for your notes that you're interested in. " +
                    "Hidden tags will not be visible when filtering notes. These settings only " +
                    "apply to your device.",
            style = MaterialTheme.typography.bodySmall,
        )

        Spacer(Modifier.height(16.dp))

        MultiSelectList.Content(
            items = tags,
            handler = MultiSelectList.Handler(
                emptyText = "No tags within the current profile",
                title = { it.name },
            ),
            actions = listOf(
                MultiSelectList.Action(
                    verb = "Toggle visibility",
                    icon = { description, tag ->
                        Icon(
                            imageVector = if (tag?.hiddenAt == null)
                                Icons.Default.Visibility
                            else
                                Icons.Default.VisibilityOff,
                            contentDescription = description,
                            tint = LocalContentColor.current
                        )
                    },
                    supportsMulti = false,
                    execute = {
                        for (tag in it) {
                            toggleVisibility(tag)
                        }
                    }
                )
            ),
        )
    }
}