package com.vaeryn.echomem.feature

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.vaeryn.echomem.data.ThoughtDao
import com.vaeryn.echomem.feature.shared.CompactDropdown
import com.vaeryn.echomem.feature.shared.CompactDropdown.simpleList

@Composable
fun ThoughtFilter(
    tags: List<String>,
    onChange: (tag: String?, sort: ThoughtDao.ThoughtSort) -> Unit = {_, _ -> },
) {
    data class Order(
        val label: String,
        val order: ThoughtDao.ThoughtSort,
    )

    val orders = remember {
        listOf(
            Order("Latest first", ThoughtDao.ThoughtSort.LatestFirst),
            Order("Oldest first", ThoughtDao.ThoughtSort.OldestFirst),
            Order("Due date",     ThoughtDao.ThoughtSort.DueDate),
        )
    }

    // Persist selections
    var selectedTag by rememberSaveable { mutableStateOf("All tags") }
    var selectedSortName by rememberSaveable { mutableStateOf(ThoughtDao.ThoughtSort.LatestFirst.name) }
    val selectedSort = remember(selectedSortName) {
        ThoughtDao.ThoughtSort.valueOf(selectedSortName)
    }
    val currentOrder = remember(selectedSortName) {
        orders.first { it.order.name == selectedSortName }
    }

    // If the available tags change, clear the selection if it's no longer present
    LaunchedEffect(tags) {
        if (selectedTag != "All Tags" && selectedTag !in tags) selectedTag = "All tags"
    }

    // Notify caller whenever selection changes
    LaunchedEffect(selectedTag, selectedSort) {
        onChange(selectedTag.takeIf { !it.isEmpty() }, selectedSort)
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        CompactDropdown.Content(
            items = simpleList(listOf("All tags") + tags),
            itemText = { it },
            initialItem = selectedTag,
            dropdownText = { it?.takeIf { it != "All tags" }?.let{ "Tag: $it" } ?: "All tags" },
            onSelected = { tag ->
                selectedTag = tag
                true
            },
        )

        CompactDropdown.Content(
            items = simpleList(orders),
            itemText = { it.label },
            initialItem = currentOrder,
            onSelected = { chosen ->
                selectedSortName = chosen.order.name
                true
            },
        )
    }
}
