package com.vaeryn.echomem.core

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import com.vaeryn.echomem.data.Note
import java.io.File
import java.util.UUID
import javax.inject.Inject
import kotlin.time.Duration
import kotlin.time.DurationUnit
import kotlin.time.toDuration

class Recorder @Inject constructor(
    private val filesDir: File,
    private val prefs: AppPreferences,
    private val appContext: Context
) {
    interface Recording {
        fun stop() : Note
        fun duration() : Duration
        fun maxAmplitude() : Int
    }

    @RequiresApi(Build.VERSION_CODES.S)
    fun start(): Recording {
        val noteId = UUID.randomUUID().toString()
        val filename = "$noteId.m4a"
        val file = File(filesDir, filename)
        val startTime = System.currentTimeMillis()

        Log.i("EchoMem.Recorder", "Starting recording of note $noteId, file: $filename")

        val recorder = MediaRecorder(appContext).apply {
            setAudioSource(MediaRecorder.AudioSource.MIC)
            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            setOutputFile(file.absolutePath)
            prepare()
            start()
        }

        return object : Recording {
            override fun duration(): Duration {
                return (System.currentTimeMillis() - startTime).toDuration(DurationUnit.MILLISECONDS)
            }

            override fun maxAmplitude(): Int = recorder.maxAmplitude

            override fun stop(): Note {
                recorder.run {
                    try {
                        stop()
                    } catch (e: Exception) {
                        Log.e("EchoMem.Recorder", "Failed to stop media recorder", e)
                    }
                    release()
                }

                val createdAt = System.currentTimeMillis()
                val duration = (createdAt - startTime) / 1000f

                return Note(
                    id = noteId,
                    filePath = file.absolutePath,
                    createdAt = createdAt,
                    profileId = prefs.requireString(PrefKey.PROFILE_ID),
                    duration = duration,
                )
            }
        }
    }
}