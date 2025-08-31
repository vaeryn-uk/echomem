package com.vaeryn.echomem.feature.shared

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ArrowDropUp
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

object CompactDropdown {
    data class ListItem<T>(
        val item: T,
        val icon: ImageVector? = null
    )

    fun <T> simpleList(items : List<T>) : List<ListItem<T>> = items.map { ListItem(item=it) }

    @Composable
    fun <T> Content(
        items: List<ListItem<T>>,
        itemText: (item: T) -> String,
        defaultSelected: T,
        onSelected: (item: T) -> Unit,
    ) {
        var expanded by rememberSaveable { mutableStateOf(false) }
        var selected by remember { mutableStateOf(items.firstOrNull { it.item == defaultSelected }) }

        Box {
            AssistChip(
                onClick = { expanded = true },
                label = {
                    Text(selected?.let { itemText(it.item) } ?: "Select")
                },
                leadingIcon = {
                    Icon(
                        imageVector = if (expanded)
                            Icons.Default.ArrowDropUp
                        else
                            Icons.Default.ArrowDropDown,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                }
            )

            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                items.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(itemText(option.item)) },
                        onClick = {
                            selected = items.firstOrNull { it.item == option.item }
                            expanded = false

                            if (selected != null) {
                                onSelected(option.item)
                            }
                        }
                    )
                }
            }
        }
    }
}