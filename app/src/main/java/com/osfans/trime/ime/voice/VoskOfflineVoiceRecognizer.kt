/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.voice

import android.content.ComponentCallbacks2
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
 * Ref-counted warm cache for loaded Vosk [Model] instances so reopening the voice page
 * is near-instant while still releasing native memory under system memory pressure.
 */
object VoskModelCache {
    internal class Entry(
        val path: String,
        val model: Model,
        var refCount: Int = 0,
        var evicted: Boolean = false,
    )

    private val lock = Any()
    private val entries = mutableMapOf<String, Entry>()

    internal fun acquire(
        modelPath: String,
        onLoadFailure: (() -> Unit)? = null,
    ): Entry = synchronized(lock) {
        val existing = entries[modelPath]
        if (existing != null && !existing.evicted) {
            existing.refCount++
            return existing
        }

        // Evict stale unused entries for other paths before loading a new model.
        val iterator = entries.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next().value
            if (entry.path != modelPath) {
                entry.evicted = true
                if (entry.refCount <= 0) {
                    runCatching { entry.model.close() }
                    iterator.remove()
                }
            }
        }

        val loaded =
            try {
                Model(modelPath)
            } catch (t: Throwable) {
                onLoadFailure?.invoke()
                throw t
            }
        val created = Entry(path = modelPath, model = loaded, refCount = 1)
        entries[modelPath] = created
        created
    }

    internal fun release(entry: Entry) {
        synchronized(lock) {
            entry.refCount = (entry.refCount - 1).coerceAtLeast(0)
            if (entry.refCount == 0 && entry.evicted) {
                if (entries[entry.path] === entry) {
                    entries.remove(entry.path)
                }
                runCatching { entry.model.close() }
            }
        }
    }

    fun trimMemory(level: Int) {
        if (level < ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) return
        evictAll()
    }

    fun evictAll() {
        synchronized(lock) {
            val iterator = entries.entries.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next().value
                entry.evicted = true
                if (entry.refCount <= 0) {
                    runCatching { entry.model.close() }
                    iterator.remove()
                }
            }
        }
    }
}

/**
 * [OfflineVoiceRecognizer] backed by Vosk (`libvosk.so`) for 100% offline speech recognition.
 */
class VoskOfflineVoiceRecognizer(
    private val sampleRateHz: Float = AudioSource.DEFAULT_SAMPLE_RATE_HZ.toFloat(),
    private val onModelLoadFailure: (() -> Unit)? = null,
) : OfflineVoiceRecognizer {
    private val lock = Any()
    private var modelEntry: VoskModelCache.Entry? = null
    private var recognizer: Recognizer? = null
    private var initializedModelPath: String? = null

    override val isInitialized: Boolean
        get() = synchronized(lock) { modelEntry != null && recognizer != null }

    override fun initialize(modelDir: File) {
        synchronized(lock) {
            require(modelDir.isDirectory) { "Vosk model directory does not exist: ${modelDir.absolutePath}" }
            val resolvedPath = modelDir.absolutePath
            if (modelEntry != null && recognizer != null && initializedModelPath == resolvedPath) {
                recognizer?.reset()
                return
            }

            releaseInternal()
            try {
                LibVosk.setLogLevel(LogLevel.WARNINGS)
            } catch (_: Throwable) {
            }

            val loadedEntry = VoskModelCache.acquire(resolvedPath, onModelLoadFailure)
            val loadedRecognizer =
                try {
                    Recognizer(loadedEntry.model, sampleRateHz)
                } catch (t: Throwable) {
                    VoskModelCache.release(loadedEntry)
                    throw t
                }
            modelEntry = loadedEntry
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
        val entry = modelEntry
        recognizer = null
        modelEntry = null
        initializedModelPath = null
        if (entry != null) {
            VoskModelCache.release(entry)
        }
    }

    companion object {
        private val CJK_INTER_CHAR_SPACES =
            Regex("""(?<=[\u4E00-\u9FFF\u3400-\u4DBF\uF900-\uFAFF])\s+(?=[\u4E00-\u9FFF\u3400-\u4DBF\uF900-\uFAFF])""")
        private val MULTI_WHITESPACE = Regex("""\s{2,}""")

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
            val noCjkSpaces = CJK_INTER_CHAR_SPACES.replace(trimmed, "")
            return MULTI_WHITESPACE.replace(noCjkSpaces, " ")
        }
    }
}
