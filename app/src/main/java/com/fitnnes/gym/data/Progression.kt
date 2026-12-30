package com.fitnnes.gym.data

import java.util.UUID

/**
 * Estado de progreso de un ejercicio específico.
 * Guarda el último peso usado, racha de fallos, etc.
 */
data class ExerciseProgress(
    val exerciseId: String,
    val lastWeight: Float = 0f,
    val lastReps: Int = 0,
    val lastDateMillis: Long = 0,
    val failures: Int = 0, // Contador de fallos consecutivos
    val deloadCount: Int = 0, // Cuántas veces se ha hecho deload
    val personalRecordWeight: Float = 0f, // PR de peso
    val personalRecordReps: Int = 0 // PR de reps
)

/**
 * Configuración de carga progresiva por ejercicio.
 * Similar a la lógica de Liftoscript pero simplificada.
 */
data class ProgressionConfig(
    val exerciseId: String,
    val weightIncrement: Float = 2.5f, // Incremento de peso en kg/lb
    val repTarget: Int = 5, // Reps objetivo para aumentar peso
    val maxFailures: Int = 3, // Fallos antes de deload
    val deloadPercentage: Float = 0.9f, // Porcentaje para deload (90%)
    val unit: WeightUnit = WeightUnit.KG
)

enum class WeightUnit {
    KG, LB
}

/**
 * Calcula el siguiente peso basado en el resultado actual.
 * Retorna el peso sugerido y si hubo deload.
 */
fun calculateNextWeight(
    currentWeight: Float,
    currentReps: Int,
    targetReps: Int,
    failures: Int,
    config: ProgressionConfig
): Pair<Float, Boolean> {
    return if (currentReps >= targetReps) {
        // Completó reps objetivo: aumentar peso
        Pair(currentWeight + config.weightIncrement, false)
    } else {
        // No completó: incrementar fallos
        val newFailures = failures + 1
        if (newFailures >= config.maxFailures) {
            // Demasiados fallos: deload
            Pair(currentWeight * config.deloadPercentage, true)
        } else {
            // Mantener peso
            Pair(currentWeight, false)
        }
    }
}
