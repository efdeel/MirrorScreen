package com.example.mirrorscreen.network

import android.media.MediaCodec
import java.io.DataOutputStream
import java.io.IOException
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList

class ScreenStreamServer(
    private val port: Int = Protocol.DEFAULT_PORT,
    private val onClientConnected: (clientIp: String) -> Unit = {},
    private val onClientDisconnected: (clientIp: String) -> Unit = {}
) {

    private var serverSocket: ServerSocket? = null
    @Volatile
    private var isRunning = false
    private var acceptThread: Thread? = null

    private class ConnectedClient(
        val socket: Socket,
        val outputStream: DataOutputStream,
        val ip: String
    )

    private val clients = CopyOnWriteArrayList<ConnectedClient>()

    // Config frame cache supplier
    var configBufferSupplier: (() -> ByteArray?)? = null

    fun start() {
        if (isRunning) return
        try {
            serverSocket = ServerSocket(port).apply {
                reuseAddress = true
            }
            isRunning = true

            acceptThread = Thread({ listenForClients() }, "ScreenStreamServerThread").apply { start() }
        } catch (e: Exception) {
            e.printStackTrace()
            stop()
            throw IOException("Unable to start server on port $port: ${e.message}")
        }
    }

    private fun listenForClients() {
        while (isRunning) {
            try {
                val socket = serverSocket?.accept() ?: break
                socket.tcpNoDelay = true
                val ip = socket.inetAddress.hostAddress ?: "Unknown"
                val out = DataOutputStream(socket.getOutputStream())

                val client = ConnectedClient(socket, out, ip)
                clients.add(client)

                onClientConnected(ip)

                // Send cached SPS/PPS config header if available
                configBufferSupplier?.invoke()?.let { configData ->
                    try {
                        synchronized(out) {
                            Protocol.writeFrame(out, configData, 0, MediaCodec.BUFFER_FLAG_CODEC_CONFIG)
                        }
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }
                }

            } catch (e: Exception) {
                if (!isRunning) break
                e.printStackTrace()
            }
        }
    }

    fun broadcastFrame(data: ByteArray, ptsUs: Long, flags: Int) {
        if (clients.isEmpty()) return

        for (client in clients) {
            try {
                synchronized(client.outputStream) {
                    Protocol.writeFrame(client.outputStream, data, ptsUs, flags)
                }
            } catch (e: Exception) {
                removeClient(client)
            }
        }
    }

    private fun removeClient(client: ConnectedClient) {
        if (!clients.contains(client)) return
        clients.remove(client)
        try {
            client.outputStream.close()
            client.socket.close()
        } catch (e: Exception) {
            e.printStackTrace()
        }
        onClientDisconnected(client.ip)
    }

    fun getConnectedClientCount(): Int = clients.size

    fun stop() {
        isRunning = false
        try {
            serverSocket?.close()
        } catch (e: Exception) {
            e.printStackTrace()
        }
        serverSocket = null

        for (client in clients) {
            try {
                client.outputStream.close()
                client.socket.close()
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
        clients.clear()

        try {
            acceptThread?.join(500)
        } catch (e: Exception) {
            e.printStackTrace()
        }
        acceptThread = null
    }
}
