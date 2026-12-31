package com.fitnnes.gym.data

import com.google.gson.Gson
import com.fitnnes.gym.workoutdomain.ExercisePlan
import com.fitnnes.gym.workoutdomain.CustomInterval
import com.fitnnes.gym.workoutdomain.Exercise
import com.fitnnes.gym.workoutdomain.ExerciseType
import com.fitnnes.gym.workoutdomain.MediaItem
import com.fitnnes.gym.workoutdomain.MediaType
import com.fitnnes.gym.workoutdomain.PhaseType
import com.fitnnes.gym.workoutdomain.IndividualSetConfig
import java.util.UUID

data class ImportIntervalDto(
    val mediaId: String? = null,
    val extraMediaIds: List<String>? = null,
    val name: String = "",
    val phaseType: Int = 1,
    val time: Int = 30,
    val manualRepetitions: Int? = null,
    // Campos nuevos para integración Liftosaur
    val weight: Float? = null,
    val isWeighted: Boolean = false,
    val sets: Int = 1,
    val targetReps: Int = 10,
    val individualSets: List<IndividualSetConfig>? = null
)

data class ImportExerciseDto(
    val id: String? = null,
    val customSequence: List<ImportIntervalDto>? = null,
    val favourite: Boolean = false,
    val iterations: Int = 1,
    val mediaId: String? = null,
    val extraMediaIds: List<String>? = null,
    val name: String = "Ejercicio importado",
    val prepareTime: Int = 10,
    val restTime: Int = 10,
    val workTime: Int = 30,
    // ---- campos extra de la copia completa (opcionales: los archivos viejos no los traen) ----
    val notes: String? = null,
    val tags: List<String>? = null,
    val exerciseType: String? = null,
    val useCustomIntervals: Boolean? = null,
    val rounds: Int? = null,
    val coolDownTime: Int? = null,
    val colorHex: String? = null,
    val createdAt: Long? = null,
    val prepareEnabled: Boolean? = null
)

data class ImportProgramExerciseItemDto(
    val exerciseId: String = "",
    val sets: Int = 3,
    val targetReps: Int = 10,
    val targetWeight: Float = 0f,
    val restSeconds: Int = 90
)

data class ImportProgramDayDto(
    val id: String? = null,
    val name: String? = null,
    val items: List<ImportProgramExerciseItemDto>? = null
)

data class ImportPlanDto(
    val id: String? = null,
    val name: String? = null,
    val exerciseIds: List<String>? = null,
    val createdAt: Long? = null,
    val days: List<ImportProgramDayDto>? = null
)

data class ImportSessionDto(
    val id: String? = null,
    val exerciseId: String? = null,
    val exerciseName: String? = null,
    val tags: List<String>? = null,
    val dateMillis: Long? = null,
    val durationSeconds: Int? = null,
    val calories: Int? = null,
    // Campos nuevos para integración Liftosaur
    val sets: List<ImportSetDto>? = null,
    val planId: String? = null,
    val bodyWeight: Float? = null
)

data class ImportSetDto(
    val setNumber: Int,
    val weight: Float,
    val reps: Int,
    val completed: Boolean = true,
    val targetReps: Int = 0
)

data class ImportBodyWeightDto(
    val id: String,
    val weight: Float,
    val dateMillis: Long
)

/** Un ajuste de la app: type = bool | int | long | float | string. */
data class ImportSettingDto(
    val type: String = "",
    val value: String = ""
)

data class ImportMediaDto(
    val id: String = "",
    val encodedFile: String? = null,
    val mimeType: String? = null,
    val sourceUri: String? = null,
    val fileName: String? = null
)

