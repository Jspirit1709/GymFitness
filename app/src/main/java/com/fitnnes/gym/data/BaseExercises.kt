package com.fitnnes.gym.data

import com.fitnnes.gym.workoutdomain.CustomInterval
import com.fitnnes.gym.workoutdomain.Exercise

/**
 * Lista inicial de ejercicios en español. La etiqueta es el músculo principal.
 * Los ids empiezan con "base_" para no chocar con los importados o creados por el usuario.
 */
object BaseExercises {

    private val strength = linkedMapOf(
        "Pecho" to listOf("Press de banca", "Press inclinado con mancuernas", "Aperturas con mancuernas", "Flexiones", "Fondos en paralelas", "Cruce de poleas"),
        "Espalda" to listOf("Dominadas", "Remo con barra", "Remo con mancuerna", "Jalón al pecho", "Remo en polea baja", "Peso muerto"),
        "Pierna" to listOf("Sentadilla", "Prensa de piernas", "Zancadas", "Peso muerto rumano", "Extensión de cuádriceps", "Curl femoral", "Elevación de talones", "Hip thrust"),
        "Hombro" to listOf("Press militar", "Press Arnold", "Elevaciones laterales", "Elevaciones frontales", "Pájaros", "Face pull"),
        "Brazo" to listOf("Curl con barra", "Curl con mancuernas", "Curl martillo", "Extensión de tríceps en polea", "Press francés", "Fondos en banco"),
        "Abdomen" to listOf("Abdominales", "Elevación de piernas", "Giro ruso")
    )

    private val timed = linkedMapOf(
        "Abdomen" to listOf("Plancha", "Plancha lateral"),
        "Cardio" to listOf("Saltos de tijera", "Burpees", "Escaladores", "Saltar la cuerda")
    )

    fun all(): List<Exercise> {
        val list = mutableListOf<Exercise>()
        strength.forEach { (muscle, names) ->
            names.forEach { name ->
                list.add(
                    Exercise(
                        id = idFor(name),
                        name = name,
                        restTime = 90,
                        useCustomIntervals = true,
                        customSequence = listOf(CustomInterval(name = name, time = 45, sets = 3, targetReps = 10)),
                        tags = mutableListOf(muscle)
                    )
                )
            }
        }
        timed.forEach { (muscle, names) ->
            names.forEach { name ->
                list.add(Exercise(id = idFor(name), name = name, workTime = 30, restTime = 15, tags = mutableListOf(muscle)))
            }
        }
        return list
    }

    private fun idFor(name: String) = "base_" + name.lowercase().replace(' ', '_')
}
