package com.vaeryn.echomem.feature.shared

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview


@Preview(name="No default selection")
@Composable
fun CompactDropdown_Preview() {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CompactDropdown.Content(
            items = listOf(
                CompactDropdown.ListItem(item="Foobar"),
                CompactDropdown.ListItem(item="Barfoo"),
                CompactDropdown.ListItem(item="Fooqux"),
            ),
            initialItem = "Not an item",
            itemText = { it },
            onSelected = { true },
        )
    }
}