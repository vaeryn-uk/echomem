@file:OptIn(ExperimentalFoundationApi::class)

package com.vaeryn.echomem.feature.shared

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties

object MultiSelectList {

    data class Action<T>(
        val verb : String,
        val icon: @Composable (description: String, item: T?) -> Unit,
        val execute : (items : List<T>) -> Unit,
        val confirmSingleText: ((item : T) -> String)? = null,
        val confirmMultiText: ((count: Int) -> String)? = null,
        val supportsMulti: Boolean = true,
    )

    /**
     * Convenience for a delete action.
     */
    fun <T> deleteAction(
        itemDescription: (item: T) -> String,
        execute : (items : List<T>) -> Unit,
        colorScheme : ColorScheme,
    ): Action<T> {
        return Action(
            verb = "Delete",
            execute = execute,
            icon = { description, _ ->
                Icon(
                    imageVector = Icons.Default.Delete,
                    contentDescription = description,
                    tint = colorScheme.error,
                )
            },
            confirmSingleText = { "This action cannot be undone.\n\n" + (itemDescription(it)) },
            confirmMultiText = { count ->
                "Are you sure you want to delete the $count selected items?\n\nThis cannot be undone."
            },
        )
    }

    data class Detail<T> (
        val header : (@Composable RowScope.(item : T) -> Unit)? = null,
        val text : ((item : T) -> String)? = null,
        val extra : (@Composable (item : T) -> Unit)? = null,
    )

    data class Handler<T>(
        val emptyText : String,
        val title : (item : T) -> String,
        val detail : Detail<T>? = null,
        val extra : (@Composable (item : T) -> Unit)? = null,
        val icon : (@Composable (item : T) -> Unit)? = null,
    )

    @Composable
    fun <T> Content(
        items: List<T>,
        handler: Handler<T>,
        modifier: Modifier = Modifier,
        actions: List<Action<T>> = emptyList(),
    ) {
        if (items.isEmpty()) {
            Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(handler.emptyText)
            }

            return
        }

        var pressedItem: T? by remember { mutableStateOf(null) }
        var activeAction: Action<T>? by remember { mutableStateOf(null) }
        val multiSelected: MutableList<T> = remember { mutableStateListOf() }
        var singleSelectedItem: T? by remember { mutableStateOf(null) }
        var multiSelectionCommitted: Boolean by remember { mutableStateOf(false) }

        val reset = {
            multiSelected.clear()
            activeAction = null
            singleSelectedItem = null
            multiSelectionCommitted = false
        }

        if (activeAction != null) {
            if (singleSelectedItem != null) {
                SingleDialog(
                    item = singleSelectedItem!!,
                    action = activeAction!!,
                    onDismiss = reset
                )
            } else if (!multiSelected.isEmpty() && activeAction?.confirmMultiText != null && multiSelectionCommitted) {
                MultiDialog(
                    items = multiSelected,
                    action = activeAction!!,
                    onDismiss = reset,
                )
            }
        }

        if (pressedItem != null && handler.detail != null) {
            ItemDialog(pressedItem!!, handler) { pressedItem = null }
        }

        if (activeAction?.supportsMulti ?: false && singleSelectedItem == null) {
            MultiSelectActions(
                verb = activeAction!!.verb,
                icon = activeAction!!.icon,
                onCancel = reset,
                onConfirm = {
                    if (activeAction?.confirmMultiText != null) {
                        // Needs a confirmation dialog.
                        multiSelectionCommitted = true
                    } else {
                        activeAction?.execute(multiSelected)
                        reset()
                    }
                }
            )
        }

        val scrollState = rememberScrollState()

