package com.orbitwatch.app.sky

import android.content.Context
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import javax.inject.Inject

/** Streams the phone's orientation as rotation matrices (device -> ENU world frame, magnetic north). */
class SkySensor @Inject constructor(@ApplicationContext private val context: Context) {
    private val manager get() = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager

    val isAvailable: Boolean get() = manager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) != null

    fun rotationMatrices(): Flow<FloatArray> = callbackFlow {
        val sensor = manager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        if (sensor == null) {
            close()
            return@callbackFlow
        }
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val matrix = FloatArray(9)
                SensorManager.getRotationMatrixFromVector(matrix, event.values)
                trySend(matrix)
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME)
        awaitClose { manager.unregisterListener(listener) }
    }.conflate()

    /** Magnetic declination in degrees (east positive): true azimuth = magnetic azimuth + declination. */
    fun declinationDeg(latDeg: Double, lonDeg: Double): Double =
        GeomagneticField(latDeg.toFloat(), lonDeg.toFloat(), 0f, System.currentTimeMillis()).declination.toDouble()
}
