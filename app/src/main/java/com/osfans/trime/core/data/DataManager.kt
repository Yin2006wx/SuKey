/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.core.data

import android.content.res.AssetManager
import androidx.core.util.AtomicFile
import com.osfans.trime.TrimeApplication
import com.osfans.trime.util.FileUtils
import com.osfans.trime.util.appContext
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.io.File
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

object DataManager {
    private const val DATA_CHECKSUMS_NAME = "checksums.json"

    private val lock = ReentrantLock()

    @Volatile
    private var lastSyncedDir: String? = null

    private val json by lazy { Json }

    private fun deserializeDataChecksums(raw: String): DataChecksums = json.decodeFromString<DataChecksums>(raw)

    private fun serializeDataChecksums(checksums: DataChecksums): String = json.encodeToString(checksums)

    // The record describes one deployed tree, and the tree's directory changes with the
    // boot mode: the device-protected files dir before the first unlock, the external
    // files dir afterwards. Keep one record per mode in the internal files dir, or a
    // normal-mode run would overwrite the direct-boot record while deploying elsewhere,
    // and the next direct boot would trust it and skip deploying its own copy.
    private val filesDir get() = TrimeApplication.getInstance().directBootAwareContext.filesDir

    private fun AssetManager.dataChecksums(): DataChecksums = open(DATA_CHECKSUMS_NAME)
        .bufferedReader()
        .use { it.readText() }
        .let { deserializeDataChecksums(it) }

    private val externalFilesDir get() = TrimeApplication.getInstance().externalFilesDir

    val sharedDataDir get() = File(externalFilesDir, "shared").also { it.mkdirs() }
    val userDataDir get() = File(externalFilesDir, "rime").also { it.mkdirs() }

    val prebuiltDataDir get() = File(sharedDataDir, "build")
    val stagingDir get() = File(userDataDir, "build")

    /**
     * Return the absolute path of the compiled config file
     * based on given resource id.
     *
     * @param resourceId usually equals the config file name without the extension
     * @return the absolute path of the compiled config file
     */
    @JvmStatic
    fun resolveDeployedResourcePath(resourceId: String): String {
        val defaultPath = File(stagingDir, "$resourceId.yaml")
        if (!defaultPath.exists()) {
            val fallbackPath = File(prebuiltDataDir, "$resourceId.yaml")
            if (fallbackPath.exists()) return fallbackPath.absolutePath
        }
        return defaultPath.absolutePath
    }

    fun sync(): Unit = lock.withLock {
        val currentFilesDir = filesDir
        val currentExternalDir = externalFilesDir
        val destChecksumsFile = File(currentFilesDir, DATA_CHECKSUMS_NAME)
        val newChecksums = appContext.assets.dataChecksums()
        if (lastSyncedDir == currentFilesDir.absolutePath && destChecksumsFile.exists()) {
            val allPresent = newChecksums.files.keys.all { File(currentExternalDir, it).exists() }
            if (allPresent) {
                return
            }
        }
        val oldChecksums =
            destChecksumsFile
                .runCatching { deserializeDataChecksums(bufferedReader().use { it.readText() }) }
                .getOrElse { DataChecksums("", emptyMap()) }

        val diffs = DataDiff.diff(oldChecksums, newChecksums)
        val missingFiles =
            if (diffs.isEmpty()) {
                newChecksums.files.keys.filter { !File(currentExternalDir, it).exists() }
            } else {
                emptyList()
            }
        if (diffs.isEmpty() && missingFiles.isEmpty() && destChecksumsFile.exists()) {
            lastSyncedDir = currentFilesDir.absolutePath
            Timber.d("Data assets already up to date")
            return
        }

        diffs.sortedByDescending { it.ordinal }.forEach {
            Timber.d("Diff: $it")
            when (it) {
                is DataDiff.CreateFile,
                is DataDiff.UpdateFile,
                -> appContext.assets.copyFile(currentExternalDir, it.path)

                is DataDiff.DeleteDir,
                is DataDiff.DeleteFile,
                -> removePath(currentExternalDir, it.path).getOrThrow()
            }
        }
        missingFiles.forEach { path ->
            Timber.d("Restoring missing asset: $path")
            appContext.assets.copyFile(currentExternalDir, path)
        }

        val atomic = AtomicFile(destChecksumsFile)
        val out = atomic.startWrite()
        try {
            out.bufferedWriter().use {
                it.write(serializeDataChecksums(newChecksums))
            }
            atomic.finishWrite(out)
        } catch (e: Exception) {
            atomic.failWrite(out)
            throw e
        }
        lastSyncedDir = currentFilesDir.absolutePath

        Timber.d("Synced!")
    }

    private fun AssetManager.copyFile(
        targetRoot: File,
        filename: String,
    ) {
        open(filename).use { i ->
            File(targetRoot, filename)
                .also { it.parentFile?.mkdirs() }
                .outputStream()
                .use { o -> i.copyTo(o) }
        }
    }

    private fun removePath(
        targetRoot: File,
        path: String,
    ) = FileUtils.delete(targetRoot.resolve(path))
}
