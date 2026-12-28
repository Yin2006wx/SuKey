/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.voice

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Live microphone [AudioSource] capturing 16 kHz, 16-bit mono PCM via [AudioRecord].
 */
class MicAudioSource(
    private val context: Context,
    override val sampleRateHz: Int = AudioSource.DEFAULT_SAMPLE_RATE_HZ,
    private val frameSizeSamples: Int = 3_200,
) : ObservableAudioSource {
    private val running = AtomicBoolean(false)
    private val stopped = AtomicBoolean(false)
    private var workerThread: Thread? = null
    private var audioRecord: AudioRecord? = null
    private var onCompleted: (() -> Unit)? = null
    private var onError: ((Throwable) -> Unit)? = null

    override fun setCallbacks(
        onCompleted: (() -> Unit)?,
        onError: ((Throwable) -> Unit)?,
    ) {
        this.onCompleted = onCompleted
        this.onError = onError
    }

    @SuppressLint("MissingPermission")
    override fun start(onSamples: (samples: ShortArray, length: Int) -> Unit) {
        if (stopped.get() || !running.compareAndSet(false, true)) return

        if (!hasRecordPermission(context)) {
            running.set(false)
            val ex = SecurityException("RECORD_AUDIO permission not granted")
            onError?.invoke(ex)
            throw ex
        }

        val minBufferBytes =
            AudioRecord.getMinBufferSize(
                sampleRateHz,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
        if (minBufferBytes <= 0) {
            running.set(false)
            val ex = IllegalStateException("Invalid AudioRecord minBufferSize: $minBufferBytes")
            onError?.invoke(ex)
            throw ex
        }

        val bufferBytes = maxOf(minBufferBytes * 2, frameSizeSamples * 2)
        val recorder =
            try {
                createAudioRecord(bufferBytes)
            } catch (t: Throwable) {
                running.set(false)
                onError?.invoke(t)
                throw t
            }
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            running.set(false)
            val ex = IllegalStateException("Failed to initialize AudioRecord")
            onError?.invoke(ex)
            throw ex
        }

        if (stopped.get()) {
            recorder.release()
            running.set(false)
            return
        }

        audioRecord = recorder
        try {
            recorder.startRecording()
        } catch (t: Throwable) {
            recorder.release()
            audioRecord = null
            running.set(false)
            onError?.invoke(t)
            throw t
        }

        if (stopped.get()) {
            running.set(false)
            releaseRecorder()
            return
        }

        workerThread =
            thread(start = true, name = "TrimeMicAudioSource") {
                val buffer = ShortArray(frameSizeSamples)
                try {
                    while (running.get()) {
                        val read = recorder.read(buffer, 0, buffer.size)
                        if (read > 0) {
                            onSamples(buffer, read)
                        } else if (read < 0) {
                            Timber.w("AudioRecord.read returned error code: $read")
                            if (running.get()) {
                                onError?.invoke(IllegalStateException("AudioRecord read error: $read"))
                            }
                            break
                        }
                    }
                } catch (t: Throwable) {
                    if (running.get()) {
                        Timber.e(t, "MicAudioSource capture loop failed")
                        onError?.invoke(t)
                    }
                } finally {
                    running.set(false)
                    releaseRecorder()
                    onCompleted?.invoke()
                }
            }
    }

    override fun stop() {
        stopped.set(true)
        running.set(false)
        releaseRecorder()
        val threadToJoin = workerThread
        workerThread = null
        if (threadToJoin != null && threadToJoin !== Thread.currentThread()) {
            try {
                threadToJoin.join(500)
            } catch (_: InterruptedException) {
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun createAudioRecord(bufferBytes: Int): AudioRecord {
        val voiceRec =
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                sampleRateHz,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferBytes,
            )
        if (voiceRec.state == AudioRecord.STATE_INITIALIZED) {
            return voiceRec
        }
        voiceRec.release()
        return AudioRecord(
            MediaRecorder.AudioSource.MIC,
            sampleRateHz,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            bufferBytes,
        )
    }

    @Synchronized
    private fun releaseRecorder() {
        val recorder = audioRecord ?: return
        audioRecord = null
        try {
            if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                recorder.stop()
            }
        } catch (_: Throwable) {
        }
        try {
            recorder.release()
        } catch (_: Throwable) {
        }
    }

    companion object {
        fun hasRecordPermission(context: Context): Boolean = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
    }
}
