package com.vaeryn.echomem.feature

import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.PendingActions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vaeryn.echomem.core.AppPreferences
import com.vaeryn.echomem.core.util.Date
import com.vaeryn.echomem.data.AppDatabase
import com.vaeryn.echomem.data.DataSynchronizer
import com.vaeryn.echomem.data.Thought
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import okhttp3.internal.format
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import javax.inject.Inject
import kotlin.math.abs

@HiltViewModel
class ThoughtListViewModel @Inject constructor(
    val db: AppDatabase,
    val prefs: AppPreferences,
) : ViewModel() {
    val thoughtDao = db.thoughtDao()

    fun deleteThought(t: Thought) = viewModelScope.launch { db.thoughtDao().markDeleted(t.id) }
}

@Composable
fun ThoughtList() {
    val vm : ThoughtListViewModel = hiltViewModel()
    val profileId by vm.prefs.profileId.collectAsStateWithLifecycle()
    val thoughts by vm.thoughtDao.getAllByProfile(profileId ?: "").collectAsStateWithLifecycle(emptyList())

    ThoughtList(
        thoughts = thoughts,
        onDelete = { vm.deleteThought(it) }
    )
}

@Composable
fun ThoughtList(
    thoughts: List<Thought>,
    showDueDate: Boolean = true,
    onDelete: (t: Thought) -> Unit = {},
) {
    var forDeletion : Thought? by remember { mutableStateOf(null) }
    var selectedThought : Thought? by remember { mutableStateOf(null) }

    if (forDeletion != null) {
        val onDismiss = { forDeletion = null }

        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Delete item?") },
            text = {
                Text("This action can’t be undone.\n\n" + (forDeletion?.thought))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDelete(forDeletion!!)
                        onDismiss()
                    },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    )
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        )
    }

    selectedThought?.let { ThoughtDialog(it, { selectedThought = null }) }

    thoughts.forEachIndexed { index, thought ->
        HorizontalDivider(
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
            thickness = 1.dp,
            modifier = Modifier.padding(vertical = 2.dp)
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { selectedThought = thought },
            verticalAlignment = Alignment.CenterVertically,
        ) {

            Icon(
                imageVector = if (thought.isTodo) Icons.Outlined.PendingActions else Icons.Outlined.Lightbulb,
                contentDescription = "Type"
            )

            Text(
                text = thought.title ?: thought.thought,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1.0f)
                    .padding(4.dp),
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp),
            )

            if (showDueDate && thought.dueDate != null) {
                val (label, color) = dateRelativeText(thought.dueDate)
                Box(
                    modifier = Modifier
                        .border(
                            width = 1.dp,
                            color = color,
                            shape = RoundedCornerShape(50)    // pill shape
                        )
                        .background(
                            color = color.copy(alpha = 0.3f),
                            shape = RoundedCornerShape(50),    // pill shape
                        )
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }

            IconButton(
                onClick = { forDeletion = thought }
            ) {
                Icon(
                    imageVector = Icons.Filled.Delete,
                    contentDescription = "Delete",
                    tint = MaterialTheme.colorScheme.error,
                )
            }
        }

        if (index == thoughts.lastIndex) {
            HorizontalDivider(
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
                thickness = 1.dp,
                modifier = Modifier.padding(vertical = 2.dp)
            )
        }
    }
}

fun dateRelativeText(day: LocalDate, today: LocalDate = LocalDate.now()): Pair<String, Color> {
    val daysDiff = ChronoUnit.DAYS.between(today, day).toInt()
    val future = Color.Green
    val past = Color.Red
    val current = Color.Yellow

    return when (daysDiff) {
        0 -> "today" to current
        1 -> "tomorrow" to future
        -1 -> "yesterday" to past
        in 2..Int.MAX_VALUE -> "in $daysDiff days" to future
        in Int.MIN_VALUE..-2 -> "${abs(daysDiff)} days ago" to past
        else -> day.toString() to current // fallback, shouldn’t happen
    }
}

@Composable
fun ThoughtDialog(
    thought: Thought,
    onDismiss: () -> Unit = {},
) {
    val maxHeight = (LocalConfiguration.current.screenHeightDp * 0.8f).dp
    val scroll = rememberScrollState()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false) // allow wider content if needed
    ) {
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .padding(24.dp)              // dialog side margins
                .fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState())
                    .heightIn(max = maxHeight) // constrain dialog height
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = if (thought.isTodo) Icons.Outlined.PendingActions else Icons.Outlined.Lightbulb,
                        contentDescription = "Type"
                    )
                    Text(
                        text = Date.format(thought.createdAt),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 8.dp)
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)      // take remaining space if we have text
                        .fillMaxWidth()
                        .verticalScroll(scroll)      // only this part scrolls
                ) {
                    Text(
                        text = thought.thought,
                        style = MaterialTheme.typography.bodyLarge
                    )
                }

                thought.dueDate?.let { due ->
                    Spacer(modifier = Modifier.height(16.dp))
                    val (relative, _) = dateRelativeText(due)
                    Text(
                        text = "Due: ${Date.format(due)} (${relative})",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))

                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.align(Alignment.End)
                ) {
                    Text("Close")
                }
            }
        }
    }
}