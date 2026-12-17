package com.fitnnes.gym.alarm

import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import kotlin.math.abs

/**
 * Analizador de frames de cámara que estima "movimiento" comparando el plano
 * de luminancia (Y) de cada frame con el anterior.
 *
 * Devuelve un score 0..1 por frame: la diferencia media de luminancia
 * normalizada. Con el teléfono quieto en un sitio fijo el ruido de sensor
 * queda muy por debajo del umbral; cualquier desplazamiento real del cuerpo
 * (o agitar el teléfono) lo supera.
 *
 * NOTA honesta: esto detecta movimiento de imagen, no "estoy de pie".
 * Agitar el teléfono también puntúa. La fusión con acelerómetro/giroscopio
 * y la verificación de cuerpo completo quedan como mejora pendiente.
 */
class MotionAnalyzer(
    private val onScore: (Float) -> Unit
) : ImageAnalysis.Analyzer {

    private var previous: ByteArray? = null

    override fun analyze(image: ImageProxy) {
        try {
            val score = computeScore(image)
            onScore(score)
        } finally {
            image.close()
        }
    }

    private fun computeScore(image: ImageProxy): Float {
        val plane = image.planes[0]
        val buffer = plane.buffer
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        val w = image.width
        val h = image.height

        // Muestra una rejilla ~64x36 para que el cálculo sea barato por frame.
        val step = (minOf(w, h) / GRID).coerceAtLeast(4)
        val cols = (w / step).coerceAtLeast(1)
        val rows = (h / step).coerceAtLeast(1)

        val current = ByteArray(cols * rows)
        var i = 0
        for (gy in 0 until rows) {
            val y = gy * step
            val rowBase = y * rowStride
            for (gx in 0 until cols) {
                val x = gx * step
                current[i++] = buffer.get(rowBase + x * pixelStride)
            }
        }

        val prev = previous
        previous = current

        if (prev == null || prev.size != current.size) return 0f

        var sum = 0L
        for (j in current.indices) {
            sum += abs(current[j].toInt() - prev[j].toInt())
        }
        return (sum.toFloat() / current.size / 255f).coerceIn(0f, 1f)
    }

    companion object {
        private const val GRID = 48
    }
}
