package com.gesturearena

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.max
import kotlin.math.sqrt

/** JAB - рывок/щелчок/толчок, SLAP - боковой хлопок, SWING - широкая дуга, TOSS - бросок вниз, TWIST - кручение кисти. */
enum class GestureType { JAB, SLAP, SWING, TOSS, SHAKE, COMBO, TWIST }

fun gestureLabel(t: GestureType) = when (t) {
    GestureType.JAB -> "Рывок"
    GestureType.SLAP -> "Хлопок"
    GestureType.SWING -> "Взмах"
    GestureType.TOSS -> "Вниз"
    GestureType.SHAKE -> "Тряска"
    GestureType.COMBO -> "Серия"
    GestureType.TWIST -> "Кручение"
}

/** quietMs - сколько рука была неподвижна перед жестом; info - числа для экрана "Тест". */
data class GestureEvent(val type: GestureType, val power: Float, val quietMs: Long, val info: String = "")

/** Один ход туда или обратно (гитара, волна, газ мотоцикла). axis: 0=x (вдоль предплечья), 1=y, 2=z. */
data class Stroke(val dir: Int, val amp: Float, val gapMs: Long, val streak: Int, val axis: Int, val share: Float)

interface EngineOut {
    fun gesture(e: GestureEvent)
    fun stroke(s: Stroke)
    fun shake(amp: Float, streak: Int)   // каждая смена направления при тряске (автомат)
    fun tilt(on: Boolean)                // плавный наклон руки (кола)
}

object Tuning {
    @Volatile var sens = 1f
    const val START_ACCEL = 9f      // м/с^2
    const val START_GYRO = 5f       // рад/с
    const val FLICK_GYRO = 6.5f
    const val EARLY_MS = 35L
    const val WINDOW_MS = 150L
    const val SWING_ANGLE = 1.2f    // рад (~70 градусов)
    const val SLAP_ACCEL = 11f
    const val SHAKE_ACCEL = 6f
    const val STROKE_GYRO = 2.6f    // рад/с: с этого начинается ход (гитара, волна)
    const val TWIST_ANGLE = 0.6f

    val startAccel get() = START_ACCEL / sens
    val startGyro get() = START_GYRO / sens
    val flickGyro get() = FLICK_GYRO / sens
    val slapAccel get() = SLAP_ACCEL / sens
    val strokeOn get() = STROKE_GYRO / sens
}

/**
 * Оси часов: x - вдоль предплечья (3-9 часов, там же заводная головка), y - поперёк (12-6), z - из экрана.
 * Один жест = один "всплеск" движения. Тип решаем, когда движение затихло (обычно 40-100 мс),
 * а широкая дуга решается сразу, как только угол поворота набрался.
 */
class Engine(private val out: EngineOut) {

    // ---------- общее состояние ----------
    @Volatile var lastMotionNs = 0L
    @Volatile var gx = 0f; @Volatile var gy = 0f; @Volatile var gz = 1f   // единичный вектор гравитации в осях часов
    private var curA = 0f
    private var curG = 0f

    fun stillMs(nowNs: Long): Long = (nowNs - lastMotionNs) / 1_000_000
    /** Предплечье примерно горизонтально (рука поднята перед собой), а не висит вниз. */
    fun forearmHorizontal(): Boolean = abs(gx) < 0.6f

    // ---------- всплеск ----------
    private var active = false
    private var startNs = 0L
    private var peakA = 0f; private var peakG = 0f
    private var peakAx = 0f; private var peakAg = 0f
    private var pgx = 0f; private var pgy = 0f; private var pgz = 0f
    private val cum = FloatArray(3)
    private var peakAngle = 0f; private var peakAngleX = 0f
    private var burstQuiet = 0L
    private var lastGyroNs = 0L
    private var refractoryUntil = 0L
    private var waitQuiet = false
    private var waitCapNs = 0L
    private var quietSince = 0L
    private var moving = false
    private var quietMs = 0L

    // ---------- тряска по ускорению ----------
    private var lastShakeSign = 0
    private var lastShakeNs = 0L
    private var shakeRun = 0
    private fun shaking(ts: Long) = shakeRun >= 3 && ts - lastShakeNs < 300_000_000L

    // ---------- ходы по гироскопу ----------
    private var sState = 0
    private var sAxis = 0; private var sSign = 0
    private var sPeak = 0f; private var sShare = 0f
    private var lastStrokeNs = 0L; private var lastStrokeSign = 0; private var strokeStreak = 0

