package com.fitnnes.gym.data

import java.util.UUID

data class BodyWeightEntry(
    val id: String = UUID.randomUUID().toString(),
    val dateMillis: Long = System.currentTimeMillis(),
    val weight: Float
)

data class SetRecord(
    val setNumber: Int,
    val weight: Float,
    val reps: Int,
    val completed: Boolean = true,
    val targetReps: Int = 0 // 0 = registro sin objetivo
)

data class WorkoutSession(
    val id: String = UUID.randomUUID().toString(),
    val exerciseId: String,
    val exerciseName: String,
    val tags: List<String> = emptyList(),
    val dateMillis: Long = System.currentTimeMillis(),
    val durationSeconds: Int,
    val calories: Int,
    // Campos nuevos para integración Liftosaur
    val sets: List<SetRecord> = emptyList(), // Series registradas con peso y reps
    val planId: String? = null, // Plan al que pertenece (si aplica)
    val bodyWeight: Float? = null // Peso corporal del día (opcional)
)
