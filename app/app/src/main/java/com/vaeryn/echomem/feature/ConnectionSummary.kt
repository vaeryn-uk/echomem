package com.vaeryn.echomem.feature

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vaeryn.echomem.core.AppPreferences
import com.vaeryn.echomem.core.ConnState
import com.vaeryn.echomem.core.ConnectionManager
import com.vaeryn.echomem.core.PrefKey
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class ConnectionSummaryViewModel @Inject constructor(
    connMgr: ConnectionManager,
    private val prefs : AppPreferences,
) : ViewModel() {
    val connState = connMgr.state

    fun serverName() = prefs.getString(PrefKey.BOUND_SERVER_NAME)
}


@Composable
fun ConnectionSummary() {
    val vm : ConnectionSummaryViewModel = hiltViewModel()
    val state by vm.connState.collectAsStateWithLifecycle()

    ConnectionSummary(
        connState = state,
        serverName = vm.serverName(),
    )
}

@Composable
fun ConnectionSummary(
    connState: ConnState,
    serverName: String?,
) {
    val connected = connState is ConnState.Connected

    val connStr = if (serverName != null && connected) {
        serverName
    } else if (connState is ConnState.Offline) {
        "Offline"
    } else {
        "Searching..."
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(16.dp)
                    .clip(CircleShape)
                    .background(if (connected) Color.Green else Color.Red)
            )
            Text(
                modifier = Modifier.padding(start=8.dp),
                text = connStr,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        ProfileSelect()
    }
}