package com.example.geo

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import android.util.Log
import com.example.model.GeoPoint
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class DeviceFix(
    val point: GeoPoint,
    val accuracyMeters: Float,
    val timestampMs: Long
)

class LocationTracker(context: Context) {
    private val appContext = context.applicationContext
    private val fusedClient: FusedLocationProviderClient =
        LocationServices.getFusedLocationProviderClient(appContext)
    private val locationManager =
        appContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager

    private val _currentFix = MutableStateFlow<DeviceFix?>(null)
    val currentFix: StateFlow<DeviceFix?> = _currentFix.asStateFlow()

    private var isTracking = false

    private val fusedCallback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            result.lastLocation?.let { emitLocation(it) }
        }
    }

    private val legacyListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            emitLocation(location)
        }

        @Deprecated("Deprecated in Android API")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
        override fun onProviderEnabled(provider: String) = Unit
        override fun onProviderDisabled(provider: String) = Unit
    }

    private fun emitLocation(loc: Location) {
        _currentFix.value = DeviceFix(
            point = GeoPoint(loc.latitude, loc.longitude),
            accuracyMeters = loc.accuracy,
            timestampMs = System.currentTimeMillis()
        )
    }

    @SuppressLint("MissingPermission")
    fun start() {
        if (isTracking) return
        isTracking = true
        try {
            fusedClient.lastLocation.addOnSuccessListener { loc ->
                if (loc != null && _currentFix.value == null) emitLocation(loc)
            }
            val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 2500L)
                .setMinUpdateIntervalMillis(1500L)
                .setMinUpdateDistanceMeters(1.5f)
                .build()
            fusedClient.requestLocationUpdates(request, fusedCallback, Looper.getMainLooper())
        } catch (e: Exception) {
            Log.w(TAG, "Fused location unavailable, trying LocationManager: ${e.message}")
            startLegacyFallback()
        }
    }

    @SuppressLint("MissingPermission")
    private fun startLegacyFallback() {
        try {
            locationManager?.let { lm ->
                if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                    lm.requestLocationUpdates(
                        LocationManager.GPS_PROVIDER,
                        2500L,
                        1.5f,
                        legacyListener,
                        Looper.getMainLooper()
                    )
                    lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)?.let { emitLocation(it) }
                } else if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                    lm.requestLocationUpdates(
                        LocationManager.NETWORK_PROVIDER,
                        3000L,
                        5f,
                        legacyListener,
                        Looper.getMainLooper()
                    )
                    lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)?.let { emitLocation(it) }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Legacy location fallback failed: ${e.message}")
        }
    }

    fun stop() {
        if (!isTracking) return
        isTracking = false
        try {
            fusedClient.removeLocationUpdates(fusedCallback)
        } catch (_: Exception) {
        }
        try {
            locationManager?.removeUpdates(legacyListener)
        } catch (_: Exception) {
        }
    }

    companion object {
        private const val TAG = "LocationTracker"
    }
}
