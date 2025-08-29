package com.vaeryn.echomem.feature

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardColors
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.vaeryn.echomem.data.AppDatabase
import com.vaeryn.echomem.data.SyncStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

@HiltViewModel
class SyncSummaryViewModel @Inject constructor(
    val db: AppDatabase,
) : ViewModel() {
    val uploading : StateFlow<Int> = db.noteDao().statusCount(SyncStatus.PENDING).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = 0,
    )

    val progress : StateFlow<Int> = db.noteDao().statusCount(SyncStatus.PROGRESS).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = 0,
    )

    val failed : StateFlow<Int> = db.noteDao().statusCount(SyncStatus.FAILED).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = 0,
    )

    val uploaded : StateFlow<Int> = db.noteDao().statusCount(SyncStatus.UPLOADED).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = 0,
    )
}

@Composable
fun SyncSummary(onFailedClick : () -> Unit = {}) {
    val vm : SyncSummaryViewModel = hiltViewModel()
    val uploading by vm.uploading.collectAsStateWithLifecycle()
    val progress by vm.progress.collectAsStateWithLifecycle()
    val uploaded by vm.uploaded.collectAsStateWithLifecycle()
    val failed by vm.failed.collectAsStateWithLifecycle()

    return SyncSummary(uploading, progress, uploaded, failed, onFailedClick)
}

@Composable
fun SyncSummary(
    uploading : Int,
    progress : Int,
    uploaded : Int,
    failed : Int,
    onFailedClick : () -> Unit = {},
) {
    val pending = uploading + progress

    Row(horizontalArrangement = Arrangement.Center, modifier = Modifier.fillMaxWidth()) {
        if (pending > 0) {
            Card(
                modifier = Modifier.padding(2.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
            ) {
                Text(
                    modifier = Modifier.padding(8.dp),
                    text = "$pending pending"
                )
            }
        }

        if (uploaded > 0) {
            Card(
                modifier = Modifier.padding(2.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
            ) {
                Text(
                    modifier = Modifier.padding(8.dp),
                    text = "$uploaded uploaded"
                )
            }
        }

        if (failed > 0) {
            Card(
                modifier = Modifier
                    .padding(2.dp)
                    .clickable { onFailedClick() },
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
            ) {
                Text(
                    modifier = Modifier.padding(8.dp),
                    text = "$failed failed"
                )
            }
        }
    }
}

@Preview
@Composable
fun SyncSummary_Preview() {
    Column(
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxSize(),
    ) {
        SyncSummary(
            uploading = 1,
            progress = 1,
            uploaded = 3,
            failed = 5,
        )
    }
}