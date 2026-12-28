/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.voice

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File

/**
 * [OfflineVoiceRecognizer] backed by Vosk (`libvosk.so`) for 100% offline speech recognition.
 */
class VoskOfflineVoiceRecognizer(
    private val sampleRateHz: Float = AudioSource.DEFAULT_SAMPLE_RATE_HZ.toFloat(),
) : OfflineVoiceRecognizer {
    private val lock = Any()
    private var model: Model? = null
    private var recognizer: Recognizer? = null
    private var initializedModelPath: String? = null

    override val isInitialized: Boolean
        get() = synchronized(lock) { model != null && recognizer != null }

    override fun initialize(modelDir: File) {
        synchronized(lock) {
            require(modelDir.isDirectory) { "Vosk model directory does not exist: ${modelDir.absolutePath}" }
            val resolvedPath = modelDir.absolutePath
            if (model != null && recognizer != null && initializedModelPath == resolvedPath) {
                recognizer?.reset()
                return
            }

            releaseInternal()
            try {
                LibVosk.setLogLevel(LogLevel.WARNINGS)
            } catch (_: Throwable) {
            }

            val loadedModel = Model(resolvedPath)
            val loadedRecognizer =
                try {
                    Recognizer(loadedModel, sampleRateHz)
                } catch (t: Throwable) {
                    try {
                        loadedModel.close()
                    } catch (_: Throwable) {
                    }
                    throw t
                }
            model = loadedModel
            recognizer = loadedRecognizer
            initializedModelPath = resolvedPath
        }
    }

    override fun acceptWaveform(samples: ShortArray, length: Int): Boolean {
        synchronized(lock) {
            val active = recognizer ?: return false
            val validLen = length.coerceIn(0, samples.size)
            if (validLen == 0) return false
            return active.acceptWaveForm(samples, validLen)
        }
    }

    override fun partialResult(): String {
        synchronized(lock) {
            val active = recognizer ?: return ""
            return parsePartialJson(active.partialResult)
        }
    }

    override fun finalResult(): String {
        synchronized(lock) {
            val active = recognizer ?: return ""
            return parseResultJson(active.finalResult)
        }
    }

    /**
     * Reads the utterance result right after [acceptWaveform] returns `true`.
     */
    fun result(): String {
        synchronized(lock) {
            val active = recognizer ?: return ""
            return parseResultJson(active.result)
        }
    }

    override fun reset() {
        synchronized(lock) {
            recognizer?.reset()
        }
    }

    override fun release() {
        synchronized(lock) {
            releaseInternal()
        }
    }

    private fun releaseInternal() {
        try {
            recognizer?.close()
        } catch (_: Throwable) {
        }
        try {
            model?.close()
        } catch (_: Throwable) {
        }
        recognizer = null
        model = null
        initializedModelPath = null
    }

    companion object {
        private val CJK_INTER_CHAR_SPACES =
            Regex("""(?<=[\u4E00-\u9FFF\u3400-\u4DBF\uF900-\uFAFF])\s+(?=[\u4E00-\u9FFF\u3400-\u4DBF\uF900-\uFAFF])""")

        internal fun parseResultJson(rawJson: String): String = parseJsonField(rawJson, "text")

        internal fun parsePartialJson(rawJson: String): String = parseJsonField(rawJson, "partial")

        private fun parseJsonField(rawJson: String, field: String): String {
            if (rawJson.isBlank()) return ""
            val value =
                runCatching {
                    Json.parseToJsonElement(rawJson).jsonObject[field]?.jsonPrimitive?.contentOrNull
                }.getOrNull().orEmpty()
            return normalizeTranscript(value)
        }

        internal fun normalizeTranscript(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return ""
            return CJK_INTER_CHAR_SPACES.replace(trimmed, "")
        }
    }
}
