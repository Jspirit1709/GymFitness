package com.fitnnes.gym.data

/**
 * Calculadora de discos para levantamiento de pesas.
 * Dado un peso objetivo, calcula qué discos poner en cada lado de la barra.
 */
object PlateCalculator {

    data class PlateCombination(
        val plates: List<Float>, // Discos por lado (ordenados de mayor a menor)
        val totalWeight: Float, // Peso total incluyendo barra
        val isExact: Boolean // Si es exacto o si hubo redondeo
    )

    /**
     * Calcula qué discos poner en cada lado para alcanzar el peso objetivo.
     * @param targetWeight Peso objetivo total (incluyendo barra)
     * @param barWeight Peso de la barra
     * @param availablePlates Discos disponibles (en orden ascendente)
     * @return Combinación de discos por lado
     */
    fun calculatePlates(
        targetWeight: Float,
        barWeight: Float,
        availablePlates: List<Float>
    ): PlateCombination {
        // Peso a cargar en discos (total - barra) / 2 (un lado)
        val weightPerSide = (targetWeight - barWeight) / 2f

        if (weightPerSide <= 0) {
            return PlateCombination(emptyList(), barWeight, true)
        }

        // Ordenar discos de mayor a menor
        val sortedPlates = availablePlates.sortedDescending()
        val platesPerSide = mutableListOf<Float>()
        var remaining = weightPerSide

        for (plate in sortedPlates) {
            while (remaining >= plate - 0.01f) { // Tolerancia de 0.01 para flotantes
                platesPerSide.add(plate)
                remaining -= plate
            }
        }

        val totalWeight = barWeight + platesPerSide.sum() * 2
        val isExact = remaining < 0.01f

        return PlateCombination(platesPerSide, totalWeight, isExact)
    }

    /**
     * Convierte la combinación de discos a un string legible.
     * Ejemplo: "20kg x2, 10kg x2, 5kg x2" (significa 2x20, 2x10, 2x5 por lado)
     */
    fun formatCombination(combination: PlateCombination): String {
        if (combination.plates.isEmpty()) {
            return "Solo barra (${combination.totalWeight})"
        }

        // Contar cuántos de cada plato
        val counts = combination.plates.groupingBy { it }.eachCount()
        val sorted = counts.entries.sortedByDescending { it.key }

        val parts = sorted.map { (plate, count) ->
            "${plate}kg x${count}"
        }

        val result = parts.joinToString(", ")
        val exact = if (combination.isExact) "" else " (≈)"
        return "$result por lado${exact} = ${combination.totalWeight}kg total"
    }

    /**
     * Obtiene los discos disponibles desde las preferencias del usuario.
     */
    fun getAvailablePlates(): List<Float> {
        val platesStr = AppPrefs.availablePlates
        return platesStr.split(",")
            .mapNotNull { it.trim().toFloatOrNull() }
            .filter { it > 0 }
            .sorted()
    }
}
