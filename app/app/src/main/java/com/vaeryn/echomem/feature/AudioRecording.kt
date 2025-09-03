package com.vaeryn.echomem.feature

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vaeryn.echomem.core.Recorder
import com.vaeryn.echomem.data.AppDatabase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.log10
import kotlin.math.max
import kotlin.time.Duration
import kotlin.time.DurationUnit

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
@RequiresApi(Build.VERSION_CODES.S)
class AudioRecordingViewModel @Inject constructor(
    private val recorder: Recorder,
    private val db: AppDatabase,
) : ViewModel() {
    private var recording : Recorder.Recording? = null

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording

    private val _duration = MutableStateFlow(Duration.ZERO)
    val duration: StateFlow<Duration> = _duration

    val level: Flow<Float> =
        isRecording.flatMapLatest { rec ->
            if (!rec) flowOf(0f)
            else flow {
                while (currentCoroutineContext().isActive) {
                    val amp = recording?.maxAmplitude()?.coerceAtLeast(1) ?: 1
                    val db = (20 * log10(amp / 32767f)).coerceAtLeast(-50f)
                    emit(((db + 50f) / 50f).coerceIn(0f, 1f))
                    delay(50)
                }
            }
        }

    private var tickerJob: Job? = null

    fun start() {
        if (recording != null) return
        recording = recorder.start()
        _isRecording.value = true

        tickerJob?.cancel()
        tickerJob = viewModelScope.launch {
            while (isActive) {
                val r = recording ?: break
                _duration.value = r.duration()
                delay(50) // ~20 fps
            }
        }
    }
    fun stop() {
        recording?.stop()?.let { note ->
            viewModelScope.launch {
                db.noteDao().insert(note)
            }
        }

        recording = null
        _isRecording.value = false
        tickerJob?.cancel()
        tickerJob = null
        _duration.value = Duration.ZERO
    }
}

@Composable
fun AudioRecording() {
    val vm : AudioRecordingViewModel = hiltViewModel()
    val isRecording by vm.isRecording.collectAsState()
    val duration by vm.duration.collectAsState()

    val context = LocalContext.current

    var hasPermission : Boolean by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasPermission = granted
    }

    // Waveform state (fixed-length queue of bars)
    val maxBars = 120
    val bars = remember { mutableStateListOf<Float>().apply { repeat(maxBars) { add(0f) } } }

    // Poll recorder for amplitude while recording
    LaunchedEffect(isRecording) {
        bars.clear()

        if (!isRecording) return@LaunchedEffect

        repeat(maxBars) { bars.add(0f) }   // prefill with silence

         vm.level.collect { lvl ->
             bars.add(lvl)
             if (bars.size > maxBars) bars.removeAt(0)
         }
    }

    val timeText = formatMillis(duration.toLong(DurationUnit.MILLISECONDS))

    // Pulsing effect while recording
    val pulse = rememberInfiniteTransition(label = "pulse").animateFloat(
        initialValue = 1f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(900),
            repeatMode = RepeatMode.Reverse
        ), label = "pulseAnim"
    )

    Column(
        modifier = Modifier
            .padding(horizontal = 24.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(24.dp))

        // Title / status
        Text(
            text = if (isRecording) "Recording…" else "Tap to Record",
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = if (isRecording) timeText else "",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(Modifier.height(14.dp))

        // Waveform visualization
        Waveform(
            modifier = Modifier
                .fillMaxWidth()
                .height(80.dp),
            samples = bars
        )

        Spacer(Modifier.height(14.dp))

        // Big round toggle button
        Box(
            modifier = Modifier
                .size(148.dp)
                .scale(if (isRecording) pulse.value else 1f),
            contentAlignment = Alignment.Center
        ) {
            FilledIconButton(
                onClick = {
                    if (!hasPermission) {
                        permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    } else if (isRecording) {
                        vm.stop()
                    } else {
                        vm.start()
                    }
                },
                shape = CircleShape,
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = if (isRecording) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                    contentColor = if (isRecording) {
                        MaterialTheme.colorScheme.onError
                    } else {
                        MaterialTheme.colorScheme.onPrimary
                    }
                ),
                modifier = Modifier.fillMaxSize()
            ) {
                if (isRecording) {
                    Icon(
                        imageVector = Icons.Default.Stop,
                        contentDescription = "Stop Recording",
                        modifier = Modifier.size(48.dp),
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.Mic,
                        contentDescription = "Start Recording",
                        modifier = Modifier.size(48.dp),
                    )
                }
            }
        }

        Spacer(Modifier.height(36.dp))
    }
}

@Composable
fun Waveform(
    modifier: Modifier = Modifier,
    samples: List<Float>,
    barColor: Color = MaterialTheme.colorScheme.tertiary,
) {
    val barWidthPx = 6f
    val barGapPx = 4f

    Canvas(modifier = modifier) {
        val maxBars = ((size.width) / (barWidthPx + barGapPx)).toInt().coerceAtLeast(1)
        val view = samples.takeLast(maxBars)

        val centerY = size.height / 2f
        val maxHalfHeight = size.height * 0.42f

        var x = 0f
        for (v in view) {
            val half = (v.coerceIn(0f, 1f)) * maxHalfHeight
            // upper bar
            drawRoundRect(
                color = barColor,
                topLeft = androidx.compose.ui.geometry.Offset(x, centerY - half),
                size = androidx.compose.ui.geometry.Size(barWidthPx, half),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(6f, 6f)
            )
            // lower bar
            drawRoundRect(
                color = barColor,
                topLeft = androidx.compose.ui.geometry.Offset(x, centerY),
                size = androidx.compose.ui.geometry.Size(barWidthPx, half),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(6f, 6f)
            )
            x += (barWidthPx + barGapPx)
            if (x > size.width) break
        }
    }
}

private fun formatMillis(ms: Long): String {
    val totalSeconds = (ms / 1000).toInt()
    val m = totalSeconds / 60
    val s = totalSeconds % 60
    return "%02d:%02d".format(m, s)
}