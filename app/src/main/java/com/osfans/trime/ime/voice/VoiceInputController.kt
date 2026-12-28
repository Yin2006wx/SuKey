/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.voice

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File

enum class VoiceError {
    PERMISSION_DENIED,
    MODEL_LOAD_FAILED,
    AUDIO_CAPTURE_FAILED,
    RECOGNIZER_FAILED,
}

sealed interface VoiceInputState {
    val committedText: String
    val partialText: String

    data class Idle(
        override val committedText: String = "",
        override val partialText: String = "",
    ) : VoiceInputState

    data class LoadingModel(
        override val committedText: String = "",
        override val partialText: String = "",
    ) : VoiceInputState

    data class Listening(
        override val committedText: String = "",
        override val partialText: String = "",
    ) : VoiceInputState

    data class Error(
        val error: VoiceError,
        override val committedText: String = "",
        override val partialText: String = "",
    ) : VoiceInputState
}

val VoiceInputState.fullText: String
    get() = VoiceInputController.appendSegment(committedText, partialText)

/**
 * Coordinates offline voice model loading, audio streaming, recognition state, and text commit.
 */
class VoiceInputController(
    private val scope: CoroutineScope,
    private val modelDirProvider: suspend () -> File,
    private val recognizerFactory: () -> OfflineVoiceRecognizer,
    private val audioSourceFactory: () -> AudioSource,
    private val permissionChecker: () -> Boolean = { true },
    private val onCommitText: (String) -> Unit,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val autoCommitOnStop: Boolean = false,
) {
    private val _state = MutableStateFlow<VoiceInputState>(VoiceInputState.Idle())
    val state: StateFlow<VoiceInputState> = _state.asStateFlow()

    private val stateLock = Any()
    private val recognitionLock = Any()
    private val initMutex = Mutex()
    private var recognizer: OfflineVoiceRecognizer? = null
    private var activeSource: AudioSource? = null
    private var startJob: Job? = null
    private var nextSessionId = 0L
    private var activeSessionId = 0L
    private var finishingSessionId = 0L

    @Volatile
    private var sessionActive = false

    @Volatile
    private var released = false

    fun toggleListening() {
        val current = synchronized(stateLock) { _state.value }
        when (current) {
            is VoiceInputState.Listening,
            is VoiceInputState.LoadingModel,
            -> stopListening()

            else -> startListening()
        }
    }

    fun toggleListeningAsync() {
        val current = synchronized(stateLock) { _state.value }
        when (current) {
            is VoiceInputState.Listening,
            is VoiceInputState.LoadingModel,
            -> stopListeningAsync()

            else -> startListening()
        }
    }

    fun startListening() {
        synchronized(stateLock) {
            if (released || sessionActive) return
        }

        val hasPermission = permissionChecker()
        var sessionId = 0L
        val job =
            synchronized(stateLock) {
                if (released || sessionActive) return
                val existingCommitted = _state.value.committedText
                if (!hasPermission) {
                    _state.value =
                        VoiceInputState.Error(
                            error = VoiceError.PERMISSION_DENIED,
                            committedText = existingCommitted,
                        )
                    return
                }

                sessionActive = true
                finishingSessionId = 0L
                sessionId = ++nextSessionId
                activeSessionId = sessionId
                _state.value = VoiceInputState.LoadingModel(committedText = existingCommitted)
                scope.launch(start = CoroutineStart.LAZY) {
                    runStartSession(sessionId)
                }.also { startJob = it }
            }

        job.start()
        if (job.isCancelled) {
            cleanupCancelledStart(sessionId)
        }
    }

    private suspend fun runStartSession(sessionId: Long) {
        val currentJob = currentCoroutineContext()[Job]
        try {
            val activeRecognizer =
                try {
                    withContext(ioDispatcher) {
                        initMutex.withLock {
                            ensureSessionActiveForStart(sessionId)

                            val dir = modelDirProvider()
                            ensureSessionActiveForStart(sessionId)

                            val existing = synchronized(stateLock) { recognizer }
                            if (existing != null) {
                                val ctx = currentCoroutineContext()
                                synchronized(recognitionLock) {
                                    val valid =
                                        synchronized(stateLock) {
                                            !released && sessionActive && activeSessionId == sessionId && ctx.isActive
                                        }
                                    if (!valid) {
                                        throw CancellationException("Voice session is no longer active")
                                    }
                                    if (!existing.isInitialized) {
                                        existing.initialize(dir)
                                    } else {
                                        existing.reset()
                                    }
                                }
                                existing
                            } else {
                                val created = recognizerFactory()
                                try {
                                    created.initialize(dir)
                                } catch (t: Throwable) {
                                    runCatching { created.release() }
                                    throw t
                                }

                                val isCoroutineActive = currentCoroutineContext().isActive
                                val published =
                                    synchronized(stateLock) {
                                        if (released || !sessionActive || activeSessionId != sessionId || !isCoroutineActive) {
                                            false
                                        } else {
                                            recognizer = created
                                            true
                                        }
                                    }
                                if (!published) {
                                    runCatching { created.release() }
                                    throw CancellationException("Voice session cancelled or released during model initialization")
                                }
                                created
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    cleanupCancelledStart(sessionId)
                    throw e
                } catch (t: Throwable) {
                    Timber.e(t, "Failed to initialize offline voice recognizer")
                    synchronized(stateLock) {
                        if (!released && sessionActive && activeSessionId == sessionId) {
                            sessionActive = false
                            activeSessionId = 0L
                            _state.value =
                                VoiceInputState.Error(
                                    error = VoiceError.MODEL_LOAD_FAILED,
                                    committedText = _state.value.committedText,
                                )
                        }
                    }
                    return
                }

            val source =
                try {
                    withContext(ioDispatcher) {
                        audioSourceFactory().also { src ->
                            if (src is ObservableAudioSource) {
                                src.setCallbacks(
                                    onCompleted = {
                                        scope.launch(ioDispatcher) {
                                            finishSession(commitIfRequested = autoCommitOnStop, expectedSessionId = sessionId)
                                        }
                                    },
                                    onError = { err ->
                                        Timber.e(err, "Audio source failed")
                                        scope.launch(ioDispatcher) {
                                            handleAudioFailure(err, expectedSessionId = sessionId)
                                        }
                                    },
                                )
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    cleanupCancelledStart(sessionId)
                    throw e
                } catch (t: Throwable) {
                    Timber.e(t, "AudioSource creation failed")
                    handleStartSourceError(
                        sessionId = sessionId,
                        source = null,
                        error = if (t is SecurityException) VoiceError.PERMISSION_DENIED else VoiceError.AUDIO_CAPTURE_FAILED,
                    )
                    return
                }

            val isCoroutineActive = currentCoroutineContext().isActive
            val readyToStart =
                synchronized(stateLock) {
                    if (released || !sessionActive || activeSessionId != sessionId || !isCoroutineActive) {
                        false
                    } else {
                        activeSource = source
                        _state.value = VoiceInputState.Listening(committedText = _state.value.committedText)
                        true
                    }
                }
            if (!readyToStart) {
                withContext(ioDispatcher) { runCatching { source.stop() } }
                cleanupCancelledStart(sessionId)
                return
            }

            try {
                withContext(ioDispatcher) {
                    source.start { samples, length ->
                        processSamples(sessionId, activeRecognizer, samples, length)
                    }
                }
                val stillActive =
                    synchronized(stateLock) {
                        !released && sessionActive && activeSessionId == sessionId && activeSource === source
                    }
                if (!stillActive) {
                    withContext(ioDispatcher) { runCatching { source.stop() } }
                }
            } catch (e: CancellationException) {
                synchronized(stateLock) {
                    if (activeSource === source) {
                        activeSource = null
                    }
                }
                withContext(ioDispatcher) { runCatching { source.stop() } }
                cleanupCancelledStart(sessionId)
                throw e
            } catch (sec: SecurityException) {
                Timber.w(sec, "Audio permission denied during capture start")
                handleStartSourceError(sessionId, source, VoiceError.PERMISSION_DENIED)
            } catch (t: Throwable) {
                Timber.e(t, "AudioSource.start failed")
                handleStartSourceError(sessionId, source, VoiceError.AUDIO_CAPTURE_FAILED)
            }
        } finally {
            synchronized(stateLock) {
                if (startJob === currentJob) {
                    startJob = null
                }
            }
        }
    }

    private suspend fun ensureSessionActiveForStart(sessionId: Long) {
        currentCoroutineContext().ensureActive()
        val valid =
            synchronized(stateLock) {
                !released && sessionActive && activeSessionId == sessionId
            }
        if (!valid) {
            throw CancellationException("Voice session is no longer active")
        }
    }

    private fun cleanupCancelledStart(sessionId: Long) {
        synchronized(stateLock) {
            if (!released && sessionActive && activeSessionId == sessionId) {
                sessionActive = false
                activeSessionId = 0L
                if (_state.value is VoiceInputState.LoadingModel) {
                    _state.value = VoiceInputState.Idle(committedText = _state.value.committedText)
                }
            }
        }
    }

    private fun handleStartSourceError(
        sessionId: Long,
        source: AudioSource?,
        error: VoiceError,
    ) {
        val shouldStop =
            synchronized(stateLock) {
                val stale = released || !sessionActive || activeSessionId != sessionId
                if (source != null && activeSource === source) {
                    activeSource = null
                }
                if (stale) {
                    false
                } else {
                    sessionActive = false
                    activeSessionId = 0L
                    _state.value =
                        VoiceInputState.Error(
                            error = error,
                            committedText = _state.value.committedText,
                        )
                    source != null
                }
            }
        if (shouldStop) {
            runCatching { source?.stop() }
        }
    }

    fun stopListening() {
        val jobToCancel: Job?
        synchronized(stateLock) {
            jobToCancel = startJob
            startJob = null
        }
        jobToCancel?.cancel()
        finishSession(commitIfRequested = autoCommitOnStop)
    }

    fun stopListeningAsync() {
        val jobToCancel: Job?
        synchronized(stateLock) {
            jobToCancel = startJob
            startJob = null
        }
        jobToCancel?.cancel()
        scope.launch(ioDispatcher) {
            finishSession(commitIfRequested = autoCommitOnStop)
        }
    }

    fun commitTranscriptAsync(onCommitted: (String) -> Unit = {}) {
        scope.launch(ioDispatcher) {
            val committed = commitTranscript()
            withContext(Dispatchers.Main) {
                onCommitted(committed)
            }
        }
    }

    fun clearTranscriptAsync() {
        scope.launch(ioDispatcher) {
            clearTranscript()
        }
    }

    fun releaseAsync() {
        scope.launch(ioDispatcher) {
            release()
        }
    }

    fun commitTranscript(): String {
        val jobToCancel: Job?
        val wasActive: Boolean
        synchronized(stateLock) {
            jobToCancel = startJob
            startJob = null
            wasActive = sessionActive
        }
        jobToCancel?.cancel()
        if (wasActive) {
            finishSession(commitIfRequested = false)
        }
        val text =
            synchronized(stateLock) {
                val currentText = _state.value.fullText
                if (currentText.isNotEmpty()) {
                    _state.value = VoiceInputState.Idle()
                }
                currentText
            }
        if (text.isNotEmpty()) {
            onCommitText(text)
        }
        return text
    }

    fun clearTranscript() {
        synchronized(recognitionLock) {
            val rec = synchronized(stateLock) { recognizer }
            try {
                rec?.reset()
            } catch (_: Throwable) {
            }
            synchronized(stateLock) {
                val current = _state.value
                _state.value =
                    when (current) {
                        is VoiceInputState.Listening -> VoiceInputState.Listening()
                        is VoiceInputState.LoadingModel -> VoiceInputState.LoadingModel()
                        is VoiceInputState.Error -> VoiceInputState.Idle()
                        is VoiceInputState.Idle -> VoiceInputState.Idle()
                    }
            }
        }
    }

    fun release() {
        val jobToCancel: Job?
        val sourceToStop: AudioSource?
        val recToRelease: OfflineVoiceRecognizer?
        synchronized(stateLock) {
            released = true
            sessionActive = false
            activeSessionId = 0L
            finishingSessionId = 0L
            jobToCancel = startJob
            startJob = null
            sourceToStop = activeSource
            activeSource = null
            recToRelease = recognizer
            recognizer = null
        }
        jobToCancel?.cancel()
        try {
            sourceToStop?.stop()
        } catch (_: Throwable) {
        }
        synchronized(recognitionLock) {
            try {
                recToRelease?.release()
            } catch (_: Throwable) {
            }
        }
    }

    private fun processSamples(
        sessionId: Long,
        activeRecognizer: OfflineVoiceRecognizer,
        samples: ShortArray,
        length: Int,
    ) {
        try {
            synchronized(recognitionLock) {
                synchronized(stateLock) {
                    if (released || !sessionActive || activeSessionId != sessionId) return
                }

                val utteranceComplete = activeRecognizer.acceptWaveform(samples, length)
                val segmentText =
                    if (utteranceComplete) {
                        if (activeRecognizer is VoskOfflineVoiceRecognizer) {
                            activeRecognizer.result()
                        } else {
                            activeRecognizer.finalResult()
                        }
                    } else {
                        activeRecognizer.partialResult()
                    }

                synchronized(stateLock) {
                    val canUpdate =
                        !released &&
                            (
                                (sessionActive && activeSessionId == sessionId) ||
                                    (!sessionActive && finishingSessionId == sessionId)
                                )
                    if (!canUpdate) return
                    val current = _state.value
                    if (current !is VoiceInputState.Listening) return

                    if (utteranceComplete) {
                        val merged = appendSegment(current.committedText, segmentText)
                        _state.value = VoiceInputState.Listening(committedText = merged, partialText = "")
                    } else {
                        _state.value =
                            VoiceInputState.Listening(
                                committedText = current.committedText,
                                partialText = segmentText,
                            )
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Timber.e(t, "Offline voice recognition failed while processing audio")
            val sourceToStop =
                synchronized(stateLock) {
                    if (released || !sessionActive || activeSessionId != sessionId) {
                        null
                    } else {
                        sessionActive = false
                        activeSessionId = 0L
                        finishingSessionId = 0L
                        val src = activeSource
                        activeSource = null
                        _state.value =
                            VoiceInputState.Error(
                                error = VoiceError.RECOGNIZER_FAILED,
                                committedText = _state.value.committedText,
                            )
                        src
                    }
                }
            try {
                sourceToStop?.stop()
            } catch (_: Throwable) {
            }
        }
    }

    private fun finishSession(
        commitIfRequested: Boolean,
        expectedSessionId: Long? = null,
    ) {
        val wasActive: Boolean
        val finishedId: Long
        val sourceToStop: AudioSource?
        val rec: OfflineVoiceRecognizer?
        synchronized(stateLock) {
            if (released) return
            if (expectedSessionId != null && (!sessionActive || activeSessionId != expectedSessionId)) {
                return
            }
            wasActive = sessionActive
            finishedId = activeSessionId
            if (wasActive) {
                sessionActive = false
                activeSessionId = 0L
                finishingSessionId = finishedId
            }
            sourceToStop = activeSource
            activeSource = null
            rec = recognizer
        }

        try {
            sourceToStop?.stop()
        } catch (_: Throwable) {
        }

        var textToCommit: String? = null
        synchronized(recognitionLock) {
            val trailing =
                if (wasActive && rec != null) {
                    runCatching { rec.finalResult() }.getOrDefault("")
                } else {
                    ""
                }

            synchronized(stateLock) {
                if (released) {
                    if (finishingSessionId == finishedId) {
                        finishingSessionId = 0L
                    }
                    return
                }
                if (wasActive) {
                    if (finishingSessionId != finishedId) {
                        return
                    }
                    finishingSessionId = 0L
                } else if (sessionActive) {
                    return
                }

                val current = _state.value
                val baseCommitted =
                    if (trailing.isNotEmpty()) {
                        appendSegment(current.committedText, trailing)
                    } else if (current.partialText.isNotEmpty()) {
                        appendSegment(current.committedText, current.partialText)
                    } else {
                        current.committedText
                    }

                if (commitIfRequested && baseCommitted.isNotEmpty()) {
                    textToCommit = baseCommitted
                    _state.value = VoiceInputState.Idle()
                } else if (current is VoiceInputState.Error) {
                    _state.value = current.copy(committedText = baseCommitted, partialText = "")
                } else {
                    _state.value = VoiceInputState.Idle(committedText = baseCommitted)
                }
            }
        }

        textToCommit?.let(onCommitText)
    }

    private fun handleAudioFailure(
        err: Throwable,
        expectedSessionId: Long,
    ) {
        val sourceToStop =
            synchronized(stateLock) {
                if (released || !sessionActive || activeSessionId != expectedSessionId) {
                    return
                }
                sessionActive = false
                activeSessionId = 0L
                finishingSessionId = 0L
                val source = activeSource
                activeSource = null
                val errorType =
                    if (err is SecurityException) {
                        VoiceError.PERMISSION_DENIED
                    } else {
                        VoiceError.AUDIO_CAPTURE_FAILED
                    }
                _state.value =
                    VoiceInputState.Error(
                        error = errorType,
                        committedText = _state.value.committedText,
                    )
                source
            }
        try {
            sourceToStop?.stop()
        } catch (_: Throwable) {
        }
    }

    companion object {
        internal fun appendSegment(existing: String, segment: String): String {
            val cleanSegment = segment.trim()
            if (cleanSegment.isEmpty()) return existing
            if (existing.isEmpty()) return cleanSegment
            val lastChar = existing.last()
            val firstChar = cleanSegment.first()
            return if (lastChar.isAsciiWordChar() && firstChar.isAsciiWordChar()) {
                "$existing $cleanSegment"
            } else {
                "$existing$cleanSegment"
            }
        }

        private fun Char.isAsciiWordChar(): Boolean = this in 'a'..'z' || this in 'A'..'Z' || this in '0'..'9'
    }
}