data class ImportRootDto(
    /** Presente (2) solo en copias completas hechas por esta versión de la app. */
    val formatVersion: Int? = null,
    val exportedAt: Long? = null,
    val exercises: List<ImportExerciseDto>? = null,
    val media: List<ImportMediaDto>? = null,
    val plans: List<ImportPlanDto>? = null,
    val sessions: List<ImportSessionDto>? = null,
    val manualDays: List<String>? = null,
    val settings: Map<String, ImportSettingDto>? = null,
    // Campos nuevos para integración Liftosaur
    val progress: Map<String, ImportProgressDto>? = null,
    val progressionConfigs: Map<String, ImportProgressionConfigDto>? = null,
    val bodyWeights: List<ImportBodyWeightDto>? = null
)

data class ImportProgressDto(
    val exerciseId: String,
    val lastWeight: Float = 0f,
    val lastReps: Int = 0,
    val lastDateMillis: Long = 0,
    val failures: Int = 0,
    val deloadCount: Int = 0,
    val personalRecordWeight: Float = 0f,
    val personalRecordReps: Int = 0
)

data class ImportProgressionConfigDto(
    val exerciseId: String,
    val weightIncrement: Float = 2.5f,
    val repTarget: Int = 5,
    val maxFailures: Int = 3,
    val deloadPercentage: Float = 0.9f,
    val unit: String = "KG"
)

/** Resultado de leer un archivo de respaldo. */
class ParsedBackup(
    val exercises: List<Exercise>,
    val plans: List<ExercisePlan>,
    val sessions: List<WorkoutSession>,
    val manualDays: List<String>,
    val settings: Map<String, ImportSettingDto>,
    val isFullBackup: Boolean,
    val progress: Map<String, ExerciseProgress> = emptyMap(),
    val progressionConfigs: Map<String, ProgressionConfig> = emptyMap(),
    val bodyWeights: List<BodyWeightEntry> = emptyList()
)

object WorkoutImportExport {
    private val gson = Gson()

    fun parseImport(json: String): List<Exercise> = parseBackup(json, emptyMap(), emptyMap()).exercises

    /** Lee un archivo (formato viejo solo con ejercicios, o copia completa). */
    fun parseBackup(
        json: String,
        existingProgress: Map<String, ExerciseProgress> = emptyMap(),
        existingConfigs: Map<String, ProgressionConfig> = emptyMap()
    ): ParsedBackup {
        val root = gson.fromJson(json, ImportRootDto::class.java)
        val mediaMap = (root?.media ?: emptyList()).associateBy { it.id }
        val exercises = (root?.exercises ?: emptyList()).map { dto -> dto.toExercise(mediaMap) }
        val plans = (root?.plans ?: emptyList()).map { p ->
            val days = (p.days ?: emptyList()).map { d ->
                com.fitnnes.gym.workoutdomain.ProgramDay(
                    id = d.id ?: UUID.randomUUID().toString(),
                    name = d.name ?: "Día",
                    items = (d.items ?: emptyList()).map { it ->
                        com.fitnnes.gym.workoutdomain.ProgramExerciseItem(
                            exerciseId = it.exerciseId,
                            sets = it.sets,
                            targetReps = it.targetReps,
                            targetWeight = it.targetWeight,
                            restSeconds = it.restSeconds
                        )
                    }
                )
            }
            ExercisePlan(
                id = p.id ?: UUID.randomUUID().toString(),
                name = p.name ?: "Plan",
                exerciseIds = p.exerciseIds ?: emptyList(),
                createdAt = p.createdAt ?: System.currentTimeMillis(),
                days = days
            )
        }
        val sessions = (root?.sessions ?: emptyList()).mapNotNull { s ->
            val date = s.dateMillis ?: return@mapNotNull null
            val sets = s.sets?.map { SetRecord(it.setNumber, it.weight, it.reps, it.completed, it.targetReps) } ?: emptyList()
            WorkoutSession(
                id = s.id ?: UUID.randomUUID().toString(),
                exerciseId = s.exerciseId ?: "",
                exerciseName = s.exerciseName ?: "",
                tags = (s.tags as List<String>?).orEmpty(),
                dateMillis = date,
                durationSeconds = s.durationSeconds ?: 0,
                calories = s.calories ?: 0,
                sets = sets,
                planId = s.planId,
                bodyWeight = s.bodyWeight
            )
        }
        val bodyWeights = (root?.bodyWeights ?: emptyList()).map { dto ->
            BodyWeightEntry(id = dto.id, weight = dto.weight, dateMillis = dto.dateMillis)
        }
        val progress = (root?.progress ?: emptyMap()).mapValues { (_, dto) ->
            ExerciseProgress(
                exerciseId = dto.exerciseId,
                lastWeight = dto.lastWeight,
                lastReps = dto.lastReps,
                lastDateMillis = dto.lastDateMillis,
                failures = dto.failures,
                deloadCount = dto.deloadCount,
                personalRecordWeight = dto.personalRecordWeight,
                personalRecordReps = dto.personalRecordReps
            )
        }
        val progressionConfigs = (root?.progressionConfigs ?: emptyMap()).mapValues { (_, dto) ->
            try {
                ProgressionConfig(
                    exerciseId = dto.exerciseId,
                    weightIncrement = dto.weightIncrement,
                    repTarget = dto.repTarget,
                    maxFailures = dto.maxFailures,
                    deloadPercentage = dto.deloadPercentage,
                    unit = WeightUnit.valueOf(dto.unit)
                )
            } catch (e: Exception) {
                ProgressionConfig(exerciseId = dto.exerciseId)
            }
        }
        return ParsedBackup(
            exercises = exercises,
            plans = plans,
            sessions = sessions,
            manualDays = root?.manualDays ?: emptyList(),
            settings = root?.settings ?: emptyMap(),
            isFullBackup = root?.formatVersion != null,
            progress = progress,
            progressionConfigs = progressionConfigs,
            bodyWeights = bodyWeights
        )
    }

