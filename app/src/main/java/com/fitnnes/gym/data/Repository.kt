package com.fitnnes.gym.data

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.fitnnes.gym.workoutdomain.Exercise
import com.fitnnes.gym.workoutdomain.ExercisePlan

/**
 * Repositorio en memoria + persistencia en SharedPreferences (JSON vía Gson).
 * Simple pero centraliza ejercicios, planes y el historial de sesiones completadas.
 */
object Repository {

    private const val PREFS = "gymfitness_data"
    private const val KEY_EXERCISES = "exercises"
    private const val KEY_PLANS = "plans"
    private const val KEY_SESSIONS = "sessions"
    private const val KEY_DEFAULTS_PURGED = "defaults_purged"

    private lateinit var prefs: SharedPreferences
    private val gson = Gson()

    private val exercises = mutableListOf<Exercise>()
    private val plans = mutableListOf<ExercisePlan>()
    private val sessions = mutableListOf<WorkoutSession>()

    private var initialized = false

    fun init(context: Context) {
        if (initialized) return
        prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        loadExercises()
        loadPlans()
        loadSessions()
        purgeSeededDefaultsOnce()
        initialized = true
    }

    // ---------- Ejercicios ----------

    fun getExercises(): List<Exercise> = exercises.sortedByDescending { it.createdAt }

    fun getExercise(id: String): Exercise? = exercises.find { it.id == id }

    fun upsertExercise(exercise: Exercise) {
        val idx = exercises.indexOfFirst { it.id == exercise.id }
        if (idx >= 0) exercises[idx] = exercise else exercises.add(0, exercise)
        saveExercises()
    }

    fun deleteExercise(id: String) {
        exercises.removeAll { it.id == id }
        plans.forEach { plan -> plan.exerciseIds = plan.exerciseIds.filterNot { it == id } }
        saveExercises()
        savePlans()
    }

    fun toggleFavourite(id: String) {
        exercises.find { it.id == id }?.let {
            it.favourite = !it.favourite
            saveExercises()
        }
    }

    fun allTags(): List<String> {
        return exercises.flatMap { it.tags }.distinct().sorted()
    }

    // ---------- Planes ----------

    fun getPlans(): List<ExercisePlan> = plans.sortedByDescending { it.createdAt }

    fun getPlan(id: String): ExercisePlan? = plans.find { it.id == id }

    fun upsertPlan(plan: ExercisePlan) {
        val idx = plans.indexOfFirst { it.id == plan.id }
        if (idx >= 0) plans[idx] = plan else plans.add(0, plan)
        savePlans()
    }

    fun deletePlan(id: String) {
        plans.removeAll { it.id == id }
        savePlans()
    }

    fun getExercisesForPlan(plan: ExercisePlan): List<Exercise> {
        return plan.exerciseIds.mapNotNull { id -> exercises.find { it.id == id } }
    }

    // ---------- Sesiones / historial ----------

    fun addSession(session: WorkoutSession) {
        sessions.add(0, session)
        saveSessions()
    }

    fun getSessions(): List<WorkoutSession> = sessions.sortedByDescending { it.dateMillis }

    fun getSessionsLastNDays(days: Int): List<WorkoutSession> {
        val cutoff = System.currentTimeMillis() - days.toLong() * 24 * 60 * 60 * 1000
        return sessions.filter { it.dateMillis >= cutoff }
    }

    // ---------- Importación / exportación ----------

    /**
     * Importa entrenamientos y sesiones desde un JSON externo. Devuelve la cantidad de
     * ejercicios importados. Lanza excepción si el JSON es inválido.
     */
    fun importWorkoutsJson(json: String): Int {
        val imported = WorkoutImportExport.parseImport(json)
        if (imported.exercises.isEmpty()) return 0
        exercises.addAll(0, imported.exercises)
        saveExercises()
        groupImportedIntoPlans(imported.exercises)
        // Importar sesiones (historial de entrenamientos)
        if (imported.sessions.isNotEmpty()) {
            sessions.addAll(0, imported.sessions)
            saveSessions()
        }
        return imported.exercises.size
    }

