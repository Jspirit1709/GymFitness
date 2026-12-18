package com.fitnnes.gym.alarm

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Detector de "movimiento de ejercicio" con el acelerómetro.
 *
 * La idea: una sentadilla/flexión produce una señal CUASI-PERIÓDICA — el
 * cuerpo sube y baja a ~0.3-1 Hz. Agitar el teléfono produce vibración
 * errática de frecuencia alta. Este detector exige AMBAS cosas:
 *  - varianza de aceleración dinámica suficiente (te estás moviendo de verdad)
 *  - pocas inversiones de signo por ventana (ritmo de ejercicio, no tembleque)
 *
 * No es visión artificial: no distingue "sentadilla" de "jumping jack", pero
 * sí descarta el truco de solo sacudir el teléfono.
 */
class ExerciseMotionDetector(
    context: Context,
    private val onExerciseMotion: (Boolean) -> Unit
) : SensorEventListener {

    private val sensorManager =
        context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val accel: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    // Filtro paso-bajo para estimar la gravedad y quedarnos con la parte dinámica.
    private val gravity = floatArrayOf(0f, 0f, 9.81f)
    private val alpha = 0.85f

    // Ventana deslizante de ~2 s a ~50 Hz.
    private val window = FloatArray(WINDOW_SIZE)
    private var index = 0
    private var filled = 0

    @Volatile
    private var lastActiveAt = 0L

    fun start() {
        accel?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
        }
    }

    fun stop() {
        sensorManager.unregisterListener(this)
    }

    /** true si en los últimos ~800 ms hubo movimiento tipo ejercicio. */
    fun isActive(): Boolean =
        System.currentTimeMillis() - lastActiveAt < ACTIVE_WINDOW_MS

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_ACCELEROMETER) return
        val v = event.values
        val dyn = FloatArray(3)
        for (i in 0..2) {
            gravity[i] = gravity[i] * alpha + v[i] * (1 - alpha)
            dyn[i] = v[i] - gravity[i]
        }
        val magnitude = sqrt(dyn[0] * dyn[0] + dyn[1] * dyn[1] + dyn[2] * dyn[2])

        window[index] = magnitude
        index = (index + 1) % WINDOW_SIZE
        if (filled < WINDOW_SIZE) filled++
        if (filled < WINDOW_SIZE) return

        evaluate()
    }

    private fun evaluate() {
        // Media y varianza de la magnitud dinámica en la ventana.
        var sum = 0f
        var sumSq = 0f
        var min = Float.MAX_VALUE
        var max = Float.MIN_VALUE
        for (i in 0 until WINDOW_SIZE) {
            val x = window[i]
            sum += x
            sumSq += x * x
            if (x < min) min = x
            if (x > max) max = x
        }
        val mean = sum / WINDOW_SIZE
        val variance = (sumSq / WINDOW_SIZE) - mean * mean
        val amplitude = max - min

        // Inversiones de signo respecto a la media = "crests" del ejercicio.
        var crossings = 0
        var prevSign = 0
        for (i in 0 until WINDOW_SIZE) {
            val d = window[i] - mean
            val sign = when {
                d > 0.05f -> 1
                d < -0.05f -> -1
                else -> 0
            }
            if (sign != 0) {
                if (prevSign != 0 && sign != prevSign) crossings++
                prevSign = sign
            }
        }

        // Ejercicio = amplitud decente + varianza real + ritmo periódico
        // (1..6 inversiones en ~2 s ≈ 0.25-1.5 Hz; el tembleque da muchas más).
        val isExercise = amplitude > MIN_AMPLITUDE &&
            variance > MIN_VARIANCE &&
            crossings in 1..MAX_CROSSINGS

        if (isExercise) {
            lastActiveAt = System.currentTimeMillis()
            onExerciseMotion(true)
        } else if (!isActive()) {
            onExerciseMotion(false)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    companion object {
        private const val WINDOW_SIZE = 100      // ~2 s a SENSOR_DELAY_GAME
        private const val ACTIVE_WINDOW_MS = 800L
        private const val MIN_AMPLITUDE = 0.8f   // m/s^2 pico a pico aprox
        private const val MIN_VARIANCE = 0.15f
        private const val MAX_CROSSINGS = 6
    }
}
