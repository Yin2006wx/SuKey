/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.voice

import java.io.File
import java.io.InputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Deterministic 16 kHz, 16-bit mono PCM / WAV [AudioSource] for offline testing and playback.
 *
 * Accepts either a RIFF/WAVE container (validating 16-bit mono PCM at [sampleRateHz]) or raw
 * little-endian 16-bit signed PCM bytes.
 */
class PcmAudioSource(
    private val audioBytes: ByteArray,
    override val sampleRateHz: Int = AudioSource.DEFAULT_SAMPLE_RATE_HZ,
    private val chunkSizeSamples: Int = 3_200,
    private val chunkDelayMs: Long = 0L,
) : ObservableAudioSource {
    constructor(
        file: File,
        sampleRateHz: Int = AudioSource.DEFAULT_SAMPLE_RATE_HZ,
        chunkSizeSamples: Int = 3_200,
        chunkDelayMs: Long = 0L,
    ) : this(file.readBytes(), sampleRateHz, chunkSizeSamples, chunkDelayMs)

    constructor(
        inputStream: InputStream,
        sampleRateHz: Int = AudioSource.DEFAULT_SAMPLE_RATE_HZ,
        chunkSizeSamples: Int = 3_200,
        chunkDelayMs: Long = 0L,
    ) : this(inputStream.use { it.readBytes() }, sampleRateHz, chunkSizeSamples, chunkDelayMs)

    private val running = AtomicBoolean(false)
    private var workerThread: Thread? = null
    private var onCompleted: (() -> Unit)? = null
    private var onError: ((Throwable) -> Unit)? = null

    override fun setCallbacks(
        onCompleted: (() -> Unit)?,
        onError: ((Throwable) -> Unit)?,
    ) {
        this.onCompleted = onCompleted
        this.onError = onError
    }

    override fun start(onSamples: (samples: ShortArray, length: Int) -> Unit) {
        if (!running.compareAndSet(false, true)) return

        val samples =
            try {
                parseWavOrPcm(audioBytes, expectedSampleRateHz = sampleRateHz)
            } catch (t: Throwable) {
                running.set(false)
                onError?.invoke(t)
                throw t
            }

        workerThread =
            thread(start = true, name = "TrimePcmAudioSource") {
                var stoppedEarly = false
                try {
                    val effectiveChunkSize = chunkSizeSamples.coerceAtLeast(1)
                    var offset = 0
                    while (running.get() && offset < samples.size) {
                        val count = minOf(effectiveChunkSize, samples.size - offset)
                        val chunk = samples.copyOfRange(offset, offset + count)
                        onSamples(chunk, count)
                        offset += count
                        if (chunkDelayMs > 0L && running.get() && offset < samples.size) {
                            Thread.sleep(chunkDelayMs)
                        }
                    }
                    stoppedEarly = !running.get() && offset < samples.size
                } catch (_: InterruptedException) {
                    stoppedEarly = true
                } catch (t: Throwable) {
                    if (running.get()) {
                        onError?.invoke(t)
                    }
                    stoppedEarly = true
                } finally {
                    running.set(false)
                    if (!stoppedEarly) {
                        onCompleted?.invoke()
                    }
                }
            }
    }

    override fun stop() {
        running.set(false)
        val threadToJoin = workerThread
        workerThread = null
        if (threadToJoin != null && threadToJoin !== Thread.currentThread()) {
            threadToJoin.interrupt()
            try {
                threadToJoin.join(500)
            } catch (_: InterruptedException) {
            }
        }
    }

    companion object {
        private const val WAV_PCM_FORMAT = 1
        private const val WAV_MONO_CHANNELS = 1
        private const val WAV_BITS_PER_SAMPLE = 16

        /**
         * Decodes a RIFF/WAVE or raw little-endian 16-bit mono PCM byte array into [ShortArray].
         */
        fun parseWavOrPcm(
            bytes: ByteArray,
            expectedSampleRateHz: Int = AudioSource.DEFAULT_SAMPLE_RATE_HZ,
        ): ShortArray {
            if (isRiffWave(bytes)) {
                return parseWav(bytes, expectedSampleRateHz)
            }
            return decodeLittleEndianPcm16(bytes, 0, bytes.size - (bytes.size and 1))
        }

        fun isRiffWave(bytes: ByteArray): Boolean = bytes.size >= 12 &&
            bytes[0] == 'R'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() &&
            bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() &&
            bytes[9] == 'A'.code.toByte() &&
            bytes[10] == 'V'.code.toByte() &&
            bytes[11] == 'E'.code.toByte()

        private fun parseWav(
            bytes: ByteArray,
            expectedSampleRateHz: Int,
        ): ShortArray {
            var offset = 12
            var foundFmt = false
            var dataStart = -1
            var dataLength = 0

            while (offset + 8 <= bytes.size) {
                val chunkId =
                    String(
                        byteArrayOf(bytes[offset], bytes[offset + 1], bytes[offset + 2], bytes[offset + 3]),
                        Charsets.US_ASCII,
                    )
                val rawChunkSize = readUInt32LE(bytes, offset + 4)
                val payloadStart = offset + 8
                val available = (bytes.size - payloadStart).toLong().coerceAtLeast(0L)
                val chunkSize = rawChunkSize.coerceAtMost(available).toInt()

                when (chunkId) {
                    "fmt " -> {
                        require(chunkSize >= 16) { "Invalid WAV fmt chunk size: $chunkSize" }
                        val audioFormat = readUInt16LE(bytes, payloadStart)
                        val channels = readUInt16LE(bytes, payloadStart + 2)
                        val sampleRate = readUInt32LE(bytes, payloadStart + 4).toInt()
                        val bitsPerSample = readUInt16LE(bytes, payloadStart + 14)

                        require(audioFormat == WAV_PCM_FORMAT) {
                            "Unsupported WAV audio format: $audioFormat (expected PCM=1)"
                        }
                        require(channels == WAV_MONO_CHANNELS) {
                            "Unsupported WAV channel count: $channels (expected mono=1)"
                        }
                        require(sampleRate == expectedSampleRateHz) {
                            "Unsupported WAV sample rate: $sampleRate Hz (expected $expectedSampleRateHz Hz)"
                        }
                        require(bitsPerSample == WAV_BITS_PER_SAMPLE) {
                            "Unsupported WAV bit depth: $bitsPerSample (expected 16-bit)"
                        }
                        foundFmt = true
                    }

                    "data" -> {
                        dataStart = payloadStart
                        dataLength = chunkSize
                    }
                }

                val paddedSize = chunkSize + (chunkSize and 1)
                offset = payloadStart + paddedSize
            }

            require(foundFmt) { "WAV header missing fmt chunk" }
            require(dataStart >= 0) { "WAV header missing data chunk" }
            return decodeLittleEndianPcm16(bytes, dataStart, dataLength - (dataLength and 1))
        }

        private fun decodeLittleEndianPcm16(
            bytes: ByteArray,
            offset: Int,
            lengthBytes: Int,
        ): ShortArray {
            if (lengthBytes <= 0) return ShortArray(0)
            val sampleCount = lengthBytes / 2
            return ShortArray(sampleCount) { i ->
                val idx = offset + i * 2
                val lo = bytes[idx].toInt() and 0xFF
                val hi = bytes[idx + 1].toInt() shl 8
                (hi or lo).toShort()
            }
        }

        private fun readUInt16LE(bytes: ByteArray, offset: Int): Int {
            val b0 = bytes[offset].toInt() and 0xFF
            val b1 = bytes[offset + 1].toInt() and 0xFF
            return b0 or (b1 shl 8)
        }

        private fun readUInt32LE(bytes: ByteArray, offset: Int): Long {
            val b0 = bytes[offset].toLong() and 0xFFL
            val b1 = bytes[offset + 1].toLong() and 0xFFL
            val b2 = bytes[offset + 2].toLong() and 0xFFL
            val b3 = bytes[offset + 3].toLong() and 0xFFL
            return b0 or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)
        }
    }
}
