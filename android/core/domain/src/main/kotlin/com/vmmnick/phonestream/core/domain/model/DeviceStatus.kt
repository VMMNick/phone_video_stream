package com.vmmnick.phonestream.core.domain.model

/** Phone health during a long stream. Shown only on the phone's screen, never in the video. */
data class DeviceStatus(
    /** 0..100, or null if unknown. */
    val batteryPercent: Int? = null,
    val charging: Boolean = false,
    /** Battery temperature in °C, or null if unknown. */
    val batteryTempC: Float? = null,
    val thermal: ThermalLevel = ThermalLevel.UNKNOWN,
    /** Wi-Fi signal in dBm (about -30 excellent … -90 unusable), or null when not on Wi-Fi or unknown. */
    val wifiSignalDbm: Int? = null,
) {
    val batteryLow: Boolean get() = !charging && (batteryPercent ?: 100) <= LOW_BATTERY_PERCENT
    val overheating: Boolean get() = thermal >= ThermalLevel.SEVERE || (batteryTempC ?: 0f) >= HOT_BATTERY_C
    val warm: Boolean get() = !overheating && (thermal == ThermalLevel.MODERATE || (batteryTempC ?: 0f) >= WARM_BATTERY_C)
    val weakWifi: Boolean get() = (wifiSignalDbm ?: 0) <= WEAK_WIFI_DBM && wifiSignalDbm != null

    companion object {
        const val LOW_BATTERY_PERCENT = 20
        const val WARM_BATTERY_C = 40f
        const val HOT_BATTERY_C = 45f
        const val WEAK_WIFI_DBM = -72
    }
}

/** The system's own heat level (Android 10+); the phone slows down or stops the camera at SEVERE and above. */
enum class ThermalLevel { UNKNOWN, NONE, LIGHT, MODERATE, SEVERE, CRITICAL }

/** A newer app version published on GitHub. */
data class AppUpdate(val version: String, val pageUrl: String)
