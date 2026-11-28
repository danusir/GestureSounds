package com.gesturearena

import android.content.Context
import android.content.SharedPreferences
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.roundToInt

/** Общее состояние для экрана и фонового сервиса: один детектор жестов, один набор звуков. */
object Hub {
    private var inited = false
    private lateinit var sm: SensorManager
    private var vib: Vibrator? = null
    lateinit var board: SoundBoard
    lateinit var detector: GestureDetector
    lateinit var prefs: SharedPreferences

    // датчики читаем в отдельном потоке, чтобы интерфейс не задерживал звук
    private val thread = HandlerThread("gestures").also { it.start() }
    private val handler = Handler(thread.looper)

    var bg by mutableStateOf(false)            // фоновый режим включён
    var visible = false                        // экран приложения открыт
    var sens by mutableFloatStateOf(1f)        // чувствительность жестов

    fun init(ctx: Context) {
        if (inited) return
        val app = ctx.applicationContext
        prefs = app.getSharedPreferences("gs", Context.MODE_PRIVATE)
        sm = app.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        vib = app.getSystemService(Vibrator::class.java)
        board = SoundBoard(app, prefs) { ms -> buzz(ms) }
        detector = GestureDetector(board)
        board.engine = detector.engine
        bg = prefs.getBoolean("bg", false)
        sens = prefs.getFloat("sens", 1f)
        Tuning.sens = sens
        inited = true
    }

    fun buzz(ms: Int) {
        vib?.vibrate(VibrationEffect.createOneShot(ms.toLong(), VibrationEffect.DEFAULT_AMPLITUDE))
    }

    fun saveBg(on: Boolean) {
        bg = on
        prefs.edit().putBoolean("bg", on).apply()
    }

        @JvmName("applySens") fun setSens(v: Float) {
        val s = ((v * 10f).roundToInt() / 10f).coerceIn(0.6f, 1.6f)
        sens = s
        Tuning.sens = s
        prefs.edit().putFloat("sens", s).apply()
    }

    /** Датчики включены, если приложение открыто ИЛИ включён фон. Вызывать можно сколько угодно раз. */
    fun sync() {
        sm.unregisterListener(detector)
        if (bg || visible) {
            for (t in listOf(Sensor.TYPE_LINEAR_ACCELERATION, Sensor.TYPE_GYROSCOPE)) {
                // 10 мс между отсчётами и без пакетной задержки: быстрее реакция
                sm.getDefaultSensor(t)?.let { sm.registerListener(detector, it, 10_000, 0, handler) }
            }
            // поза руки (наклон, "рука поднята"): датчик гравитации, а если его нет - акселерометр
            val grav = sm.getDefaultSensor(Sensor.TYPE_GRAVITY)
            if (grav != null) {
                detector.rawAccelFallback = false
                sm.registerListener(detector, grav, 20_000, 0, handler)
            } else {
                detector.rawAccelFallback = true
                sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { sm.registerListener(detector, it, 20_000, 0, handler) }
            }
        }
    }
}
