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
    private const val KEY_PROGRESS = "progress"
    private const val KEY_PROGRESSION_CONFIG = "progression_config"
    private const val KEY_BODY_WEIGHTS = "body_weights"
    private const val KEY_DEFAULTS_PURGED = "defaults_purged"

    private lateinit var prefs: SharedPreferences
    private val gson = Gson()

    private val exercises = mutableListOf<Exercise>()
    private val plans = mutableListOf<ExercisePlan>()
    private val sessions = mutableListOf<WorkoutSession>()
    private val progressMap = mutableMapOf<String, ExerciseProgress>()
    private val progressionConfigs = mutableMapOf<String, ProgressionConfig>()
    private val bodyWeights = mutableListOf<BodyWeightEntry>()

    private var initialized = false

    fun init(context: Context) {
        if (initialized) return
        prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        loadExercises()
        loadPlans()
        loadSessions()
        loadProgress()
        loadProgressionConfigs()
        loadBodyWeights()
        purgeSeededDefaultsOnce()
        addBaseExercisesOnce()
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
        plans.forEach { plan ->
            plan.exerciseIds = plan.exerciseIds.filterNot { it == id }
            if (plan.safeDays().isNotEmpty()) {
                plan.days = plan.safeDays().map { day ->
                    day.copy(items = (day.items ?: emptyList()).filterNot { it.exerciseId == id })
                }
            }
        }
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
        return plan.allExerciseIds().mapNotNull { id -> exercises.find { it.id == id } }
    }

    fun getExercisesForPlanDay(plan: ExercisePlan, dayId: String?): List<Exercise> {
        val day = if (dayId != null) plan.safeDays().find { it.id == dayId } else null
        return if (day != null) {
            (day.items ?: emptyList()).mapNotNull { item -> exercises.find { it.id == item.exerciseId } }
        } else {
            getExercisesForPlan(plan)
        }
    }

    // ---------- Sesiones / historial ----------

    fun addSession(session: WorkoutSession, updateProgression: Boolean = true) {
        sessions.add(0, session)
        saveSessions()
        if (!updateProgression) return

        val completedSets = session.sets.filter { it.completed }
        if (completedSets.isNotEmpty() && session.exerciseId.isNotBlank()) {
            val prev = progressMap[session.exerciseId] ?: ExerciseProgress(exerciseId = session.exerciseId)
            val bestSet = completedSets.maxByOrNull { it.weight * it.reps } ?: completedSets.last()
            val maxWeight = completedSets.maxOf { it.weight }
            val maxReps = completedSets.maxOf { it.reps }

            val config = getProgressionConfig(session.exerciseId)
            val planItem = session.planId?.let { getPlan(it) }
                ?.safeDays()
                ?.flatMap { it.items ?: emptyList() }
                ?.find { it.exerciseId == session.exerciseId }
            // Si alguna serie no llegó a su objetivo, cuenta como fallo
            val failed = completedSets.firstOrNull { it.reps < it.targetReps }
            val refWeight = if (bestSet.targetReps > 0) maxWeight else bestSet.weight
            val refReps = failed?.reps ?: bestSet.reps
            val targetReps = failed?.targetReps
                ?: bestSet.targetReps.takeIf { it > 0 }
                ?: planItem?.targetReps ?: config.repTarget

            val (nextWeight, isDeload) = calculateNextWeight(
                currentWeight = refWeight,
                currentReps = refReps,
                targetReps = targetReps,
                failures = prev.failures,
                config = config
            )
            val newFailures = when {
                refReps >= targetReps -> 0
                isDeload -> 0
                else -> prev.failures + 1
            }
            val newDeloadCount = if (isDeload) prev.deloadCount + 1 else prev.deloadCount

            updateProgress(
                prev.copy(
                    lastWeight = refWeight,
                    lastReps = refReps,
                    lastDateMillis = session.dateMillis,
                    failures = newFailures,
                    deloadCount = newDeloadCount,
                    personalRecordWeight = maxOf(prev.personalRecordWeight, maxWeight),
                    personalRecordReps = maxOf(prev.personalRecordReps, maxReps)
                )
            )

            // Sin rutina: el nuevo peso se guarda en el editor del ejercicio
            val delta = kotlin.math.round(nextWeight * 2f) / 2f - refWeight
            if (refWeight > 0f && session.planId == null && delta != 0f && bestSet.targetReps > 0) {
                getExercise(session.exerciseId)?.let { exercise ->
                    exercise.customSequence.forEach { interval ->
                        interval.weight?.takeIf { it > 0f }?.let { interval.weight = (it + delta).coerceAtLeast(0f) }
                        interval.individualSets = interval.individualSets.map {
                            if (it.weight > 0f) it.copy(weight = (it.weight + delta).coerceAtLeast(0f)) else it
                        }
                    }
                    upsertExercise(exercise)
                }
            }

            // Actualiza el peso objetivo en la rutina para la próxima sesión si hubo cambio
            if (bestSet.weight > 0f && session.planId != null) {
                getPlan(session.planId)?.let { plan ->
                    if (plan.safeDays().isNotEmpty()) {
                        val roundedNext = (kotlin.math.round(nextWeight * 2f) / 2f).coerceAtLeast(0f)
                        plan.days = plan.safeDays().map { day ->
                            day.copy(
                                items = (day.items ?: emptyList()).map { item ->
                                    if (item.exerciseId == session.exerciseId) {
                                        item.copy(targetWeight = roundedNext)
                                    } else {
                                        item
                                    }
                                }
                            )
                        }
                        savePlans()
                    }
                }
            }
        }
    }

    fun getSessions(): List<WorkoutSession> = sessions.sortedByDescending { it.dateMillis }

    fun getSessionsLastNDays(days: Int): List<WorkoutSession> {
        val cutoff = System.currentTimeMillis() - days.toLong() * 24 * 60 * 60 * 1000
        return sessions.filter { it.dateMillis >= cutoff }
    }

    // ---------- Progreso de ejercicios (integración Liftosaur) ----------

    fun getProgress(exerciseId: String): ExerciseProgress? = progressMap[exerciseId]

    fun updateProgress(progress: ExerciseProgress) {
        progressMap[progress.exerciseId] = progress
        saveProgress()
    }

    fun getProgressionConfig(exerciseId: String): ProgressionConfig {
        return progressionConfigs.getOrPut(exerciseId) {
            ProgressionConfig(exerciseId = exerciseId)
        }
    }

    fun setProgressionConfig(config: ProgressionConfig) {
        progressionConfigs[config.exerciseId] = config
        saveProgressionConfigs()
    }

    fun getSuggestedNextWeight(exerciseId: String, targetRepsOverride: Int? = null): Pair<Float, Boolean>? {
        val progress = progressMap[exerciseId] ?: return null
        if (progress.lastWeight <= 0f) return null
        val config = getProgressionConfig(exerciseId)
        val target = targetRepsOverride ?: config.repTarget
        val (next, isDeload) = calculateNextWeight(
            currentWeight = progress.lastWeight,
            currentReps = progress.lastReps,
            targetReps = target,
            failures = progress.failures,
            config = config
        )
        val rounded = (kotlin.math.round(next * 2f) / 2f).coerceAtLeast(0f)
        return rounded to isDeload
    }

    fun getSessionsForExercise(exerciseId: String): List<WorkoutSession> {
        return sessions.filter { it.exerciseId == exerciseId }
            .sortedByDescending { it.dateMillis }
    }

    // ---------- Persistencia extendida ----------

    // ---------- Importación / exportación ----------

    /** Qué se importó, para mostrarlo al usuario. */
    data class ImportSummary(
        val exercises: Int,
        val plans: Int,
        val sessions: Int,
        val manualDays: Int,
        val settings: Int
    )

    /**
     * Importa un archivo de respaldo. Acepta tanto el formato viejo (solo ejercicios)
     * como la copia completa (ejercicios, planes, estadísticas, calendario y ajustes).
     * En una copia completa se combina por id: lo que ya existe se actualiza y no se duplica,
     * así puedes importar el mismo archivo varias veces sin repetir nada.
     * Lanza excepción si el JSON es inválido.
     */
    fun importWorkoutsJson(json: String): ImportSummary {
        val parsed = WorkoutImportExport.parseBackup(json, progressMap, progressionConfigs)

        if (!parsed.isFullBackup) {
            if (parsed.exercises.isEmpty()) return ImportSummary(0, 0, 0, 0, 0)
            exercises.addAll(0, parsed.exercises)
            saveExercises()
            val createdPlans = groupImportedIntoPlans(parsed.exercises)
            return ImportSummary(parsed.exercises.size, createdPlans, 0, 0, 0)
        }

        // Ejercicios: por id
        for (ex in parsed.exercises) {
            val idx = exercises.indexOfFirst { it.id == ex.id }
            if (idx >= 0) exercises[idx] = ex else exercises.add(0, ex)
        }
        saveExercises()

        // Planes: por id
        for (plan in parsed.plans) {
            val idx = plans.indexOfFirst { it.id == plan.id }
            if (idx >= 0) plans[idx] = plan else plans.add(0, plan)
        }
        savePlans()

        // Sesiones (estadísticas): solo las que no existen
        val knownIds = sessions.map { it.id }.toHashSet()
        val newSessions = parsed.sessions.filter { knownIds.add(it.id) }
        sessions.addAll(newSessions)
        sessions.sortByDescending { it.dateMillis }
        saveSessions()

        // Calendario marcado a mano
        val newDays = ManualWorkoutDays.addAll(parsed.manualDays)

        // Peso corporal: solo los que no existen (por id)
        val knownWeightIds = bodyWeights.map { it.id }.toHashSet()
        val newBodyWeights = parsed.bodyWeights.filter { knownWeightIds.add(it.id) }
        bodyWeights.addAll(newBodyWeights)
        bodyWeights.sortByDescending { it.dateMillis }
        saveBodyWeights()

        // Ajustes
        val restored = AppPrefs.restore(parsed.settings)

        // Progreso de ejercicios (integración Liftosaur)
        for ((id, progress) in parsed.progress) {
            progressMap[id] = progress
        }
        saveProgress()

        // Configuración de carga progresiva
        for ((id, config) in parsed.progressionConfigs) {
            progressionConfigs[id] = config
        }
        saveProgressionConfigs()

        return ImportSummary(parsed.exercises.size, parsed.plans.size, newSessions.size, newDays, restored)
    }

    private fun groupImportedIntoPlans(imported: List<Exercise>): Int {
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
        return created
    }

    /**
     * Exporta una copia completa: ejercicios, planes, estadísticas (sesiones),
     * días marcados del calendario y todos los ajustes de la app.
     */
    fun exportWorkoutsJson(): String {
        return WorkoutImportExport.exportToJson(
            exercises = exercises,
            plans = plans,
            sessions = sessions,
            manualDays = ManualWorkoutDays.getAll(),
            settings = AppPrefs.snapshot(),
            progress = progressMap,
            progressionConfigs = progressionConfigs,
            bodyWeights = bodyWeights
        )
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
        // conservamos como máximo 500 sesiones para no crecer indefinidamente
        while (sessions.size > 500) sessions.removeAt(sessions.size - 1)
        prefs.edit().putString(KEY_SESSIONS, gson.toJson(sessions)).apply()
    }

    private fun loadProgress() {
        val json = prefs.getString(KEY_PROGRESS, null) ?: return
        val type = object : TypeToken<Map<String, ExerciseProgress>>() {}.type
        runCatching { gson.fromJson<Map<String, ExerciseProgress>>(json, type) }.getOrNull()?.let {
            progressMap.clear(); progressMap.putAll(it)
        }
    }

    private fun saveProgress() {
        prefs.edit().putString(KEY_PROGRESS, gson.toJson(progressMap)).apply()
    }

    private fun loadProgressionConfigs() {
        val json = prefs.getString(KEY_PROGRESSION_CONFIG, null) ?: return
        val type = object : TypeToken<Map<String, ProgressionConfig>>() {}.type
        runCatching { gson.fromJson<Map<String, ProgressionConfig>>(json, type) }.getOrNull()?.let {
            progressionConfigs.clear(); progressionConfigs.putAll(it)
        }
    }

    private fun saveProgressionConfigs() {
        prefs.edit().putString(KEY_PROGRESSION_CONFIG, gson.toJson(progressionConfigs)).apply()
    }

    // ---------- Peso corporal ----------

    fun getBodyWeights(): List<BodyWeightEntry> = bodyWeights.sortedByDescending { it.dateMillis }

    fun addBodyWeight(weight: Float) {
        if (weight <= 0f) return
        bodyWeights.add(0, BodyWeightEntry(weight = weight))
        saveBodyWeights()
    }

    fun deleteBodyWeight(id: String) {
        bodyWeights.removeAll { it.id == id }
        saveBodyWeights()
    }

    private fun loadBodyWeights() {
        val json = prefs.getString(KEY_BODY_WEIGHTS, null) ?: return
        val type = object : TypeToken<List<BodyWeightEntry>>() {}.type
        runCatching { gson.fromJson<List<BodyWeightEntry>>(json, type) }.getOrNull()?.let {
            bodyWeights.clear(); bodyWeights.addAll(it)
        }
    }

    private fun saveBodyWeights() {
        prefs.edit().putString(KEY_BODY_WEIGHTS, gson.toJson(bodyWeights)).apply()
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
    /** Agrega la lista base una sola vez, al final, sin tocar ni duplicar lo que ya existe. */
    private fun addBaseExercisesOnce() {
        if (prefs.getBoolean("base_exercises_added", false)) return
        val ids = exercises.map { it.id }.toHashSet()
        val names = exercises.map { it.name.trim().lowercase() }.toHashSet()
        val missing = BaseExercises.all().filter { it.id !in ids && it.name.lowercase() !in names }
        missing.forEachIndexed { index, exercise -> exercise.createdAt = (missing.size - index).toLong() }
        exercises.addAll(missing)
        saveExercises()
        prefs.edit().putBoolean("base_exercises_added", true).apply()
    }
}
