package com.example.mirrorscreen.network

import java.io.DataInputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket

class ScreenStreamClient(
    private val hostIp: String,
    private val port: Int = Protocol.DEFAULT_PORT,
    private val onConnected: () -> Unit,
    private val onFrameReceived: (packet: Protocol.FramePacket) -> Unit,
    private val onDisconnected: (reason: String) -> Unit
) {

    private var socket: Socket? = null
    @Volatile
    private var isRunning = false
    private var receiveThread: Thread? = null

    fun connect() {
        if (isRunning) return
        isRunning = true

        receiveThread = Thread({ runClient() }, "ScreenStreamClientThread").apply { start() }
    }

    private fun runClient() {
        try {
            val sock = Socket()
            sock.connect(InetSocketAddress(hostIp, port), 5000) // 5s timeout
            sock.tcpNoDelay = true
            socket = sock

            onConnected()

            val dis = DataInputStream(sock.getInputStream())
            while (isRunning && !sock.isClosed) {
                val frame = Protocol.readFrame(dis)
                onFrameReceived(frame)
            }
        } catch (e: Exception) {
            if (isRunning) {
                onDisconnected(e.message ?: "Connection lost")
            }
        } finally {
            disconnect()
        }
    }

    fun disconnect() {
        if (!isRunning) return
        isRunning = false

        try {
            socket?.close()
        } catch (e: Exception) {
            e.printStackTrace()
        }
        socket = null

        try {
            receiveThread?.join(500)
        } catch (e: Exception) {
            e.printStackTrace()
        }
        receiveThread = null
    }
}
