package com.fitnnes.gym.warmup

/**
 * Cuenta flexiones a partir del ángulo del codo (hombro-codo-muñeca).
 *
 * Una flexión = el codo pasa de extendido (arriba) a doblado (abajo) y vuelve a
 * extenderse. Solo cuenta si el cuerpo está horizontal (así no suma por mover
 * los brazos de pie) y respeta un tiempo mínimo entre repeticiones.
 */
class PushUpCounter {

    enum class Phase { UNKNOWN, UP, DOWN }

    var count = 0
        private set
    var phase = Phase.UNKNOWN
        private set

    private var smoothed: Float? = null
    private var lastRepAt = 0L

    fun reset() {
        count = 0
        phase = Phase.UNKNOWN
        smoothed = null
        lastRepAt = 0L
    }

    /** Se llama cuando se pierde el cuerpo o no está en posición: vuelve a esperar "arriba". */
    fun lostPosition() {
        phase = Phase.UNKNOWN
        smoothed = null
    }

    /**
     * @return true si con este frame se acaba de completar una flexión.
     */
    fun update(elbowAngle: Float, bodyHorizontal: Boolean, nowMs: Long): Boolean {
        if (!bodyHorizontal) {
            lostPosition()
            return false
        }
        // Suavizado para que el temblor de la detección no cuente de más.
        val a = smoothed?.let { it + SMOOTHING * (elbowAngle - it) } ?: elbowAngle
        smoothed = a

        when {
            a >= UP_ANGLE -> {
                if (phase == Phase.DOWN && nowMs - lastRepAt >= MIN_REP_MS) {
                    count++
                    lastRepAt = nowMs
                    phase = Phase.UP
                    return true
                }
                phase = Phase.UP
            }
            a <= DOWN_ANGLE -> {
                // Solo cuenta como "abajo" si antes estuvo arriba (ciclo completo).
                if (phase == Phase.UP) phase = Phase.DOWN
            }
        }
        return false
    }

    companion object {
        /** Codo casi extendido. */
        const val UP_ANGLE = 150f
        /** Codo bien doblado (pecho cerca del suelo). */
        const val DOWN_ANGLE = 100f
        private const val SMOOTHING = 0.5f
        private const val MIN_REP_MS = 450L
    }
}
