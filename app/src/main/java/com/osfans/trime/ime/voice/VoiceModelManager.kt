/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.voice

import android.content.Context
import android.content.res.AssetManager
import timber.log.Timber
import java.io.File

/**
 * Extracts and verifies the bundled offline Vosk model (`assets/voice-model/cn/`) into
 * `context.filesDir/voice-model/cn/` lazily on first use with zero network calls.
 */
class VoiceModelManager(
    private val context: Context,
    private val assetModelPath: String = DEFAULT_ASSET_MODEL_PATH,
    private val targetRootDir: File = File(context.noBackupFilesDir, DEFAULT_TARGET_SUBDIR),
) {
    fun isModelReady(): Boolean = synchronized(lock) { isDirectoryComplete(targetRootDir) }

    fun invalidateReadyMarker() {
        synchronized(lock) {
            runCatching { File(targetRootDir, READY_MARKER_FILE).delete() }
        }
    }

    fun ensureModelReady(): File = synchronized(lock) {
        if (isDirectoryComplete(targetRootDir)) {
            return targetRootDir
        }

        val parentDir = targetRootDir.parentFile ?: context.noBackupFilesDir
        parentDir.mkdirs()

        val stagingDir = File(parentDir, "${targetRootDir.name}.staging")
        if (stagingDir.exists()) {
            stagingDir.deleteRecursively()
        }
        stagingDir.mkdirs()

        try {
            copyAssetTree(context.assets, assetModelPath, stagingDir, isRoot = true)
            val missingInStaging = missingRequiredModelFiles(stagingDir)
            check(missingInStaging.isEmpty()) {
                "Extracted voice model missing required files in ${stagingDir.absolutePath}: $missingInStaging"
            }

            if (targetRootDir.exists()) {
                targetRootDir.deleteRecursively()
            }
            if (!stagingDir.renameTo(targetRootDir)) {
                stagingDir.copyRecursively(targetRootDir, overwrite = true)
                stagingDir.deleteRecursively()
            }
            val missingInTarget = missingRequiredModelFiles(targetRootDir)
            check(missingInTarget.isEmpty()) {
                "Target voice model incomplete after install in ${targetRootDir.absolutePath}: $missingInTarget"
            }
            File(targetRootDir, READY_MARKER_FILE).writeText(MODEL_MARKER_VERSION)
            Timber.i("Offline voice model ready at %s", targetRootDir.absolutePath)
            return targetRootDir
        } catch (t: Throwable) {
            stagingDir.deleteRecursively()
            runCatching { File(targetRootDir, READY_MARKER_FILE).delete() }
            throw t
        }
    }

    private fun copyAssetTree(
        assets: AssetManager,
        assetPath: String,
        destDir: File,
        isRoot: Boolean = false,
    ) {
        val children = assets.list(assetPath).orEmpty()
        if (children.isEmpty()) {
            check(!isRoot) { "Bundled offline voice model assets not found at $assetPath" }
            destDir.parentFile?.mkdirs()
            assets.open(assetPath).use { input ->
                destDir.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            return
        }

        destDir.mkdirs()
        for (child in children) {
            val childAssetPath = "$assetPath/$child"
            val childDest = File(destDir, child)
            val grandchildren = assets.list(childAssetPath).orEmpty()
            if (grandchildren.isNotEmpty()) {
                copyAssetTree(assets, childAssetPath, childDest)
            } else {
                assets.open(childAssetPath).use { input ->
                    childDest.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
            }
        }
    }

    private fun isDirectoryComplete(dir: File): Boolean {
        val marker = File(dir, READY_MARKER_FILE)
        if (!marker.isFile) return false
        val version = runCatching { marker.readText().trim() }.getOrNull()
        return version == MODEL_MARKER_VERSION && hasRequiredModelFiles(dir)
    }

    private fun hasRequiredModelFiles(dir: File): Boolean = missingRequiredModelFiles(dir).isEmpty()

    companion object {
        private val lock = Any()
        const val DEFAULT_ASSET_MODEL_PATH = "voice-model/cn"
        const val DEFAULT_TARGET_SUBDIR = "voice-model/cn"
        private const val READY_MARKER_FILE = ".model_ready"
        private const val MODEL_MARKER_VERSION = "vosk-model-small-cn-0.22-v1"
        private val REQUIRED_NON_EMPTY_FILES =
            listOf(
                "conf/model.conf",
                "conf/mfcc.conf",
                "am/final.mdl",
                "graph/Gr.fst",
                "graph/HCLr.fst",
                "graph/disambig_tid.int",
                "graph/phones/word_boundary.int",
                "ivector/final.dubm",
                "ivector/final.ie",
                "ivector/final.mat",
                "ivector/global_cmvn.stats",
                "ivector/splice.conf",
            )

        // Kaldi/Vosk online_cmvn.conf is legitimately 0 bytes in vosk-model-small-cn-0.22.
        private val REQUIRED_EXIST_FILES =
            listOf(
                "ivector/online_cmvn.conf",
            )

        internal fun missingRequiredModelFiles(dir: File): List<String> = buildList {
            for (rel in REQUIRED_NON_EMPTY_FILES) {
                val f = File(dir, rel)
                if (!f.isFile || f.length() <= 0L) add(rel)
            }
            for (rel in REQUIRED_EXIST_FILES) {
                val f = File(dir, rel)
                if (!f.isFile) add(rel)
            }
        }
    }
}
