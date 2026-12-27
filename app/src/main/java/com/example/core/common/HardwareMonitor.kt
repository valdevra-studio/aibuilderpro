package com.example.core.common

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class HardwareMonitor(private val context: Context) {

    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val _isOnline = MutableStateFlow(checkCurrentConnectivity())
    val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            _isOnline.value = true
        }

        override fun onLost(network: Network) {
            _isOnline.value = checkCurrentConnectivity()
        }

        override fun onCapabilitiesChanged(
            network: Network,
            networkCapabilities: NetworkCapabilities
        ) {
            _isOnline.value = networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }
    }

    init {
        runCatching {
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            connectivityManager.registerNetworkCallback(request, networkCallback)
        }
    }

    private fun checkCurrentConnectivity(): Boolean {
        val activeNetwork = connectivityManager.activeNetwork ?: return false
        val caps = connectivityManager.getNetworkCapabilities(activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /**
     * Returns true when the active network is Wi-Fi, Ethernet, or unmetered.
     * Used to enforce the VCIM-K Wi-Fi-only offline model download policy.
     */
    fun isOnWifiOrUnmetered(): Boolean {
        val activeNetwork = connectivityManager.activeNetwork ?: return false
        val caps = connectivityManager.getNetworkCapabilities(activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && (
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            )
    }

    /**
     * Returns free bytes available in the app's internal files directory via StatFs.
     */
    fun availableStorageBytes(): Long = runCatching {
        val stat = android.os.StatFs(context.filesDir.absolutePath)
        stat.availableBlocksLong * stat.blockSizeLong
    }.getOrDefault(0L)

    fun snapshot(): DeviceHardwareStatus {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am.getMemoryInfo(memInfo)

        val availMb = memInfo.availMem / (1024L * 1024L)
        val totalMb = memInfo.totalMem / (1024L * 1024L)
        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)

        val (thermalLabel, isThrottled) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            when (pm.currentThermalStatus) {
                PowerManager.THERMAL_STATUS_NONE -> "Nominal" to false
                PowerManager.THERMAL_STATUS_LIGHT -> "Warm" to false
                PowerManager.THERMAL_STATUS_MODERATE -> "Moderate" to false
                PowerManager.THERMAL_STATUS_SEVERE -> "Severe" to true
                PowerManager.THERMAL_STATUS_CRITICAL,
                PowerManager.THERMAL_STATUS_EMERGENCY,
                PowerManager.THERMAL_STATUS_SHUTDOWN -> "Critical" to true
                else -> "Nominal" to false
            }
        } else {
            "Nominal" to false
        }

        val batteryStatus = context.registerReceiver(
            null,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        )
        val level = batteryStatus?.getIntExtra(BatteryManager.EXTRA_LEVEL, 100) ?: 100
        val scale = batteryStatus?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val batteryPct = ((level * 100f) / scale.coerceAtLeast(1)).toInt().coerceIn(0, 100)
        val status = batteryStatus?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        val recommended = when {
            totalMb <= 3200L || memInfo.lowMemory || isThrottled -> ResourceProfile.LOW_END
            totalMb <= 6200L || cores <= 4 -> ResourceProfile.BALANCED
            else -> ResourceProfile.PERFORMANCE
        }

        return DeviceHardwareStatus(
            availableRamMb = availMb,
            totalRamMb = totalMb,
            isLowMemory = memInfo.lowMemory,
            cpuCores = cores,
            thermalLevel = thermalLabel,
            isThermalThrottled = isThrottled,
            batteryPercent = batteryPct,
            isCharging = isCharging,
            isOnline = _isOnline.value,
            recommendedProfile = recommended
        )
    }

    fun canSafelyLoadModel(modelBytes: Long): Pair<Boolean, String> {
        val status = snapshot()
        val requiredMb = (modelBytes / (1024L * 1024L)) + 380L // runtime KV cache + overhead
        return if (status.isLowMemory || status.availableRamMb < requiredMb) {
            false to "Insufficient free RAM (${status.availableRamMb} MB available, ~${requiredMb} MB needed for safe execution)."
        } else if (status.isThermalThrottled) {
            false to "Device thermal status is ${status.thermalLevel}. Let device cool before loading offline model."
        } else {
            true to "Memory OK (${status.availableRamMb} MB free / ${status.totalRamMb} MB total)"
        }
    }

    fun release() {
        runCatching { connectivityManager.unregisterNetworkCallback(networkCallback) }
    }
}