    // ---------- наклон ----------
    private var rx = 0f; private var ry = 0f; private var rz = 1f
    private var haveRef = false
    private var tiltOn = false
    private var lastGravNs = 0L
    private var gPeakRecent = 0f

    fun onGravity(ts: Long, x: Float, y: Float, z: Float) {
        val n = sqrt(x * x + y * y + z * z)
        if (n < 1f) return
        val ux = x / n; val uy = y / n; val uz = z / n
        gx = ux; gy = uy; gz = uz
        if (!haveRef) { rx = ux; ry = uy; rz = uz; haveRef = true; lastGravNs = ts; return }
        val dt = ((ts - lastGravNs) / 1e9f).coerceIn(0f, 0.1f)
        lastGravNs = ts
        val k = dt / 1.2f
        rx += (ux - rx) * k; ry += (uy - ry) * k; rz += (uz - rz) * k
        val rn = sqrt(rx * rx + ry * ry + rz * rz)
        rx /= rn; ry /= rn; rz /= rn
        val dot = (ux * rx + uy * ry + uz * rz).coerceIn(-1f, 1f)
        val deg = Math.toDegrees(acos(dot).toDouble()).toFloat()
        if (!tiltOn && deg > 40f && gPeakRecent < 5f) { tiltOn = true; out.tilt(true) }
        else if (tiltOn && deg < 18f) { tiltOn = false; out.tilt(false) }
    }

    fun onGyro(e_ts: Long, x: Float, y: Float, z: Float) {
        val ts = e_ts
        val g = sqrt(x * x + y * y + z * z)
        val dt = if (lastGyroNs == 0L) 0f else ((ts - lastGyroNs) / 1e9f).coerceAtMost(0.05f)
        lastGyroNs = ts
        curG = g
        if (g > 0.8f) lastMotionNs = ts
        gPeakRecent = max(g, gPeakRecent * 0.97f)
        updateWait(ts)
        strokeStep(ts, x, y, z, g)

        if (!active && canBegin(ts) && g > Tuning.startGyro && !shaking(ts)) begin(ts)
        if (active) {
            if (g > peakG) peakG = g
            if (abs(x) > pgx) pgx = abs(x)
            if (abs(y) > pgy) pgy = abs(y)
            if (abs(z) > pgz) pgz = abs(z)
            cum[0] += x * dt; cum[1] += y * dt; cum[2] += z * dt
            val a = sqrt(cum[0] * cum[0] + cum[1] * cum[1] + cum[2] * cum[2])
            if (a > peakAngle) peakAngle = a
            if (abs(cum[0]) > peakAngleX) peakAngleX = abs(cum[0])
            step(ts)
        }
    }

    fun onAccel(ts: Long, x: Float, y: Float, z: Float) {
        val mag = sqrt(x * x + y * y + z * z)
        curA = mag
        if (mag > 1.5f) lastMotionNs = ts
        updateWait(ts)

        if (!moving && mag > 2.5f) { moving = true; quietMs = (ts - lastMotionQuietRef) / 1_000_000 }
        if (mag > 2.5f) lastMotionQuietRef = ts else if (mag < 1.5f) moving = false

        // тряска: частые смены направления; нужно 3 подряд, чтобы ходьба не срабатывала
        if (ts - lastShakeNs > 500_000_000L) shakeRun = 0
        if (mag > Tuning.SHAKE_ACCEL) {
            val v = floatArrayOf(x, y, z)
            var di = 0
            if (abs(v[1]) > abs(v[di])) di = 1
            if (abs(v[2]) > abs(v[di])) di = 2
            val s = if (v[di] > 0) 1 else -1
            if (s != lastShakeSign) {
                val gap = (ts - lastShakeNs) / 1_000_000
                if (gap in 50..450) {
                    shakeRun++
                    if (shakeRun >= 3) out.shake(mag, shakeRun)
                } else shakeRun = 0
                lastShakeSign = s
                lastShakeNs = ts
            }
        }

        if (!active && canBegin(ts) && mag > Tuning.startAccel && !shaking(ts)) begin(ts)
        if (active) {
            if (mag > peakA) peakA = mag
            if (abs(x) > peakAx) peakAx = abs(x)
            val ag = abs(x * gx + y * gy + z * gz)
            if (ag > peakAg) peakAg = ag
            step(ts)
        }
    }
    private var lastMotionQuietRef = 0L

    private fun canBegin(ts: Long) = ts >= refractoryUntil && !waitQuiet

