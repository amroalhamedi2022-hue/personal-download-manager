package com.abdownloadmanager.android.pages.continuity

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager

/** Local preferences only. No polling, worker, receiver or network binding at idle. */
internal data class ContinuityPreferences(
    val discoverable: Boolean = true,
    val unmeteredDownloadOnly: Boolean = false,
    val batteryProtection: Boolean = true,
    val syncIntervalMillis: Long = 3000L,
) {
    fun save(context: Context) {
        check(context.getSharedPreferences("continuity-settings",Context.MODE_PRIVATE).edit()
            .putBoolean("discoverable",discoverable)
            .putBoolean("unmetered",unmeteredDownloadOnly)
            .putBoolean("batteryProtection",batteryProtection)
            .putLong("syncInterval",syncIntervalMillis).commit())
    }
    /** Checked only before a new HTTP range. Does not change ordinary downloads.
     * Metered/low battery checks intentionally stop at a durable chunk boundary. */
    fun downloadBlockReason(context: Context): String? {
        if (batteryProtection) {
            val battery = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
            val percentage = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            if (percentage in 0..15 && !battery.isCharging) return "Battery protection · charge above 15% or connect power."
        }
        if (unmeteredDownloadOnly) {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val caps = cm.getNetworkCapabilities(cm.activeNetwork)
            if (caps == null || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED))
                return "Unmetered-network protection · connect to an unmetered network."
        }
        return null
    }
    companion object {
        fun load(context: Context): ContinuityPreferences {
            val p = context.getSharedPreferences("continuity-settings",Context.MODE_PRIVATE)
            return ContinuityPreferences(p.getBoolean("discoverable",true),p.getBoolean("unmetered",false),
                p.getBoolean("batteryProtection",true),p.getLong("syncInterval",3000L).coerceIn(1000L,3000L))
        }
    }
}
