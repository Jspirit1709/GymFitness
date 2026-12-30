package com.fitnnes.gym.timer

import android.app.*
import android.content.*
import android.os.*
import android.speech.tts.TextToSpeech
import android.util.Log
import androidx.core.app.NotificationCompat
import com.fitnnes.gym.R
import com.fitnnes.gym.data.AppPrefs
import com.fitnnes.gym.data.Repository
import com.fitnnes.gym.data.WorkoutSession
import com.fitnnes.gym.workoutdomain.Exercise
import com.fitnnes.gym.workoutdomain.ExercisePlan
import com.fitnnes.gym.workoutdomain.MediaType
import com.fitnnes.gym.workoutdomain.MediaItem
import com.fitnnes.gym.workoutdomain.PhaseType
import java.util.Locale

enum class TimerPhase {
    IDLE, PREPARE, WORK, REST, COOL_DOWN, TRANSITION, FINISHED
}

/** Un paso concreto y "aplanado" de la secuencia actual (soporta modo simple y custom). */
data class TimerStep(
    val phase: TimerPhase,
    val duration: Int,
    val label: String,
    val repetitions: Int? = null,
    val mediaUri: String? = null,
    val mediaType: MediaType = MediaType.NONE,
    val extraMedia: List<MediaItem> = emptyList(),
    // Campos para ejercicios de fuerza
    val isWeighted: Boolean = false,
    val sets: Int = 0,
    val targetReps: Int = 0,
    val weight: Float? = null,
    val setIndex: Int = 0, // 1..sets; 0 = no es parte de una serie
    val round: Int = 1
)

data class TimerState(
    val phase: TimerPhase = TimerPhase.IDLE,
    val stepLabel: String = "",
    val currentTime: Int = 0,
    val totalTime: Int = 0,
    val currentRound: Int = 1,
    val totalRounds: Int = 1,
    val currentExerciseName: String = "",
    val nextExerciseName: String? = null,
    val isPaused: Boolean = false,
    val isRunning: Boolean = false,
    val planName: String? = null,
    val planIndex: Int = 0,
    val planSize: Int = 1,
    val planElapsed: Int = 0,
    val exerciseTotalTime: Int = 0,
    val mediaUri: String? = null,
    val mediaType: MediaType = MediaType.NONE,
    val hasPreviousStep: Boolean = false,
    val hasNextStep: Boolean = true,
    val repetitions: Int? = null,
    val stepNumber: Int = 1,
    val stepCount: Int = 1,
    val exerciseRemaining: Int = 0,
    val mediaItems: List<MediaItem> = emptyList(),
    // Campos para indicador visual de series
    val sets: Int = 0,
    val currentSet: Int = 1,
    val targetReps: Int = 0,
    val weight: Float? = null,
    val setsDone: Int = 0,
    val reps: Int = 0,
    val exerciseNumber: Int = 1,
    val exerciseCount: Int = 1
)

interface TimerListener {
    fun onTimerStateChanged(state: TimerState)
    fun onTimerFinished()
    fun onTimerTick(remainingSeconds: Int)
}

class TimerService : Service() {

    inner class TimerBinder : Binder() {
        fun getService(): TimerService = this@TimerService
    }

    private val binder = TimerBinder()
    private var countDownTimer: CountDownTimer? = null
    private var youtubeSafetyTimer: CountDownTimer? = null
    private var timerListener: TimerListener? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    private var exercisePlan: ExercisePlan? = null
    private var currentDayId: String? = null
    private var planExercises: List<Exercise> = emptyList()
    private var currentExerciseIndex = 0
    private val recordedSetsByExercise = mutableMapOf<String, MutableList<com.fitnnes.gym.data.SetRecord>>()

    private var steps: List<TimerStep> = emptyList()
    private var stepIndex = 0
    private val completedSetSteps = sortedSetOf<Int>()
    private val actualReps = mutableMapOf<Int, Int>() // paso -> reps hechas
    private var currentRound = 1
    private var totalRounds = 1

    private var currentPhase = TimerPhase.IDLE
    private var isPaused = false
    private var isRunning = false
    private var remainingTime = 0
    private var planElapsedSeconds = 0
    // true cuando el tiempo de la fase terminó y, por el ajuste "Pausar al terminar
    // cada fase", quedamos esperando que el usuario pulse play para avanzar.
    private var waitingAtPhaseEnd = false
    private var isManualRest = false
    private var manualRestSeconds = 0
    private var wakeLock: PowerManager.WakeLock? = null

