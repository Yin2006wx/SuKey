/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.voice

import java.io.File

/**
 * Abstraction over an offline speech recognition engine operating on 16 kHz mono PCM frames.
 */
interface OfflineVoiceRecognizer {
    val isInitialized: Boolean

    fun initialize(modelDir: File)

    fun acceptWaveform(samples: ShortArray, length: Int): Boolean

    fun partialResult(): String

    fun finalResult(): String

    fun reset()

    fun release()
}
