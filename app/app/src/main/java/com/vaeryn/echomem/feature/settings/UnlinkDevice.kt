package com.vaeryn.echomem.feature.settings

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonElevation
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vaeryn.echomem.core.AppPreferences
import com.vaeryn.echomem.core.ConnectionManager
import com.vaeryn.echomem.core.PrefKey
import com.vaeryn.echomem.data.AppDatabase
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class UnlinkDeviceViewModel @Inject constructor(
    private val db: AppDatabase,
    private val prefs: AppPreferences,
    private val connMgr: ConnectionManager,
    @ApplicationContext private val appContext: Context,
) : ViewModel() {
    private val _unlinking = MutableStateFlow(false)
    val unlinking: StateFlow<Boolean> = _unlinking

    fun unlink() {
        if (_unlinking.value) return
        _unlinking.value = true
        viewModelScope.launch(Dispatchers.IO) {
            db.clearAllTables()
            appContext.filesDir.listFiles()?.forEach { it.deleteRecursively() }
            prefs.clear(
                listOf(
                    PrefKey.BOUND_SERVER_ID,
                    PrefKey.BOUND_SERVER_NAME,
                    PrefKey.TRUSTED_CA,
                    PrefKey.PROFILE_ID,
                )
            )
            connMgr.unpair()
            _unlinking.value = false
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UnlinkDevicePage(
    vm: UnlinkDeviceViewModel = hiltViewModel(),
    onBack: () -> Unit,
) {
    val unlinking by vm.unlinking.collectAsState()
    var showConfirm by remember { mutableStateOf(false) }

    if (unlinking) {
        Box(Modifier.fillMaxSize()) {
            CircularProgressIndicator(Modifier.align(Alignment.Center))
        }
    } else {
        Column(Modifier.fillMaxSize()) {
            TopAppBar(
                title = { Text("Unlink device") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
            Column(
                modifier = Modifier.fillMaxSize().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text="This will delete all local data and disconnect from the server.",
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Start,
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(
                    text="You will need to pair with a server again.",
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Start,
                    style = MaterialTheme.typography.bodyLarge,
                )
                OutlinedButton(
                    onClick = { showConfirm = true },
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    ),
                    modifier = Modifier.padding(top = 60.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error)
                ) {
                    Text("Unlink device")
                }
            }
        }
    }

    if (showConfirm) {
        AlertDialog(
            onDismissRequest = { showConfirm = false },
            text = {
                Text("Are you sure? This will erase all local data.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showConfirm = false
                        vm.unlink()
                    }
                ) { Text("Unlink") }
            },
            dismissButton = {
                TextButton(onClick = { showConfirm = false }) { Text("Cancel") }
            }
        )
    }
}
