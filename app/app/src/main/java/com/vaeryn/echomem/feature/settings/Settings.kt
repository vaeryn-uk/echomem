@file:OptIn(ExperimentalMaterial3Api::class)

package com.vaeryn.echomem.feature.settings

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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.DividerDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

class SettingsEntry (
    val route: String,
    val label: String,
    val description: String,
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
                SettingsListEntry(
                    entry = entry,
                    onOpen = { onNav(entry.route) },
                )
            })
        }
    }
}

@Composable
fun SettingsPage(
    onBack: () -> Unit,
    title: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    title()
                }
            },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
            }
        )

        Column(
            modifier = Modifier.fillMaxSize().padding(8.dp, 4.dp),
        ) {
            content()
        }
    }
}

@Composable
private fun SettingsListEntry(
    entry: SettingsEntry,
    onOpen : () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onOpen() }
            .padding(horizontal = 16.dp, vertical = 16.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column {
            Text(entry.label, style = MaterialTheme.typography.titleMedium)
            Text(entry.description, style=MaterialTheme.typography.bodySmall)
        }

        Icon(
            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
            contentDescription = null,
        )
    }

    HorizontalDivider(color = DividerDefaults.color.copy(alpha = .3f))
}
