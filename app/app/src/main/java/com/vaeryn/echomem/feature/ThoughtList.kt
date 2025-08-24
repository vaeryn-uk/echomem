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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vaeryn.echomem.core.AppPreferences
import com.vaeryn.echomem.data.AppDatabase
import com.vaeryn.echomem.data.Thought
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import javax.inject.Inject
import kotlin.math.abs

@HiltViewModel
class ThoughtListViewModel @Inject constructor(
    val db: AppDatabase,
    val prefs: AppPreferences
) : ViewModel() {
    val thoughtDao = db.thoughtDao()
}

@Composable
fun ThoughtList() {
    val vm : ThoughtListViewModel = viewModel()
    val profileId by vm.prefs.profileId.collectAsStateWithLifecycle()
    val thoughts by vm.thoughtDao.getAllByProfile(profileId ?: "").collectAsStateWithLifecycle(emptyList())

    ThoughtList(
        thoughts = thoughts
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

    selectedThought?.let { thought ->
        Dialog(onDismissRequest = { selectedThought = null }) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surface
            ) {
                Column(
                    modifier = Modifier
                        .padding(16.dp)
                        .verticalScroll(rememberScrollState())
                        .heightIn(max = 400.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = if (thought.isTodo) Icons.Outlined.PendingActions else Icons.Outlined.Lightbulb,
                            contentDescription = "Type"
                        )
                        Text(
                            text = thought.title ?: "",
                            style = MaterialTheme.typography.titleLarge,
                            modifier = Modifier
                                .weight(1f)
                                .padding(start = 8.dp)
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Text(
                        text = thought.thought,
                        style = MaterialTheme.typography.bodyLarge
                    )

                    thought.dueDate?.let { due ->
                        Spacer(modifier = Modifier.height(8.dp))
                        val (label, color) = dateRelativeText(due)
                        Text(
                            text = "Due: $label",
                            color = color,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    TextButton(
                        onClick = { selectedThought = null },
                        modifier = Modifier.align(Alignment.End)
                    ) {
                        Text("Close")
                    }
                }
            }
        }
    }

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