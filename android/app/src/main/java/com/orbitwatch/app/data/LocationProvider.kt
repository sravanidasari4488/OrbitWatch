package com.orbitwatch.app.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import com.orbitwatch.app.data.local.SavedLocation
import com.orbitwatch.app.data.local.SessionStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.tasks.await
import javax.inject.Inject
import javax.inject.Singleton

/** Resolves the observer's position: a manual override wins, then the device GPS/network fix, then the last saved one. */
@Singleton
class LocationProvider @Inject constructor(
    @ApplicationContext private val context: Context,
    private val session: SessionStore,
) {
    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** Returns the best known location and persists it, or null if none is available. */
    @SuppressLint("MissingPermission")
    suspend fun resolve(): SavedLocation? {
        val saved = session.currentLocation()
        if (saved?.isManual == true) return saved
        if (!hasPermission()) return saved
        return try {
            val client = LocationServices.getFusedLocationProviderClient(context)
            // Pass-prediction accuracy is insensitive to a few km, so balanced power is plenty.
            val fix = client.getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, CancellationTokenSource().token).await()
                ?: client.lastLocation.await()
            if (fix != null) {
                session.saveLocation(fix.latitude, fix.longitude, manual = false)
                SavedLocation(fix.latitude, fix.longitude, false)
            } else {
                saved
            }
        } catch (e: Exception) {
            saved
        }
    }
}
