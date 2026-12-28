/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.voice

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioRecordingConfiguration
import android.media.MediaRecorder
import android.os.Build
import androidx.core.content.ContextCompat
import timber.log.Timber
import java.util.concurrent.Executor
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
    private val recorderLock = Any()
    private val audioManager = context.applicationContext.getSystemService(AudioManager::class.java)
    private var workerThread: Thread? = null
    private var audioRecord: AudioRecord? = null
    private var audioFocusRequest: AudioFocusRequest? = null
    private var hasAudioFocus = false
    private var recordingCallback: AudioManager.AudioRecordingCallback? = null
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

        synchronized(recorderLock) {
            audioRecord = recorder
        }
        requestAudioFocus()
        registerSilencedCallback(recorder)

        try {
            recorder.startRecording()
        } catch (t: Throwable) {
            running.set(false)
            releaseRecorder()
            onError?.invoke(t)
            throw t
        }

        if (stopped.get()) {
            running.set(false)
            releaseRecorder()
            return
        }

        workerThread =
            thread(start = true, name = "SuKeyMicAudioSource") {
                val buffer = ShortArray(frameSizeSamples)
                var consecutiveZeroReads = 0
                try {
                    while (running.get()) {
                        val read = recorder.read(buffer, 0, buffer.size)
                        if (read > 0) {
                            consecutiveZeroReads = 0
                            onSamples(buffer, read)
                        } else if (read == 0) {
                            consecutiveZeroReads++
                            if (consecutiveZeroReads >= MAX_CONSECUTIVE_ZERO_READS) {
                                Timber.w("AudioRecord.read returned 0 repeatedly; stopping capture")
                                if (running.compareAndSet(true, false)) {
                                    onError?.invoke(IllegalStateException("Microphone returned no audio frames"))
                                }
                                break
                            }
                            try {
                                Thread.sleep(10)
                            } catch (_: InterruptedException) {
                                break
                            }
                        } else {
                            Timber.w("AudioRecord.read returned error code: $read")
                            if (running.compareAndSet(true, false)) {
                                onError?.invoke(IllegalStateException("AudioRecord read error: $read"))
                            }
                            break
                        }
                    }
                } catch (t: Throwable) {
                    if (running.compareAndSet(true, false)) {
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
        // Stop recording to unblock AudioRecord.read(), without calling release()
        // concurrently while the worker thread may still be inside read().
        stopRecorderOnly()
        val threadToJoin = workerThread
        workerThread = null
        if (threadToJoin != null && threadToJoin !== Thread.currentThread()) {
            try {
                threadToJoin.join(1000)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        // Only release here if the worker thread never started or has already exited.
        if (threadToJoin == null || !threadToJoin.isAlive) {
            releaseRecorder()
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

    private fun requestAudioFocus() {
        val am = audioManager ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val attrs =
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                val req =
                    AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                        .setAudioAttributes(attrs)
                        .setOnAudioFocusChangeListener { change ->
                            if (change == AudioManager.AUDIOFOCUS_LOSS ||
                                change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
                            ) {
                                Timber.i("Lost audio focus ($change) during voice capture")
                                if (running.compareAndSet(true, false)) {
                                    stopRecorderOnly()
                                }
                            }
                        }
                        .build()
                if (am.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                    synchronized(recorderLock) {
                        audioFocusRequest = req
                        hasAudioFocus = true
                    }
                }
            } else {
                @Suppress("DEPRECATION")
                val granted =
                    am.requestAudioFocus(
                        null,
                        AudioManager.STREAM_MUSIC,
                        AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE,
                    ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
                synchronized(recorderLock) {
                    hasAudioFocus = granted
                }
            }
        }
    }

    private fun abandonAudioFocusLocked() {
        if (!hasAudioFocus) return
        hasAudioFocus = false
        val am = audioManager ?: return
        val req = audioFocusRequest
        audioFocusRequest = null
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && req != null) {
                am.abandonAudioFocusRequest(req)
            } else {
                @Suppress("DEPRECATION")
                am.abandonAudioFocus(null)
            }
        }
    }

    private fun registerSilencedCallback(recorder: AudioRecord) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val sessionId = recorder.audioSessionId
        val callback =
            object : AudioManager.AudioRecordingCallback() {
                override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>) {
                    val silenced =
                        configs.any { cfg ->
                            cfg.clientAudioSessionId == sessionId && cfg.isClientSilenced
                        }
                    if (silenced && running.compareAndSet(true, false)) {
                        Timber.w("AudioRecord silenced by another higher-priority audio client")
                        stopRecorderOnly()
                        onError?.invoke(IllegalStateException("Microphone is currently in use by another app"))
                    }
                }
            }
        runCatching {
            recorder.registerAudioRecordingCallback(Executor { it.run() }, callback)
            synchronized(recorderLock) {
                recordingCallback = callback
            }
        }
    }

    private fun stopRecorderOnly() {
        val recorder = synchronized(recorderLock) { audioRecord } ?: return
        try {
            if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                recorder.stop()
            }
        } catch (_: Throwable) {
        }
    }

    private fun releaseRecorder() {
        val recorder: AudioRecord?
        val callback: AudioManager.AudioRecordingCallback?
        synchronized(recorderLock) {
            recorder = audioRecord
            audioRecord = null
            callback = recordingCallback
            recordingCallback = null
            abandonAudioFocusLocked()
        }
        if (recorder == null) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && callback != null) {
            runCatching { recorder.unregisterAudioRecordingCallback(callback) }
        }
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
        private const val MAX_CONSECUTIVE_ZERO_READS = 50

        fun hasRecordPermission(context: Context): Boolean = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
    }
}
