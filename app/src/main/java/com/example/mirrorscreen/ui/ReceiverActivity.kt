package com.example.mirrorscreen.ui

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.SurfaceHolder
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.example.mirrorscreen.codec.ScreenDecoder
import com.example.mirrorscreen.databinding.ActivityReceiverBinding
import com.example.mirrorscreen.network.Protocol
import com.example.mirrorscreen.network.ScreenStreamClient

class ReceiverActivity : AppCompatActivity(), SurfaceHolder.Callback {

    companion object {
        private const val EXTRA_SENDER_IP = "EXTRA_SENDER_IP"

        fun start(context: Context, senderIp: String) {
            val intent = Intent(context, ReceiverActivity::class.java).apply {
                putExtra(EXTRA_SENDER_IP, senderIp)
            }
            context.startActivity(intent)
        }
    }

    private lateinit var binding: ActivityReceiverBinding
    private var senderIp: String = ""

    private var client: ScreenStreamClient? = null
    private var decoder: ScreenDecoder? = null

    private val handler = Handler(Looper.getMainLooper())
    private val hideControlsRunnable = Runnable { hideControls() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityReceiverBinding.inflate(layoutInflater)
        setContentView(binding.root)

        senderIp = intent.getStringExtra(EXTRA_SENDER_IP) ?: ""
        if (senderIp.isEmpty()) {
            Toast.makeText(this, "Alamat IP Pengirim tidak valid", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        setupFullscreen()
        setupUI()

        binding.surfaceView.holder.addCallback(this)
    }

    private fun setupFullscreen() {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let { controller ->
                controller.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                controller.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.setFlags(
                WindowManager.LayoutParams.FLAG_FULLSCREEN,
                WindowManager.LayoutParams.FLAG_FULLSCREEN
            )
        }
    }

    private fun setupUI() {
        binding.tvConnectedIpHeader.text = "Terhubung ke: $senderIp"
        binding.btnCloseReceiver.setOnClickListener {
            finish()
        }

        binding.btnReconnect.setOnClickListener {
            reconnectStream()
        }

        binding.root.setOnClickListener {
            toggleControlsVisibility()
        }

        scheduleHideControls()
    }

    private fun toggleControlsVisibility() {
        if (binding.layoutOverlayControls.visibility == View.VISIBLE) {
            hideControls()
        } else {
            showControls()
        }
    }

    private fun showControls() {
        binding.layoutOverlayControls.visibility = View.VISIBLE
        scheduleHideControls()
    }

    private fun hideControls() {
        binding.layoutOverlayControls.visibility = View.GONE
    }

    private fun scheduleHideControls() {
        handler.removeCallbacks(hideControlsRunnable)
        handler.postDelayed(hideControlsRunnable, 4000)
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        val dec = ScreenDecoder(holder.surface)
        dec.start()
        decoder = dec

        startStreamClient()
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {}

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        stopStreamClient()
        decoder?.stop()
        decoder = null
    }

    private fun startStreamClient() {
        binding.layoutLoading.visibility = View.VISIBLE
        binding.tvConnectingStatus.text = "Menghubungkan ke $senderIp..."

        val streamClient = ScreenStreamClient(
            hostIp = senderIp,
            port = Protocol.DEFAULT_PORT,
            onConnected = {
                runOnUiThread {
                    binding.layoutLoading.visibility = View.GONE
                    Toast.makeText(this, "Terhubung ke HP Pengirim", Toast.LENGTH_SHORT).show()
                }
            },
            onFrameReceived = { packet ->
                decoder?.decodeFrame(packet)
            },
            onDisconnected = { reason ->
                runOnUiThread {
                    binding.layoutLoading.visibility = View.VISIBLE
                    binding.tvConnectingStatus.text = "Terputus: $reason"
                    Toast.makeText(this, "Koneksi terputus: $reason", Toast.LENGTH_SHORT).show()
                }
            }
        )
        streamClient.connect()
        client = streamClient
    }

    private fun reconnectStream() {
        stopStreamClient()
        startStreamClient()
    }

    private fun stopStreamClient() {
        client?.disconnect()
        client = null
    }

    override fun onDestroy() {
        handler.removeCallbacks(hideControlsRunnable)
        stopStreamClient()
        decoder?.stop()
        decoder = null
        super.onDestroy()
    }
}
