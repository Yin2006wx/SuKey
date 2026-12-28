/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.voice

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class VoiceControllerUnitTest :
    FunSpec({
        fun buildWav(
            samples: ShortArray,
            sampleRate: Int = 16_000,
            channels: Int = 1,
            bitsPerSample: Int = 16,
        ): ByteArray {
            val dataBytes = samples.size * 2
            val buf = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN)
            buf.put("RIFF".toByteArray(Charsets.US_ASCII))
            buf.putInt(36 + dataBytes)
            buf.put("WAVE".toByteArray(Charsets.US_ASCII))
            buf.put("fmt ".toByteArray(Charsets.US_ASCII))
            buf.putInt(16)
            buf.putShort(1.toShort())
            buf.putShort(channels.toShort())
            buf.putInt(sampleRate)
            buf.putInt(sampleRate * channels * bitsPerSample / 8)
            buf.putShort((channels * bitsPerSample / 8).toShort())
            buf.putShort(bitsPerSample.toShort())
            buf.put("data".toByteArray(Charsets.US_ASCII))
            buf.putInt(dataBytes)
            for (s in samples) buf.putShort(s)
            return buf.array()
        }

        class FakeRecognizer(
            private val onInitializeError: Throwable? = null,
            private val partialReply: String = "今天",
            private val finalReply: String = "今天天气真好",
            private val onBeforeInitialize: (() -> Unit)? = null,
            private val onBeforeAcceptWaveform: (() -> Unit)? = null,
            private val onRelease: (() -> Unit)? = null,
        ) : OfflineVoiceRecognizer {
            override var isInitialized: Boolean = false
                private set
            var resetCalls: Int = 0
                private set
            var releaseCalls: Int = 0
                private set
            var receivedSamples: Int = 0
                private set
            private var utteranceDone = false

            override fun initialize(modelDir: File) {
                onBeforeInitialize?.invoke()
                onInitializeError?.let { throw it }
                isInitialized = true
            }

            override fun acceptWaveform(samples: ShortArray, length: Int): Boolean {
                onBeforeAcceptWaveform?.invoke()
                receivedSamples += length
                return utteranceDone
            }

            fun markUtteranceDone() {
                utteranceDone = true
            }

            override fun partialResult(): String = partialReply

            override fun finalResult(): String = finalReply

            override fun reset() {
                resetCalls++
                utteranceDone = false
            }

            override fun release() {
                releaseCalls++
                isInitialized = false
                onRelease?.invoke()
            }
        }

        class FakeObservableAudioSource(
            private val chunks: List<ShortArray>,
            private val completeImmediately: Boolean = true,
        ) : ObservableAudioSource {
            private var onCompleted: (() -> Unit)? = null
            private var onError: ((Throwable) -> Unit)? = null
            var stopped = false
                private set

            override fun setCallbacks(
                onCompleted: (() -> Unit)?,
                onError: ((Throwable) -> Unit)?,
            ) {
                this.onCompleted = onCompleted
                this.onError = onError
            }

            override fun start(onSamples: (samples: ShortArray, length: Int) -> Unit) {
                for (chunk in chunks) {
                    onSamples(chunk, chunk.size)
                }
                if (completeImmediately) {
                    onCompleted?.invoke()
                }
            }

            override fun stop() {
                stopped = true
            }
        }

        test("PcmAudioSource parses valid 16kHz 16-bit mono WAV and raw PCM") {
            val expected = shortArrayOf(0, 1234, -5678, Short.MAX_VALUE, Short.MIN_VALUE)
            val wav = buildWav(expected)
            PcmAudioSource.parseWavOrPcm(wav).toList() shouldBe expected.toList()

            val rawOut = ByteArrayOutputStream()
            val bb = ByteBuffer.allocate(expected.size * 2).order(ByteOrder.LITTLE_ENDIAN)
            expected.forEach { bb.putShort(it) }
            rawOut.write(bb.array())
            PcmAudioSource.parseWavOrPcm(rawOut.toByteArray()).toList() shouldBe expected.toList()
        }

        test("PcmAudioSource rejects invalid sample rate, channels, and bit depth") {
            shouldThrow<IllegalArgumentException> {
                PcmAudioSource.parseWavOrPcm(buildWav(shortArrayOf(1, 2), sampleRate = 44_100))
            }
            shouldThrow<IllegalArgumentException> {
                PcmAudioSource.parseWavOrPcm(buildWav(shortArrayOf(1, 2), channels = 2))
            }
            shouldThrow<IllegalArgumentException> {
                PcmAudioSource.parseWavOrPcm(buildWav(shortArrayOf(1, 2), bitsPerSample = 8))
            }
        }

        test("PcmAudioSource streams chunks and fires onCompleted") {
            val samples = ShortArray(700) { (it % 256).toShort() }
            val source = PcmAudioSource(buildWav(samples), chunkSizeSamples = 300)
            val received = mutableListOf<Short>()
            val latch = CountDownLatch(1)
            source.setCallbacks(onCompleted = { latch.countDown() })

            source.start { chunk, len ->
                for (i in 0 until len) received.add(chunk[i])
            }

            latch.await(2, TimeUnit.SECONDS) shouldBe true
            received shouldBe samples.toList()
        }

        test("VoiceInputController transitions to PERMISSION_DENIED when permission missing") {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val controller =
                VoiceInputController(
                    scope = scope,
                    modelDirProvider = { File(".") },
                    recognizerFactory = { FakeRecognizer() },
                    audioSourceFactory = { FakeObservableAudioSource(emptyList()) },
                    permissionChecker = { false },
                    onCommitText = {},
                    ioDispatcher = Dispatchers.Unconfined,
                )

            controller.state.value shouldBe VoiceInputState.Idle()
            controller.startListening()
            val err = controller.state.value.shouldBeInstanceOf<VoiceInputState.Error>()
            err.error shouldBe VoiceError.PERMISSION_DENIED
            controller.release()
            scope.cancel()
        }

        test("VoiceInputController transitions to MODEL_LOAD_FAILED when recognizer init throws") {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val controller =
                VoiceInputController(
                    scope = scope,
                    modelDirProvider = { File(".") },
                    recognizerFactory = { FakeRecognizer(onInitializeError = IllegalStateException("missing model")) },
                    audioSourceFactory = { FakeObservableAudioSource(emptyList()) },
                    onCommitText = {},
                    ioDispatcher = Dispatchers.Unconfined,
                )

            controller.startListening()
            val err = controller.state.value.shouldBeInstanceOf<VoiceInputState.Error>()
            err.error shouldBe VoiceError.MODEL_LOAD_FAILED
            controller.release()
            scope.cancel()
        }

        test("VoiceInputController streams recognition, commits transcript, and resets cleanly") {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val commits = mutableListOf<String>()
            val fakeRecognizer = FakeRecognizer(partialReply = "你好", finalReply = "你好世界")
            val source = FakeObservableAudioSource(listOf(ShortArray(320), ShortArray(320)), completeImmediately = false)

            val controller =
                VoiceInputController(
                    scope = scope,
                    modelDirProvider = { File(".") },
                    recognizerFactory = { fakeRecognizer },
                    audioSourceFactory = { source },
                    onCommitText = { commits.add(it) },
                    ioDispatcher = Dispatchers.Unconfined,
                )

            controller.startListening()
            delay(50)
            val listening = controller.state.value.shouldBeInstanceOf<VoiceInputState.Listening>()
            listening.partialText shouldBe "你好"
            fakeRecognizer.receivedSamples shouldBe 640

            controller.stopListening()
            val idleWithText = controller.state.value.shouldBeInstanceOf<VoiceInputState.Idle>()
            idleWithText.committedText shouldBe "你好世界"

            val committed = controller.commitTranscript()
            committed shouldBe "你好世界"
            commits shouldBe listOf("你好世界")
            controller.state.value shouldBe VoiceInputState.Idle()

            // Verify clearTranscript on partial text
            controller.startListening()
            controller.state.value.shouldBeInstanceOf<VoiceInputState.Listening>()
            controller.clearTranscript()
            controller.state.value.fullText shouldBe ""
            controller.release()
            fakeRecognizer.releaseCalls shouldBe 1
            scope.cancel()
        }

        test("appendSegment joins CJK seamlessly and spaces ASCII words") {
            VoiceInputController.appendSegment("你好", "世界") shouldBe "你好世界"
            VoiceInputController.appendSegment("hello", "world") shouldBe "hello world"
            VoiceInputController.appendSegment("", "测试") shouldBe "测试"
            VoiceInputState.Listening(committedText = "hello", partialText = "world").fullText shouldBe "hello world"
            VoskOfflineVoiceRecognizer.normalizeTranscript("hello   world  你好 世界") shouldBe "hello world 你好世界"
        }

        test("VoiceModelManager accepts bundled offline model including 0-byte online_cmvn.conf") {
            val bundledModelDir = File("src/main/assets/voice-model/cn")
            if (bundledModelDir.isDirectory) {
                VoiceModelManager.missingRequiredModelFiles(bundledModelDir) shouldBe emptyList()
            }
        }

        test("cancelling during LoadingModel returns to Idle without MODEL_LOAD_FAILED") {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val initStarted = CountDownLatch(1)
            val initGate = CountDownLatch(1)
            val releasedLatch = CountDownLatch(1)
            val observedStates = Collections.synchronizedList(mutableListOf<VoiceInputState>())

            val fakeRecognizer =
                FakeRecognizer(
                    onBeforeInitialize = {
                        initStarted.countDown()
                        initGate.await(5, TimeUnit.SECONDS)
                    },
                    onRelease = { releasedLatch.countDown() },
                )

            val controller =
                VoiceInputController(
                    scope = scope,
                    modelDirProvider = { File(".") },
                    recognizerFactory = { fakeRecognizer },
                    audioSourceFactory = { FakeObservableAudioSource(emptyList()) },
                    onCommitText = {},
                    ioDispatcher = Dispatchers.IO,
                )

            val collectorJob =
                scope.launch(Dispatchers.Unconfined) {
                    controller.state.collect { observedStates.add(it) }
                }

            try {
                controller.startListening()
                initStarted.await(2, TimeUnit.SECONDS) shouldBe true
                controller.state.value.shouldBeInstanceOf<VoiceInputState.LoadingModel>()

                controller.stopListening()
                controller.state.value shouldBe VoiceInputState.Idle()

                initGate.countDown()
                releasedLatch.await(2, TimeUnit.SECONDS) shouldBe true
                delay(50)

                controller.state.value shouldBe VoiceInputState.Idle()
                observedStates.none {
                    it is VoiceInputState.Error && it.error == VoiceError.MODEL_LOAD_FAILED
                } shouldBe true
            } finally {
                initGate.countDown()
                collectorJob.cancel()
                controller.release()
                scope.cancel()
            }
        }

        test("concurrent stopListening during acceptWaveform keeps final state Idle") {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val acceptStarted = CountDownLatch(1)
            val acceptGate = CountDownLatch(1)
            val sourceStopped = CountDownLatch(1)
            val sourceFinished = CountDownLatch(1)

            val fakeRecognizer =
                FakeRecognizer(
                    partialReply = "你好",
                    finalReply = "你好",
                    onBeforeAcceptWaveform = {
                        acceptStarted.countDown()
                        acceptGate.await(5, TimeUnit.SECONDS)
                    },
                )

            val blockingSource =
                object : AudioSource {
                    private val stopLatch = CountDownLatch(1)

                    override fun start(onSamples: (samples: ShortArray, length: Int) -> Unit) {
                        try {
                            onSamples(ShortArray(320), 320)
                            stopLatch.await(5, TimeUnit.SECONDS)
                        } finally {
                            sourceFinished.countDown()
                        }
                    }

                    override fun stop() {
                        sourceStopped.countDown()
                        stopLatch.countDown()
                    }
                }

            val controller =
                VoiceInputController(
                    scope = scope,
                    modelDirProvider = { File(".") },
                    recognizerFactory = { fakeRecognizer },
                    audioSourceFactory = { blockingSource },
                    onCommitText = {},
                    ioDispatcher = Dispatchers.IO,
                )

            try {
                controller.startListening()
                acceptStarted.await(2, TimeUnit.SECONDS) shouldBe true
                controller.state.value.shouldBeInstanceOf<VoiceInputState.Listening>()

                val stopThread = thread { controller.stopListening() }
                sourceStopped.await(2, TimeUnit.SECONDS) shouldBe true
                delay(20)

                acceptGate.countDown()
                stopThread.join(2000)
                stopThread.isAlive shouldBe false
                sourceFinished.await(2, TimeUnit.SECONDS) shouldBe true
                delay(50)

                val idle = controller.state.value.shouldBeInstanceOf<VoiceInputState.Idle>()
                idle.committedText shouldBe "你好"
            } finally {
                acceptGate.countDown()
                controller.release()
                scope.cancel()
            }
        }

        test("commitTranscript and release during LoadingModel prevent recognizer and source leaks") {
            // 1) Rapid startListening -> commitTranscript -> startListening while initialize is blocked
            val scope1 = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val rec1InitStarted = CountDownLatch(1)
            val rec1InitGate = CountDownLatch(1)
            val rec1Released = CountDownLatch(1)
            val rec2InitStarted = CountDownLatch(1)
            val source2Started = CountDownLatch(1)
            val recCount = AtomicInteger(0)
            val createdSourceCount = AtomicInteger(0)
            val startedSourceCount = AtomicInteger(0)
            val activeSourceCount = AtomicInteger(0)

            val controller1 =
                VoiceInputController(
                    scope = scope1,
                    modelDirProvider = { File(".") },
                    recognizerFactory = {
                        if (recCount.getAndIncrement() == 0) {
                            FakeRecognizer(
                                onBeforeInitialize = {
                                    rec1InitStarted.countDown()
                                    rec1InitGate.await(5, TimeUnit.SECONDS)
                                },
                                onRelease = { rec1Released.countDown() },
                            )
                        } else {
                            FakeRecognizer(
                                onBeforeInitialize = { rec2InitStarted.countDown() },
                            )
                        }
                    },
                    audioSourceFactory = {
                        createdSourceCount.incrementAndGet()
                        object : AudioSource {
                            private val stopLatch = CountDownLatch(1)
                            private val stopped = AtomicBoolean(false)

                            override fun start(onSamples: (samples: ShortArray, length: Int) -> Unit) {
                                startedSourceCount.incrementAndGet()
                                activeSourceCount.incrementAndGet()
                                source2Started.countDown()
                                stopLatch.await(5, TimeUnit.SECONDS)
                            }

                            override fun stop() {
                                if (stopped.compareAndSet(false, true)) {
                                    activeSourceCount.decrementAndGet()
                                }
                                stopLatch.countDown()
                            }
                        }
                    },
                    onCommitText = {},
                    ioDispatcher = Dispatchers.IO,
                )

            try {
                controller1.startListening()
                rec1InitStarted.await(2, TimeUnit.SECONDS) shouldBe true
                controller1.state.value.shouldBeInstanceOf<VoiceInputState.LoadingModel>()

                controller1.commitTranscript() shouldBe ""
                controller1.startListening()

                rec1InitGate.countDown()
                rec1Released.await(2, TimeUnit.SECONDS) shouldBe true
                rec2InitStarted.await(2, TimeUnit.SECONDS) shouldBe true
                source2Started.await(2, TimeUnit.SECONDS) shouldBe true

                createdSourceCount.get() shouldBe 1
                startedSourceCount.get() shouldBe 1
                activeSourceCount.get() shouldBe 1
                controller1.state.value.shouldBeInstanceOf<VoiceInputState.Listening>()

                controller1.release()
                activeSourceCount.get() shouldBe 0
            } finally {
                rec1InitGate.countDown()
                controller1.release()
                scope1.cancel()
            }

            // 2) release() while initialize() is blocked releases created recognizer and never starts AudioSource
            val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val initStarted = CountDownLatch(1)
            val initGate = CountDownLatch(1)
            val releasedLatch = CountDownLatch(1)
            val sourceFactoryCalls = AtomicInteger(0)
            val sourceStartCalls = AtomicInteger(0)

            val inflightRecognizer =
                FakeRecognizer(
                    onBeforeInitialize = {
                        initStarted.countDown()
                        initGate.await(5, TimeUnit.SECONDS)
                    },
                    onRelease = { releasedLatch.countDown() },
                )

            val controller2 =
                VoiceInputController(
                    scope = scope2,
                    modelDirProvider = { File(".") },
                    recognizerFactory = { inflightRecognizer },
                    audioSourceFactory = {
                        sourceFactoryCalls.incrementAndGet()
                        object : AudioSource {
                            override fun start(onSamples: (samples: ShortArray, length: Int) -> Unit) {
                                sourceStartCalls.incrementAndGet()
                            }

                            override fun stop() = Unit
                        }
                    },
                    onCommitText = {},
                    ioDispatcher = Dispatchers.IO,
                )

            try {
                controller2.startListening()
                initStarted.await(2, TimeUnit.SECONDS) shouldBe true

                controller2.release()
                initGate.countDown()
                releasedLatch.await(2, TimeUnit.SECONDS) shouldBe true
                delay(50)

                inflightRecognizer.releaseCalls shouldBe 1
                sourceFactoryCalls.get() shouldBe 0
                sourceStartCalls.get() shouldBe 0
            } finally {
                initGate.countDown()
                controller2.release()
                scope2.cancel()
            }
        }
    })
