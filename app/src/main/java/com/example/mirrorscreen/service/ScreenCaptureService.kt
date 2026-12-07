package com.example.mirrorscreen.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import com.example.mirrorscreen.R
import com.example.mirrorscreen.codec.ScreenEncoder
import com.example.mirrorscreen.network.Protocol
import com.example.mirrorscreen.network.ScreenStreamServer
import com.example.mirrorscreen.ui.MainActivity
import com.example.mirrorscreen.utils.NetworkUtils

class ScreenCaptureService : Service() {

    companion object {
        const val CHANNEL_ID = "ScreenMirrorChannel"
        const val NOTIFICATION_ID = 1001

        const val ACTION_START = "com.example.mirrorscreen.ACTION_START"
        const val ACTION_STOP = "com.example.mirrorscreen.ACTION_STOP"

        const val EXTRA_RESULT_CODE = "EXTRA_RESULT_CODE"
        const val EXTRA_RESULT_DATA = "EXTRA_RESULT_DATA"
        const val EXTRA_WIDTH = "EXTRA_WIDTH"
        const val EXTRA_HEIGHT = "EXTRA_HEIGHT"
        const val EXTRA_DPI = "EXTRA_DPI"

        @Volatile
        var isServiceRunning = false
            private set

        var serviceListener: ServiceListener? = null
    }

    interface ServiceListener {
        fun onServerStarted(ipAddress: String, port: Int)
        fun onClientConnected(clientIp: String)
        fun onClientDisconnected(clientIp: String)
        fun onError(message: String)
        fun onStopped()
    }

    private val binder = LocalBinder()
    private var mediaProjectionManager: MediaProjectionManager? = null
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null

    private var encoder: ScreenEncoder? = null
    private var server: ScreenStreamServer? = null

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            super.onStop()
            stopCapture()
            stopSelf()
        }
    }

    inner class LocalBinder : Binder() {
        fun getService(): ScreenCaptureService = this@ScreenCaptureService
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onCreate() {
        super.onCreate()
        mediaProjectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == ACTION_STOP) {
            stopCapture()
            stopSelf()
            return START_NOT_STICKY
        }

        if (action == ACTION_START) {
            val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
            val resultData = intent.getParcelableExtra<Intent>(EXTRA_RESULT_DATA)
            val width = intent.getIntExtra(EXTRA_WIDTH, 720)
            val height = intent.getIntExtra(EXTRA_HEIGHT, 1280)
            val dpi = intent.getIntExtra(EXTRA_DPI, 320)

            if (resultCode != 0 && resultData != null) {
                startForegroundServiceWithNotification()
                startCapture(resultCode, resultData, width, height, dpi)
            } else {
                serviceListener?.onError("Invalid MediaProjection result")
                stopSelf()
            }
        }

        return START_STICKY
    }

    private fun startForegroundServiceWithNotification() {
        val notificationIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            notificationIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Mirror Screen Aktif")
            .setContentText("Layar HP sedang ditayangkan via Wi-Fi")
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun calculateAlignedResolution(width: Int, height: Int, maxDimension: Int = 1280): Pair<Int, Int> {
        val maxVal = maxOf(width, height)
        val scale = if (maxVal > maxDimension) maxDimension.toFloat() / maxVal.toFloat() else 1.0f
        var targetW = (width * scale).toInt()
        var targetH = (height * scale).toInt()

        // Align to multiples of 16 for hardware MediaCodec compatibility
        targetW = (targetW / 16) * 16
        targetH = (targetH / 16) * 16

        return Pair(maxOf(16, targetW), maxOf(16, targetH))
    }

    private fun startCapture(resultCode: Int, resultData: Intent, width: Int, height: Int, dpi: Int) {
        try {
            val projection = mediaProjectionManager?.getMediaProjection(resultCode, resultData)
            if (projection == null) {
                serviceListener?.onError("Gagal mendapatkan MediaProjection")
                stopSelf()
                return
            }
            mediaProjection = projection

            // Mandatory on Android 14+ (API 34+): Register callback before createVirtualDisplay
            projection.registerCallback(projectionCallback, Handler(Looper.getMainLooper()))

            // Start TCP Stream Server
            val streamServer = ScreenStreamServer(
                port = Protocol.DEFAULT_PORT,
                onClientConnected = { ip ->
                    serviceListener?.onClientConnected(ip)
                    encoder?.requestKeyFrame()
                },
                onClientDisconnected = { ip ->
                    serviceListener?.onClientDisconnected(ip)
                }
            )
            streamServer.start()
            server = streamServer

            // Calculate aligned dimensions (multiples of 16, scaled max 1280)
            val (encWidth, encHeight) = calculateAlignedResolution(width, height, 1280)

            val screenEncoder = ScreenEncoder(
                width = encWidth,
                height = encHeight,
                bitrate = 2_500_000,
                frameRate = 30,
                onFrameEncoded = { data, ptsUs, flags ->
                    streamServer.broadcastFrame(data, ptsUs, flags)
                }
            )
            screenEncoder.start()
            encoder = screenEncoder

            // Link config buffer to server for instant connection sync
            streamServer.configBufferSupplier = { screenEncoder.configBuffer }

            // Create Virtual Display targeting Encoder Input Surface
            virtualDisplay = projection.createVirtualDisplay(
                "MirrorScreenDisplay",
                encWidth,
                encHeight,
                dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                screenEncoder.getInputSurface(),
                null,
                null
            )

            isServiceRunning = true

            val ip = NetworkUtils.getWifiIpAddress(this) ?: "127.0.0.1"
            serviceListener?.onServerStarted(ip, Protocol.DEFAULT_PORT)

        } catch (e: Exception) {
            e.printStackTrace()
            serviceListener?.onError("Error: ${e.message}")
            stopCapture()
            stopSelf()
        }
    }

    private fun stopCapture() {
        isServiceRunning = false

        try {
            virtualDisplay?.release()
        } catch (e: Exception) {
            e.printStackTrace()
        }
        virtualDisplay = null

        try {
            encoder?.stop()
        } catch (e: Exception) {
            e.printStackTrace()
        }
        encoder = null

        try {
            server?.stop()
        } catch (e: Exception) {
            e.printStackTrace()
        }
        server = null

        try {
            mediaProjection?.unregisterCallback(projectionCallback)
            mediaProjection?.stop()
        } catch (e: Exception) {
            e.printStackTrace()
        }
        mediaProjection = null

        serviceListener?.onStopped()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Mirror Screen Service",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Notifikasi status penayangan layar HP"
            }
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        stopCapture()
        super.onDestroy()
    }
}
