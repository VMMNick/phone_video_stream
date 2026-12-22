package com.vmmnick.phonestream.core.data

import android.content.BroadcastReceiver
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
import androidx.core.content.ContextCompat
import com.vmmnick.phonestream.core.domain.model.DeviceStatus
import com.vmmnick.phonestream.core.domain.model.ThermalLevel
import com.vmmnick.phonestream.core.domain.repository.DeviceStatusRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
internal class AndroidDeviceStatusRepository @Inject constructor(
    @ApplicationContext private val context: Context,
) : DeviceStatusRepository {

    private data class Battery(val percent: Int?, val charging: Boolean, val tempC: Float?)

    override val status: Flow<DeviceStatus> =
        combine(battery(), thermal(), wifiSignal()) { b, t, wifi ->
            DeviceStatus(
                batteryPercent = b.percent,
                charging = b.charging,
                batteryTempC = b.tempC,
                thermal = t,
                wifiSignalDbm = wifi,
            )
        }.distinctUntilChanged()

    /** ACTION_BATTERY_CHANGED is sticky: registering returns the current state at once. */
    private fun battery(): Flow<Battery> = callbackFlow {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                trySend(intent.toBattery())
            }
        }
        ContextCompat.registerReceiver(
            context, receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED,
        )?.let { trySend(it.toBattery()) }
        awaitClose { context.unregisterReceiver(receiver) }
    }.distinctUntilChanged()

    private fun Intent.toBattery(): Battery {
        val level = getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        val status = getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val temp = getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) // tenths of °C
        return Battery(
            percent = if (level >= 0 && scale > 0) level * 100 / scale else null,
            charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL,
            tempC = if (temp != Int.MIN_VALUE) temp / 10f else null,
        )
    }

    private fun thermal(): Flow<ThermalLevel> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return flowOf(ThermalLevel.UNKNOWN)
        return callbackFlow {
            val pm = context.getSystemService(PowerManager::class.java)
            val listener = PowerManager.OnThermalStatusChangedListener { trySend(it.toLevel()) }
            trySend(pm.currentThermalStatus.toLevel())
            pm.addThermalStatusListener(ContextCompat.getMainExecutor(context), listener)
            awaitClose { pm.removeThermalStatusListener(listener) }
        }
    }

    private fun Int.toLevel(): ThermalLevel = when (this) {
        PowerManager.THERMAL_STATUS_NONE -> ThermalLevel.NONE
        PowerManager.THERMAL_STATUS_LIGHT -> ThermalLevel.LIGHT
        PowerManager.THERMAL_STATUS_MODERATE -> ThermalLevel.MODERATE
        PowerManager.THERMAL_STATUS_SEVERE -> ThermalLevel.SEVERE
        PowerManager.THERMAL_STATUS_CRITICAL,
        PowerManager.THERMAL_STATUS_EMERGENCY,
        PowerManager.THERMAL_STATUS_SHUTDOWN -> ThermalLevel.CRITICAL
        else -> ThermalLevel.UNKNOWN
    }

    /** Signal of the Wi-Fi network the phone is on; null without Wi-Fi or before Android 10. */
    private fun wifiSignal(): Flow<Int?> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return flowOf(null)
        return callbackFlow {
            val cm = context.getSystemService(ConnectivityManager::class.java)
            val signals = mutableMapOf<Network, Int>()
            fun publish() { trySend(signals.values.maxOrNull()) }
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    val dbm = caps.signalStrength
                    if (dbm == NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED) signals.remove(network) else signals[network] = dbm
                    publish()
                }
                override fun onLost(network: Network) {
                    signals.remove(network)
                    publish()
                }
            }
            trySend(null)
            val request = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
            cm.registerNetworkCallback(request, callback)
            awaitClose { cm.unregisterNetworkCallback(callback) }
        }.distinctUntilChanged()
    }
}
