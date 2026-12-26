package com.astra.app.field

import android.content.Context
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.*

data class Pointing(val altitude: Double, val azimuth: Double, val accuracy: Int)

/** Rear camera direction in the local east/north/up frame, corrected to true north. */
class PointingSensor(ctx: Context, private val lat: Double, private val lon: Double, private val update: (Pointing) -> Unit) : SensorEventListener {
    private val manager=ctx.getSystemService(SensorManager::class.java)
    private val rotation=manager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private val matrix=FloatArray(9)
    private val declination=GeomagneticField(lat.toFloat(),lon.toFloat(),0f,System.currentTimeMillis()).declination
    fun start(): Boolean = rotation?.let { manager.registerListener(this,it,SensorManager.SENSOR_DELAY_UI) } ?: false
    fun stop() = manager.unregisterListener(this)
    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    override fun onSensorChanged(event: SensorEvent) {
        SensorManager.getRotationMatrixFromVector(matrix,event.values)
        val east=-matrix[2].toDouble(); val north=-matrix[5].toDouble(); val up=-matrix[8].toDouble()
        val az=(Math.toDegrees(atan2(east,north))+declination+360)%360
        update(Pointing(Math.toDegrees(asin(up.coerceIn(-1.0,1.0))),az,event.accuracy))
    }
    companion object { fun azDifference(target: Double, current: Double) = (target-current+540)%360-180 }
}
