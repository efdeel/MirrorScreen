package com.example.mirrorscreen.codec

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Build
import android.os.Bundle
import android.view.Surface
import java.io.IOException

class ScreenEncoder(
    val width: Int,
    val height: Int,
    val bitrate: Int = 3_500_000, // 3.5 Mbps
    val frameRate: Int = 30,
    private val onFrameEncoded: (data: ByteArray, ptsUs: Long, flags: Int) -> Unit
) {

    private var mediaCodec: MediaCodec? = null
    private var inputSurface: Surface? = null
    @Volatile
    private var isRunning = false
    private var encodeThread: Thread? = null

    // Cache latest SPS/PPS buffer
    @Volatile
    var configBuffer: ByteArray? = null
        private set

    fun getInputSurface(): Surface {
        return inputSurface ?: throw IllegalStateException("Encoder not initialized")
    }

    fun start() {
        if (isRunning) return

        val mimeType = MediaFormat.MIMETYPE_VIDEO_AVC
        val format = MediaFormat.createVideoFormat(mimeType, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            setInteger(MediaFormat.KEY_FRAME_RATE, frameRate)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1) // Keyframe every 1 second
            setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)

            // Force repeating static frames every 100ms so screen doesn't freeze or stay black
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
                setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000L) // 100ms in microseconds
            }
        }

        try {
            val codec = MediaCodec.createEncoderByType(mimeType)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            inputSurface = codec.createInputSurface()
            codec.start()
            mediaCodec = codec
            isRunning = true

            encodeThread = Thread({ drainEncoder() }, "ScreenEncoderThread").apply { start() }
        } catch (e: Exception) {
            e.printStackTrace()
            stop()
            throw IOException("Failed to start ScreenEncoder: ${e.message}")
        }
    }

    fun requestKeyFrame() {
        try {
            val params = Bundle().apply {
                putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
            }
            mediaCodec?.setParameters(params)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun drainEncoder() {
        val codec = mediaCodec ?: return
        val bufferInfo = MediaCodec.BufferInfo()

        while (isRunning) {
            try {
                val outputBufferIndex = codec.dequeueOutputBuffer(bufferInfo, 10_000)
                if (outputBufferIndex >= 0) {
                    val outputBuffer = codec.getOutputBuffer(outputBufferIndex)
                    if (outputBuffer != null && bufferInfo.size > 0) {
                        outputBuffer.position(bufferInfo.offset)
                        outputBuffer.limit(bufferInfo.offset + bufferInfo.size)

                        val outData = ByteArray(bufferInfo.size)
                        outputBuffer.get(outData)

                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                            // SPS / PPS config frame
                            configBuffer = outData
                        }

                        onFrameEncoded(outData, bufferInfo.presentationTimeUs, bufferInfo.flags)
                    }

                    codec.releaseOutputBuffer(outputBufferIndex, false)

                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        break
                    }
                }
            } catch (e: Exception) {
                if (!isRunning) break
                e.printStackTrace()
            }
        }
    }

    fun stop() {
        isRunning = false
        try {
            encodeThread?.join(500)
        } catch (e: Exception) {
            e.printStackTrace()
        }
        encodeThread = null

        try {
            mediaCodec?.stop()
            mediaCodec?.release()
        } catch (e: Exception) {
            e.printStackTrace()
        }
        mediaCodec = null

        try {
            inputSurface?.release()
        } catch (e: Exception) {
            e.printStackTrace()
        }
        inputSurface = null
        configBuffer = null
    }
}