    private fun groupImportedIntoPlans(imported: List<Exercise>) {
        // Agrupa por el texto antes de ":" (ej. "Lunes"), ignorando emojis y numeros iniciales.
        val groups = LinkedHashMap<String, MutableList<Exercise>>()
        for (ex in imported) {
            val idx = ex.name.indexOf(':')
            if (idx <= 0) continue
            val key = ex.name.substring(0, idx)
                .filter { it.isLetterOrDigit() || it == ' ' }
                .replace(Regex("^[0-9\\s]+"), "")
                .trim()
            if (key.isEmpty() || key.length > 30) continue
            groups.getOrPut(key) { mutableListOf() }.add(ex)
        }
        val base = System.currentTimeMillis()
        var created = 0
        for ((key, list) in groups) {
            if (list.size < 2) continue
            var name = "Plan - $key"
            var n = 2
            while (plans.any { it.name == name }) { name = "Plan - $key ($n)"; n++ }
            plans.add(
                ExercisePlan(
                    name = name,
                    exerciseIds = list.map { it.id },
                    createdAt = base - created
                )
            )
            created++
        }
        if (created > 0) savePlans()
    }

    /** Exporta todos los ejercicios y sesiones actuales a un JSON descargable. */
    fun exportWorkoutsJson(): String {
        return WorkoutImportExport.exportToJson(exercises, sessions)
    }

    // ---------- Persistencia ----------

    private fun loadExercises() {
        val json = prefs.getString(KEY_EXERCISES, null) ?: return
        val type = object : TypeToken<List<Exercise>>() {}.type
        runCatching { gson.fromJson<List<Exercise>>(json, type) }.getOrNull()?.let {
            exercises.clear(); exercises.addAll(it)
        }
    }

    private fun saveExercises() {
        prefs.edit().putString(KEY_EXERCISES, gson.toJson(exercises)).apply()
    }

    private fun loadPlans() {
        val json = prefs.getString(KEY_PLANS, null) ?: return
        val type = object : TypeToken<List<ExercisePlan>>() {}.type
        runCatching { gson.fromJson<List<ExercisePlan>>(json, type) }.getOrNull()?.let {
            plans.clear(); plans.addAll(it)
        }
    }

    private fun savePlans() {
        prefs.edit().putString(KEY_PLANS, gson.toJson(plans)).apply()
    }

    private fun loadSessions() {
        val json = prefs.getString(KEY_SESSIONS, null) ?: return
        val type = object : TypeToken<List<WorkoutSession>>() {}.type
        runCatching { gson.fromJson<List<WorkoutSession>>(json, type) }.getOrNull()?.let {
            sessions.clear(); sessions.addAll(it)
        }
    }

    private fun saveSessions() {
        // Guardamos todas las sesiones sin límite para mantener el historial completo
        prefs.edit().putString(KEY_SESSIONS, gson.toJson(sessions)).apply()
    }

    /**
     * La app ya no trae ejercicios de ejemplo: arranca vacía para que solo
     * existan los que crea el usuario. Esta limpieza corre una sola vez en
     * instalaciones que aún tengan los 6 ejercicios que se sembraban antes
     * (Burpees, Jumping Jacks, Plank, Push Ups, Ropes, Yoga) y los saca de
     * los planes que los referenciaban.
     */
    private fun purgeSeededDefaultsOnce() {
        if (prefs.getBoolean(KEY_DEFAULTS_PURGED, false)) return
        val defaultNames = setOf(
            "Burpees", "Jumping Jacks", "Plank", "Push Ups", "Ropes", "Yoga"
        )
        val removedIds = exercises
            .filter { it.name in defaultNames }
            .map { it.id }
            .toSet()
        if (removedIds.isNotEmpty()) {
            exercises.removeAll { it.id in removedIds }
            plans.forEach { plan ->
                plan.exerciseIds = plan.exerciseIds.filterNot { it in removedIds }
            }
            saveExercises()
            savePlans()
        }
        prefs.edit().putBoolean(KEY_DEFAULTS_PURGED, true).apply()
    }
}
