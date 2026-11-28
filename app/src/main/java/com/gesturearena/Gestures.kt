package com.gesturearena

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener

/** Тонкая обёртка: датчики Android -> Engine. Вся логика жестов в Engine.kt. */
class GestureDetector(out: EngineOut) : SensorEventListener {
    val engine = Engine(out)

    /** true, если у часов нет датчика гравитации: тогда гравитацию берём из акселерометра. */
    @Volatile var rawAccelFallback = false
    private var fx = 0f; private var fy = 0f; private var fz = 9.8f

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onSensorChanged(e: SensorEvent) {
        val v = e.values
        when (e.sensor.type) {
            Sensor.TYPE_LINEAR_ACCELERATION -> engine.onAccel(e.timestamp, v[0], v[1], v[2])
            Sensor.TYPE_GYROSCOPE -> engine.onGyro(e.timestamp, v[0], v[1], v[2])
            Sensor.TYPE_GRAVITY -> engine.onGravity(e.timestamp, v[0], v[1], v[2])
            Sensor.TYPE_ACCELEROMETER -> if (rawAccelFallback) {
                fx += (v[0] - fx) * 0.1f; fy += (v[1] - fy) * 0.1f; fz += (v[2] - fz) * 0.1f
                engine.onGravity(e.timestamp, fx, fy, fz)
            }
        }
    }
}
