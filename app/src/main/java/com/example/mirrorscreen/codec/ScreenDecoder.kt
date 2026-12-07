package com.example.mirrorscreen.codec

import android.media.MediaCodec
import android.media.MediaFormat
import android.view.Surface
import com.example.mirrorscreen.network.Protocol
import java.io.IOException
import java.nio.ByteBuffer

class ScreenDecoder(
    private val surface: Surface
) {

    private var mediaCodec: MediaCodec? = null
    @Volatile
    private var isConfigured = false
    @Volatile
    private var isRunning = false
    private var renderThread: Thread? = null

    fun start() {
        if (isRunning) return
        isRunning = true
        renderThread = Thread({ drainDecoder() }, "ScreenDecoderThread").apply { start() }
    }

    private fun initDecoder(configData: ByteArray? = null, width: Int = 1080, height: Int = 1920) {
        try {
            mediaCodec?.stop()
            mediaCodec?.release()
        } catch (e: Exception) {
            e.printStackTrace()
        }

        try {
            val mimeType = MediaFormat.MIMETYPE_VIDEO_AVC
            val format = MediaFormat.createVideoFormat(mimeType, width, height)

            if (configData != null && configData.isNotEmpty()) {
                val spsPps = extractSpsPps(configData)
                if (spsPps != null) {
                    format.setByteBuffer("csd-0", spsPps.first)
                    format.setByteBuffer("csd-1", spsPps.second)
                } else {
                    format.setByteBuffer("csd-0", ByteBuffer.wrap(configData))
                }
            }

            val codec = MediaCodec.createDecoderByType(mimeType)
            codec.configure(format, surface, null, 0)
            codec.start()
            mediaCodec = codec
            isConfigured = true
        } catch (e: Exception) {
            e.printStackTrace()
            isConfigured = false
        }
    }

    fun decodeFrame(packet: Protocol.FramePacket) {
        if (!isRunning) return

        // Handle SPS / PPS Config Buffer
        if ((packet.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
            initDecoder(configData = packet.data)
            return
        }

        // If decoder is not configured yet, try fallback initialization
        if (!isConfigured || mediaCodec == null) {
            initDecoder()
        }

        val codec = mediaCodec ?: return
        if (!isConfigured) return

        try {
            val inputBufferIndex = codec.dequeueInputBuffer(10_000)
            if (inputBufferIndex >= 0) {
                val inputBuffer = codec.getInputBuffer(inputBufferIndex)
                if (inputBuffer != null) {
                    inputBuffer.clear()
                    inputBuffer.put(packet.data)
                    codec.queueInputBuffer(
                        inputBufferIndex,
                        0,
                        packet.data.size,
                        packet.presentationTimeUs,
                        packet.flags
                    )
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun drainDecoder() {
        val bufferInfo = MediaCodec.BufferInfo()

        while (isRunning) {
            val codec = mediaCodec
            if (codec == null || !isConfigured) {
                try {
                    Thread.sleep(10)
                } catch (e: Exception) {
                    break
                }
                continue
            }

            try {
                val outputBufferIndex = codec.dequeueOutputBuffer(bufferInfo, 10_000)
                if (outputBufferIndex >= 0) {
                    // Release output buffer and render immediately onto Surface
                    codec.releaseOutputBuffer(outputBufferIndex, true)
                }
            } catch (e: Exception) {
                if (!isRunning) break
                e.printStackTrace()
            }
        }
    }

    private fun extractSpsPps(configData: ByteArray): Pair<ByteBuffer, ByteBuffer>? {
        try {
            val startCodes = mutableListOf<Int>()
            for (i in 0 until configData.size - 3) {
                if (configData[i] == 0.toByte() && configData[i + 1] == 0.toByte()) {
                    if (configData[i + 2] == 1.toByte()) {
                        startCodes.add(i)
                    } else if (configData[i + 2] == 0.toByte() && i + 3 < configData.size && configData[i + 3] == 1.toByte()) {
                        startCodes.add(i)
                    }
                }
            }
            if (startCodes.size >= 2) {
                val spsBytes = configData.copyOfRange(startCodes[0], startCodes[1])
                val ppsBytes = configData.copyOfRange(startCodes[1], configData.size)
                return Pair(ByteBuffer.wrap(spsBytes), ByteBuffer.wrap(ppsBytes))
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return null
    }

    fun stop() {
        isRunning = false
        try {
            renderThread?.join(500)
        } catch (e: Exception) {
            e.printStackTrace()
        }
        renderThread = null

        try {
            mediaCodec?.stop()
            mediaCodec?.release()
        } catch (e: Exception) {
            e.printStackTrace()
        }
        mediaCodec = null
        isConfigured = false
    }
}
