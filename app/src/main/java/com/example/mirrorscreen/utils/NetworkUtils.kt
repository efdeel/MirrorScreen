package com.example.mirrorscreen.utils

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.provider.Settings
import java.net.Inet4Address
import java.net.NetworkInterface

object NetworkUtils {

    data class ConnectionInfo(
        val isConnected: Boolean,
        val ipAddress: String?,
        val isHotspot: Boolean,
        val statusText: String
    )

    fun getConnectionInfo(context: Context): ConnectionInfo {
        val ip = getWifiIpAddress(context)
        val hotspotActive = isHotspotActive(context)
        val wifiConnected = isWifiConnected(context)

        return when {
            hotspotActive && ip != null -> {
                ConnectionInfo(
                    isConnected = true,
                    ipAddress = ip,
                    isHotspot = true,
                    statusText = "Hotspot Aktif (Tanpa Wi-Fi Router)"
                )
            }
            wifiConnected && ip != null -> {
                ConnectionInfo(
                    isConnected = true,
                    ipAddress = ip,
                    isHotspot = false,
                    statusText = "Wi-Fi Terhubung"
                )
            }
            ip != null -> {
                ConnectionInfo(
                    isConnected = true,
                    ipAddress = ip,
                    isHotspot = false,
                    statusText = "Jaringan Lokal Aktif"
                )
            }
            else -> {
                ConnectionInfo(
                    isConnected = false,
                    ipAddress = null,
                    isHotspot = false,
                    statusText = "Wi-Fi / Hotspot Tidak Terhubung"
                )
            }
        }
    }

    fun isHotspotActive(context: Context): Boolean {
        try {
            val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val method = wifiManager?.javaClass?.getDeclaredMethod("isWifiApEnabled")
            if (method != null) {
                val enabled = method.invoke(wifiManager) as? Boolean
                if (enabled == true) return true
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }

        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (iface.isUp && !iface.isLoopback) {
                    val name = iface.name.lowercase()
                    if (name.contains("ap") || name.contains("softap") || name.contains("swlan") || name.contains("rndis")) {
                        return true
                    }
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }

        return false
    }

    fun getWifiIpAddress(context: Context): String? {
        val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager

        // Try getting IP via NetworkInterface for accuracy across Android versions
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val networkInterface = interfaces.nextElement()
                if (networkInterface.isUp && !networkInterface.isLoopback) {
                    val addresses = networkInterface.inetAddresses
                    while (addresses.hasMoreElements()) {
                        val address = addresses.nextElement()
                        if (!address.isLoopbackAddress && address is Inet4Address) {
                            val hostAddress = address.hostAddress
                            if (hostAddress != null && !hostAddress.startsWith("127.")) {
                                return hostAddress
                            }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }

        // Fallback to WifiManager
        wifiManager?.let {
            val ipInt = it.connectionInfo.ipAddress
            if (ipInt != 0) {
                return String.format(
                    "%d.%d.%d.%d",
                    ipInt and 0xff,
                    ipInt shr 8 and 0xff,
                    ipInt shr 16 and 0xff,
                    ipInt shr 24 and 0xff
                )
            }
        }

        return null
    }

    fun isWifiConnected(context: Context): Boolean {
        val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val activeNetwork = connectivityManager.activeNetwork ?: return false
        val capabilities = connectivityManager.getNetworkCapabilities(activeNetwork) ?: return false
        return capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    fun openHotspotSettings(context: Context) {
        try {
            val intent = Intent()
            intent.setClassName("com.android.settings", "com.android.settings.TetherSettings")
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        } catch (e: Exception) {
            try {
                val intent = Intent("android.settings.TETHER_SCREEN")
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
            } catch (e2: Exception) {
                try {
                    val intent = Intent(Settings.ACTION_WIRELESS_SETTINGS)
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(intent)
                } catch (e3: Exception) {
                    val intent = Intent(Settings.ACTION_WIFI_SETTINGS)
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(intent)
                }
            }
        }
    }
}
