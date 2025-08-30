@file:OptIn(ExperimentalFoundationApi::class)

package com.vaeryn.echomem.feature.shared

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties

data class SingleDeleteContent(
    val text : String,
)

class MultiDeleteController<T>(
    val onDeleteSingle: (item : T) -> Unit,
    val onDeleteMulti: (items : List<T>) -> Unit,
    val singleDialog: (item : T) -> SingleDeleteContent,
) {
    private val scheduled : MutableList<T> = mutableStateListOf()
    private var single: T? by mutableStateOf(null)
    private var singleDeleteMode by mutableStateOf(true)
    private var multiDeleteActioned by mutableStateOf(false)

    @Composable
    fun Dialog() {
        MultiSelectionActions()

        if (single != null) {
            SingleDialog(single!!) { resetMode(true) }
        } else if (scheduled.isNotEmpty() && multiDeleteActioned) {
            MultiDialog(scheduled) { resetMode(true) }
        }
    }

    @Composable
    fun ItemIcon(item : T) {
        val interaction = remember { MutableInteractionSource() }
        Box(
            modifier = Modifier
                .size(40.dp)
                .combinedClickable(
                    interactionSource = interaction,
                    indication = ripple(bounded = false),
                    onClick = {
                        if (singleDeleteMode) {
                            single = item
                        } else {
                            if (item in scheduled) {
                                scheduled.remove(item)
                            } else {
                                scheduled.add(item)
                            }
                        }
                    },
                    onLongClick = {
                        resetMode(false)
                        scheduled.add(item)
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            if (singleDeleteMode) {
                Icon(
                    imageVector = Icons.Filled.Delete,
                    contentDescription = "Delete",
                    tint = MaterialTheme.colorScheme.error
                )
            } else {
                Checkbox(checked = item in scheduled, onCheckedChange = null)
            }
        }
    }

    @Composable
    private fun SingleDialog(item : T, onDismiss: () -> Unit) {
        val content = singleDialog(item)

        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Delete item?") },
            text = {
                Text(content.text)
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteSingle(item)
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

    @Composable
    private fun MultiDialog(items : List<T>, onDismiss: () -> Unit) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Delete ${items.size} items?") },
            text = {
                Text("Are you sure thought want to delete the ${items.size} selected items? This cannot be undone.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteMulti(items)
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

    private fun resetMode(isSingle : Boolean) {
        singleDeleteMode = isSingle
        scheduled.clear()
        single = null
        multiDeleteActioned = false
    }

    @Composable
    private fun MultiSelectionActions() {
        if (singleDeleteMode) {
            return
        }

        BackHandler(enabled = !singleDeleteMode) { resetMode(true) }

        Popup(
            alignment = Alignment.BottomCenter,
            properties = PopupProperties(
                focusable = false,
                clippingEnabled = false
            )
        ) {
            Row(
                modifier = Modifier
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AssistChip(
                    onClick = { resetMode(true) },
                    label = { Text("Cancel") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Cancel",
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    colors = AssistChipDefaults.assistChipColors(),
                )
                AssistChip(
                    onClick = { multiDeleteActioned = true },
                    label = { Text("Delete all") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = "Delete",
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    colors = AssistChipDefaults.assistChipColors(),
                )
            }
        }
    }
}