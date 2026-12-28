/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.benchmark

import android.app.Activity
import android.app.Instrumentation
import android.os.Build
import android.os.Bundle
import android.os.Debug
import android.util.Log
import android.widget.FrameLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.osfans.trime.core.CandidateProto
import com.osfans.trime.core.RimeKeyMapping
import com.osfans.trime.core.data.DataStorageMode
import com.osfans.trime.daemon.RimeConnection
import com.osfans.trime.daemon.RimeDaemon
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.theme.ColorManager
import com.osfans.trime.data.theme.ThemeLoader
import com.osfans.trime.data.theme.ThemeManager
import com.osfans.trime.ime.candidates.compact.CompactCandidateViewAdapter
import com.osfans.trime.ime.keyboard.Keyboard
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.ceil

@RunWith(AndroidJUnit4::class)
class RimeKernelBenchmarkTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val targetContext = instrumentation.targetContext
    private lateinit var connection: RimeConnection

    @Before
    fun setUp() {
        AppPrefs.defaultInstance().profile.dataStorageMode.setValue(DataStorageMode.APP_STORAGE)
        connection = RimeDaemon.connect(CONNECTION_NAME)
        RimeDaemon.ensureRimeStarted()

        runBlocking {
            connection.runOnReady {
                // Startup runs librime maintenance asynchronously on a worker thread; wait for it to finish
                // before invoking deploy() so exitRime() does not race with an in-flight DeployMessage.Success.
                withTimeout(30_000L) {
                    while (availableSchemata().none { it.id == "pinyin_simp" }) {
                        delay(50L)
                    }
                }
                val schemas = availableSchemata().map { it.id }
                assertTrue("Expected pinyin_simp schema to be available, got: $schemas", "pinyin_simp" in schemas)
                assertTrue("Failed to select pinyin_simp", selectSchema("pinyin_simp"))
                setRuntimeOption("ascii_mode", false)
                clearComposition()
            }
        }

        instrumentation.runOnMainSync {
            ThemeManager.init(targetContext.resources.configuration)
        }
    }

    @Test
    fun runPreEditBaselineBenchmarks() {
        val schemaLoadStats = benchmarkSchemaAndThemeLoad()
        val keystrokeStats = benchmarkKeystrokeLatency()
        val candidateBindStats = benchmarkCandidateBind()
        val memoryStats = benchmarkMemoryFootprint()

        val report =
            JSONObject().apply {
                put("timestampMs", System.currentTimeMillis())
                put("deviceAbi", Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown")
                put("sdkInt", Build.VERSION.SDK_INT)
                put("schemaId", "pinyin_simp")
                put("schemaLoad", schemaLoadStats)
                put("keystrokeLatency", keystrokeStats)
                put("candidateBind", candidateBindStats)
                put("memory", memoryStats)
            }

        val jsonString = report.toString()
        val outputFile = File(targetContext.filesDir, OUTPUT_FILE_NAME)
        outputFile.writeText(report.toString(2))
        assertTrue("Benchmark JSON file should exist at ${outputFile.absolutePath}", outputFile.isFile)
        val postEditFile = File(targetContext.filesDir, POSTEDIT_OUTPUT_FILE_NAME)
        postEditFile.writeText(report.toString(2))
        assertTrue("Post-edit benchmark JSON file should exist at ${postEditFile.absolutePath}", postEditFile.isFile)

        val line = "BENCHMARK_JSON: $jsonString"
        Log.i(TAG, line)
        println(line)
        instrumentation.sendStatus(
            Activity.RESULT_OK,
            Bundle().apply {
                putString(Instrumentation.REPORT_KEY_STREAMRESULT, "\n$line\n")
            },
        )
    }

    @Test
    fun stressTest5000KeystrokesAnd100Switches() {
        val runtime = Runtime.getRuntime()
        forceGc()
        val nativeBefore = Debug.getNativeHeapAllocatedSize()
        val jvmBefore = runtime.totalMemory() - runtime.freeMemory()

        val pinyinStream =
            buildKeystrokeStream(
                listOf("nihao", "zhongguo", "shijie", "pinyin", "shuru", "ceshi"),
                STRESS_KEYSTROKES / 2,
            )
        val shuangpinStream =
            buildKeystrokeStream(
                listOf("nihk", "vsgo", "uijx", "pnyn", "uuru", "zirjma"),
                STRESS_KEYSTROKES - STRESS_KEYSTROKES / 2,
            )

        runBlocking {
            connection.runOnReady {
                assertTrue(selectSchema("pinyin_simp"))
                setRuntimeOption("ascii_mode", false)
                for (keyVal in pinyinStream) {
                    processKey(keyVal, 0u, true)
                    if (keyVal != RimeKeyMapping.RimeKey_space && hasMenu) {
                        getCandidates(0, 5)
                    }
                }
                clearComposition()

                if (availableSchemata().any { it.id == "double_pinyin" }) {
                    assertTrue(selectSchema("double_pinyin"))
                    setRuntimeOption("ascii_mode", false)
                    for (keyVal in shuangpinStream) {
                        processKey(keyVal, 0u, true)
                        if (keyVal != RimeKeyMapping.RimeKey_space && hasMenu) {
                            getCandidates(0, 5)
                        }
                    }
                    clearComposition()
                }
            }
        }

        val themes = ThemeManager.getAllThemes().map { it.configId }.distinct()
        assertTrue("Expected at least one theme", themes.isNotEmpty())
        for (i in 0 until STRESS_SWITCHES) {
            val themeId = themes[i % themes.size]
            runBlocking {
                ThemeManager.selectTheme(themeId)
            }
            instrumentation.runOnMainSync {
                val theme = ThemeManager.activeTheme
                val schemes = theme.presetColorSchemes.keys.toList()
                if (schemes.isNotEmpty()) {
                    ColorManager.setColorScheme(schemes[i % schemes.size])
                }
                val keyboards = theme.presetKeyboards.values.toList()
                if (keyboards.isNotEmpty()) {
                    Keyboard(targetContext, theme, 1080, keyboards[i % keyboards.size])
                }
            }
        }

        forceGc()
        val nativeAfter = Debug.getNativeHeapAllocatedSize()
        val jvmAfter = runtime.totalMemory() - runtime.freeMemory()
        val nativeDeltaMb = (nativeAfter - nativeBefore) / (1024.0 * 1024.0)
        val jvmDeltaMb = (jvmAfter - jvmBefore) / (1024.0 * 1024.0)

        assertTrue(
            "Native heap growth exceeded 32 MB after stress test: ${round2(nativeDeltaMb)} MB",
            nativeDeltaMb < 32.0,
        )
        assertTrue(
            "JVM heap growth exceeded 32 MB after stress test: ${round2(jvmDeltaMb)} MB",
            jvmDeltaMb < 32.0,
        )
    }

    private fun benchmarkSchemaAndThemeLoad(): JSONObject {
        val deployStartNs = System.nanoTime()
        runBlocking {
            connection.runOnReady {
                deploy()
                selectSchema("pinyin_simp")
                setRuntimeOption("ascii_mode", false)
                clearComposition()
            }
        }
        val deployMs = (System.nanoTime() - deployStartNs) / 1_000_000.0

        val selectLatenciesNs = LongArray(SCHEMA_LOAD_RUNS)
        runBlocking {
            connection.runOnReady {
                // Warmup
                selectSchema("pinyin_simp")
                processKey('n'.code, 0u, true)
                clearComposition()

                for (i in 0 until SCHEMA_LOAD_RUNS) {
                    val startNs = System.nanoTime()
                    selectSchema("pinyin_simp")
                    setRuntimeOption("ascii_mode", false)
                    processKey('n'.code, 0u, true)
                    processKey('i'.code, 0u, true)
                    selectLatenciesNs[i] = System.nanoTime() - startNs
                    clearComposition()
                }
            }
        }

        val themeId = ThemeManager.getAllThemes().firstOrNull()?.configId ?: "trime"
        val themeLatenciesNs = LongArray(THEME_LOAD_RUNS)
        // Warmup
        ThemeLoader.loadTheme(themeId)
        for (i in 0 until THEME_LOAD_RUNS) {
            val startNs = System.nanoTime()
            val res = ThemeLoader.loadTheme(themeId)
            themeLatenciesNs[i] = System.nanoTime() - startNs
            assertTrue("ThemeLoader failed for $themeId: $res", res is ThemeLoader.ThemeLoadResult.Success)
        }

        return JSONObject().apply {
            put("deployMs", round2(deployMs))
            put("selectSchemaRuns", SCHEMA_LOAD_RUNS)
            put("selectSchemaMeanMs", round2(meanNs(selectLatenciesNs) / 1_000_000.0))
            put("selectSchemaP95Ms", round2(percentileNs(selectLatenciesNs, 0.95) / 1_000_000.0))
            put("themeId", themeId)
            put("themeLoadRuns", THEME_LOAD_RUNS)
            put("themeLoadMeanMs", round2(meanNs(themeLatenciesNs) / 1_000_000.0))
            put("themeLoadP95Ms", round2(percentileNs(themeLatenciesNs, 0.95) / 1_000_000.0))
        }
    }

    private fun benchmarkKeystrokeLatency(): JSONObject {
        val syllables =
            listOf(
                "nihao",
                "zhongguo",
                "shijie",
                "pinyin",
                "shuru",
                "ceshi",
                "diannao",
                "ruanjian",
                "xingneng",
                "gongzuo",
            )
        val warmupKeys = buildKeystrokeStream(syllables, KEYSTROKE_WARMUP)
        val measuredKeys = buildKeystrokeStream(syllables, KEYSTROKE_ITERATIONS)
        val latenciesNs = LongArray(measuredKeys.size)
        var nonEmptyCandidateCount = 0

        runBlocking {
            connection.runOnReady {
                selectSchema("pinyin_simp")
                setRuntimeOption("ascii_mode", false)
                clearComposition()

                for (keyVal in warmupKeys) {
                    processKey(keyVal, 0u, true)
                }
                clearComposition()

                for (i in measuredKeys.indices) {
                    val keyVal = measuredKeys[i]
                    val startNs = System.nanoTime()
                    processKey(keyVal, 0u, true)
                    if (keyVal != RimeKeyMapping.RimeKey_space && hasMenu) {
                        getCandidates(0, 5)
                    }
                    latenciesNs[i] = System.nanoTime() - startNs
                    if (keyVal != RimeKeyMapping.RimeKey_space && hasMenu) {
                        nonEmptyCandidateCount++
                    }
                }
                clearComposition()
            }
        }

        assertTrue(
            "Expected Rime to produce candidates during pinyin keystrokes, got $nonEmptyCandidateCount",
            nonEmptyCandidateCount > 0,
        )

        val meanUs = meanNs(latenciesNs) / 1_000.0
        val p50Us = percentileNs(latenciesNs, 0.50) / 1_000.0
        val p95Us = percentileNs(latenciesNs, 0.95) / 1_000.0
        val p99Us = percentileNs(latenciesNs, 0.99) / 1_000.0
        val maxUs = latenciesNs.max() / 1_000.0

        return JSONObject().apply {
            put("iterations", measuredKeys.size)
            put("warmupIterations", warmupKeys.size)
            put("candidateHits", nonEmptyCandidateCount)
            put("meanUs", round2(meanUs))
            put("p50Us", round2(p50Us))
            put("p95Us", round2(p95Us))
            put("p99Us", round2(p99Us))
            put("maxUs", round2(maxUs))
            put("meanMs", round3(meanUs / 1_000.0))
            put("p95Ms", round3(p95Us / 1_000.0))
        }
    }

    private fun benchmarkCandidateBind(): JSONObject {
        val latenciesNs = LongArray(CANDIDATE_BIND_ITERATIONS)
        val sampleCandidates =
            arrayOf(
                CandidateProto("你好", "ni hao", "1"),
                CandidateProto("中国", "zhong guo", "2"),
                CandidateProto("世界", "", "3"),
                CandidateProto("同文输入法", "tong wen", "4"),
                CandidateProto("自然码双拼", "shuang pin", "5"),
                CandidateProto("性能基准", "", "6"),
                CandidateProto("候选词", "hou xuan", "7"),
                CandidateProto("测试数据", "", "8"),
            )

        instrumentation.runOnMainSync {
            val scope = requireNotNull(ColorManager.currentScope()) { "ThemeScope not initialized" }
            val adapter = CompactCandidateViewAdapter(scope)
            val parent = FrameLayout(targetContext)
            val holders =
                List(VIEW_HOLDER_POOL_SIZE) {
                    adapter.createViewHolder(parent, 0)
                }

            adapter.updateLayoutParams(minWidth = 80, flexGrow = 0f)
            adapter.updateCandidates(sampleCandidates, sampleCandidates.size, highlightedIndex = 0)
            assertTrue("Expected ${sampleCandidates.size} candidates in adapter, got ${adapter.itemCount}", adapter.itemCount == sampleCandidates.size)

            for (i in 0 until CANDIDATE_BIND_WARMUP) {
                val holder = holders[i % holders.size]
                val pos = i % sampleCandidates.size
                adapter.bindViewHolder(holder, pos)
            }

            for (i in 0 until CANDIDATE_BIND_ITERATIONS) {
                val holder = holders[i % holders.size]
                val pos = i % sampleCandidates.size
                val startNs = System.nanoTime()
                adapter.bindViewHolder(holder, pos)
                latenciesNs[i] = System.nanoTime() - startNs
            }
        }

        val meanUs = meanNs(latenciesNs) / 1_000.0
        val p50Us = percentileNs(latenciesNs, 0.50) / 1_000.0
        val p95Us = percentileNs(latenciesNs, 0.95) / 1_000.0
        val p99Us = percentileNs(latenciesNs, 0.99) / 1_000.0

        return JSONObject().apply {
            put("iterations", CANDIDATE_BIND_ITERATIONS)
            put("warmupIterations", CANDIDATE_BIND_WARMUP)
            put("meanUs", round2(meanUs))
            put("p50Us", round2(p50Us))
            put("p95Us", round2(p95Us))
            put("p99Us", round2(p99Us))
        }
    }

    private fun benchmarkMemoryFootprint(): JSONObject {
        val runtime = Runtime.getRuntime()
        forceGc()
        val nativeBefore = Debug.getNativeHeapAllocatedSize()
        val jvmBefore = runtime.totalMemory() - runtime.freeMemory()

        val keystream =
            buildKeystrokeStream(
                listOf("nihao", "zhongguo", "shijie", "pinyin", "ceshi"),
                MEMORY_KEYSTROKES,
            )
        runBlocking {
            connection.runOnReady {
                selectSchema("pinyin_simp")
                setRuntimeOption("ascii_mode", false)
                for (keyVal in keystream) {
                    processKey(keyVal, 0u, true)
                }
                clearComposition()
            }
        }

        val availableThemes = ThemeManager.getAllThemes().map { it.configId }.distinct()
        assertTrue("Expected at least one theme", availableThemes.isNotEmpty())
        instrumentation.runOnMainSync {
            for (i in 0 until MEMORY_SWITCH_COUNT) {
                val theme = ThemeManager.activeTheme
                val schemes = theme.presetColorSchemes.keys.toList()
                if (schemes.isNotEmpty()) {
                    ColorManager.setColorScheme(schemes[i % schemes.size])
                }
                val keyboards = theme.presetKeyboards.values.toList()
                if (keyboards.isNotEmpty()) {
                    Keyboard(targetContext, theme, 1080, keyboards[i % keyboards.size])
                }
            }
        }
        if (availableThemes.size > 1) {
            runBlocking {
                for (i in 0 until minOf(10, MEMORY_SWITCH_COUNT)) {
                    ThemeManager.selectTheme(availableThemes[i % availableThemes.size])
                }
                ThemeManager.selectTheme(availableThemes.first())
            }
        }

        forceGc()
        val nativeAfter = Debug.getNativeHeapAllocatedSize()
        val jvmAfter = runtime.totalMemory() - runtime.freeMemory()

        return JSONObject().apply {
            put("keystrokes", keystream.size)
            put("layoutAndSchemeSwitches", MEMORY_SWITCH_COUNT)
            put("nativeHeapBeforeBytes", nativeBefore)
            put("nativeHeapAfterBytes", nativeAfter)
            put("nativeHeapDeltaBytes", nativeAfter - nativeBefore)
            put("jvmUsedBeforeBytes", jvmBefore)
            put("jvmUsedAfterBytes", jvmAfter)
            put("jvmUsedDeltaBytes", jvmAfter - jvmBefore)
        }
    }

    private fun buildKeystrokeStream(
        syllables: List<String>,
        targetCount: Int,
    ): IntArray {
        val keys = ArrayList<Int>(targetCount)
        var idx = 0
        while (keys.size < targetCount) {
            val word = syllables[idx % syllables.size]
            for (ch in word) {
                if (keys.size >= targetCount) break
                keys.add(ch.code)
            }
            if (keys.size < targetCount) {
                keys.add(RimeKeyMapping.RimeKey_space)
            }
            idx++
        }
        return keys.toIntArray()
    }

    private fun forceGc() {
        Runtime.getRuntime().gc()
        @Suppress("DEPRECATION")
        System.runFinalization()
        Thread.sleep(50)
        Runtime.getRuntime().gc()
    }

    private fun meanNs(samples: LongArray): Double {
        var sum = 0.0
        for (v in samples) sum += v.toDouble()
        return sum / samples.size
    }

    private fun percentileNs(
        samples: LongArray,
        fraction: Double,
    ): Double {
        val sorted = samples.sortedArray()
        val rank = ceil(fraction * sorted.size).toInt().coerceIn(1, sorted.size)
        return sorted[rank - 1].toDouble()
    }

    private fun round2(value: Double): Double = kotlin.math.round(value * 100.0) / 100.0

    private fun round3(value: Double): Double = kotlin.math.round(value * 1000.0) / 1000.0

    companion object {
        private const val TAG = "RimeKernelBenchmark"
        private const val CONNECTION_NAME = "benchmark"
        private const val OUTPUT_FILE_NAME = "baseline-benchmark.json"
        private const val POSTEDIT_OUTPUT_FILE_NAME = "postedit-benchmark.json"
        private const val SCHEMA_LOAD_RUNS = 10
        private const val THEME_LOAD_RUNS = 10
        private const val KEYSTROKE_WARMUP = 100
        private const val KEYSTROKE_ITERATIONS = 1200
        private const val CANDIDATE_BIND_WARMUP = 200
        private const val CANDIDATE_BIND_ITERATIONS = 1200
        private const val VIEW_HOLDER_POOL_SIZE = 12
        private const val MEMORY_KEYSTROKES = 1000
        private const val MEMORY_SWITCH_COUNT = 50
        private const val STRESS_KEYSTROKES = 5000
        private const val STRESS_SWITCHES = 100
    }
}