    /** После жеста ждём, пока рука успокоится (или 450 мс), чтобы возврат руки не считался вторым жестом. */
    private fun updateWait(ts: Long) {
        if (!waitQuiet) return
        if (curA < 2.5f && curG < 2f) {
            if (quietSince == 0L) quietSince = ts
            if (ts - quietSince > 60_000_000L) { waitQuiet = false; quietSince = 0L }
        } else quietSince = 0L
        if (ts > waitCapNs) { waitQuiet = false; quietSince = 0L }
    }

    private fun begin(ts: Long) {
        active = true
        startNs = ts
        peakA = 0f; peakG = 0f; peakAx = 0f; peakAg = 0f
        pgx = 0f; pgy = 0f; pgz = 0f
        cum.fill(0f); peakAngle = 0f; peakAngleX = 0f
        burstQuiet = quietMs
    }

    private fun twistLike(): Boolean {
        val s = pgx + pgy + pgz + 1e-3f
        return pgx / s >= 0.6f
    }

    private fun step(ts: Long) {
        val elapsedMs = (ts - startNs) / 1_000_000
        if (peakAngle >= Tuning.SWING_ANGLE && !twistLike()) { finish(ts, GestureType.SWING); return }
        val settled = elapsedMs >= Tuning.EARLY_MS && curG <= peakG * 0.4f && curA <= peakA * 0.5f
        if (settled || elapsedMs >= Tuning.WINDOW_MS) finish(ts, null)
    }

    private fun finish(ts: Long, forced: GestureType?) {
        active = false
        refractoryUntil = ts + 150_000_000L
        waitQuiet = true; quietSince = 0L; waitCapNs = ts + 450_000_000L
        if (peakA < Tuning.startAccel && peakG < Tuning.flickGyro) return
        val a = max(peakA, 1f)
        val sx = peakAx / a
        val sg = peakAg / a
        val type = forced ?: classify(sx, sg)
        val info = "A${peakA.toInt()} G${peakG.toInt()} ∠${Math.toDegrees(peakAngle.toDouble()).toInt()}° " +
            "x${(sx * 10).toInt()} v${(sg * 10).toInt()}"
        out.gesture(GestureEvent(type, max(peakA, peakG * 2.5f), burstQuiet, info))
    }

    private fun classify(sx: Float, sg: Float): GestureType {
        if (twistLike() && peakAngleX >= Tuning.TWIST_ANGLE && peakA < 15f) return GestureType.TWIST
        if (peakAngle >= Tuning.SWING_ANGLE) return GestureType.SWING
        if (sg >= 0.72f && peakA >= Tuning.startAccel) return GestureType.TOSS
        if (peakA >= Tuning.slapAccel && sx < 0.6f && peakAngle >= 0.4f) return GestureType.SLAP
        return GestureType.JAB
    }

    // ---------- ходы (гитара, волна, газ) ----------
    private fun strokeStep(ts: Long, x: Float, y: Float, z: Float, g: Float) {
        val v = floatArrayOf(x, y, z)
        val on = Tuning.strokeOn
        when (sState) {
            0 -> if (g > on) {
                var ax = 0
                if (abs(v[1]) > abs(v[ax])) ax = 1
                if (abs(v[2]) > abs(v[ax])) ax = 2
                sAxis = ax; sSign = if (v[ax] >= 0) 1 else -1
                sPeak = abs(v[ax]); sShare = sPeak / g; sState = 1
            }
            1 -> {
                val s = v[sAxis] * sSign
                if (s < 0f) { fireStroke(ts); sState = 0 }
                else {
                    if (s > sPeak) { sPeak = s; sShare = s / max(g, 0.1f) }
                    if (s < 0.7f * sPeak) { fireStroke(ts); sState = 2 }
                }
            }
            2 -> {
                val av = abs(v[sAxis])
                if (av < 0.45f * on) sState = 0
                else if (v[sAxis] * sSign < 0f && av > on) {
                    sSign = -sSign; sPeak = av; sShare = av / max(g, 0.1f); sState = 1
                }
            }
        }
    }

    private fun fireStroke(ts: Long) {
        val gap = (ts - lastStrokeNs) / 1_000_000
        strokeStreak = if (gap < 800 && sSign != lastStrokeSign) strokeStreak + 1 else 1
        lastStrokeNs = ts
        lastStrokeSign = sSign
        out.stroke(Stroke(sSign, sPeak, gap, strokeStreak, sAxis, sShare))
    }
}
