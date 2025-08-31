package com.vaeryn.echomem.feature.shared

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.Alignment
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
        initialItem: T?,
        onSelected: (item: T) -> Boolean,
        dropdownText: (selected: T?) -> String = { it?.let { itemText(it) } ?: "Select" }
    ) {
        var expanded by rememberSaveable { mutableStateOf(false) }
        var selected by remember { mutableStateOf(items.firstOrNull { it.item == initialItem }) }

        Box {
            AssistChip(
                onClick = { expanded = true },
                label = { Text(dropdownText(selected?.item)) },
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
                        text = {
                            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                val text = itemText(option.item)

                                if (option.icon != null) {
                                    Icon(imageVector = option.icon, contentDescription = text)
                                }

                                Text(text)
                            }
                        },
                        onClick = {
                            val candidate = items.firstOrNull { it.item == option.item }
                            expanded = false

                            if (candidate != null && onSelected(candidate.item)) {
                                selected = candidate
                            }
                        }
                    )
                }
            }
        }
    }
}