    private var sessionStartElapsed = 0

    // Contador del día: suma 1 s por cada segundo que el entrenamiento está corriendo
    // (sin contar las pausas). Sigue de un ejercicio al siguiente y se guarda por día.
    private val dayHandler = Handler(Looper.getMainLooper())
    private var waitingSeconds = 0
    private val dayTicker = object : Runnable {
        override fun run() {
            waitingSeconds = if (waitingAtPhaseEnd) waitingSeconds + 1 else 0
            val training = (isRunning && !isPaused) || (waitingAtPhaseEnd && waitingSeconds <= 180)
            if (training && !com.fitnnes.gym.camera.CornerCamera.idle) AppPrefs.addTodayActiveSecond()
            dayHandler.postDelayed(this, 1000L)
        }
    }

    companion object {
        const val CHANNEL_ID = "timer_channel"
        const val NOTIFICATION_ID = 1
        private const val TAG = "TimerService"
        const val EXTRA_EXERCISE_ID = "EXTRA_EXERCISE_ID"
        const val EXTRA_EXERCISE_PLAN_ID = "EXTRA_EXERCISE_PLAN_ID"
        const val EXTRA_PLAN_DAY_ID = "EXTRA_PLAN_DAY_ID"
        const val EXTRA_BUNDLE = "EXTRA_BUNDLE"

        // Red de seguridad MUY generosa para intervalos con video de YouTube: nunca
        // debería dispararse con un video real (aunque dure una hora), solo evita que
        // el entrenamiento quede trabado para siempre si el bridge JS falla del todo.
        private const val YOUTUBE_SAFETY_TIMEOUT_MS = 3 * 60 * 60 * 1000L // 3 horas

        // FIX: antes se mandaba el Exercise/ExercisePlan COMPLETO (Parcelable, con las
        // imágenes en base64 embebidas) por el Intent. Con varios intervalos con imagen
        // eso supera el límite del buffer de transacciones Binder (~1MB) y tira
        // TransactionTooLargeException -> el service ni arranca, sin crash visible, y
        // el entrenamiento "no inicia". Ahora solo viaja el id (String, liviano) y acá
        // abajo se resuelve el objeto completo contra el Repository en memoria (mismo
        // proceso, sin Binder de por medio).
        fun startWithExercise(context: Context, exerciseId: String): Intent {
            return Intent(context, TimerService::class.java).apply {
                val bundle = Bundle()
                bundle.putString(EXTRA_EXERCISE_ID, exerciseId)
                putExtra(EXTRA_BUNDLE, bundle)
            }
        }

        fun startWithPlan(context: Context, planId: String, dayId: String? = null): Intent {
            return Intent(context, TimerService::class.java).apply {
                val bundle = Bundle()
                bundle.putString(EXTRA_EXERCISE_PLAN_ID, planId)
                if (dayId != null) bundle.putString(EXTRA_PLAN_DAY_ID, dayId)
                putExtra(EXTRA_BUNDLE, bundle)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        acquireWakeLock()
        dayHandler.postDelayed(dayTicker, 1000L)
        tts = TextToSpeech(this) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            tts?.language = Locale.getDefault()
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        intent?.getBundleExtra(EXTRA_BUNDLE)?.let { bundle ->
            bundle.getString(EXTRA_EXERCISE_ID)?.let { id ->
                val ex = Repository.getExercise(id)
                if (ex != null) {
                    startTimerWithExercise(ex)
                } else {
                    Log.e(TAG, "No se encontró el ejercicio id=$id en el Repository")
                    stopSelf()
                }
            }
            bundle.getString(EXTRA_EXERCISE_PLAN_ID)?.let { id ->
                val plan = Repository.getPlan(id)
                val dayId = bundle.getString(EXTRA_PLAN_DAY_ID)
                if (plan != null) {
                    startTimerWithPlan(plan, dayId)
                } else {
                    Log.e(TAG, "No se encontró el plan id=$id en el Repository")
                    stopSelf()
                }
            }
        }
        return START_STICKY
    }

    fun setTimerListener(listener: TimerListener?) {
        timerListener = listener
    }

    fun startTimerWithExercise(ex: Exercise) {
        exercisePlan = null
        currentDayId = null
        recordedSetsByExercise.clear()
        planExercises = listOf(ex)
        currentExerciseIndex = 0
        planElapsedSeconds = 0
        loadCurrentExercise()
    }

    fun startTimerWithPlan(plan: ExercisePlan, dayId: String? = null) {
        exercisePlan = plan
        currentDayId = dayId
        recordedSetsByExercise.clear()
        planExercises = Repository.getExercisesForPlanDay(plan, dayId)
        currentExerciseIndex = 0
        planElapsedSeconds = 0
        loadCurrentExercise()
    }

    private fun loadCurrentExercise(startPaused: Boolean = false) {
        val ex = planExercises.getOrNull(currentExerciseIndex) ?: return finishTimer()
        steps = buildSteps(ex)
        stepIndex = 0
        completedSetSteps.clear()
        actualReps.clear()
        currentRound = 1
        totalRounds = if (ex.useCustomIntervals) ex.rounds else 1
        sessionStartElapsed = planElapsedSeconds
        runStep(startPaused)
    }

    /** Paso de serie que se puede corregir: el actual, o el anterior si estamos descansando. */
    private fun editableSetIndex(): Int? {
        val step = steps.getOrNull(stepIndex) ?: return null
        if (step.setIndex <= 0) return null
        return if (step.phase == TimerPhase.REST) stepIndex - 1 else stepIndex
    }

    fun adjustReps(delta: Int) {
        val index = editableSetIndex() ?: return
        val current = actualReps[index] ?: steps[index].targetReps
        actualReps[index] = (current + delta).coerceIn(0, 200)
        notifyState()
    }

    fun pendingSets(): Int = steps.indices.count {
        it >= stepIndex && isSetStep(steps[it]) && it !in completedSetSteps
    }

    /** Series, reps, peso y descanso definidos en la rutina del día. */
    private fun buildPlanSteps(ex: Exercise): List<TimerStep>? {
        if (exercisePlan?.isStructured() != true) return null
        val item = getCurrentPlanPrescription() ?: return null
        if (item.sets <= 0) return null
        val base = if (ex.useCustomIntervals) ex.customSequence.firstOrNull { it.phaseType == PhaseType.WORK } else null
        val list = mutableListOf<TimerStep>()
        if (ex.prepareEnabled) list.add(TimerStep(TimerPhase.PREPARE, minOf(ex.prepareTime, 5).coerceAtLeast(3), "Prepárate"))
        for (set in 1..item.sets) {
            val step = TimerStep(
                phase = TimerPhase.WORK,
                duration = base?.time ?: ex.workTime,
                label = base?.name?.ifBlank { null } ?: ex.name,
                mediaUri = base?.mediaUri,
                mediaType = base?.mediaType ?: MediaType.NONE,
                extraMedia = base?.extraMedia ?: emptyList(),
                isWeighted = true,
                sets = item.sets,
                targetReps = item.targetReps,
                weight = item.targetWeight,
                setIndex = set
            )
            list.add(step)
            if (set < item.sets && item.restSeconds > 0) {
                list.add(step.copy(phase = TimerPhase.REST, duration = item.restSeconds, label = "Descanso entre series"))
            }
        }
        return list
    }

    private fun buildSteps(ex: Exercise): List<TimerStep> {
        buildPlanSteps(ex)?.let { return it }
        val list = mutableListOf<TimerStep>()
        if (ex.useCustomIntervals && ex.customSequence.isNotEmpty()) {
            if (ex.prepareEnabled) list.add(TimerStep(TimerPhase.PREPARE, minOf(ex.prepareTime, 5).coerceAtLeast(3), "Prepárate"))
            for (round in 1..ex.rounds) {
                for (interval in ex.customSequence) {
                    val phase = when (interval.phaseType) {
                        PhaseType.PREPARE -> TimerPhase.PREPARE
                        PhaseType.WORK -> TimerPhase.WORK
                        PhaseType.REST -> TimerPhase.REST
                        PhaseType.COOL_DOWN -> TimerPhase.COOL_DOWN
                        PhaseType.TRANSITION -> TimerPhase.TRANSITION
                    }
                    val isStrength = phase == TimerPhase.WORK &&
                        (interval.sets > 1 || (interval.weight ?: 0f) > 0f || interval.individualSets.isNotEmpty())
                    val totalSets = if (isStrength) interval.sets.coerceAtLeast(1) else 1
                    for (set in 1..totalSets) {
                        val custom = interval.individualSets.getOrNull(set - 1)
                        val reps = custom?.reps
                            ?: interval.targetReps.takeIf { it != 10 }
                            ?: interval.repetitions
                            ?: 10
                        val step = TimerStep(
                            phase = phase,
                            duration = interval.time,
                            label = interval.name.ifBlank { defaultLabel(phase) },
                            repetitions = if (isStrength) reps else interval.repetitions,
                            mediaUri = interval.mediaUri,
                            mediaType = interval.mediaType,
                            extraMedia = interval.extraMedia ?: emptyList(),
                            isWeighted = isStrength,
                            sets = if (isStrength) totalSets else 0,
                            targetReps = if (isStrength) reps else 0,
                            weight = if (isStrength) custom?.weight ?: interval.weight else null,
                            setIndex = if (isStrength) set else 0,
                            round = round
                        )
                        list.add(step)
                        // Descanso entre series
                        if (set < totalSets && ex.restTime > 0) {
                            list.add(step.copy(phase = TimerPhase.REST, duration = ex.restTime, label = "Descanso entre series", repetitions = null))
                        }
                    }
                }
            }
        } else {
            if (ex.prepareEnabled && ex.prepareTime > 0) list.add(TimerStep(TimerPhase.PREPARE, ex.prepareTime, defaultLabel(TimerPhase.PREPARE)))
            for (i in 1..ex.iterations) {
                list.add(TimerStep(TimerPhase.WORK, ex.workTime, defaultLabel(TimerPhase.WORK)))
                if (ex.restTime > 0 && i < ex.iterations) {
                    list.add(TimerStep(TimerPhase.REST, ex.restTime, defaultLabel(TimerPhase.REST)))
                }
            }
            if (ex.coolDownTime > 0) list.add(TimerStep(TimerPhase.COOL_DOWN, ex.coolDownTime, defaultLabel(TimerPhase.COOL_DOWN)))
        }
        return list
    }

    private fun defaultLabel(phase: TimerPhase) = when (phase) {
        TimerPhase.PREPARE -> "Prepárate"
        TimerPhase.WORK -> "Work"
        TimerPhase.REST -> "Rest"
        TimerPhase.COOL_DOWN -> "Cooldown"
        TimerPhase.TRANSITION -> "Get ready"
        else -> ""
    }

    /**
     * Carga y muestra el paso actual.
     * @param startPaused si es true, el paso se muestra en pausa (con su tiempo completo)
     *     en vez de empezar a contar. Se usa para que los botones de transporte manual
     *     (next/prev/skip/etc.) respeten el estado de pausa del usuario: si estaba
     *     pausado, el siguiente paso también queda pausado hasta que pulse play.
     */
    private fun runStep(startPaused: Boolean = false) {
        val step = steps.getOrNull(stepIndex) ?: return onExerciseFinished()
        currentPhase = step.phase
        remainingTime = step.duration
        waitingAtPhaseEnd = false
        val paused = startPaused || (AppPrefs.keepPause && AppPrefs.timerPaused)
        isPaused = paused
        isRunning = !paused
        notifyState()
        announcePhase(step)
        updateNotification(step)
        if (!paused) {
            startCountDown(step.duration, step.mediaType)
        }
    }

    private fun announcePhase(step: TimerStep) {
        if (!AppPrefs.voiceAssistantEnabled) return
        val text = when (step.phase) {
            TimerPhase.WORK -> "Trabajo"
            TimerPhase.REST -> "Descanso"
            TimerPhase.PREPARE -> "Prepárate"
            TimerPhase.COOL_DOWN -> "Enfriamiento"
            else -> step.label
        }
        if (ttsReady) tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "phase")
    }

    private fun startCountDown(seconds: Int, mediaType: MediaType = MediaType.NONE) {
        countDownTimer?.cancel()
        youtubeSafetyTimer?.cancel()
        val isYoutubeStep = mediaType == MediaType.YOUTUBE
        countDownTimer = object : CountDownTimer(seconds * 1000L, 1000L) {
            override fun onTick(millisUntilFinished: Long) {
                remainingTime = ((millisUntilFinished + 999) / 1000).toInt()
                timerListener?.onTimerTick(remainingTime)
                notifyState()
                if (AppPrefs.vibrationEnabled) vibrateOnCountdown(remainingTime)
                if (AppPrefs.voiceAssistantEnabled && remainingTime in 1..3) {
                    if (ttsReady) tts?.speak(remainingTime.toString(), TextToSpeech.QUEUE_ADD, null, "count")
                }
            }

            override fun onFinish() {
                remainingTime = 0
                notifyState()
                if (!isManualRest && isSetStep(steps.getOrNull(stepIndex))) {
                    // Serie: espera a que el usuario pulse Siguiente o Play
                    waitingAtPhaseEnd = true
                    isPaused = true
                    isRunning = false
                    notifyState()
                } else if (isYoutubeStep) {
                    // No avanzamos solos: el video de YouTube manda. Esperamos el aviso
                    // real de fin de video (onYoutubeVideoEnded, desde TimerActivity) o,
                    // si el bridge falla del todo, la red de seguridad de 3 horas.
                    Log.d(TAG, "Paso YOUTUBE llegó a 00:00, esperando fin real del video")
                    startYoutubeSafetyTimer()
                } else {
                    advanceStep()
                }
            }
        }.start()
    }

    /** Red de seguridad ante fallas del bridge JS de YouTube (ver companion). */
    private fun startYoutubeSafetyTimer() {
        youtubeSafetyTimer?.cancel()
        youtubeSafetyTimer = object : CountDownTimer(YOUTUBE_SAFETY_TIMEOUT_MS, YOUTUBE_SAFETY_TIMEOUT_MS) {
            override fun onTick(millisUntilFinished: Long) {}
            override fun onFinish() {
                Log.w(TAG, "Timeout de seguridad de YouTube alcanzado, avanzando igual")
                advanceStep()
            }
        }.start()
    }

    /**
     * Llamado desde TimerActivity cuando el bridge JS del WebView detecta que el video
     * de YouTube terminó de verdad. Si el video termina antes de que se acabe el tiempo
     * mostrado, corta el countdown ahí mismo; si ya estaba esperando (countdown en 0),
     * avanza directo.
     */
    fun onYoutubeVideoEnded() {
        if (isSetStep(steps.getOrNull(stepIndex))) return // la serie avanza solo con Siguiente
        youtubeSafetyTimer?.cancel()
        countDownTimer?.cancel()
        advanceStep()
    }

    /** Avanza al siguiente paso/intervalo, o termina el ejercicio si no queda ninguno. */
    private fun advanceStep() {
        countDownTimer?.cancel()
        youtubeSafetyTimer?.cancel()
        if (isManualRest) {
            isManualRest = false
            manualRestSeconds = 0
            runStep()
            return
        }
        markSetDone()
        planElapsedSeconds += steps.getOrNull(stepIndex)?.duration ?: 0
        stepIndex++
        if (stepIndex < steps.size) {
            updateRoundIfNeeded()
            runStep()
        } else {
            onExerciseFinished()
        }
    }

    private fun updateRoundIfNeeded() {
        currentRound = steps.getOrNull(stepIndex)?.round ?: 1
    }

    private fun isSetStep(step: TimerStep?) = step != null && step.setIndex > 0 && step.phase == TimerPhase.WORK

    private fun markSetDone() {
        if (isSetStep(steps.getOrNull(stepIndex))) completedSetSteps.add(stepIndex)
    }

    private fun onExerciseFinished() {
        logSession()
        if (currentExerciseIndex < planExercises.size - 1) {
            currentPhase = TimerPhase.TRANSITION
            notifyState()
            currentExerciseIndex++
            loadCurrentExercise(startPaused = false)
        } else {
            finishTimer()
        }
    }

    private fun logSession(partial: Boolean = false) {
        val ex = getCurrentExercise() ?: return
        val duration = planElapsedSeconds - sessionStartElapsed
        val doneSets = completedSetSteps.mapNotNull { index ->
            steps.getOrNull(index)?.let {
                com.fitnnes.gym.data.SetRecord(it.setIndex, it.weight ?: 0f, actualReps[index] ?: it.targetReps, targetReps = it.targetReps)
            }
        }
        val recordedSets = (recordedSetsByExercise[ex.id] ?: emptyList<com.fitnnes.gym.data.SetRecord>()) + doneSets
        if (duration <= 0 && recordedSets.isEmpty()) return
        Repository.addSession(
            WorkoutSession(
                exerciseId = ex.id,
                exerciseName = ex.name,
                tags = ex.tags,
                durationSeconds = duration.coerceAtLeast(1),
                calories = ((duration / 60.0) * AppPrefs.caloriesPerMinute).toInt(),
                sets = recordedSets,
                planId = exercisePlan?.id
            ),
            updateProgression = !partial
        )
    }

    private fun logPartialSession() {
        if (steps.isEmpty() || currentPhase == TimerPhase.IDLE || currentPhase == TimerPhase.FINISHED) return
        if (!isManualRest) planElapsedSeconds += ((steps.getOrNull(stepIndex)?.duration ?: 0) - remainingTime).coerceAtLeast(0)
        if (planElapsedSeconds - sessionStartElapsed >= 10 || completedSetSteps.isNotEmpty()) logSession(partial = true)
    }

    fun recordSetForCurrentExercise(record: com.fitnnes.gym.data.SetRecord) {
        val ex = getCurrentExercise() ?: return
        val list = recordedSetsByExercise.getOrPut(ex.id) { mutableListOf() }
        list.add(record)
    }

    fun getRecordedSetsForCurrentExercise(): List<com.fitnnes.gym.data.SetRecord> {
        val ex = getCurrentExercise() ?: return emptyList()
        return recordedSetsByExercise[ex.id]?.toList() ?: emptyList()
    }

    fun getCurrentPlanPrescription(): com.fitnnes.gym.workoutdomain.ProgramExerciseItem? {
        val ex = getCurrentExercise() ?: return null
        val plan = exercisePlan ?: return null
        val days = plan.safeDays()
        val day = if (currentDayId != null) days.find { it.id == currentDayId } else days.firstOrNull()
        return day?.items?.find { it.exerciseId == ex.id }
    }

    fun startRestCountdown(seconds: Int) {
        if (seconds <= 0) return
        countDownTimer?.cancel()
        youtubeSafetyTimer?.cancel()
        isManualRest = true
        manualRestSeconds = seconds
        waitingAtPhaseEnd = false
        currentPhase = TimerPhase.REST
        remainingTime = seconds
        isPaused = false
        isRunning = true
        val restStep = TimerStep(TimerPhase.REST, seconds, "Descanso entre series")
        notifyState()
        announcePhase(restStep)
        updateNotification(restStep)
        startCountDown(seconds, MediaType.NONE)
    }

    fun getCurrentExercise(): Exercise? = planExercises.getOrNull(currentExerciseIndex)

    // ---------- Controles de transporte ----------

    fun pauseTimer() {
        if (isRunning && !isPaused) {
            countDownTimer?.cancel()
            youtubeSafetyTimer?.cancel()
            isPaused = true
            isRunning = false
            AppPrefs.timerPaused = true
            AppPrefs.flushActive()
            notifyState()
        }
    }

    fun resumeTimer() {
        AppPrefs.timerPaused = false
        // Si la fase ya terminó y quedamos esperando (pauseAtPhaseEnd), el play avanza
        // al siguiente paso en vez de reanudar el mismo.
        if (waitingAtPhaseEnd) {
            waitingAtPhaseEnd = false
            advanceStep()
            return
        }
        if (isPaused) {
            isPaused = false
            isRunning = true
            val currentMediaType = steps.getOrNull(stepIndex)?.mediaType ?: MediaType.NONE
            startCountDown(remainingTime, currentMediaType)
            notifyState()
        }
    }

    fun skipPhase() {
        countDownTimer?.cancel()
        youtubeSafetyTimer?.cancel()
        markSetDone()
        planElapsedSeconds += (steps.getOrNull(stepIndex)?.duration ?: 0) - remainingTime
        remainingTime = 0
        stepIndex++
        if (stepIndex < steps.size) {
            updateRoundIfNeeded()
            runStep(startPaused = false)
        } else {
            onExerciseFinished()
        }
    }

    /** Reinicia el ejercicio actual desde el principio. El contador sigue corriendo. */
    fun restartExercise(startPaused: Boolean = false) {
        countDownTimer?.cancel()
        youtubeSafetyTimer?.cancel()
        stepIndex = 0
        completedSetSteps.clear()
        actualReps.clear()
        currentRound = 1
        planElapsedSeconds = sessionStartElapsed
        runStep(startPaused)
    }

    /**
     * Retrocede un bloque/intervalo dentro del ejercicio actual. Si ya estamos en el
     * primer bloque, retrocede al ejercicio anterior del plan (si existe).
     * El contador sigue corriendo al navegar.
     */
    fun previousStep() {
        countDownTimer?.cancel()
        youtubeSafetyTimer?.cancel()
        if (stepIndex > 0) {
            stepIndex--
            completedSetSteps.removeAll { it >= stepIndex }
            actualReps.keys.removeAll { it >= stepIndex }
            planElapsedSeconds = (planElapsedSeconds - (steps.getOrNull(stepIndex)?.duration ?: 0)).coerceAtLeast(0)
            updateRoundIfNeeded()
            runStep(startPaused = false)
        } else {
            previousExercise(startPaused = false)
        }
    }

    /**
     * Avanza un bloque/intervalo dentro del ejercicio actual. Si ya estamos en el
     * último bloque, avanza al siguiente ejercicio del plan (o termina la sesión).
     * El contador sigue corriendo al navegar.
     */
    fun nextStep() {
        countDownTimer?.cancel()
        youtubeSafetyTimer?.cancel()
        if (isManualRest) { advanceStep(); return }
        markSetDone()
        planElapsedSeconds += (steps.getOrNull(stepIndex)?.duration ?: 0) - remainingTime
        stepIndex++
        if (stepIndex < steps.size) {
            updateRoundIfNeeded()
            runStep(startPaused = false)
        } else {
            onExerciseFinished()
        }
    }

    /** Salta al ejercicio anterior del plan. El contador sigue corriendo al cambiar de ejercicio. */
    fun previousExercise(startPaused: Boolean = false) {
        if (currentExerciseIndex > 0) {
            logPartialSession()
            countDownTimer?.cancel()
            youtubeSafetyTimer?.cancel()
            currentExerciseIndex--
            planElapsedSeconds = 0
            loadCurrentExercise(startPaused)
        } else {
            restartExercise(startPaused)
        }
    }

    /** Salta al siguiente ejercicio del plan. El contador sigue corriendo al cambiar de ejercicio. */
    fun nextExercise(startPaused: Boolean = false) {
        if (pendingSets() > 0) return
        logPartialSession()
        countDownTimer?.cancel()
        youtubeSafetyTimer?.cancel()
        if (currentExerciseIndex < planExercises.size - 1) {
            currentExerciseIndex++
            planElapsedSeconds = 0
            loadCurrentExercise(startPaused)
        } else {
            finishTimer()
        }
    }

    /** Salta al primer ejercicio del plan. El contador sigue corriendo al cambiar de ejercicio. */
    fun skipToFirstExercise(startPaused: Boolean = false) {
        if (currentExerciseIndex > 0) logPartialSession()
        countDownTimer?.cancel()
        youtubeSafetyTimer?.cancel()
        currentExerciseIndex = 0
        planElapsedSeconds = 0
        loadCurrentExercise(startPaused)
    }

    /** Salta al último ejercicio del plan. El contador sigue corriendo al cambiar de ejercicio. */
    fun skipToLastExercise(startPaused: Boolean = false) {
        countDownTimer?.cancel()
        youtubeSafetyTimer?.cancel()
        currentExerciseIndex = (planExercises.size - 1).coerceAtLeast(0)
        planElapsedSeconds = 0
        loadCurrentExercise(startPaused)
    }

    fun stopTimer() {
        logPartialSession()
        AppPrefs.flushActive()
        countDownTimer?.cancel()
        youtubeSafetyTimer?.cancel()
        currentPhase = TimerPhase.IDLE
        isRunning = false
        isPaused = false
        notifyState()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun finishTimer() {
        AppPrefs.flushActive()
        currentPhase = TimerPhase.FINISHED
        isRunning = false
        timerListener?.onTimerFinished()
        notifyState()
        if (AppPrefs.vibrationEnabled) vibrate(longArrayOf(0, 300, 100, 300, 100, 300))
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    fun getTimerState(): TimerState {
        val ex = getCurrentExercise()
        val step = steps.getOrNull(stepIndex)
        val nextEx = planExercises.getOrNull(currentExerciseIndex + 1)

        val stepMediaUri = step?.mediaUri
        val mediaUri = if (!stepMediaUri.isNullOrBlank()) stepMediaUri else ex?.mediaUri
        val mediaType = if (!stepMediaUri.isNullOrBlank()) step.mediaType else (ex?.mediaType ?: MediaType.NONE)

        val items: List<MediaItem> = if (!stepMediaUri.isNullOrBlank() && step != null) {
            listOf(MediaItem(stepMediaUri.orEmpty(), step.mediaType)) + step.extraMedia
        } else {
            ex?.allMedia() ?: emptyList()
        }
        val hasPrev = stepIndex > 0 || currentExerciseIndex > 0
        val hasNext = stepIndex < steps.size - 1 || currentExerciseIndex < planExercises.size - 1

        // Obtener información de series del intervalo actual si es weighted
        val sets = if (step?.isWeighted == true) step.sets else 0
        val currentSet = if (step?.isWeighted == true) step.setIndex else 1
        val setsDone = if (step?.isWeighted == true) {
            if (step.phase == TimerPhase.REST || stepIndex in completedSetSteps) step.setIndex else step.setIndex - 1
        } else 0
        val targetReps = step?.targetReps ?: 0
        val weight = step?.weight

        return TimerState(
            phase = currentPhase,
            stepLabel = if (isManualRest) "Descanso entre series" else (step?.label ?: ""),
            currentTime = remainingTime,
            totalTime = if (isManualRest) manualRestSeconds else (step?.duration ?: 0),
            currentRound = currentRound,
            totalRounds = totalRounds,
            currentExerciseName = ex?.name ?: "",
            nextExerciseName = nextEx?.name,
            isPaused = isPaused,
            isRunning = isRunning,
            planName = exercisePlan?.name,
            planIndex = currentExerciseIndex,
            planSize = planExercises.size,
            planElapsed = planElapsedSeconds,
            exerciseTotalTime = ex?.getTotalTime() ?: 0,
            mediaUri = mediaUri,
            mediaType = mediaType,
            mediaItems = items,
            hasPreviousStep = hasPrev,
            hasNextStep = hasNext,
            repetitions = step?.repetitions,
            stepNumber = stepIndex + 1,
            stepCount = steps.size.coerceAtLeast(1),
            exerciseRemaining = remainingTime + steps.drop(stepIndex + 1).sumOf { it.duration },
            sets = sets,
            currentSet = currentSet,
            targetReps = targetReps,
            weight = weight,
            setsDone = setsDone,
            reps = editableSetIndex()?.let { actualReps[it] ?: steps[it].targetReps } ?: targetReps,
            exerciseNumber = steps.take(stepIndex + 1).count {
                it.phase != TimerPhase.PREPARE && (it.setIndex == 0 || (it.setIndex == 1 && it.phase == TimerPhase.WORK))
            }.coerceAtLeast(1),
            exerciseCount = steps.count {
                it.phase != TimerPhase.PREPARE && (it.setIndex == 0 || (it.setIndex == 1 && it.phase == TimerPhase.WORK))
            }.coerceAtLeast(1)
        )
    }

    private fun notifyState() {
        timerListener?.onTimerStateChanged(getTimerState())
    }

    private fun vibrateOnCountdown(seconds: Int) {
        if (seconds in 1..3) vibrate(longArrayOf(0, 100))
    }

    private fun vibrate(pattern: LongArray) {
        val vibrator = if (Build.VERSION.SDK_INT >= 31) {
            val vm = getSystemService(VIBRATOR_MANAGER_SERVICE) as VibratorManager
            vm.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(VIBRATOR_SERVICE) as Vibrator
        }
        if (Build.VERSION.SDK_INT >= 26) {
            vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1))
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(pattern, -1)
        }
    }

    private fun acquireWakeLock() {
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "GymFitness::TimerWakeLock")
        wakeLock?.acquire(60 * 60 * 1000L)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL_ID, "Timer", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun updateNotification(step: TimerStep) {
        val ex = getCurrentExercise()
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(ex?.name ?: getString(R.string.app_name))
            .setContentText("${step.label} · ${step.duration}s")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setOngoing(true)
            .build()
        startForeground(NOTIFICATION_ID, notification)
    }

    override fun onDestroy() {
        dayHandler.removeCallbacks(dayTicker)
        AppPrefs.flushActive()
        countDownTimer?.cancel()
        youtubeSafetyTimer?.cancel()
        wakeLock?.release()
        tts?.stop()
        tts?.shutdown()
        super.onDestroy()
    }
}