    /**
     * Copia completa: ejercicios (con ids, notas, etiquetas, media), planes,
     * historial de sesiones (estadísticas), días marcados del calendario y todos los ajustes.
     */
    fun exportToJson(
        exercises: List<Exercise>,
        plans: List<ExercisePlan> = emptyList(),
        sessions: List<WorkoutSession> = emptyList(),
        manualDays: Collection<String> = emptyList(),
        settings: Map<String, ImportSettingDto> = emptyMap(),
        progress: Map<String, ExerciseProgress> = emptyMap(),
        progressionConfigs: Map<String, ProgressionConfig> = emptyMap(),
        bodyWeights: List<BodyWeightEntry> = emptyList()
    ): String {
        val mediaList = mutableListOf<ImportMediaDto>()
        val dtoList = exercises.map { it.toDto(mediaList) }
        return gson.toJson(
            ImportRootDto(
                formatVersion = 2,
                exportedAt = System.currentTimeMillis(),
                exercises = dtoList,
                media = mediaList.ifEmpty { null },
                plans = plans.map {
                    ImportPlanDto(
                        id = it.id,
                        name = it.name,
                        exerciseIds = it.exerciseIds,
                        createdAt = it.createdAt,
                        days = it.safeDays().map { d ->
                            ImportProgramDayDto(
                                id = d.id,
                                name = d.name,
                                items = (d.items ?: emptyList()).map { item ->
                                    ImportProgramExerciseItemDto(
                                        exerciseId = item.exerciseId,
                                        sets = item.sets,
                                        targetReps = item.targetReps,
                                        targetWeight = item.targetWeight,
                                        restSeconds = item.restSeconds
                                    )
                                }
                            )
                        }.ifEmpty { null }
                    )
                },
                sessions = sessions.map {
                    ImportSessionDto(
                        id = it.id,
                        exerciseId = it.exerciseId,
                        exerciseName = it.exerciseName,
                        tags = (it.tags as List<String>?).orEmpty(),
                        dateMillis = it.dateMillis,
                        durationSeconds = it.durationSeconds,
                        calories = it.calories,
                        sets = (it.sets as List<SetRecord>?).orEmpty().map { s -> ImportSetDto(s.setNumber, s.weight, s.reps, s.completed, s.targetReps) },
                        planId = it.planId,
                        bodyWeight = it.bodyWeight
                    )
                },
                manualDays = manualDays.sorted(),
                settings = settings,
                progress = progress.mapValues { (_, p) ->
                    ImportProgressDto(
                        exerciseId = p.exerciseId,
                        lastWeight = p.lastWeight,
                        lastReps = p.lastReps,
                        lastDateMillis = p.lastDateMillis,
                        failures = p.failures,
                        deloadCount = p.deloadCount,
                        personalRecordWeight = p.personalRecordWeight,
                        personalRecordReps = p.personalRecordReps
                    )
                },
                progressionConfigs = progressionConfigs.mapValues { (_, c) ->
                    ImportProgressionConfigDto(
                        exerciseId = c.exerciseId,
                        weightIncrement = c.weightIncrement,
                        repTarget = c.repTarget,
                        maxFailures = c.maxFailures,
                        deloadPercentage = c.deloadPercentage,
                        unit = c.unit.name
                    )
                },
                bodyWeights = bodyWeights.map { ImportBodyWeightDto(it.id, it.weight, it.dateMillis) }.ifEmpty { null }
            )
        )
    }

