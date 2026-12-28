/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.voice

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import android.view.KeyEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.osfans.trime.data.theme.ThemeLoader
import com.osfans.trime.data.theme.ThemeManager
import com.osfans.trime.ime.core.TrimeInputMethodService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class OfflineVoiceInputE2ETest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val testContext = instrumentation.context
    private val targetContext = instrumentation.targetContext

    @Test
    fun manifestHasRecordAudioAndZeroNetworkPermissions() {
        val pkgInfo =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                targetContext.packageManager.getPackageInfo(
                    targetContext.packageName,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong()),
                )
            } else {
                @Suppress("DEPRECATION")
                targetContext.packageManager.getPackageInfo(
                    targetContext.packageName,
                    PackageManager.GET_PERMISSIONS,
                )
            }
        val perms = pkgInfo.requestedPermissions?.toSet().orEmpty()
        assertTrue("Manifest must request RECORD_AUDIO", Manifest.permission.RECORD_AUDIO in perms)
        assertFalse("Manifest must NOT request INTERNET", Manifest.permission.INTERNET in perms)
    }

    @Test
    fun keyboardOfflineVoiceActionIsConfiguredInModernTheme() {
        instrumentation.runOnMainSync {
            ThemeManager.init(targetContext.resources.configuration)
        }
        val result = ThemeLoader.loadTheme("modern.trime")
        assertTrue("Expected modern.trime to load cleanly: $result", result is ThemeLoader.ThemeLoadResult.Success)
        val theme = (result as ThemeLoader.ThemeLoadResult.Success).theme
        val action = theme.resolveAction("OfflineVoice")
        assertEquals(KeyEvent.KEYCODE_FUNCTION, action.code)
        assertEquals("offline_voice", action.command)
    }

    @Test
    fun endToEndOfflineSpeechRecognitionWithVoskCommitsMandarinText() {
        val modelManager = VoiceModelManager(targetContext)
        val modelDir = modelManager.ensureModelReady()
        assertTrue("Voice model directory missing: ${modelDir.absolutePath}", modelDir.isDirectory)
        assertTrue("Voice model should report ready", modelManager.isModelReady())

        val wavBytes =
            testContext.assets.open("voice-test/test_zh.wav").use { it.readBytes() }
        assertTrue("Expected non-empty test_zh.wav fixture", wavBytes.size > 44)

        val committedTexts = mutableListOf<String>()
        val commitLatch = CountDownLatch(1)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

        lateinit var controller: VoiceInputController
        instrumentation.runOnMainSync {
            controller =
                VoiceInputController(
                    scope = scope,
                    modelDirProvider = { modelManager.ensureModelReady() },
                    recognizerFactory = { VoskOfflineVoiceRecognizer() },
                    audioSourceFactory = {
                        PcmAudioSource(
                            audioBytes = wavBytes,
                            chunkSizeSamples = 1600,
                            chunkDelayMs = 20L,
                        )
                    },
                    permissionChecker = { true },
                    onCommitText = { text ->
                        committedTexts.add(text)
                        commitLatch.countDown()
                    },
                    ioDispatcher = Dispatchers.IO,
                    autoCommitOnStop = false,
                )
            controller.startListening()
        }

        try {
            runBlocking {
                withTimeout(30_000L) {
                    // Wait for PcmAudioSource to finish streaming and settle back to Idle with committedText
                    var startedListening = false
                    while (true) {
                        val s = controller.state.value
                        if (s is VoiceInputState.Listening) {
                            startedListening = true
                        }
                        if (s is VoiceInputState.Error) {
                            throw AssertionError("VoiceInputController entered error state: ${s.error}")
                        }
                        if (startedListening && s is VoiceInputState.Idle) {
                            break
                        }
                        delay(50L)
                    }
                }
            }

            var committed = ""
            instrumentation.runOnMainSync {
                committed = controller.commitTranscript()
            }
            assertTrue("Expected commit callback latch", commitLatch.await(5, TimeUnit.SECONDS))
            Log.i("OfflineVoiceInputE2E", "Recognized offline transcript: '$committed'")
            assertTrue("Expected non-empty Chinese transcript, got '$committed'", committed.isNotBlank())
            assertEquals(listOf(committed), committedTexts)
            assertTrue(
                "Expected Mandarin characters in recognized transcript, got '$committed'",
                committed.any { it in '\u4E00'..'\u9FFF' },
            )
            assertNotNull("TrimeInputMethodService class should be accessible", TrimeInputMethodService::class.java)
        } finally {
            instrumentation.runOnMainSync {
                controller.release()
            }
            scope.cancel()
        }
    }
}
