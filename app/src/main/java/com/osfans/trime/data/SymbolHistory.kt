// SPDX-FileCopyrightText: 2015 - 2024 Rime community
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.data

import androidx.core.util.AtomicFile
import com.osfans.trime.TrimeApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.io.File

class SymbolHistory(
    val capacity: Int,
) : LinkedHashMap<String, String>(0, .75f, true) {
    companion object {
        const val FILE_NAME = "symbol_history"
        private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val writeMutex = Mutex()
        private val json = Json
    }

    private var loaded = false

    private val file: File by lazy {
        TrimeApplication.getInstance().directBootAwareContext.filesDir.resolve(FILE_NAME).also {
            runCatching {
                it.parentFile?.mkdirs()
                if (!it.exists()) it.createNewFile()
            }.onFailure { e -> Timber.w(e, "Failed to initialize symbol history file") }
        }
    }

    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        runCatching {
            if (!file.isFile) return
            val raw = file.readText()
            if (raw.isEmpty()) return
            val entries =
                if (raw.trimStart().startsWith("[")) {
                    runCatching { json.decodeFromString<List<String>>(raw) }
                        .getOrElse { raw.lines().filter { it.isNotBlank() } }
                } else {
                    raw.lines().filter { it.isNotBlank() }
                }
            entries.forEach { entry ->
                if (entry.isNotEmpty()) {
                    put(entry, entry)
                }
            }
        }.onFailure { Timber.w(it, "Failed to read symbol history") }
    }

    @Synchronized
    fun load() {
        ensureLoaded()
    }

    fun save() {
        val snapshot =
            synchronized(this) {
                if (!loaded) return
                values.toList()
            }
        val targetFile = file
        ioScope.launch {
            writeMutex.withLock {
                runCatching {
                    val encoded = json.encodeToString(snapshot)
                    val atomic = AtomicFile(targetFile)
                    val out = atomic.startWrite()
                    try {
                        out.bufferedWriter().use { it.write(encoded) }
                        atomic.finishWrite(out)
                    } catch (e: Exception) {
                        atomic.failWrite(out)
                        throw e
                    }
                }.onFailure { Timber.w(it, "Failed to save symbol history") }
            }
        }
    }

    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > capacity

    @Synchronized
    fun insert(s: String): String? {
        ensureLoaded()
        return put(s, s)
    }

    @Synchronized
    fun toOrderedList(): List<String> {
        ensureLoaded()
        return values.toList().reversed()
    }
}