    private fun isPlayableUri(uri: String?): Boolean {
        if (uri.isNullOrBlank()) return false
        val lower = uri.trim().lowercase()
        return lower.startsWith("http://") ||
                lower.startsWith("https://") ||
                lower.startsWith("content://") ||
                lower.startsWith("file://") ||
                lower.startsWith("android.resource://")
    }

    private fun resolveMedia(mediaId: String?, mediaMap: Map<String, ImportMediaDto>): Pair<String?, MediaType> {
        val media = mediaId?.let { mediaMap[it] } ?: return null to MediaType.NONE

        if (!media.sourceUri.isNullOrBlank() && media.sourceUri.contains("youtu", ignoreCase = true)) {
            return media.sourceUri to MediaType.YOUTUBE
        }

        val isImageMime = media.mimeType?.startsWith("image/", ignoreCase = true) == true
        if (isImageMime && !media.encodedFile.isNullOrBlank()) {
            val mime = media.mimeType ?: "image/jpeg"
            return "data:$mime;base64,${media.encodedFile}" to MediaType.IMAGE_BASE64
        }

        if (isPlayableUri(media.sourceUri)) {
            return media.sourceUri to MediaType.VIDEO_FILE
        }

        if (!media.encodedFile.isNullOrBlank()) {
            val mime = media.mimeType ?: "image/jpeg"
            return "data:$mime;base64,${media.encodedFile}" to MediaType.IMAGE_BASE64
        }

        return null to MediaType.NONE
    }

    private fun resolveExtraMedia(ids: List<String>?, mediaMap: Map<String, ImportMediaDto>): List<MediaItem> {
        if (ids.isNullOrEmpty()) return emptyList()
        return ids.mapNotNull { id ->
            val (uri, type) = resolveMedia(id, mediaMap)
            if (uri != null) MediaItem(uri, type) else null
        }
    }

    private fun addMediaAndGetId(
        uri: String?,
        type: MediaType,
        mediaList: MutableList<ImportMediaDto>
    ): String? {
        if (uri.isNullOrBlank() || type == MediaType.NONE) return null

        val id = UUID.randomUUID().toString()
        val dto = when (type) {
            MediaType.YOUTUBE -> ImportMediaDto(id = id, sourceUri = uri)
            MediaType.VIDEO_FILE -> ImportMediaDto(id = id, sourceUri = uri)
            MediaType.IMAGE_BASE64 -> {
                if (uri.startsWith("data:") && uri.contains("base64,")) {
                    val mime = uri.substringAfter("data:").substringBefore(";base64,")
                    val b64 = uri.substringAfter("base64,")
                    ImportMediaDto(id = id, encodedFile = b64, mimeType = mime.ifBlank { "image/jpeg" })
                } else {
                    ImportMediaDto(id = id, sourceUri = uri)
                }
            }
            MediaType.NONE -> return null
        }
        mediaList.add(dto)
        return id
    }

