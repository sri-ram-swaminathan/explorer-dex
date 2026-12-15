package com.sri.explorerdex.io

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Raw GPS through LocationManager: works with no internet and no Google services. */
class Locator(context: Context) {
    private val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private val _fix = MutableStateFlow<Location?>(null)
    val fix: StateFlow<Location?> = _fix
    var satellites = 0
        private set

    private val listener = LocationListener { loc ->
        val cur = _fix.value
        // keep the better fix: newer than 10 s, or more accurate
        if (cur == null || loc.provider == LocationManager.GPS_PROVIDER || ageS(cur) > 10) _fix.value = loc
        satellites = loc.extras?.getInt("satellites") ?: satellites
    }

    @SuppressLint("MissingPermission")
    fun start() {
        for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            if (!lm.allProviders.contains(p)) continue
            runCatching {
                lm.requestLocationUpdates(p, 1000L, 0f, listener, Looper.getMainLooper())
                lm.getLastKnownLocation(p)?.let { if (_fix.value == null) _fix.value = it }
            }
        }
    }

    fun stop() = lm.removeUpdates(listener)

    fun fresh(): Location? = _fix.value?.takeIf { ageS(it) < 120 }

    private fun ageS(l: Location) = (SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos) / 1e9
}
