@file:OptIn(ExperimentalMaterial3Api::class)

package com.vaeryn.echomem.feature.settings

import android.util.Log
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.navigation.NavHostController

class SettingsEntry (
    val route: String,
    val label: String,
)

@Composable
fun SettingsHome(
    onNav: (s: String) -> Unit,
    vararg entries: SettingsEntry,
) {
    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text("Settings") })
        HorizontalDivider()
        LazyColumn(Modifier.fillMaxSize()) {
            items(items=entries, itemContent = { entry ->
                SettingsEntry(
                    title = entry.label,
                    onOpen = { onNav(entry.route) },
                )
            })
        }
    }
}

@Composable
private fun SettingsEntry(
    title: String,
    onOpen : () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onOpen() }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Icon(
            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
            contentDescription = null,
        )
    }

    HorizontalDivider()
}
