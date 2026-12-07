package com.example.mirrorscreen.network

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException

object Protocol {
    const val DEFAULT_PORT = 8888
    const val MAGIC_HEADER: Int = 0x4D534352 // "MSCR"

    data class FramePacket(
        val data: ByteArray,
        val presentationTimeUs: Long,
        val flags: Int
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (javaClass != other?.javaClass) return false

            other as FramePacket

            if (!data.contentEquals(other.data)) return false
            if (presentationTimeUs != other.presentationTimeUs) return false
            if (flags != other.flags) return false

            return true
        }

        override fun hashCode(): Int {
            var result = data.contentHashCode()
            result = 31 * result + presentationTimeUs.hashCode()
            result = 31 * result + flags
            return result
        }
    }

    @Throws(IOException::class)
    fun writeFrame(out: DataOutputStream, data: ByteArray, presentationTimeUs: Long, flags: Int) {
        out.writeInt(MAGIC_HEADER)
        out.writeInt(data.size)
        out.writeLong(presentationTimeUs)
        out.writeInt(flags)
        out.write(data)
        out.flush()
    }

    @Throws(IOException::class)
    fun readFrame(input: DataInputStream): FramePacket {
        val magic = input.readInt()
        if (magic != MAGIC_HEADER) {
            throw IOException("Invalid magic header: $magic")
        }
        val size = input.readInt()
        if (size < 0 || size > 10 * 1024 * 1024) { // 10MB safety threshold
            throw IOException("Invalid frame size: $size")
        }
        val pts = input.readLong()
        val flags = input.readInt()

        val payload = ByteArray(size)
        input.readFully(payload)

        return FramePacket(payload, pts, flags)
    }
}
