package com.example.mirrorscreen.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.example.mirrorscreen.databinding.ActivityMainBinding
import com.example.mirrorscreen.service.AutoCastAccessibilityService
import com.example.mirrorscreen.service.ScreenCaptureService
import com.example.mirrorscreen.utils.NetworkUtils
import com.google.android.material.tabs.TabLayout

class MainActivity : AppCompatActivity(), ScreenCaptureService.ServiceListener {

    private lateinit var binding: ActivityMainBinding
    private lateinit var mediaProjectionManager: MediaProjectionManager

    private val PREFS_NAME = "mirror_screen_prefs"
    private val KEY_LAST_TAB = "last_tab_position"
    private val KEY_LAST_IP = "last_sender_ip"

    private val requestNotificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (!isGranted) {
            Toast.makeText(this, "Izin notifikasi diperlukan untuk penayangan layar", Toast.LENGTH_SHORT).show()
        }
    }

    private val screenCaptureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK && result.data != null) {
            startCaptureService(result.resultCode, result.data!!)
        } else {
            Toast.makeText(this, "Izin penayangan layar ditolak", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        mediaProjectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager

        checkPermissions()
        setupUI()
        restoreSavedPreferences()
        updateWifiInfo()
    }

    override fun onResume() {
        super.onResume()
        ScreenCaptureService.serviceListener = this
        updateSenderUIState()
        updateWifiInfo()
        updateAccessibilityUIState()
    }

    override fun onPause() {
        ScreenCaptureService.serviceListener = null
        super.onPause()
    }

    private fun checkPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                requestNotificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun restoreSavedPreferences() {
        val sharedPrefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        val lastTab = sharedPrefs.getInt(KEY_LAST_TAB, 0)
        binding.tabLayout.getTabAt(lastTab)?.select()
        if (lastTab == 1) {
            binding.layoutSender.visibility = View.GONE
            binding.layoutReceiver.visibility = View.VISIBLE
        } else {
            binding.layoutSender.visibility = View.VISIBLE
            binding.layoutReceiver.visibility = View.GONE
        }

        val lastIp = sharedPrefs.getString(KEY_LAST_IP, "")
        if (!lastIp.isNullOrEmpty()) {
            binding.etSenderIp.setText(lastIp)
        }
    }

    private fun setupUI() {
        binding.tabLayout.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab?) {
                val position = tab?.position ?: 0
                when (position) {
                    0 -> {
                        binding.layoutSender.visibility = View.VISIBLE
                        binding.layoutReceiver.visibility = View.GONE
                    }
                    1 -> {
                        binding.layoutSender.visibility = View.GONE
                        binding.layoutReceiver.visibility = View.VISIBLE
                    }
                }
                getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putInt(KEY_LAST_TAB, position)
                    .apply()
            }

            override fun onTabUnselected(tab: TabLayout.Tab?) {}
            override fun onTabReselected(tab: TabLayout.Tab?) {}
        })

        // Enable Accessibility Auto-Cast
        binding.btnEnableAccessibility.setOnClickListener {
            try {
                val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                startActivity(intent)
                Toast.makeText(
                    this,
                    "Cari dan aktifkan 'Auto-Cast (Bypass Pop-up)' pada daftar",
                    Toast.LENGTH_LONG
                ).show()
            } catch (e: Exception) {
                e.printStackTrace()
                Toast.makeText(this, "Gagal membuka Pengaturan Aksesibilitas", Toast.LENGTH_SHORT).show()
            }
        }

        // Open Hotspot / Tethering Settings directly
        binding.btnOpenHotspotSettings.setOnClickListener {
            NetworkUtils.openHotspotSettings(this)
        }

        binding.btnRefreshWifi.setOnClickListener {
            updateWifiInfo()
            Toast.makeText(this, "Informasi jaringan diperbarui", Toast.LENGTH_SHORT).show()
        }

        binding.btnToggleSender.setOnClickListener {
            if (ScreenCaptureService.isServiceRunning) {
                stopCaptureService()
            } else {
                requestScreenCapture()
            }
        }

        binding.btnConnectReceiver.setOnClickListener {
            val ip = binding.etSenderIp.text.toString().trim()
            if (ip.isEmpty()) {
                binding.tilSenderIp.error = "Masukkan Alamat IP Pengirim"
                return@setOnClickListener
            }
            binding.tilSenderIp.error = null

            getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_LAST_IP, ip)
                .apply()

            ReceiverActivity.start(this, ip)
        }
    }

    private fun updateAccessibilityUIState() {
        val isEnabled = AutoCastAccessibilityService.isServiceEnabled(this)
        if (isEnabled) {
            binding.cardAccessibility.setCardBackgroundColor(Color.parseColor("#D1FAE5")) // Light green
            binding.cardAccessibility.strokeColor = Color.parseColor("#10B981")
            binding.tvAccessibilityStatus.text = "Bypass Pop-up Aktif (Auto-Cast)"
            binding.tvAccessibilityStatus.setTextColor(Color.parseColor("#065F46"))
            binding.tvAccessibilitySubtitle.text = "Pop-up 'Cast' akan otomatis diklik saat tayang."
            binding.tvAccessibilitySubtitle.setTextColor(Color.parseColor("#047857"))
            binding.btnEnableAccessibility.visibility = View.GONE
        } else {
            binding.cardAccessibility.setCardBackgroundColor(Color.parseColor("#FEF3C7")) // Amber
            binding.cardAccessibility.strokeColor = Color.parseColor("#F59E0B")
            binding.tvAccessibilityStatus.text = "Bypass Pop-up Belum Aktif"
            binding.tvAccessibilityStatus.setTextColor(Color.parseColor("#92400E"))
            binding.tvAccessibilitySubtitle.text = "Aktifkan Auto-Cast agar pop-up 'Cast' diklik otomatis."
            binding.tvAccessibilitySubtitle.setTextColor(Color.parseColor("#B45309"))
            binding.btnEnableAccessibility.visibility = View.VISIBLE
        }
    }

    private fun updateWifiInfo() {
        val connInfo = NetworkUtils.getConnectionInfo(this)

        if (connInfo.isConnected && connInfo.ipAddress != null) {
            binding.tvWifiStatus.text = connInfo.statusText
            binding.tvWifiStatus.setTextColor(Color.parseColor("#10B981"))
            binding.tvLocalIp.text = "IP HP Ini: ${connInfo.ipAddress}"
        } else {
            binding.tvWifiStatus.text = "Wi-Fi / Hotspot Tidak Terhubung"
            binding.tvWifiStatus.setTextColor(Color.parseColor("#EF4444"))
            binding.tvLocalIp.text = "Nyalakan Wi-Fi atau Hotspot Pribadi"
        }
    }

    private fun requestScreenCapture() {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val config = MediaProjectionConfig.createConfigForDefaultDisplay()
            mediaProjectionManager.createScreenCaptureIntent(config)
        } else {
            mediaProjectionManager.createScreenCaptureIntent()
        }
        screenCaptureLauncher.launch(intent)
    }

    private fun startCaptureService(resultCode: Int, resultData: Intent) {
        val metrics = DisplayMetrics()
        windowManager.defaultDisplay.getMetrics(metrics)

        val serviceIntent = Intent(this, ScreenCaptureService::class.java).apply {
            action = ScreenCaptureService.ACTION_START
            putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, resultCode)
            putExtra(ScreenCaptureService.EXTRA_RESULT_DATA, resultData)
            putExtra(ScreenCaptureService.EXTRA_WIDTH, metrics.widthPixels)
            putExtra(ScreenCaptureService.EXTRA_HEIGHT, metrics.heightPixels)
            putExtra(ScreenCaptureService.EXTRA_DPI, metrics.densityDpi)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(serviceIntent)
        } else {
            startService(serviceIntent)
        }

        updateSenderUIState()
    }

    private fun stopCaptureService() {
        val intent = Intent(this, ScreenCaptureService::class.java).apply {
            action = ScreenCaptureService.ACTION_STOP
        }
        startService(intent)
        updateSenderUIState()
    }

    private fun updateSenderUIState() {
        if (ScreenCaptureService.isServiceRunning) {
            val ip = NetworkUtils.getWifiIpAddress(this) ?: "127.0.0.1"
            binding.tvSenderStatus.text = "Aktif (Server Berjalan)"
            binding.tvSenderStatus.setTextColor(Color.parseColor("#10B981"))

            binding.tvSenderInstruction.text =
                "Masukkan Alamat IP ini di HP Penerima:\n\n👉 $ip\n\nPort: 8888"

            binding.btnToggleSender.text = "Hentikan Kirim Layar"
            binding.btnToggleSender.setBackgroundColor(Color.parseColor("#EF4444"))
        } else {
            binding.tvSenderStatus.text = "Belum Aktif"
            binding.tvSenderStatus.setTextColor(Color.parseColor("#EF4444"))

            binding.tvSenderInstruction.text =
                "Tekan tombol di bawah untuk mulai membagikan layar HP ini ke HP lain di jaringan Wi-Fi / Hotspot."

            binding.btnToggleSender.text = "Mulai Kirim Layar"
            binding.btnToggleSender.setBackgroundColor(Color.parseColor("#2196F3"))
        }
    }

    // ServiceListener Callbacks
    override fun onServerStarted(ipAddress: String, port: Int) {
        runOnUiThread {
            updateSenderUIState()
            Toast.makeText(this, "Penayangan layar aktif di $ipAddress:$port", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onClientConnected(clientIp: String) {
        runOnUiThread {
            binding.tvSenderStatus.text = "Penerima Terhubung ($clientIp)"
            binding.tvSenderStatus.setTextColor(Color.parseColor("#10B981"))
            Toast.makeText(this, "HP Penerima ($clientIp) terhubung!", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onClientDisconnected(clientIp: String) {
        runOnUiThread {
            if (ScreenCaptureService.isServiceRunning) {
                binding.tvSenderStatus.text = "Aktif (Menunggu Penerima)"
                Toast.makeText(this, "HP Penerima ($clientIp) terputus", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onError(message: String) {
        runOnUiThread {
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            updateSenderUIState()
        }
    }

    override fun onStopped() {
        runOnUiThread {
            updateSenderUIState()
            Toast.makeText(this, "Penayangan layar dihentikan", Toast.LENGTH_SHORT).show()
        }
    }
}
