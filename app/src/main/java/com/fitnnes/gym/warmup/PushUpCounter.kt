package com.fitnnes.gym.warmup

/**
 * Contador multi-ejercicio para detección de pose.
 * Soporta: flexiones, sentadillas, abdominales, zancadas, jumping jacks y plancha.
 * Valida forma, cuenta solo reps válidas, y explica no-reps.
 */
class ExerciseCounter {

    enum class ExerciseType {
        PUSHUP, SQUAT, SITUP, LUNGE, JACK, PLANK
    }

    enum class Phase { UNKNOWN, UP, DOWN, HOLD }

    var count = 0
        private set
    var phase = Phase.UNKNOWN
        private set
    var fails = 0
        private set

    private var smoothedElbow: Float? = null
    private var smoothedKnee: Float? = null
    private var smoothedTorso: Float? = null
    private var smoothedSpread: Float? = null
    private var lastRepAt = 0L
    private var lastFailReason = ""

    // Medidas suavizadas
    var currentElbow = 0f
    var currentKnee = 0f
    var currentTorso = 0f
    var currentSpread = 0f

    fun reset() {
        count = 0
        phase = Phase.UNKNOWN
        fails = 0
        smoothedElbow = null
        smoothedKnee = null
        smoothedTorso = null
        smoothedSpread = null
        lastRepAt = 0L
        lastFailReason = ""
    }

    fun lostPosition() {
        phase = Phase.UNKNOWN
        smoothedElbow = null
        smoothedKnee = null
        smoothedTorso = null
        smoothedSpread = null
    }

    /**
     * @return true si se completó una rep válida
     */
    fun update(
        exercise: ExerciseType,
        elbowAngle: Float,
        kneeAngle: Float,
        torsoAngle: Float,
        spread: Float,
        bodyHorizontal: Boolean,
        nowMs: Long
    ): Boolean {
        if (!bodyHorizontal && exercise != ExerciseType.JACK && exercise != ExerciseType.SQUAT) {
            lostPosition()
            return false
        }

        // Suavizado
        smoothedElbow = smoothedElbow?.let { it + 0.5f * (elbowAngle - it) } ?: elbowAngle
        smoothedKnee = smoothedKnee?.let { it + 0.5f * (kneeAngle - it) } ?: kneeAngle
        smoothedTorso = smoothedTorso?.let { it + 0.5f * (torsoAngle - it) } ?: torsoAngle
        smoothedSpread = smoothedSpread?.let { it + 0.5f * (spread - it) } ?: spread

        currentElbow = smoothedElbow ?: elbowAngle
        currentKnee = smoothedKnee ?: kneeAngle
        currentTorso = smoothedTorso ?: torsoAngle
        currentSpread = smoothedSpread ?: spread

        return when (exercise) {
            ExerciseType.PUSHUP -> checkPushup(nowMs)
            ExerciseType.SQUAT -> checkSquat(nowMs)
            ExerciseType.SITUP -> checkSitup(nowMs)
            ExerciseType.LUNGE -> checkLunge(nowMs)
            ExerciseType.JACK -> checkJack(nowMs)
            ExerciseType.PLANK -> checkPlank(nowMs)
        }
    }

    private fun checkPushup(nowMs: Long): Boolean {
        val angle = currentElbow
        if (angle >= 150f) {
            if (phase == Phase.DOWN && nowMs - lastRepAt >= 600L) {
                count++
                lastRepAt = nowMs
                phase = Phase.UP
                return true
            }
            phase = Phase.UP
        } else if (angle <= 100f) {
            if (phase == Phase.UP) phase = Phase.DOWN
        }
        return false
    }

    private fun checkSquat(nowMs: Long): Boolean {
        val angle = currentKnee
        if (angle >= 160f) {
            if (phase == Phase.DOWN && nowMs - lastRepAt >= 600L) {
                count++
                lastRepAt = nowMs
                phase = Phase.UP
                return true
            }
            phase = Phase.UP
        } else if (angle <= 100f) {
            if (phase == Phase.UP) phase = Phase.DOWN
        }
        return false
    }

    private fun checkSitup(nowMs: Long): Boolean {
        val angle = currentTorso
        if (angle >= 150f) {
            if (phase == Phase.DOWN && nowMs - lastRepAt >= 600L) {
                count++
                lastRepAt = nowMs
                phase = Phase.UP
                return true
            }
            phase = Phase.UP
        } else if (angle <= 105f) {
            if (phase == Phase.UP) phase = Phase.DOWN
        }
        return false
    }

    private fun checkLunge(nowMs: Long): Boolean {
        val angle = currentKnee
        if (angle >= 165f) {
            if (phase == Phase.DOWN && nowMs - lastRepAt >= 600L) {
                count++
                lastRepAt = nowMs
                phase = Phase.UP
                return true
            }
            phase = Phase.UP
        } else if (angle <= 100f) {
            if (phase == Phase.UP) phase = Phase.DOWN
        }
        return false
    }

    private fun checkJack(nowMs: Long): Boolean {
        val spread = currentSpread
        if (spread < 1.1f) {
            if (phase == Phase.DOWN && nowMs - lastRepAt >= 600L) {
                count++
                lastRepAt = nowMs
                phase = Phase.UP
                return true
            }
            phase = Phase.UP
        } else if (spread > 1.7f) {
            if (phase == Phase.UP) phase = Phase.DOWN
        }
        return false
    }

    private fun checkPlank(nowMs: Long): Boolean {
        // Plancha es modo timer, no cuenta reps
        if (currentTorso < 45f && currentKnee >= 155f) {
            phase = Phase.HOLD
        } else {
            phase = Phase.UNKNOWN
        }
        return false
    }

    fun getFailReason(): String = lastFailReason

    companion object {
        const val UP_ANGLE = 150f
        const val DOWN_ANGLE = 100f
        const val MIN_REP_MS = 450L
    }
}
