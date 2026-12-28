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
    private val lock = Any()

    fun isModelReady(): Boolean = isDirectoryComplete(targetRootDir)

    fun ensureModelReady(): File = synchronized(lock) {
        if (isDirectoryComplete(targetRootDir)) {
            return targetRootDir
        }

        val parentDir = targetRootDir.parentFile ?: context.filesDir
        parentDir.mkdirs()

        val stagingDir = File(parentDir, "${targetRootDir.name}.staging")
        if (stagingDir.exists()) {
            stagingDir.deleteRecursively()
        }
        stagingDir.mkdirs()

        try {
            copyAssetTree(context.assets, assetModelPath, stagingDir)
            check(hasRequiredModelFiles(stagingDir)) {
                "Extracted voice model missing required files in ${stagingDir.absolutePath}"
            }
            File(stagingDir, READY_MARKER_FILE).writeText(MODEL_MARKER_VERSION)

            if (targetRootDir.exists()) {
                targetRootDir.deleteRecursively()
            }
            if (!stagingDir.renameTo(targetRootDir)) {
                stagingDir.copyRecursively(targetRootDir, overwrite = true)
                stagingDir.deleteRecursively()
            }
            Timber.i("Offline voice model ready at %s", targetRootDir.absolutePath)
            return targetRootDir
        } catch (t: Throwable) {
            stagingDir.deleteRecursively()
            throw t
        }
    }

    private fun copyAssetTree(
        assets: AssetManager,
        assetPath: String,
        destDir: File,
    ) {
        val children = assets.list(assetPath).orEmpty()
        if (children.isEmpty()) {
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

    private fun hasRequiredModelFiles(dir: File): Boolean = REQUIRED_RELATIVE_FILES.all { File(dir, it).isFile }

    companion object {
        const val DEFAULT_ASSET_MODEL_PATH = "voice-model/cn"
        const val DEFAULT_TARGET_SUBDIR = "voice-model/cn"
        private const val READY_MARKER_FILE = ".model_ready"
        private const val MODEL_MARKER_VERSION = "vosk-model-small-cn-0.22-v1"
        private val REQUIRED_RELATIVE_FILES =
            listOf(
                "conf/model.conf",
                "conf/mfcc.conf",
                "am/final.mdl",
            )
    }
}