    private fun addExtraMediaAndGetIds(
        items: List<MediaItem>,
        mediaList: MutableList<ImportMediaDto>
    ): List<String>? {
        val ids = items.mapNotNull { addMediaAndGetId(it.uri, it.type, mediaList) }
        return ids.ifEmpty { null }
    }

    private fun ImportExerciseDto.toExercise(mediaMap: Map<String, ImportMediaDto>): Exercise {
        val sequence = customSequence?.map { interval ->
            val (uri, type) = resolveMedia(interval.mediaId, mediaMap)
            CustomInterval(
                name = interval.name,
                time = interval.time,
                phaseType = PhaseType.values().getOrElse(interval.phaseType) { PhaseType.WORK },
                repetitions = interval.manualRepetitions,
                mediaUri = uri,
                mediaType = type,
                extraMedia = resolveExtraMedia(interval.extraMediaIds, mediaMap),
                weight = interval.weight,
                isWeighted = interval.isWeighted,
                sets = interval.sets,
                targetReps = interval.targetReps,
                individualSets = interval.individualSets ?: emptyList()
            )
        } ?: emptyList()

        val (exerciseUri, mediaKind) = resolveMedia(mediaId, mediaMap)

        val type = this.exerciseType
            ?.let { runCatching { ExerciseType.valueOf(it) }.getOrNull() }
            ?: ExerciseType.CUSTOM

        return Exercise(
            id = id ?: UUID.randomUUID().toString(),
            name = name,
            prepareTime = prepareTime,
            workTime = workTime,
            restTime = restTime,
            iterations = iterations,
            favourite = favourite,
            notes = notes,
            tags = tags ?: emptyList(),
            exerciseType = type,
            useCustomIntervals = useCustomIntervals ?: sequence.isNotEmpty(),
            customSequence = sequence,
            rounds = rounds ?: 1,
            coolDownTime = coolDownTime ?: 0,
            colorHex = colorHex,
            createdAt = createdAt ?: System.currentTimeMillis(),
            mediaUri = exerciseUri,
            mediaType = mediaKind,
            extraMedia = resolveExtraMedia(extraMediaIds, mediaMap),
            prepareEnabled = prepareEnabled ?: true
        )
    }

    private fun Exercise.toDto(mediaList: MutableList<ImportMediaDto>): ImportExerciseDto {
        val sequenceDto = customSequence.map { interval ->
            val intervalMediaId = addMediaAndGetId(interval.mediaUri, interval.mediaType, mediaList)
            ImportIntervalDto(
                mediaId = intervalMediaId,
                extraMediaIds = addExtraMediaAndGetIds(interval.extraMedia, mediaList),
                name = interval.name,
                phaseType = interval.phaseType.ordinal,
                time = interval.time,
                manualRepetitions = interval.repetitions,
                weight = interval.weight,
                isWeighted = interval.isWeighted,
                sets = interval.sets,
                targetReps = interval.targetReps,
                individualSets = interval.individualSets
            )
        }
        val exerciseMediaId = addMediaAndGetId(mediaUri, mediaType, mediaList)
        return ImportExerciseDto(
            id = id,
            customSequence = sequenceDto.ifEmpty { null },
            favourite = favourite,
            iterations = iterations,
            mediaId = exerciseMediaId,
            extraMediaIds = addExtraMediaAndGetIds(extraMedia, mediaList),
            name = name,
            prepareTime = prepareTime,
            restTime = restTime,
            workTime = workTime,
            notes = notes,
            tags = tags.ifEmpty { null },
            exerciseType = exerciseType.name,
            useCustomIntervals = useCustomIntervals,
            rounds = rounds,
            coolDownTime = coolDownTime,
            colorHex = colorHex,
            createdAt = createdAt,
            prepareEnabled = prepareEnabled
        )
    }
}
