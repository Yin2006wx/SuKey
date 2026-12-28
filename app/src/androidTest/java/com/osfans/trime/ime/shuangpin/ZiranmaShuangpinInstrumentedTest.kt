/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.shuangpin

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.osfans.trime.core.KeyModifier
import com.osfans.trime.core.RimeKeyMapping
import com.osfans.trime.core.data.DataStorageMode
import com.osfans.trime.daemon.RimeConnection
import com.osfans.trime.daemon.RimeDaemon
import com.osfans.trime.data.prefs.AppPrefs
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ZiranmaShuangpinInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var connection: RimeConnection

    @Before
    fun setUp() {
        AppPrefs.defaultInstance().profile.dataStorageMode.setValue(DataStorageMode.APP_STORAGE)
        connection = RimeDaemon.connect(CONNECTION_NAME)
        RimeDaemon.ensureRimeStarted()

        runBlocking {
            connection.runOnReady {
                withTimeout(30_000L) {
                    while (availableSchemata().none { it.id == SCHEMA_ID }) {
                        delay(50L)
                    }
                }
                assertTrue("Expected $SCHEMA_ID schema to be available", availableSchemata().any { it.id == SCHEMA_ID })
                assertTrue("Failed to select $SCHEMA_ID", selectSchema(SCHEMA_ID))
                setRuntimeOption("ascii_mode", false)
                clearComposition()
            }
        }
    }

    @Test
    fun verify26KeyInitialsFinalsAndZeroInitials() {
        val cases =
            listOf(
                // zh / ch / sh initials -> v / i / u
                "va" to "扎",
                "vs" to "中",
                "vf" to "真",
                "ia" to "查",
                "ig" to "成",
                "ua" to "沙",
                "uh" to "上",
                // All 26-key finals
                "qq" to "秋",
                "jw" to "家",
                "gw" to "瓜",
                "ke" to "可",
                "lr" to "乱",
                "yt" to "月",
                "ly" to "领",
                "ky" to "快",
                "go" to "国",
                "kp" to "困",
                "xs" to "雄",
                "ld" to "两",
                "hd" to "黄",
                "rf" to "人",
                "fg" to "风",
                "bh" to "帮",
                "nj" to "南",
                "hk" to "好",
                "kl" to "开",
                "mz" to "美",
                "xx" to "写",
                "mc" to "秒",
                "sv" to "岁",
                "zb" to "走",
                "pn" to "品",
                "tm" to "天",
                // Zero-initials
                "aa" to "啊",
                "ai" to "爱",
                "an" to "安",
                "ah" to "昂",
                "ao" to "奥",
                "ee" to "额",
                "en" to "恩",
                "er" to "儿",
                "oo" to "哦",
                "ou" to "欧",
            )

        runBlocking {
            connection.runOnReady {
                selectSchema(SCHEMA_ID)
                setRuntimeOption("ascii_mode", false)
                for ((code, expectedChar) in cases) {
                    clearComposition()
                    for (ch in code) {
                        assertTrue("Expected processKey('$ch') handled for '$code'", processKey(ch.code, 0u, true))
                    }
                    assertTrue("Expected menu for '$code'", hasMenu)
                    val candidates = getCandidates(0, 20).map { it.text }
                    assertTrue(
                        "Expected '$expectedChar' in candidates for Ziranma '$code', got $candidates",
                        candidates.any { expectedChar in it },
                    )
                }
                clearComposition()
            }
        }
    }

    @Test
    fun verifyCommonPhrasesContinuousTypingAndShortcuts() {
        val phraseCases =
            listOf(
                "zirjma" to "自然",
                "uuru" to "输入",
                "pnyn" to "拼音",
                "dmnk" to "电脑",
                "gszo" to "工作",
                "nihk" to "你好",
                "vsgo" to "中国",
                "uijx" to "世界",
            )

        runBlocking {
            connection.runOnReady {
                selectSchema(SCHEMA_ID)
                setRuntimeOption("ascii_mode", false)

                for ((keys, expectedPhrase) in phraseCases) {
                    clearComposition()
                    for (ch in keys) {
                        assertTrue("Failed key '$ch' in '$keys'", processKey(ch.code, 0u, true))
                    }
                    val candidates = getCandidates(0, 15).map { it.text }
                    assertTrue(
                        "Expected phrase '$expectedPhrase' for '$keys', got $candidates",
                        candidates.any { expectedPhrase in it },
                    )
                }

                // Candidate selection clears composition
                clearComposition()
                for (ch in "nihk") processKey(ch.code, 0u, true)
                assertTrue("Expected selectCandidate(0) to succeed", selectCandidate(0, true))
                assertTrue("Expected rawInput empty after selection", getRawInput().isEmpty())

                // Paging forward & backward on a multi-page syllable
                clearComposition()
                processKey('n'.code, 0u, true)
                processKey('i'.code, 0u, true)
                val page1 = getCandidates(0, 7).map { it.text }
                assertTrue("Expected candidate paging forward to succeed", changeCandidatePage(false))
                assertTrue("Expected candidate paging backward to succeed", changeCandidatePage(true))
                assertTrue("Expected page1 non-empty: $page1", page1.isNotEmpty())

                // BackToPreviousSyllable (Control+BackSpace)
                clearComposition()
                for (ch in "nihk") processKey(ch.code, 0u, true)
                assertTrue("Expected rawInput 'nihk', got '${getRawInput()}'", getRawInput() == "nihk")
                processKey(RimeKeyMapping.RimeKey_BackSpace, KeyModifier.Control.modifier, true)
                val afterBack = getRawInput()
                assertTrue("Expected BackToPreviousSyllable to shorten 'nihk', got '$afterBack'", afterBack.length < 4)

                // ascii_mode toggle
                clearComposition()
                setRuntimeOption("ascii_mode", true)
                processKey('a'.code, 0u, true)
                assertFalse("Expected no Rime menu in ascii_mode", hasMenu)
                setRuntimeOption("ascii_mode", false)
                clearComposition()
            }
        }
    }

    companion object {
        private const val CONNECTION_NAME = "ziranma_test"
        private const val SCHEMA_ID = "double_pinyin"
    }
}