        Column(
            modifier = modifier
                .fillMaxHeight()
                .verticalScroll(scrollState)
        ) {
            items.forEachIndexed { index, item ->
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
                    thickness = 1.dp,
                    modifier = Modifier.padding(vertical = 2.dp)
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = handler.detail != null) { pressedItem = item },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    handler.icon?.invoke(item)

                    Text(
                        text = handler.title(item),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1.0f)
                            .padding(4.dp),
                        style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp),
                    )

                    handler.extra?.invoke(item)

                    for (action in actions) {
                        val interaction = remember { MutableInteractionSource() }

                        if (activeAction != null && action != activeAction!!) {
                            // Multiselect mode, but not for this action. Skip.
                            continue
                        }

                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .combinedClickable(
                                    interactionSource = interaction,
                                    indication = ripple(bounded = false),
                                    onClick = {
                                        if (activeAction?.supportsMulti ?: false) {
                                            if (item in multiSelected) {
                                                multiSelected.remove(item)
                                            } else {
                                                multiSelected.add(item)
                                            }
                                        } else {
                                            if (action.confirmSingleText != null) {
                                                singleSelectedItem = item
                                                activeAction = action
                                            } else {
                                                action.execute(listOf(item))
                                            }
                                        }
                                    },
                                    onLongClick = {
                                        if (action.supportsMulti) {
                                            activeAction = action
                                            multiSelected.add(item)
                                        }
                                    }
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            if (activeAction == null || singleSelectedItem != null) {
                                action.icon(action.verb, item)
                            } else if (activeAction?.supportsMulti ?: false) {
                                Checkbox(checked = item in multiSelected, onCheckedChange = null)
                            }
                        }
                    }
                }

                if (index == items.lastIndex) {
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
                        thickness = 1.dp,
                        modifier = Modifier.padding(vertical = 2.dp)
                    )
                }
            }
        }
    }

    @Composable
    private fun <T> MultiSelectActions(
        verb: String,
        icon: @Composable (description: String, item: T?) -> Unit,
        onCancel: () -> Unit,
        onConfirm: () -> Unit,
    ) {
        BackHandler { onCancel() }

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
                    .background(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(8.dp),
                    )
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AssistChip(
                    onClick = onCancel,
                    label = { Text(text="Cancel") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Cancel",
                            modifier = Modifier.size(18.dp),
                        )
                    },
                )
                AssistChip(
                    onClick = onConfirm,
                    label = { Text("$verb all") },
                    leadingIcon = {
                        icon(verb, null)
                    },
                )
            }
        }
    }

    @Composable
    private fun <T> ItemDialog(
        item: T,
        handler: Handler<T>,
        onDismiss: () -> Unit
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
                        handler.detail?.header?.invoke(this, item)
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    val text = handler.detail?.text?.invoke(item) ?: ""

                    if (!text.isEmpty()) {
                        Column(
                            modifier = Modifier
                                .weight(1f, fill = false)      // take remaining space if we have text
                                .fillMaxWidth()
                                .verticalScroll(scroll)      // only this part scrolls
                        ) {
                            Text(
                                text = text,
                                style = MaterialTheme.typography.bodyLarge
                            )
                        }
                    }

                    handler.detail?.extra?.invoke(item)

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

    @Composable
    private fun <T> SingleDialog(
        item: T,
        action: Action<T>,
        onDismiss: () -> Unit,
    ) {
        ConfirmDialog(
            titleText = "${action.verb} item?",
            bodyText = action.confirmSingleText?.invoke(item) ?: "",
            confirmText = action.verb,
            onDismiss = onDismiss,
            onConfirm = {
                action.execute(listOf(item))
                onDismiss()
            }
        )
    }

    @Composable
    private fun <T> MultiDialog(
        items: List<T>,
        action: Action<T>,
        onDismiss: () -> Unit,
    ) {
        ConfirmDialog(
            titleText = "${action.verb} ${items.size} items?",
            bodyText = action.confirmMultiText?.invoke(items.size) ?: "",
            confirmText = action.verb,
            onDismiss = onDismiss,
            onConfirm = {
                action.execute(items)
                onDismiss()
            }
        )
    }

    @Composable
    private fun ConfirmDialog(
        titleText: String,
        bodyText: String,
        confirmText: String,
        onDismiss: () -> Unit,
        onConfirm: () -> Unit,
    ) {
        AlertDialog(
            modifier = Modifier.heightIn(max = (LocalConfiguration.current.screenHeightDp.dp / 2)),
            onDismissRequest = onDismiss,
            title = { Text(titleText) },
            text = {
                Text(text = bodyText, overflow = TextOverflow.Ellipsis)
            },
            confirmButton = {
                TextButton(
                    onClick = onConfirm
                ) {
                    Text(confirmText)
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        )
    }
}