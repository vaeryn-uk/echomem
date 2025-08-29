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
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Represents an entry in the Settings menu. Each page can be added here to make it appear
 * in the top level list.
 */
private data class SettingsPage(
    val title: String,
    val content: @Composable () -> Unit
)

@Composable
fun SettingsScreen() {
    val pages = remember {
        listOf(
            SettingsPage("Failed Recordings") { FailedRecordingsPage() }
        )
    }
    var current by remember { mutableStateOf<SettingsPage?>(null) }

    if (current == null) {

        Column(
            modifier = Modifier.fillMaxSize()
        ) {
            TopAppBar(
                title = { Text("Settings") },
            )

            HorizontalDivider()

            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(pages) { page ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { current = page }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = page.title,
                            style = MaterialTheme.typography.titleMedium
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = "Go"
                        )
                    }
                    HorizontalDivider()
                }
            }
        }
    } else {
        Column(modifier = Modifier.fillMaxSize()) {
            TopAppBar(
                title = { Text(current!!.title) },
                navigationIcon = {
                    IconButton(onClick = { current = null }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
            current!!.content()
        }
    }
}
