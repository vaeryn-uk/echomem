package com.vaeryn.echomem.feature

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.PendingActions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.vaeryn.echomem.core.AppPreferences
import com.vaeryn.echomem.core.util.Date
import com.vaeryn.echomem.data.AppDatabase
import com.vaeryn.echomem.data.Thought
import com.vaeryn.echomem.feature.shared.MultiSelectList
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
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

    fun deleteThoughts(t: List<Thought>) = viewModelScope.launch {
        db.thoughtDao().markDeleted(t.map { it.id })
    }
}

@Composable
fun ThoughtList() {
    val vm : ThoughtListViewModel = hiltViewModel()
    val profileId by vm.prefs.profileId.collectAsStateWithLifecycle()
    val thoughts by vm.thoughtDao.getAllByProfile(profileId ?: "").collectAsStateWithLifecycle(emptyList())

    ThoughtList(
        thoughts = thoughts,
        onDelete = { vm.deleteThoughts(it) }
    )
}

@Composable
fun ThoughtList(
    thoughts: List<Thought>,
    showDueDate: Boolean = true,
    onDelete: (t: List<Thought>) -> Unit = {},
) {
    MultiSelectList.Content(
        items = thoughts,
        handler = MultiSelectList.Handler(
            title = { item -> item.title ?: item.thought },
            detail = MultiSelectList.Detail(
                header = { thought ->
                    Icon(
                        imageVector = if (thought.isTodo)
                            Icons.Outlined.PendingActions
                        else
                            Icons.Outlined.Lightbulb,
                        contentDescription = "Type"
                    )
                    Text(
                        text = Date.format(thought.createdAt),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f).padding(start = 8.dp)
                    )
                },
                text = { it.thought },
                extra = { thought ->
                    thought.dueDate?.let { due ->
                        Spacer(modifier = Modifier.height(16.dp))
                        val (relative, _) = dateRelativeText(due)
                        Text(
                            text = "Due: ${Date.format(due)} (${relative})",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            ),
            extra = { thought ->
                if (!showDueDate || thought.dueDate == null) {
                    return@Handler
                }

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
            },
            icon = { thought ->
                Icon(
                    imageVector = if (thought.isTodo) Icons.Outlined.PendingActions else Icons.Outlined.Lightbulb,
                    contentDescription = "Type"
                )
            },
        ),
        actions = listOf(
            MultiSelectList.Action(
                verb = "Delete",
                icon = Icons.Default.Delete,
                iconTint = MaterialTheme.colorScheme.error,
                execute = onDelete,
                confirmSingleText = { "This action can’t be undone.\n\n" + (it.thought) },
                confirmMultiText = { count ->
                    "Are you sure you want to delete the $count selected items?\n\nThis cannot be undone."
                }
            )
        )
    )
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