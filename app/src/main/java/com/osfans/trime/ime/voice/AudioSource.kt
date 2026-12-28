/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.voice

/**
 * Source of 16-bit signed mono PCM audio frames for offline speech recognition.
 */
interface AudioSource {
    val sampleRateHz: Int
        get() = DEFAULT_SAMPLE_RATE_HZ

    /**
     * Begins delivering PCM sample frames to [onSamples].
     */
    fun start(onSamples: (samples: ShortArray, length: Int) -> Unit)

    /**
     * Stops audio capture or streaming and releases underlying resources.
     */
    fun stop()

    companion object {
        const val DEFAULT_SAMPLE_RATE_HZ = 16_000
    }
}

/**
 * Optional lifecycle callbacks supported by finite or asynchronous [AudioSource] implementations.
 */
interface ObservableAudioSource : AudioSource {
    fun setCallbacks(
        onCompleted: (() -> Unit)? = null,
        onError: ((Throwable) -> Unit)? = null,
    )
}
